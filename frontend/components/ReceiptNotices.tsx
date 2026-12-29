"use client";
import { useEffect, useRef, useState } from "react";
import { X } from "lucide-react";
import { useI18n } from "@/lib/i18n";
import { WhatsAppIcon } from "@/components/Icons";
import { endpoints, type ReceiptNotice } from "@/lib/api";
import IconButton from "@/components/IconButton";

const ROLE = { CUSTOMER: "Customer", SALESPERSON: "Salesperson", OWNER: "Owner" } as const;

/** A phone or tablet whose share sheet takes a picture. A computer copies the picture instead: its chat opens on the right number. */
function sharesPictures(): boolean {
  try {
    return window.matchMedia("(pointer: coarse)").matches && !!navigator.canShare
      && navigator.canShare({ files: [new File([new Uint8Array(1)], "x.png", { type: "image/png" })] });
  } catch { return false; }
}

/** The WhatsApp messages of a saved receipt: the receipt picture, who gets what, and a Send button where it did not go out by itself. */
export default function ReceiptNotices({ id, lang, list, onClose }: { id: string; lang: string; list: ReceiptNotice[]; onClose: () => void }) {
  const { t } = useI18n();
  const [opened, setOpened] = useState<Record<number, boolean>>({});
  const [pic, setPic] = useState<{ file: File; url: string } | null>(null);
  const [warn, setWarn] = useState("");
  const [phone, setPhone] = useState(false);
  const box = useRef<HTMLDivElement>(null);

  useEffect(() => {
    setOpened({}); setPic(null); setWarn(""); setPhone(sharesPictures());
    box.current?.scrollIntoView({ block: "center" });   // asked for from a row far down the list
    let url = "", gone = false;
    endpoints.voucherImage(id, lang).then((b) => {
      if (gone) return;
      url = URL.createObjectURL(b);
      setPic({ file: new File([b], "receipt.png", { type: "image/png" }), url });
    }).catch(() => { if (!gone) setWarn("The receipt picture could not be made. Only the text will go."); });
    return () => { gone = true; if (url) URL.revokeObjectURL(url); };
  }, [id, lang, list]);

  async function send(n: ReceiptNotice, i: number) {
    setOpened((o) => ({ ...o, [i]: true }));
    if (pic && phone) {
      try { await navigator.share({ files: [pic.file], text: n.text }); return; }
      catch (e: any) { if (e?.name === "AbortError") return; }   // closed the share sheet; anything else: open the chat below
    }
    if (pic) {
      // copy before opening the chat: the browser only lets the page in front use the clipboard
      try { await navigator.clipboard.write([new ClipboardItem({ "image/png": pic.file })]); setWarn(""); }
      catch {
        const a = document.createElement("a");
        a.href = pic.url; a.download = pic.file.name; a.click();
        setWarn("The picture could not be copied, so it was downloaded. Attach it in the chat.");
      }
    }
    window.open(n.waUrl!, "_blank", "noopener");
  }

  const byHand = list.some((n) => n.waUrl && n.status !== "SENT");
  return (
    <div ref={box} className="card p-5 mb-6">
      <div className="flex items-start gap-2 mb-4">
        <div className="flex-1">
          <div className="section-label tone-ok"><WhatsAppIcon />{t("WhatsApp messages for this receipt")}</div>
          {byHand && <div className="mt-1">{t(phone
            ? "Press Send, then pick this person's chat in WhatsApp. The receipt picture goes with the message."
            : "Press Send. The chat opens with the receipt picture copied: press Ctrl+V, then Send.")}</div>}
          {warn && <div className="req mt-1">{t(warn)}</div>}
        </div>
        <button type="button" className="btn-ghost btn-sm" onClick={onClose} aria-label={t("Close")} title={t("Close")}><X size={16} /></button>
      </div>
      {/* fixed shape, so the page does not jump when the picture arrives */}
      <div className="mb-4 mx-auto w-full" style={{ maxWidth: 560, aspectRatio: "7.3 / 4.3" }}>
        {pic && <img src={pic.url} alt={t("Receipt picture")} className="w-full h-full object-contain" />}
      </div>
      <div className="grid gap-4 md:grid-cols-3">
        {list.map((n, i) => (
          <div key={i} className="flex flex-col gap-3 p-4 rounded-lg" style={{ border: "1px solid var(--border)" }}>
            <div>
              <div className="muted text-[13px]">{t(ROLE[n.role])}</div>
              <div className="font-semibold">{n.name ?? "—"}</div>
              {n.status !== "NO_PERSON" && <div>{n.mobile || "—"}</div>}
            </div>
            {n.text && <div className="flex-1 whitespace-pre-line p-3 rounded" style={{ background: "var(--bg)" }}>{n.text}</div>}
            {n.status === "FAILED" && <div className="req text-[13px]">{t("Could not send by itself")}: {n.error}</div>}
            {n.status === "SENT" ? <span className="chip bg-emerald-50 text-emerald-700 self-start">{t("Sent by itself")}</span>
              : n.waUrl ? (
                <span className="inline-flex items-center gap-2">
                  {opened[i] && <span className="chip">{t("Opened")}</span>}
                  <IconButton kind="whatsapp" title={t("Send on WhatsApp")} disabled={!pic && !warn} onClick={() => send(n, i)} />
                </span>)
              : <span className="req">{t(n.status === "NO_PERSON" ? "No salesperson is set for this customer or its group" : "No valid mobile number")}</span>}
          </div>
        ))}
      </div>
    </div>
  );
}
