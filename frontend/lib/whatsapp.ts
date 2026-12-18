import { api } from "@/lib/api";

export type WaResult = { sentTo: string; waUrl?: string | null };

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
  const tab = auto === true ? null : window.open("about:blank", "_blank");
  try {
    const r = await send();
    if (!r.waUrl) { tab?.close(); auto = true; return { sentTo: r.sentTo, how: "sent" }; }
    auto = false;
    if (tab) tab.location.href = r.waUrl; else window.open(r.waUrl, "_blank");
    return { sentTo: r.sentTo, how: "opened" };
  } catch (e) {
    tab?.close();
    throw e;
  }
}
