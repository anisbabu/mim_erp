"use client";

import { useEffect, useRef, useState } from "react";
import { ImagePlus } from "lucide-react";
import { useI18n } from "@/lib/i18n";

/** Shrinks a chosen picture in the browser (longest side maxSide px, JPG), so uploads stay small. */
async function shrink(file: File, maxSide: number): Promise<string> {
  const url = URL.createObjectURL(file);
  try {
    const img = await new Promise<HTMLImageElement>((ok, bad) => {
      const i = new Image(); i.onload = () => ok(i); i.onerror = () => bad(new Error("unreadable")); i.src = url;
    });
    const k = Math.min(1, maxSide / Math.max(img.width, img.height));
    const c = document.createElement("canvas");
    c.width = Math.max(1, Math.round(img.width * k)); c.height = Math.max(1, Math.round(img.height * k));
    const g = c.getContext("2d")!;
    g.fillStyle = "#fff"; g.fillRect(0, 0, c.width, c.height);   // transparent PNG -> white, not black
    g.drawImage(img, 0, 0, c.width, c.height);
    return c.toDataURL("image/jpeg", 0.85);
  } finally { URL.revokeObjectURL(url); }
}

/**
 * Picture box with choose / remove. `value` is the pending change: undefined = unchanged, "" = removed,
 * data URL = new picture. `load` fetches the stored picture when there is one.
 */
export default function PictureField({ label, value, onChange, load, maxSide = 700, wide }: {
  label: string; value?: string; onChange: (v: string) => void; load?: () => Promise<Blob>; maxSide?: number; wide?: boolean;
}) {
  const { t } = useI18n();
  const file = useRef<HTMLInputElement>(null);
  const [stored, setStored] = useState("");
  const [err, setErr] = useState("");

  useEffect(() => {
    let url = ""; let stop = false;
    setStored(""); setErr("");
    load?.().then((b) => { if (!stop && b.size > 0) { url = URL.createObjectURL(b); setStored(url); } })
      .catch(() => { if (!stop) setErr("Could not load the picture."); });
    return () => { stop = true; if (url) URL.revokeObjectURL(url); };
  }, [load]);

  const src = value === undefined ? stored : value;
  async function pick(f?: File) {
    if (!f) return;
    setErr("");
    try { onChange(await shrink(f, maxSide)); } catch { setErr("This file is not a picture. Choose a JPG or PNG."); }
  }

  return (
    <div className="field">
      <label>{label}</label>
      <div className="flex items-end gap-3">
        <button type="button" onClick={() => file.current?.click()} aria-label={`${label}: ${t("Choose picture")}`}
          className="flex items-center justify-center overflow-hidden shrink-0"
          style={{ width: wide ? 200 : 96, height: wide ? 96 : 116, border: "1px dashed var(--border)", borderRadius: 4, background: "var(--input-bg)" }}>
          {src ? <img src={src} alt={label} style={{ width: "100%", height: "100%", objectFit: "contain" }} /> : <ImagePlus size={24} className="muted" />}
        </button>
        <div className="flex flex-col gap-1 items-start">
          <button type="button" className="btn-ghost btn-sm" onClick={() => file.current?.click()}>{src ? t("Change") : t("Choose picture")}</button>
          {src && <a className="btn-ghost btn-sm" href={src} download={`${label}.jpg`}>{t("Download")}</a>}
          {src && <button type="button" className="btn-ghost btn-sm" onClick={() => onChange("")}>{t("Remove")}</button>}
        </div>
      </div>
      <input ref={file} type="file" accept="image/*" className="hidden" onChange={(e) => { pick(e.target.files?.[0]); e.target.value = ""; }} />
      <div className="h-4 leading-4 text-xs" style={{ color: "var(--role-danger)" }}>{err && t(err)}</div>
    </div>
  );
}
