"use client";

import { useEffect, useMemo, useState } from "react";
import Select from "@/components/Select";
import Drawer from "@/components/Drawer";
import { endpoints, type Supplier, type SupplierGroup } from "@/lib/api";
import { useI18n } from "@/lib/i18n";
import TopMessage from "@/components/TopMessage";
import { followBanglaName } from "@/lib/banglaName";

const blank = { groupId: undefined as string | undefined, code: "", name: "", nameBn: "", mobile: "", mobile2: "", mobile3: "", creditDays: 0, creditAmount: "", address: "" };

/** Right-hand drawer to add a supplier without leaving the current screen. */
export default function QuickSupplier({ open, onClose, onCreated }: {
  open: boolean; onClose: () => void; onCreated: (s: Supplier) => void;
}) {
  const { t, dn } = useI18n();
  const [groups, setGroups] = useState<SupplierGroup[]>([]);
  const [f, setF] = useState(blank);
  const [err, setErr] = useState("");
  const [busy, setBusy] = useState(false);
  const set = (p: Partial<typeof blank>) => setF((x) => ({ ...x, ...p }));

  const groupsAsc = useMemo(() => [...groups].sort((a, b) => a.code.localeCompare(b.code, undefined, { numeric: true })), [groups]);
  const sundryGroupId = useMemo(() => groups.find((g) => g.name.trim().toUpperCase() === "SUNDRY CREDITORS")?.id, [groups]);

  useEffect(() => { if (open) endpoints.supplierGroups().then(setGroups).catch(() => {}); }, [open]);
  useEffect(() => { if (open && !f.groupId && sundryGroupId) set({ groupId: sundryGroupId }); }, [open, sundryGroupId]);   // eslint-disable-line react-hooks/exhaustive-deps

  function close() { setF(blank); setErr(""); onClose(); }

  async function save() {
    setErr("");
    if (!f.name.trim()) { setErr(t("Name is required.")); return; }
    setBusy(true);
    try {
      const payload: Partial<Supplier> = {
        groupId: f.groupId, code: f.code.trim() || undefined,
        name: f.name.trim(), nameBn: f.nameBn.trim() || undefined,
        mobile: f.mobile.trim() || undefined, mobile2: f.mobile2.trim() || undefined, mobile3: f.mobile3.trim() || undefined,
        creditDays: f.creditDays, creditAmount: f.creditAmount === "" ? null : Number(f.creditAmount), address: f.address.trim() || undefined,
      };
      const s = await endpoints.saveSupplier(payload);
      onCreated(s);
      close();
    } catch (e: any) { setErr(e.message); } finally { setBusy(false); }
  }

  return (
    <Drawer open={open} title={t("New supplier")} subtitle={t("Added to the supplier list and selected for this order.")} onClose={close}
      footer={<>
        <button className="btn-ghost" onClick={close}>{t("Cancel")}</button>
        <button className="btn" onClick={save} disabled={busy}>{busy ? t("Saving…") : t("Save")}</button>
      </>}>
      <div>
        <div className="field"><label>{t("Group")}</label>
          <Select className="inp" value={f.groupId ?? ""} onChange={(e) => set({ groupId: e.target.value || undefined })}>
            <option value="">—</option>
            {groupsAsc.map((g) => <option key={g.id} value={g.id}>{dn(g)}</option>)}
          </Select></div>
        <div className="field mt-3"><label>{t("Code")}</label>
          <input className="inp" placeholder={t("Auto if blank")} value={f.code} onChange={(e) => set({ code: e.target.value })} /></div>
        <div className="field mt-3"><label>{t("Name")} <span className="req">*</span></label>
          <input className="inp inp-upper" autoFocus value={f.name} onChange={(e) => set({ name: e.target.value, nameBn: followBanglaName(f, e.target.value) ?? "" })} /></div>
        <div className="field mt-3"><label>{t("Name (Bangla)")} ({t("auto")})</label>
          <input className="inp" value={f.nameBn} onChange={(e) => set({ nameBn: e.target.value })} /></div>
        <div className="field mt-3"><label>{t("Mobile 1")}</label>
          <input className="inp" value={f.mobile} onChange={(e) => set({ mobile: e.target.value })} /></div>
        <div className="field mt-3"><label>{t("Mobile 2")}</label>
          <input className="inp" value={f.mobile2} onChange={(e) => set({ mobile2: e.target.value })} /></div>
        <div className="field mt-3"><label>{t("Mobile 3")}</label>
          <input className="inp" value={f.mobile3} onChange={(e) => set({ mobile3: e.target.value })} /></div>
        <div className="field mt-3"><label>{t("Credit days")}</label>
          <input className="inp num" type="number" min={0} value={f.creditDays}
            onChange={(e) => set({ creditDays: Math.max(0, Math.floor(Number(e.target.value) || 0)) })} /></div>
        <div className="field mt-3"><label>{t("Credit amount")}</label>
          <input className="inp num" type="number" min={0} step="0.01" value={f.creditAmount} onChange={(e) => set({ creditAmount: e.target.value })} /></div>
        <div className="field mt-3"><label>{t("Address")}</label>
          <input className="inp" value={f.address} onChange={(e) => set({ address: e.target.value })} /></div>
        <TopMessage err={err} />
      </div>
    </Drawer>
  );
}
