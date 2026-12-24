"use client";

import { Fragment, useEffect, useMemo, useState } from "react";
import DateInput from "@/components/DateInput";
import PageHeader from "@/components/PageHeader";
import TopMessage from "@/components/TopMessage";
import { ReportTitle, Toolbar, savePdf } from "@/components/reports/ReportKit";
import { endpoints, fmtDate, type DebtorProfit, type DebtorSums } from "@/lib/api";
import { today } from "@/lib/fmt";
import { useI18n } from "@/lib/i18n";

const COLS: (keyof DebtorSums)[] = ["opening", "qty", "bill", "adjDr", "total", "collection", "adjCr", "totalCollection", "returns", "cost", "profit", "closing"];
const num = (n: number) => Number(n).toLocaleString("en-US", { minimumFractionDigits: 2, maximumFractionDigits: 2 });

/** Debtor Wise Profitability Statement: each customer's dues for a period next to what their goods cost and earned. */
export default function DebtorProfitPage() {
  const { t, lang } = useI18n();
  const [from, setFrom] = useState(today().slice(0, 8) + "01");
  const [to, setTo] = useState(today());
  const [order, setOrder] = useState<"name" | "group">("name");
  const [q, setQ] = useState("");
  const [rep, setRep] = useState<DebtorProfit | null>(null);
  const [err, setErr] = useState("");

  useEffect(() => {
    if (!from || !to) return;
    let stop = false;
    setRep(null); setErr("");
    endpoints.debtorProfit(from, to, order).then((r) => { if (!stop) setRep(r); }).catch((e) => { if (!stop) setErr(e.message); });
    return () => { stop = true; };
  }, [from, to, order]);

  // a search only narrows the list; totals are shown for the full statement
  const words = q.toLowerCase().split(/\s+/).filter(Boolean);
  const groups = useMemo(() => (rep?.groups ?? []).map((g) => ({ ...g, rows: g.rows.filter((r) => {
    const text = [r.name, r.nameBn, r.code, g.name, g.nameBn].join(" ").toLowerCase();
    return words.every((w) => text.includes(w));
  }) })).filter((g) => g.rows.length > 0), [rep, q]);   // eslint-disable-line react-hooks/exhaustive-deps
  const pick = (x: { name: string; nameBn?: string | null }) => (lang === "bn" && x.nameBn) || x.name;

  const cells = (m: DebtorSums, total: boolean) => COLS.map((c) => (
    <td key={c} className="n" style={c === "profit" && Number(m[c]) < 0 ? { color: "var(--role-danger)" } : undefined}>
      {!total && Number(m[c]) === 0 ? "-" : num(m[c])}</td>));

  return (
    <div>
      <style>{".rpt th { white-space: normal; } @media print { @page { size: A4 landscape; margin: 0 8mm; } .rpt th, .rpt td { font-size: 7.5px !important; padding: 2px !important; } }"}</style>
      <div className="no-print">
        <PageHeader crumbs={["Accounting", "Reports"]} title={t("Debtor wise profitability")}
          subtitle={t("Each customer's bills, collection and dues, with the cost of their goods and the profit.")} />
      </div>
      <Toolbar onPdf={rep ? () => savePdf(() => endpoints.reportPdfQuery("reports/debtor-profit", `from=${from}&to=${to}&order=${order}`, lang),
        `debtor-profitability-${from}-to-${to}${lang === "bn" ? "-bn" : ""}.pdf`, setErr) : undefined}>
        <div className="field"><label>{t("From")}</label>
          <DateInput className="inp" value={from} onChange={(e) => { const v = e.target.value; setFrom(v); if (v && to < v) setTo(v); }} /></div>
        <div className="field"><label>{t("To")}</label>
          <DateInput className="inp" value={to} onChange={(e) => { const v = e.target.value; setTo(v); if (v && v < from) setFrom(v); }} /></div>
        {([["name", "Customers A to Z"], ["group", "Group wise"]] as const).map(([o, label]) => (
          <button key={o} type="button" className={`${order === o ? "btn" : "btn-ghost"} btn-sm`} onClick={() => setOrder(o)}>{t(label)}</button>))}
      </Toolbar>
      <TopMessage err={err} />
      <div className="no-print mb-3"><input className="inp" style={{ maxWidth: 320 }} value={q} onChange={(e) => setQ(e.target.value)}
        placeholder={t("Search customer or group…")} /></div>

      <div className="report-sheet">
        <ReportTitle name={t("Debtor Wise Profitability Statement")} period={`${fmtDate(from)} – ${fmtDate(to)}`} />
        {!rep && !err && <p className="muted">{t("Loading…")}</p>}
        {rep && <div className="table-wrap">
          <table className="rpt" style={{ minWidth: 1960 }}>
            <colgroup><col style={{ width: 230 }} />{COLS.map((c) => <col key={c} />)}</colgroup>
            <thead>
              <tr>
                <th className="l" rowSpan={2}>{t("Name of Parties")}</th><th className="n" rowSpan={2}>{t("Opening balance")}</th>
                <th className="n" rowSpan={2}>{t("Sales quantity")}</th>
                <th colSpan={2} style={{ textAlign: "center" }}>{t("Debited by")}</th><th className="n" rowSpan={2}>{t("Total")}</th>
                <th colSpan={3} style={{ textAlign: "center" }}>{t("Credited by")}</th><th className="n" rowSpan={2}>{t("Sales return")}</th>
                <th className="n" rowSpan={2} style={{ color: "var(--role-danger)" }}>{t("Purchases amount")}</th>
                <th className="n" rowSpan={2} style={{ color: "var(--role-danger)" }}>{t("Profit amount")}</th>
                <th className="n" rowSpan={2}>{t("Closing balance")}</th>
              </tr>
              <tr>
                <th className="n">{t("Bill submitted")}</th><th className="n">{t("Adj")}</th>
                <th className="n">{t("Collection")}</th><th className="n">{t("Adj")}</th><th className="n">{t("Total collection")}</th>
              </tr>
            </thead>
            <tbody>
              {groups.length === 0 && <tr><td colSpan={13} className="l muted">{t("No transactions in this period.")}</td></tr>}
              {groups.map((g, i) => (
                <Fragment key={i}>
                  <tr className="grp"><td colSpan={13} className="l">{pick(g)}</td></tr>
                  {g.rows.map((r) => <tr key={r.id}><td className="l" title={pick(r)}>{pick(r)}</td>{cells(r, false)}</tr>)}
                  {words.length === 0 && <tr style={{ fontWeight: 600 }}><td className="l" style={{ paddingLeft: 28 }}>{t("Sub total")}</td>{cells(g.totals, true)}</tr>}
                </Fragment>))}
            </tbody>
            {words.length === 0 && <tfoot><tr><td className="l">{t("Grand Total")}</td>{cells(rep.totals, true)}</tr></tfoot>}
          </table>
        </div>}
        <p className="text-[12px] muted mt-4">{t("Profit = bill - sales return - purchases amount. The bill includes transport, so this profit is higher than the Sales profit report. A cash sale shows as bill and collection together.")}</p>
      </div>
    </div>
  );
}
