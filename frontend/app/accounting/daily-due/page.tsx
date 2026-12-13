"use client";

import { useEffect, useState, type CSSProperties } from "react";
import { ChevronLeft, ChevronRight } from "lucide-react";
import DateInput from "@/components/DateInput";
import PageHeader from "@/components/PageHeader";
import TopMessage from "@/components/TopMessage";
import { ReportTitle, Toolbar, savePdf } from "@/components/reports/ReportKit";
import { endpoints, fmtDate, type DailyDue, type DailyDueAmounts } from "@/lib/api";
import { today } from "@/lib/fmt";
import { useI18n } from "@/lib/i18n";

const COLS: { key: keyof DailyDueAmounts; label: string; mark?: boolean; dash?: boolean }[] = [
  { key: "opening", label: "Previous due" },
  { key: "newDue", label: "New due", mark: true },
  { key: "collection", label: "Collection", mark: true },
  { key: "moreDue", label: "More due", dash: true },
  { key: "moreCollection", label: "More collected", dash: true },
  { key: "closing", label: "Closing due", mark: true },
  { key: "sales", label: "Sales" },
];
// the office sheet's highlighter yellow, readable in dark mode too
const MARK: CSSProperties = { background: "#fff176", color: "#000" };
const money = (n: number, dash = false) => (dash && Number(n) === 0 ? "-"
  : Number(n).toLocaleString("en-US", { minimumFractionDigits: 2, maximumFractionDigits: 2 }));

function shift(iso: string, days: number) {
  const d = new Date(iso + "T00:00:00Z");
  d.setUTCDate(d.getUTCDate() + days);
  return d.toISOString().slice(0, 10);
}

/** One day's dues, collection and sales per salesperson (the office's daily sheet). */
export default function DailyDuePage() {
  const { t, lang } = useI18n();
  const [date, setDate] = useState(today());
  const [rep, setRep] = useState<DailyDue | null>(null);
  const [err, setErr] = useState("");

  useEffect(() => {
    if (!date) return;
    let stop = false;
    setRep(null); setErr("");
    endpoints.dailyDue(date).then((r) => { if (!stop) setRep(r); }).catch((e) => { if (!stop) setErr(e.message); });
    return () => { stop = true; };
  }, [date]);

  return (
    <div>
      <div className="no-print">
        <PageHeader crumbs={["Accounting", "Reports"]} title={t("Daily due & collection")}
          subtitle={t("Each salesperson's dues, collection and sales for one day.")} />
      </div>
      <Toolbar onPdf={rep ? () => savePdf(() => endpoints.reportPdfQuery("reports/daily-due", `date=${date}`, lang),
        `daily-due-${date}${lang === "bn" ? "-bn" : ""}.pdf`, setErr) : undefined}>
        <div className="field"><label>{t("Date")}</label>
          <DateInput className="inp" value={date} onChange={(e) => setDate(e.target.value)} /></div>
        <button type="button" className="btn-ghost btn-sm inline-flex items-center gap-1" disabled={!date} onClick={() => setDate(shift(date, -1))}>
          <ChevronLeft size={14} />{t("Previous day")}</button>
        <button type="button" className="btn-ghost btn-sm inline-flex items-center gap-1" disabled={!date || date >= today()} onClick={() => setDate(shift(date, 1))}>
          {t("Next day")}<ChevronRight size={14} /></button>
      </Toolbar>
      <TopMessage err={err} />
      <div className="report-sheet">
        <ReportTitle name={t("New due and collection")} period={date ? fmtDate(date) : ""} sub={t("Amounts in BDT")} />
        {!rep && !err && <p className="muted">{t("Loading…")}</p>}
        {rep && (
          <div className="table-wrap">
            <table className="stmt" style={{ minWidth: 980 }}>
              <thead><tr>
                <th style={{ width: 40 }}>#</th><th style={{ textAlign: "left" }}>{t("Name")}</th>
                {COLS.map((c) => <th key={c.key} className="n" style={{ width: 125, ...(c.mark ? MARK : {}) }}>{t(c.label)}</th>)}
              </tr></thead>
              <tbody>
                {rep.rows.map((r, i) => {
                  const none = !r.salespersonId;
                  const st = none ? MARK : undefined;
                  return (
                    <tr key={r.salespersonId ?? "none"}>
                      <td style={st}>{i + 1}</td>
                      <td style={st}>{none ? `${t("Others (no salesperson set)")} · ${r.customers} ${t("customers")}` : lang === "bn" && r.nameBn ? r.nameBn : r.name}</td>
                      {COLS.map((c) => <td key={c.key} className="n" style={{ width: 125, ...st }}>{money(r[c.key], c.dash)}</td>)}
                    </tr>
                  );
                })}
                <tr className="t"><td /><td style={{ textAlign: "right" }}>{t("Total")}</td>
                  {COLS.map((c) => <td key={c.key} className="n" style={{ width: 125, ...MARK }}>{money(rep.totals[c.key])}</td>)}</tr>
                <tr><td colSpan={6} style={{ border: 0 }} />
                  <td colSpan={2} className="n" style={{ ...MARK, fontWeight: 700 }}>*** {t("Hardware sales")}</td>
                  <td className="n" style={{ width: 125, ...MARK, fontWeight: 700 }}>{money(rep.hardwareSales)}</td></tr>
              </tbody>
            </table>
          </div>
        )}
        <p className="text-[12px] muted mt-4">{t("Closing due = previous due + new due − collection. A cash sale is counted in sales only.")}</p>
      </div>
    </div>
  );
}
