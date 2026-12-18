"use client";
import { useState } from "react";
import { useRouter } from "next/navigation";
import PageHeader from "@/components/PageHeader";
import { endpoints } from "@/lib/api";
import { useI18n } from "@/lib/i18n";

/**
 * Gate pass without the camera: type the number printed on the token. It opens the same page the QR scan
 * opens (/gate/<token>), so seeing and confirming follow the same rules.
 */
export default function GateFindPage() {
  const { t } = useI18n();
  const router = useRouter();
  const [no, setNo] = useState("");
  const [err, setErr] = useState("");
  const [busy, setBusy] = useState(false);

  // staff type only the number; the system adds the rest: 1 -> TN#000001
  const full = no ? `TN#${no.padStart(6, "0")}` : "";

  async function find() {
    if (!no) { setErr(t("Type the token number")); return; }
    setBusy(true); setErr("");
    try {
      const r = await endpoints.findGatePass(no);
      router.push(`/gate/${r.token}`);
    } catch (e: any) { setErr(e.message); setBusy(false); }
  }

  return (
    <div className="max-w-md mx-auto">
      <PageHeader crumbs={["Inventory", "Gate pass"]} title={t("Gate pass check")}
        subtitle={t("Type only the number on the token: 1 for TN#000001.")} />
      <form className="card p-5" onSubmit={(e) => { e.preventDefault(); find(); }}>
        <div className="field">
          <label>{t("Token number")} <span className="req">*</span></label>
          <div className="flex items-baseline gap-2">
            <span className="font-mono muted" style={{ fontSize: 20 }}>TN#</span>
            <input className="inp font-mono" style={{ fontSize: 20 }} autoFocus inputMode="numeric" pattern="[0-9]*" maxLength={6} placeholder="1"
                   value={no} onChange={(e) => { setNo(e.target.value.replace(/[^0-9]/g, "").replace(/^0+/, "")); setErr(""); }} />
          </div>
          <div className="h-4 leading-4 text-[11px]" style={err ? { color: "#c01c28" } : undefined}>
            {err || (full && <span className="muted">{full}</span>)}</div>
        </div>
        <button className="btn w-full mt-3" style={{ padding: "12px", fontSize: 17 }} disabled={busy}>
          {busy ? "…" : t("Check")}
        </button>
      </form>
    </div>
  );
}
