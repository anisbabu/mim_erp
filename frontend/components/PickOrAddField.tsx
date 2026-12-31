"use client";
import { useMemo, useState, type ReactNode } from "react";
import SearchSelect from "@/components/SearchSelect";
import { useI18n } from "@/lib/i18n";
import TopMessage from "@/components/TopMessage";

type Item = { id: string; name: string };

/** Pick a name from a list, or add a missing one with "+ New ...". The value is the name. */
export default function PickOrAddField({ label, noneLabel, newLabel, nameLabel, maxLength, items, value, create, onChange, onCreated }: {
  label: ReactNode; noneLabel: string; newLabel: string; nameLabel: string; maxLength: number;   // already translated
  items: Item[]; value: string;
  create: (name: string) => Promise<Item>;   // an existing name comes back as that item
  onChange: (name: string) => void; onCreated: (x: Item) => void;
}) {
  const { t } = useI18n();
  const [adding, setAdding] = useState(false);
  const [name, setName] = useState("");
  const [err, setErr] = useState("");
  const [busy, setBusy] = useState(false);
  const options = useMemo(
    () => [{ value: "", label: noneLabel }, ...items.map((b) => ({ value: b.name, label: b.name }))],
    [items, noneLabel]);

  function close() { setAdding(false); setName(""); setErr(""); }
  async function add() {
    if (!name.trim()) { setErr(nameLabel + " " + t("is required")); return; }
    setBusy(true); setErr("");
    try {
      const b = await create(name.trim());
      onCreated(b); onChange(b.name); close();
    } catch (e: any) { setErr(e.message); } finally { setBusy(false); }
  }

  return (
    <div className="field"><label className="flex items-center justify-between"><span>{label}</span>
        <button type="button" className="ml-2 text-[12px] font-medium" style={{ color: "var(--brand)" }}
                onClick={() => (adding ? close() : setAdding(true))}>+ {newLabel}</button></label>
      <SearchSelect options={options} value={value} onChange={onChange} placeholder={t("Search…")} />
      {adding && (
        <>
          <div className="flex items-center gap-2 mt-2">
            <input className="inp inp-upper flex-1" autoFocus placeholder={nameLabel} aria-label={nameLabel} maxLength={maxLength} value={name}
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
