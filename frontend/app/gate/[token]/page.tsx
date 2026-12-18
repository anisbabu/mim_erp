"use client";
import { useEffect, useState } from "react";
import PageHeader from "@/components/PageHeader";
import { endpoints, fmtDate, type GatePass } from "@/lib/api";
import { useAuth } from "@/lib/auth";
import { useI18n } from "@/lib/i18n";

/**
 * Opened by scanning the QR on a delivery token (/public/dc/<token> redirects here). Any login can see the
 * token; only warehouse staff (INVENTORY) get the button that marks the goods as taken, once.
 */
export default function GatePassPage({ params }: { params: { token: string } }) {
  const { t, lang } = useI18n();
  const { user } = useAuth();
  const [g, setG] = useState<GatePass | null>(null);
  const [err, setErr] = useState("");
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    if (!user) return;
    endpoints.gatePass(params.token).then(setG).catch((e) => setErr(e.message));
  }, [user, params.token]);

  async function confirm() {
    setBusy(true); setErr("");
    try { setG(await endpoints.confirmPickup(params.token)); }
    catch (e: any) { setErr(e.message); }
    finally { setBusy(false); }
  }

  const bn = lang === "bn";
  const staff = user?.role === "INVENTORY";
  const cancelled = g?.status === "CANCELLED";
  const taken = !!g?.collectedAt;
  const colour = cancelled || taken ? "#c01c28" : "#1a7f37";
  const head = cancelled ? t("CANCELLED") : taken ? t("ALREADY TAKEN") : t("NOT YET TAKEN");

  return (
    <div className="max-w-md mx-auto">
      <PageHeader crumbs={["Inventory", "Gate pass"]} title={t("Gate pass check")}
        subtitle={t("Check the token before handing over the goods.")} />

      {err && <div className="note mb-3" style={{ color: "#c01c28" }}>{err}</div>}
      {!g && !err && <div className="muted text-sm">…</div>}

      {g && (
        <div className="card p-5">
          <div className="text-center text-2xl font-bold" style={{ color: colour }}>{head}</div>
          {taken && (
            <div className="text-center text-sm mt-1">
              {new Date(g.collectedAt!).toLocaleString("en-GB", { dateStyle: "short", timeStyle: "short" })}
              {g.collectedBy && <> · {g.collectedBy}</>}
            </div>
          )}

          <div className="mt-4 text-sm grid gap-1">
            <div><span className="muted">{t("Token")}:</span> <span className="font-mono">{g.tokenNo ?? "—"}</span>
              <span className="muted"> · {g.dcNo}</span></div>
            <div><span className="muted">{t("Date")}:</span> {fmtDate(g.challanDate)}</div>
            <div><span className="muted">{t("Customer")}:</span> {(bn && g.customerBn) || g.customer || "—"}</div>
            <div><span className="muted">{t("Warehouse")}:</span> {(bn && g.warehouseBn) || g.warehouse || "—"}</div>
          </div>

          <table className="tbl mt-4">
            <thead><tr><th style={{ textAlign: "left" }}>{t("Product")}</th><th style={{ textAlign: "right" }}>{t("Qty")}</th></tr></thead>
            <tbody>
              {g.items.map((it, i) => (
                <tr key={i}>
                  <td>{(bn && it.productBn) || it.product}</td>
                  <td className="num">{Number(it.qty).toLocaleString()} {it.unit ?? ""}</td>
                </tr>
              ))}
            </tbody>
          </table>

          {!taken && !cancelled && (staff
            ? <button className="btn w-full mt-5" style={{ padding: "14px", fontSize: 18 }} onClick={confirm} disabled={busy}>
                {busy ? "…" : t("Confirm pickup")}
              </button>
            : <div className="note mt-5 text-center">{t("Only warehouse staff can confirm the pickup.")}</div>)}
        </div>
      )}
    </div>
  );
}
