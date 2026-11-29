"use client";

import { useState } from "react";
import Drawer from "@/components/Drawer";
import { endpoints, type Supplier } from "@/lib/api";
import { useI18n } from "@/lib/i18n";
import TopMessage from "@/components/TopMessage";

/** Right-hand drawer to add a supplier without leaving the purchase screen. */
export default function QuickSupplier({ open, onClose, onCreated }: {
  open: boolean; onClose: () => void; onCreated: (s: Supplier) => void;
}) {
  const { t } = useI18n();
  const blank = { name: "", nameBn: "", mobile: "", address: "" };
  const [f, setF] = useState(blank);
  const [err, setErr] = useState("");
  const [busy, setBusy] = useState(false);
  const set = (p: Partial<typeof blank>) => setF((x) => ({ ...x, ...p }));

  function close() { setF(blank); setErr(""); onClose(); }

  async function save() {
    setErr("");
    if (!f.name.trim()) { setErr(t("Name is required.")); return; }
    setBusy(true);
    try {
      const payload: Partial<Supplier> = {
        name: f.name.trim(), nameBn: f.nameBn.trim() || undefined,
        mobile: f.mobile.trim() || undefined, address: f.address.trim() || undefined,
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
        <div className="field"><label>{t("Name")} <span className="req">*</span></label>
          <input className="inp" autoFocus value={f.name} onChange={(e) => set({ name: e.target.value })} /></div>
        <div className="field mt-3"><label>{t("Name (Bangla)")}</label>
          <input className="inp" value={f.nameBn} onChange={(e) => set({ nameBn: e.target.value })} /></div>
        <div className="field mt-3"><label>{t("Mobile")}</label>
          <input className="inp" value={f.mobile} onChange={(e) => set({ mobile: e.target.value })} /></div>
        <div className="field mt-3"><label>{t("Address")}</label>
          <input className="inp" value={f.address} onChange={(e) => set({ address: e.target.value })} /></div>
        <TopMessage err={err} />
      </div>
    </Drawer>
  );
}
