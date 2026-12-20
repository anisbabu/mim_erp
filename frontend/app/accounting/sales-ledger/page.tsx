"use client";

import { useEffect, useMemo, useState } from "react";
import DateInput from "@/components/DateInput";
import PageHeader from "@/components/PageHeader";
import TopMessage from "@/components/TopMessage";
import { ReportTitle, Toolbar, savePdf } from "@/components/reports/ReportKit";
import { endpoints, fmtDate, type SalesLedger } from "@/lib/api";
import { today } from "@/lib/fmt";
import { useI18n } from "@/lib/i18n";

type Mode = "ALL" | "CREDIT" | "CASH";
const PAY = { CASH: "Cash", BANK: "Bank", CREDIT: "Credit sale" } as const;
const num = (n: number) => Number(n).toLocaleString("en-US", { minimumFractionDigits: 2, maximumFractionDigits: 2 });

/** Every bill of a period on one line with a running total: cash, credit or both. Same amounts as the sales register. */
export default function SalesLedgerPage() {
  const { t, lang } = useI18n();
  const [from, setFrom] = useState(today());
  const [to, setTo] = useState(today());
  const [mode, setMode] = useState<Mode>("ALL");
  const [q, setQ] = useState("");
  const [rep, setRep] = useState<SalesLedger | null>(null);
  const [err, setErr] = useState("");

  useEffect(() => {
    if (!from || !to) return;
    let stop = false;
    setRep(null); setErr("");
    endpoints.salesLedger(from, to, mode).then((r) => { if (!stop) setRep(r); }).catch((e) => { if (!stop) setErr(e.message); });
    return () => { stop = true; };
  }, [from, to, mode]);

  // a search narrows the list, and the running total and sums follow what is shown
  const { rows, sums, total } = useMemo(() => {
    const words = q.toLowerCase().split(/\s+/).filter(Boolean);
    const sums = { CASH: 0, BANK: 0, CREDIT: 0 };
    let run = 0;
    const rows = (rep?.rows ?? []).filter((r) => {
      const text = [r.refNo, r.customer, r.customerBn, r.salesperson, r.salespersonBn].join(" ").toLowerCase();
      return words.every((w) => text.includes(w));
    }).map((r) => { run += Number(r.amount); sums[r.mode] += Number(r.amount); return { ...r, running: run }; });
    return { rows, sums, total: run };
  }, [rep, q]);
  const pick = (en?: string, bn?: string) => (lang === "bn" && bn ? bn : en) || "—";
  const title = t("Sales ledger") + (mode === "ALL" ? "" : ` - ${t(mode === "CREDIT" ? "Credit sales" : "Cash sales")}`);

  return (
    <div>
      <div className="no-print">
        <PageHeader crumbs={["Accounting", "Reports"]} title={t("Sales ledger")}
          subtitle={t("One line for each bill, with a running total. Choose cash, credit or both.")} />
      </div>
      <Toolbar onPdf={rep ? () => savePdf(() => endpoints.reportPdfQuery("reports/sales-ledger", `from=${from}&to=${to}&mode=${mode}`, lang),
        `sales-ledger-${from}${to !== from ? `-to-${to}` : ""}${mode === "ALL" ? "" : `-${mode.toLowerCase()}`}${lang === "bn" ? "-bn" : ""}.pdf`, setErr) : undefined}>
        <div className="field"><label>{t("From")}</label>
          <DateInput className="inp" value={from} onChange={(e) => { const v = e.target.value; setFrom(v); if (v && to < v) setTo(v); }} /></div>
        <div className="field"><label>{t("To")}</label>
          <DateInput className="inp" value={to} onChange={(e) => { const v = e.target.value; setTo(v); if (v && v < from) setFrom(v); }} /></div>
        {([["ALL", "Cash and credit"], ["CASH", "Cash sales"], ["CREDIT", "Credit sales"]] as const).map(([m, label]) => (
          <button key={m} type="button" className={`${mode === m ? "btn" : "btn-ghost"} btn-sm`} onClick={() => setMode(m)}>{t(label)}</button>))}
      </Toolbar>
      <TopMessage err={err} />
      <div className="no-print mb-3"><input className="inp" style={{ maxWidth: 320 }} value={q} onChange={(e) => setQ(e.target.value)}
        placeholder={t("Search customer, bill no or salesperson…")} /></div>

      <div className="report-sheet">
        <ReportTitle name={title} period={from === to ? fmtDate(from) : `${fmtDate(from)} – ${fmtDate(to)}`} />
        {!rep && !err && <p className="muted">{t("Loading…")}</p>}
        {rep && <div className="table-wrap">
          <table className="stmt stmt-wide" style={{ minWidth: 860 }}>
            <thead><tr>
              <th style={{ width: 95, textAlign: "left" }}>{t("Date")}</th><th style={{ width: 130, textAlign: "left" }}>{t("Bill no.")}</th>
              <th style={{ textAlign: "left" }}>{t("Customer")}</th><th style={{ width: 170, textAlign: "left" }}>{t("Salesperson")}</th>
              <th style={{ width: 80, textAlign: "left" }}>{t("Payment")}</th>
              <th className="n" style={{ width: 130 }}>{t("Amount")}</th><th className="n" style={{ width: 140 }}>{t("Running total")}</th>
            </tr></thead>
            <tbody>
              {rows.length === 0 && <tr><td colSpan={7} className="muted">{t("No sales")}</td></tr>}
              {rows.map((r) => (
                <tr key={r.id}><td>{fmtDate(r.date)}</td><td style={{ fontWeight: 600, whiteSpace: "nowrap" }}>{r.refNo}</td>
                  <td>{pick(r.customer, r.customerBn)}</td><td>{pick(r.salesperson, r.salespersonBn)}</td><td>{t(PAY[r.mode])}</td>
                  <td className="n" style={{ width: 130 }}>{num(r.amount)}</td><td className="n" style={{ width: 140 }}>{num(r.running)}</td></tr>))}
              {(["CASH", "BANK", "CREDIT"] as const).filter((m) => sums[m] !== 0).map((m) => (
                <tr key={m} style={{ fontWeight: 600 }}><td colSpan={5}>{t("Total")} - {t(PAY[m])}</td><td className="n">{num(sums[m])}</td><td /></tr>))}
              <tr style={{ fontWeight: 700, background: "#e4fbcb", color: "#000" }}><td colSpan={5}>{t("Total sales")} ({rows.length} {t("bills")})</td>
                <td className="n">{num(total)}</td><td /></tr>
            </tbody>
          </table>
        </div>}
        <p className="text-[12px] muted mt-4">{t("A cash sale is one paid at billing, in cash or by bank. Sales returns are not taken off here.")}</p>
      </div>
    </div>
  );
}
