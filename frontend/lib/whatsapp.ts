import { api } from "@/lib/api";

export type WaResult = { sentTo: string; waUrl?: string | null; pdfPath?: string | null; fileName?: string | null; text?: string | null };

/** Can this browser hand a PDF file to another app (WhatsApp) through the share sheet? Phones, Windows / Mac Chrome and Edge. */
function canShareFiles(): boolean {
  try {
    return typeof navigator !== "undefined" && !!navigator.canShare
      && navigator.canShare({ files: [new File([new Uint8Array(1)], "x.pdf", { type: "application/pdf" })] });
  } catch { return false; }
}

/** Save the PDF on this device, for attaching by hand in WhatsApp. */
function download(file: File) {
  const url = URL.createObjectURL(file);
  const a = document.createElement("a");
  a.href = url; a.download = file.name;
  document.body.appendChild(a); a.click(); a.remove();
  setTimeout(() => URL.revokeObjectURL(url), 10000);
}

let auto: boolean | null = null;   // null = not asked yet

/** True when the server sends WhatsApp messages by itself (Meta Cloud API set up). Asked once per page load. */
export async function whatsappAuto(): Promise<boolean> {
  if (auto === null) auto = await api.get<{ auto: boolean }>("/api/sales/whatsapp/status").then((r) => r.auto).catch(() => false);
  return auto;
}
if (typeof window !== "undefined") whatsappAuto();   // warm the answer before the first Share click

/**
 * Share a document on WhatsApp. Call it straight from a click. With the Meta Cloud API set up the server sends
 * the PDF itself. Without it the server answers with a wa.me link (message and secure PDF link typed in), which
 * opens the staff member's own WhatsApp on the customer's number: they only tap Send.
 * The tab is opened before the request, while the click still counts, so the browser does not block it.
 * Returns "sent" or "opened".
 */
export async function shareOnWhatsApp(send: () => Promise<WaResult>): Promise<{ sentTo: string; how: "sent" | "opened" }> {
  // Without the Meta API a wa.me link cannot carry a file. Where the browser can share files, the invoice PDF
  // itself goes through the share sheet: pick WhatsApp, then the customer's chat, and the PDF is attached.
  const files = auto !== true && canShareFiles();
  const tab = auto === true || files ? null : window.open("about:blank", "_blank");
  try {
    const r = await send();
    if (!r.waUrl) { tab?.close(); auto = true; return { sentTo: r.sentTo, how: "sent" }; }
    auto = false;
    if (files && r.pdfPath) {
      const res = await fetch(r.pdfPath);
      if (!res.ok) throw new Error("Could not get the PDF");
      const file = new File([await res.blob()], r.fileName || "invoice.pdf", { type: "application/pdf" });
      try {
        await navigator.share({ files: [file], text: r.text ?? undefined });
      } catch (e: any) {
        if (e?.name === "AbortError") return { sentTo: r.sentTo, how: "opened" };   // closed the share sheet
        // the click is too old to share (slow network) or sharing refused: save the PDF and open the chat
        download(file);
        window.open(r.waUrl, "_blank");
      }
      return { sentTo: r.sentTo, how: "opened" };
    }
    if (tab) tab.location.href = r.waUrl; else window.open(r.waUrl, "_blank");
    return { sentTo: r.sentTo, how: "opened" };
  } catch (e) {
    tab?.close();
    throw e;
  }
}
