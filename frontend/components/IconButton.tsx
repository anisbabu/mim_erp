"use client";
import { FileDown, Loader2, Mail, Printer, Sheet } from "lucide-react";
import { WhatsAppIcon } from "@/components/Icons";

const KIND = {
  print:    { cls: "btn-print", icon: <Printer size={16} /> },
  bangla:   { cls: "btn-print", icon: <span className="text-[12px] leading-none">বাং</span> },
  pdf:      { cls: "btn-print", icon: <FileDown size={16} /> },
  excel:    { cls: "", icon: <Sheet size={16} /> },
  letter:   { cls: "btn-print", icon: <Mail size={16} /> },
  whatsapp: { cls: "", icon: <WhatsAppIcon size={17} /> },
} as const;

/** Print, download and WhatsApp buttons: a small square icon. `title` is its name (tooltip and screen reader). */
export default function IconButton({ kind, title, onClick, disabled, busy, count }: {
  kind: keyof typeof KIND; title: string; onClick: () => void; disabled?: boolean; busy?: boolean;
  count?: number;   // small number beside the icon, e.g. how many letters
}) {
  const k = KIND[kind];
  return (
    <button type="button" className={`btn btn-square ${k.cls}`} title={title} aria-label={title} disabled={disabled || busy} onClick={onClick}>
      {busy ? <Loader2 size={16} className="animate-spin" /> : k.icon}{count != null && <span className="ml-1">{count}</span>}
    </button>
  );
}
