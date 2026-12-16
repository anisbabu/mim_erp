"use client";
import { useMemo, useState } from "react";
import { endpoints, type Brand } from "@/lib/api";
import SearchSelect from "@/components/SearchSelect";
import { useI18n } from "@/lib/i18n";
import TopMessage from "@/components/TopMessage";

/** Brand picker: choose from the list, or add a missing brand with "+ New brand". The value is the brand's name. */
export default function BrandField({ brands, value, onChange, onCreated }: {
  brands: Brand[]; value: string;
  onChange: (name: string) => void; onCreated: (b: Brand) => void;
}) {
  const { t } = useI18n();
  const [adding, setAdding] = useState(false);
  const [name, setName] = useState("");
  const [err, setErr] = useState("");
  const [busy, setBusy] = useState(false);
  const options = useMemo(
    () => [{ value: "", label: t("No brand") }, ...brands.map((b) => ({ value: b.name, label: b.name }))],
    [brands, t]);

  function close() { setAdding(false); setName(""); setErr(""); }
  async function add() {
    if (!name.trim()) { setErr(t("Brand name") + " " + t("is required")); return; }
    setBusy(true); setErr("");
    try {
      const b = await endpoints.createBrand(name.trim());   // an existing name comes back as that brand
      onCreated(b); onChange(b.name); close();
    } catch (e: any) { setErr(e.message); } finally { setBusy(false); }
  }

  return (
    <div className="field"><label className="flex items-center justify-between"><span>{t("Brand")}</span>
        <button type="button" className="ml-2 text-[12px] font-medium" style={{ color: "var(--brand)" }}
                onClick={() => (adding ? close() : setAdding(true))}>+ {t("New brand")}</button></label>
      <SearchSelect options={options} value={value} onChange={onChange} placeholder={t("Search…")} />
      {adding && (
        <>
          <div className="flex items-center gap-2 mt-2">
            <input className="inp inp-upper flex-1" autoFocus placeholder={t("Brand name")} aria-label={t("Brand name")} maxLength={100} value={name}
                   onChange={(e) => setName(e.target.value)}
                   onKeyDown={(e) => { if (e.key === "Enter") { e.preventDefault(); e.stopPropagation(); add(); } else if (e.key === "Escape") { e.stopPropagation(); close(); } }} />
            <button type="button" className="btn btn-sm" disabled={busy} onClick={add}>{t("Add")}</button>
            <button type="button" className="btn-ghost btn-sm" onClick={close}>{t("Cancel")}</button>
          </div>
          <TopMessage err={err} />
        </>
      )}
    </div>
  );
}
