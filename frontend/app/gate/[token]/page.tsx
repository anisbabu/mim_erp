"use client";
import { useEffect, useState } from "react";
import Link from "next/link";
import PageHeader from "@/components/PageHeader";
import { endpoints, fmtDate, type GatePass } from "@/lib/api";
import { useAuth } from "@/lib/auth";
import { useI18n } from "@/lib/i18n";
import ChangeProducts from "./ChangeProducts";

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
  const [ticked, setTicked] = useState<Set<number>>(new Set());   // products the staff have checked off
  const [changing, setChanging] = useState(false);   // the salesperson's Change product form is open

  function load() { endpoints.gatePass(params.token).then(setG).catch((e) => setErr(e.message)); }
  useEffect(() => { if (user) load(); }, [user, params.token]);   // eslint-disable-line react-hooks/exhaustive-deps

  const allTicked = !!g && g.items.length > 0 && ticked.size === g.items.length;
  function tick(i: number) {
    setTicked((s) => { const n = new Set(s); if (n.has(i)) n.delete(i); else n.add(i); return n; });
  }

  async function confirm() {
    if (!allTicked) { setErr(t("Tick every product first")); return; }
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
          <div className="mt-4 text-sm grid gap-1">
            <div><span className="muted">{t("Sales invoice")}:</span> <span className="font-mono font-medium">{g.soNo ?? "—"}</span></div>
            <div><span className="muted">{t("Token")}:</span> <span className="font-mono">{g.tokenNo ?? "—"}</span>
              <span className="muted"> · {g.dcNo}</span></div>
            <div><span className="muted">{t("Date")}:</span> {fmtDate(g.challanDate)}</div>
            <div><span className="muted">{t("Customer")}:</span> {(bn && g.customerBn) || g.customer || "—"}</div>
            <div><span className="muted">{t("Salesperson")}:</span> {g.salesperson ?? "—"}
              {g.salespersonMobile && <span className="muted"> · {g.salespersonMobile}</span>}</div>
            {g.warehouse && <div><span className="muted">{t("Warehouse")}:</span> {(bn && g.warehouseBn) || g.warehouse}</div>}
            <div><span className="muted">{t("Delivered by")}:</span>{" "}
              {taken ? <span className="font-medium">{g.collectedBy ?? "—"} · {new Date(g.collectedAt!).toLocaleString("en-GB", { dateStyle: "short", timeStyle: "short" })}</span>
                     : <span className="muted">—</span>}</div>
          </div>

          {!taken && !cancelled && staff && <div className="text-[12px] muted mt-4">{t("Tick each product as it is handed over.")}</div>}
          <table className="tbl mt-2">
            <thead><tr>
              <th style={{ width: 40 }} />
              <th style={{ textAlign: "left" }}>{t("Product")}</th><th style={{ textAlign: "right" }}>{t("Qty")}</th>
            </tr></thead>
            <tbody>
              {g.items.map((it, i) => (
                <tr key={i} onClick={() => !taken && !cancelled && staff && tick(i)} style={{ cursor: !taken && staff ? "pointer" : undefined }}>
                  <td>
                    {taken ? <span title={t("Taken")} style={{ color: "#1a7f37", fontWeight: 700 }}>✓</span>
                      : staff && !cancelled ? <input type="checkbox" style={{ width: 20, height: 20 }} checked={ticked.has(i)} onChange={() => tick(i)} onClick={(e) => e.stopPropagation()} />
                      : null}
                  </td>
                  <td>{(bn && it.productBn) || it.product}</td>
                  <td className="num">{Number(it.qty).toLocaleString()} {it.unit ?? ""}</td>
                </tr>
              ))}
            </tbody>
          </table>

          {!taken && !cancelled && (staff
            ? <button className="btn w-full mt-5" style={{ padding: "14px", fontSize: 18 }} onClick={confirm} disabled={busy || !allTicked}>
                {busy ? "…" : allTicked ? t("Confirm pickup") : `${t("Tick every product first")} (${ticked.size}/${g.items.length})`}
              </button>
            : <div className="note mt-5 text-center">{t("Only warehouse staff can confirm the pickup.")}</div>)}
          {g.canChange && !changing && (
            <button className="btn btn-share w-full mt-3" onClick={() => setChanging(true)}>{t("Change product")}</button>
          )}
        </div>
      )}
      {g && changing && <ChangeProducts token={params.token} g={g} onDone={() => { setChanging(false); load(); }} />}
      <div className="text-center mt-4"><Link className="text-brand" href="/gate">{t("Check another token")}</Link></div>
    </div>
  );
}
