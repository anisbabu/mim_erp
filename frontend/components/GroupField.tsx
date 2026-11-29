"use client";
import { useMemo, useState } from "react";
import { endpoints, type ProductGroup } from "@/lib/api";
import SearchSelect from "@/components/SearchSelect";
import { useI18n } from "@/lib/i18n";
import TopMessage from "@/components/TopMessage";

/** Product group picker: choose from the list, or add a missing group with the + button. */
export default function GroupField({ groups, value, onChange, onCreated }: {
  groups: ProductGroup[]; value: string;
  onChange: (id: string) => void; onCreated: (g: ProductGroup) => void;
}) {
  const { t } = useI18n();
  const [adding, setAdding] = useState(false);
  const [name, setName] = useState("");
  const [err, setErr] = useState("");
  const [busy, setBusy] = useState(false);
  const options = useMemo(
    () => [{ value: "", label: t("No group") }, ...groups.map((g) => ({ value: g.id, label: g.name }))],
    [groups, t]);

  function close() { setAdding(false); setName(""); setErr(""); }
  async function add() {
    if (!name.trim()) { setErr(t("Group name") + " " + t("is required")); return; }
    setBusy(true); setErr("");
    try {
      const g = await endpoints.createProductGroup(name.trim());   // an existing name comes back as that group
      onCreated(g); onChange(g.id); close();
    } catch (e: any) { setErr(e.message); } finally { setBusy(false); }
  }

  return (
    <div className="field"><label>{t("Product Group")}</label>
      <div className="flex items-center gap-2">
        <div className="flex-1 min-w-0">
          <SearchSelect options={options} value={value} onChange={onChange} placeholder={t("Select group")} />
        </div>
        <button type="button" className="btn-ghost h-8 w-8 px-0 text-base leading-none" title={t("Add new group")}
                aria-label={t("Add new group")} onClick={() => (adding ? close() : setAdding(true))}>+</button>
      </div>
      {adding && (
        <>
          <div className="flex items-center gap-2 mt-2">
            <input className="inp flex-1" autoFocus placeholder={t("New product group")} value={name}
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
