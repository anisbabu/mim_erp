"use client";
import { useEffect, useMemo, useState } from "react";
import DateInput from "@/components/DateInput";
import Drawer from "@/components/Drawer";
import PageHeader from "@/components/PageHeader";
import SearchSelect, { type Option } from "@/components/SearchSelect";
import TopMessage from "@/components/TopMessage";
import { ReportTitle, Toolbar, savePdf } from "@/components/reports/ReportKit";
import { useAuth } from "@/lib/auth";
import { endpoints, type CommissionRate, type CommissionReport } from "@/lib/api";
import { fmtMoney, today } from "@/lib/fmt";
import { useI18n } from "@/lib/i18n";
import { Percent } from "lucide-react";

const dmy = (iso: string) => iso.split("-").reverse().join("-");

/**
 * Sales Person Commission: invoices of the period grouped by salesperson, net amount and commission at each one's
 * rate, with sub totals. Laid out like the old system's report; the PDF is the same A4 page.
 */
export default function CommissionPage() {
  const { t, lang } = useI18n();
  const { user } = useAuth();
  const canSetRates = user?.role === "MANAGER" || user?.role === "ADMIN";
  const seeAll = user?.role !== "SALESPERSON";

  const [from, setFrom] = useState(today());
  const [to, setTo] = useState(today());
  const [spId, setSpId] = useState("");
  const [rep, setRep] = useState<CommissionReport | null>(null);
  const [msg, setMsg] = useState<{ kind: "ok" | "err"; text: string } | null>(null);
  const [rates, setRates] = useState<CommissionRate[]>([]);
  const [editing, setEditing] = useState<CommissionRate[] | null>(null);
  const [busy, setBusy] = useState(false);

  const loadRates = () => { if (seeAll) endpoints.commissionRates().then(setRates).catch(() => {}); };
  useEffect(loadRates, [seeAll]);   // eslint-disable-line react-hooks/exhaustive-deps

  const load = () => {
    if (!from || !to) return;
    setRep(null);
    endpoints.commissionReport(from, to, spId).then(setRep).catch((e) => setMsg({ kind: "err", text: e.message }));
  };
  useEffect(load, [from, to, spId]);   // eslint-disable-line react-hooks/exhaustive-deps

  const spOpts: Option[] = useMemo(() => [
    { value: "", label: t("All salespeople") },
    ...rates.map((r) => ({ value: r.userId, label: (lang === "bn" && r.nameBn) || r.name, sublabel: r.active ? undefined : t("Inactive") })),
  ], [rates, lang, t]);

  const rateText = (kind: string, rate: number) => fmtMoney(rate, "0.00") + (kind === "PCT" && Number(rate) !== 0 ? "%" : "");

  async function saveRates() {
    if (!editing) return;
    setBusy(true);
    try {
      const r = await endpoints.saveCommissionRates(editing.map((x) => ({ userId: x.userId, kind: x.kind, rate: Number(x.rate) || 0 })));
      setRates(r); setEditing(null); setMsg({ kind: "ok", text: t("Commission rates saved.") }); load();
    } catch (e: any) { setMsg({ kind: "err", text: e.message }); }
    finally { setBusy(false); }
  }

  return (
    <div>
      <PageHeader crumbs={["Sales", "Reports"]} title={t("Sales Person Commission")}
        subtitle={t("Each salesperson's invoices for the period, net amount and commission at their rate.")}
        actions={canSetRates ? <button className="btn-ghost" onClick={() => setEditing(rates.map((r) => ({ ...r })))}>
          <Percent size={15} />{t("Commission rates")}</button> : undefined} />

      <Toolbar onPdf={rep ? () => savePdf(() => endpoints.commissionPdf(from, to, spId, lang),
        `sales-person-commission-${from}${to !== from ? "-to-" + to : ""}${lang === "bn" ? "-bn" : ""}.pdf`, (m) => setMsg({ kind: "err", text: m })) : undefined}>
        <div className="field"><label>{t("From")}</label>
          <DateInput className="inp" value={from} max={to} onChange={(e) => setFrom(e.target.value)} /></div>
        <div className="field"><label>{t("To")}</label>
          <DateInput className="inp" value={to} min={from} max={today()} onChange={(e) => setTo(e.target.value)} /></div>
        {seeAll && (
          <div className="field" style={{ minWidth: 260 }}><label>{t("Salesperson")}</label>
            <SearchSelect options={spOpts} value={spId} onChange={setSpId} placeholder={t("All salespeople")} /></div>
        )}
      </Toolbar>

      <TopMessage msg={msg} />

      {rep && (
        <div className="report-sheet mb-6">
          <ReportTitle name={t("Sales Person Commission")} period={`${dmy(rep.from)} ${t("to")} ${dmy(rep.to)}`} />
          <div className="table-wrap">
            <table className="rpt" style={{ minWidth: 820 }}>
              <thead><tr>
                <th className="l">{t("Sales Person Name")}</th><th className="l">{t("Transaction Date")}</th>
                <th className="l">{t("Invoice No.")}</th><th className="n">{t("Commission (Flat/%)")}</th>
                <th className="n">{t("Net Amount")}</th><th className="n">{t("Commission")}</th>
              </tr></thead>
              <tbody>
                {rep.groups.length === 0 && <tr><td colSpan={6} className="l muted">{t("No sales in this period.")}</td></tr>}
                {rep.groups.map((g) => [
                  <tr key={g.salespersonId} className="grp">
                    <td colSpan={6} className="l"><i>{(lang === "bn" && g.labelBn) || g.label}</i></td>
                  </tr>,
                  ...g.rows.map((r) => (
                    <tr key={r.soId}>
                      <td />
                      <td className="l">{dmy(r.date)}</td>
                      <td className="l font-mono text-[12px]">{r.invoiceNo}</td>
                      <td className="n">{rateText(r.kind, r.rate)}</td>
                      <td className="n">{fmtMoney(r.net, "0.00")}</td>
                      <td className="n">{fmtMoney(r.commission, "0.00")}</td>
                    </tr>
                  )),
                  <tr key={g.salespersonId + "-st"} className="font-semibold">
                    <td colSpan={4} className="l">{t("Sub Total")} :</td>
                    <td className="n">{fmtMoney(g.net, "0.00")}</td>
                    <td className="n">{fmtMoney(g.commission, "0.00")}</td>
                  </tr>,
                ])}
              </tbody>
              {rep.groups.length > 1 && (
                <tfoot><tr>
                  <td colSpan={4} className="l">{t("Grand Total")} :</td>
                  <td className="n">{fmtMoney(rep.net, "0.00")}</td>
                  <td className="n">{fmtMoney(rep.commission, "0.00")}</td>
                </tr></tfoot>
              )}
            </table>
          </div>
        </div>
      )}

      <Drawer open={!!editing} title={t("Commission rates")} onClose={() => setEditing(null)}
        subtitle={t("Percent of each invoice's net amount, or a flat taka amount per invoice.")}
        footer={<>
          <button className="btn" disabled={busy} onClick={saveRates}>{t("Save")}</button>
          <button className="btn-ghost" onClick={() => setEditing(null)}>{t("Cancel")}</button>
        </>}>
        <table className="tbl">
          <thead><tr><th style={{ textAlign: "left" }}>{t("Salesperson")}</th><th style={{ textAlign: "left" }}>{t("Type")}</th>
            <th style={{ textAlign: "right" }}>{t("Rate")}</th></tr></thead>
          <tbody>
            {(editing ?? []).map((r, i) => (
              <tr key={r.userId}>
                <td>{(lang === "bn" && r.nameBn) || r.name}{!r.active && <span className="chip ml-2">{t("Inactive")}</span>}</td>
                <td>
                  <select className="inp" value={r.kind}
                    onChange={(e) => setEditing((list) => list!.map((x, j) => j === i ? { ...x, kind: e.target.value as "PCT" | "FLAT" } : x))}>
                    <option value="PCT">%</option><option value="FLAT">{t("Flat (৳ per invoice)")}</option>
                  </select>
                </td>
                <td><input className="inp num" type="number" min={0} step="0.01" style={{ width: 100 }} value={r.rate}
                  onKeyDown={(e) => { if (e.key === "Enter") saveRates(); }}
                  onChange={(e) => setEditing((list) => list!.map((x, j) => j === i ? { ...x, rate: e.target.value as unknown as number } : x))} /></td>
              </tr>
            ))}
          </tbody>
        </table>
      </Drawer>
    </div>
  );
}
