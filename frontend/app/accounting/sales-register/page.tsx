"use client";

import { Fragment, useEffect, useMemo, useState } from "react";
import DateInput from "@/components/DateInput";
import PageHeader from "@/components/PageHeader";
import TopMessage from "@/components/TopMessage";
import { ReportTitle, Toolbar, savePdf } from "@/components/reports/ReportKit";
import { endpoints, fmtDate, type RegisterBill, type RegisterSums, type SalesRegister } from "@/lib/api";
import { today } from "@/lib/fmt";
import { useI18n } from "@/lib/i18n";

type Mode = "ALL" | "CREDIT" | "CASH";
const BAND = { credit: { background: "#fde9d0", color: "#000" }, cash: { background: "#d8f0dc", color: "#000" }, total: { background: "#e4fbcb", color: "#000" } };
const num = (n: number) => Number(n).toLocaleString("en-US", { minimumFractionDigits: 2, maximumFractionDigits: 2 });
const count = (n: number) => Number(n).toLocaleString("en-US", { maximumFractionDigits: 3 });   // 5, never 5.00

function sums(bills: RegisterBill[]): RegisterSums {
  const add = (k: "qty" | "subTotal" | "transport" | "discount" | "net") => bills.reduce((s, b) => s + Number(b[k]), 0);
  return { count: bills.length, qty: add("qty"), subTotal: add("subTotal"), transport: add("transport"), discount: add("discount"), net: add("net") };
}

/** Every bill of a period with its items; credit and cash sales in separate parts. */
export default function SalesRegisterPage() {
  const { t, lang } = useI18n();
  const [from, setFrom] = useState(today());
  const [to, setTo] = useState(today());
  const [mode, setMode] = useState<Mode>("ALL");
  const [q, setQ] = useState("");
  const [rep, setRep] = useState<SalesRegister | null>(null);
  const [err, setErr] = useState("");

  useEffect(() => {
    if (!from || !to) return;
    let stop = false;
    setRep(null); setErr("");
    endpoints.salesRegister(from, to).then((r) => { if (!stop) setRep(r); }).catch((e) => { if (!stop) setErr(e.message); });
    return () => { stop = true; };
  }, [from, to]);

  const parts = useMemo(() => {
    if (!rep) return [];
    const words = q.toLowerCase().split(/\s+/).filter(Boolean);
    const hit = (b: RegisterBill) => {
      const text = [b.refNo, b.customerCode, b.customer, b.customerBn, ...b.lines.flatMap((l) => [l.name, l.nameBn])].join(" ").toLowerCase();
      return words.every((w) => text.includes(w));
    };
    return ([["credit", "CREDIT", "Credit sales"], ["cash", "CASH", "Cash sales"]] as const)
      .filter(([, m]) => mode === "ALL" || mode === m)
      .map(([key, , label]) => { const bills = rep[key].bills.filter(hit); return { key, label, bills, sum: sums(bills) }; });
  }, [rep, mode, q]);
  const grand = sums(parts.flatMap((p) => p.bills));
  const pick = (en: string, bn?: string) => (lang === "bn" && bn ? bn : en);

  const summary = (label: string, s: RegisterSums, style: (typeof BAND)["credit"]) => {
    const row = (text: string, n: number, qty?: number) => (
      <tr key={text} style={{ fontWeight: 700 }}>
        <td colSpan={3} style={style}>{text}</td>
        <td className="n" style={{ ...style, width: 90 }}>{qty === undefined ? "" : count(qty)}</td>
        <td colSpan={3} style={style} /><td className="n" style={style}>{num(n)}</td>
      </tr>);
    return s.transport || s.discount
      ? [row(`${label} - ${t("Goods")}`, s.subTotal, s.qty), row(t("Total add"), s.transport), row(t("Total less"), -s.discount), row(`${label} - ${t("Net total")}`, s.net)]
      : [row(`${label} - ${t("Net total")}`, s.net, s.qty)];
  };

  return (
    <div>
      <div className="no-print">
        <PageHeader crumbs={["Accounting", "Reports"]} title={t("Sales register")}
          subtitle={t("Every bill with its items. Credit and cash sales are shown separately.")} />
      </div>
      <Toolbar onPdf={rep ? () => savePdf(() => endpoints.reportPdfQuery("reports/sales-register", `from=${from}&to=${to}&mode=${mode}`, lang),
        `sales-register-${from}${to !== from ? `-to-${to}` : ""}${mode === "ALL" ? "" : `-${mode.toLowerCase()}`}${lang === "bn" ? "-bn" : ""}.pdf`, setErr) : undefined}>
        <div className="field"><label>{t("From")}</label>
          <DateInput className="inp" value={from} onChange={(e) => { const v = e.target.value; setFrom(v); if (v && to < v) setTo(v); }} /></div>
        <div className="field"><label>{t("To")}</label>
          <DateInput className="inp" value={to} onChange={(e) => { const v = e.target.value; setTo(v); if (v && v < from) setFrom(v); }} /></div>
        {([["ALL", "All sales"], ["CREDIT", "Credit sales"], ["CASH", "Cash sales"]] as const).map(([m, label]) => (
          <button key={m} type="button" className={`${mode === m ? "btn" : "btn-ghost"} btn-sm`} onClick={() => setMode(m)}>{t(label)}</button>))}
      </Toolbar>
      <TopMessage err={err} />

      {rep && <div className="no-print flex flex-wrap gap-2 mb-3">
        {parts.map((p) => <span key={p.key} className="chip" style={BAND[p.key]}>{t(p.label)}: <b className="mx-1">{num(p.sum.net)}</b> ({p.sum.count} {t("bills")})</span>)}
        {parts.length > 1 && <span className="chip" style={BAND.total}>{t("All sales")}: <b className="mx-1">{num(grand.net)}</b> ({grand.count} {t("bills")})</span>}
      </div>}
      <div className="no-print mb-3"><input className="inp" style={{ maxWidth: 320 }} value={q} onChange={(e) => setQ(e.target.value)}
        placeholder={t("Search customer, bill no or product…")} /></div>

      <div className="report-sheet">
        <ReportTitle name={t("Sales register")} period={from === to ? fmtDate(from) : `${fmtDate(from)} – ${fmtDate(to)}`} />
        {!rep && !err && <p className="muted">{t("Loading…")}</p>}
        {rep && <div className="table-wrap">
          <table className="stmt stmt-wide" style={{ minWidth: 900 }}>
            <thead><tr>
              <th style={{ width: 95 }}>{t("Date")}</th><th style={{ width: 130, textAlign: "left" }}>{t("Ref. no")}</th>
              <th style={{ textAlign: "left" }}>{t("Particulars")}</th><th className="n" style={{ width: 90 }}>{t("Qty")}</th>
              <th style={{ width: 60, textAlign: "left" }}>{t("Unit")}</th><th className="n" style={{ width: 105 }}>{t("Rate")}</th>
              <th className="n" style={{ width: 105 }}>{t("Additional")}</th><th className="n" style={{ width: 130 }}>{t("Gross Amount")}</th>
            </tr></thead>
            <tbody>
              {parts.map((p) => (
                <Fragment key={p.key}>
                  <tr><td colSpan={8} style={{ ...BAND[p.key], fontWeight: 700, fontSize: 14 }}>{t(p.label)} ({p.sum.count} {t("bills")})</td></tr>
                  {p.bills.length === 0 && <tr><td colSpan={8} className="muted">{t("No sales")}</td></tr>}
                  {p.bills.map((b) => {
                    const extra = Number(b.transport) !== 0 || Number(b.discount) !== 0;
                    const last = { borderBottom: "1px solid var(--text)", fontWeight: 600 };
                    const total = (text: string, n: number, end: boolean, qty?: number) => {
                      const st = end ? last : { fontWeight: 600 };
                      return <tr><td colSpan={3} style={st}>{text}</td><td className="n" style={{ ...st, width: 90 }}>{qty === undefined ? "" : count(qty)}</td>
                        <td colSpan={3} style={st} /><td className="n" style={{ ...st, width: 130 }}>{num(n)}</td></tr>;
                    };
                    const more = (text: string, n: number) => <tr><td colSpan={2} /><td colSpan={4}>{text}</td><td className="n" style={{ width: 105 }}>{num(n)}</td><td /></tr>;
                    return (
                      <Fragment key={b.id}>
                        <tr><td>{fmtDate(b.date)}</td><td style={{ fontWeight: 700, whiteSpace: "nowrap" }}>{b.refNo}</td>
                          <td colSpan={6} style={{ fontWeight: 700 }}>{pick(b.customer, b.customerBn)}
                            {b.mode === "BANK" && <span className="chip ml-2">{t("Bank")}</span>}
                            {b.pending && <span className="chip ml-2 no-print" style={{ background: "var(--st-today-bg)", color: "var(--st-today-fg)" }}>{t("Delivery pending")}</span>}</td></tr>
                        {b.lines.map((l, i) => (
                          <tr key={i}><td colSpan={2} /><td>{pick(l.name, l.nameBn)}</td><td className="n" style={{ width: 90 }}>{count(l.qty)}</td>
                            <td>{t(l.unit)}</td><td className="n" style={{ width: 105 }}>{num(l.rate)}</td><td /><td className="n" style={{ width: 130 }}>{num(l.amount)}</td></tr>))}
                        {total(t("Sub total"), b.subTotal, !extra, b.qty)}
                        {b.lifting == null && Number(b.transport) !== 0 && more(`${t("Add:")} ${t("Transport & Lifting")}`, b.transport)}
                        {b.lifting != null && Number(b.transport) !== Number(b.lifting) && more(`${t("Add:")} ${t("Transport charge")}`, b.transport - b.lifting)}
                        {b.lifting != null && Number(b.lifting) !== 0 && more(`${t("Add:")} ${t("Lifting charge")}`, b.lifting)}
                        {Number(b.lineDiscount) !== 0 && more(`${t("Less:")} ${t("Discount on lines")}${b.discountBy ? ` (${b.discountBy})` : ""}`, -b.lineDiscount)}
                        {Math.abs(b.discount - b.lineDiscount) > 0.004 && more(`${t("Less:")} ${t("Discount")}${b.discountBy ? ` (${b.discountBy})` : ""}`, b.lineDiscount - b.discount)}
                        {extra && total(t("Net total"), b.net, true)}
                      </Fragment>
                    );
                  })}
                  {summary(t(p.label), p.sum, BAND[p.key])}
                </Fragment>
              ))}
              {parts.length > 1 && summary(t("All sales"), grand, BAND.total)}
            </tbody>
          </table>
        </div>}
        <p className="text-[12px] muted mt-4">{t("A cash sale is one paid at billing, in cash or by bank. Sales returns are not taken off here.")}</p>
      </div>
    </div>
  );
}
