"use client";
import { Fragment, useEffect, useMemo, useState } from "react";
import { ChevronDown, ChevronRight, FolderDown } from "lucide-react";
import DateInput from "@/components/DateInput";
import IconButton from "@/components/IconButton";
import PageHeader from "@/components/PageHeader";
import TopMessage from "@/components/TopMessage";
import { savePdf } from "@/components/reports/ReportKit";
import { endpoints, fmtDate, type SupplierSalesCustomer } from "@/lib/api";
import { fmtMoney, today } from "@/lib/fmt";
import { useI18n } from "@/lib/i18n";
import { downloadXlsx } from "@/lib/xlsx";

/** What each customer bought in a period, by supplier: one PDF for the ticked customers, or a file for each. */
export default function SupplierSalesPage() {
  const { t, lang, dn } = useI18n();
  const [from, setFrom] = useState(`${today().slice(0, 4)}-01-01`);
  const [to, setTo] = useState(today());
  const [credit, setCredit] = useState(true);
  const [details, setDetails] = useState(true);
  const [rows, setRows] = useState<SupplierSalesCustomer[] | null>(null);
  const [q, setQ] = useState("");
  const [picked, setPicked] = useState<Set<string>>(new Set());
  const [open, setOpen] = useState<Set<string>>(new Set());
  const [busy, setBusy] = useState<"" | "one" | "zip">("");
  const [err, setErr] = useState("");

  useEffect(() => {
    if (!from || !to) return;
    let stop = false;
    setRows(null); setErr(""); setPicked(new Set());
    endpoints.supplierSales(from, to, credit).then((r) => { if (!stop) setRows(r); }).catch((e) => { if (!stop) setErr(e.message); });
    return () => { stop = true; };
  }, [from, to, credit]);

  const shown = useMemo(() => {
    const words = q.toLowerCase().split(/\s+/).filter(Boolean);
    return (rows ?? []).filter((c) => words.every((w) => `${c.code} ${c.name} ${c.nameBn ?? ""}`.toLowerCase().includes(w)));
  }, [rows, q]);
  const sum = (k: "bills" | "qty" | "goods" | "transport" | "returns" | "net") => shown.reduce((s, c) => s + Number(c[k]), 0);
  const allTicked = shown.length > 0 && shown.every((c) => picked.has(c.id));
  const flip = (s: Set<string>, ids: string[], on: boolean) => { const n = new Set(s); ids.forEach((i) => (on ? n.add(i) : n.delete(i))); return n; };
  const supplier = (n: string) => (n === "NO SUPPLIER" ? t("No supplier") : n);
  const qty = (n: number) => Number(n).toLocaleString("en-IN", { maximumFractionDigits: 2 });
  const file = `supplier-wise-sales-${from}-to-${to}${lang === "bn" ? "-bn" : ""}`;

  async function print(separate: boolean) {
    setBusy(separate ? "zip" : "one"); setErr("");
    const only = picked.size === 1 ? rows?.find((c) => picked.has(c.id)) : undefined;
    await savePdf(() => endpoints.supplierSalesPrint({ customerIds: [...picked], from, to, details, separate }, lang),
      separate ? `${file}.zip` : `${only ? `${only.name.replace(/[\\/:*?"<>|]+/g, "-")} - ` : ""}${file}.pdf`, setErr);
    setBusy("");
  }
  const excel = () => downloadXlsx(`${file}.xlsx`, [
    { cells: [t("Supplier-wise sales")], bold: true }, [`${fmtDate(from)} - ${fmtDate(to)}`], [],
    { cells: [t("Code"), t("Customer"), t("Supplier"), t("Bills"), t("Quantity"), t("Amount")], bold: true },
    ...shown.flatMap((c) => c.suppliers.map((s) => [c.code, dn(c), supplier(s.name), s.bills, Number(s.qty), Number(s.amount)])),
    { cells: ["", "", t("Total"), "", sum("qty"), sum("goods")], bold: true }], "Supplier-wise sales");

  return (
    <div>
      <PageHeader crumbs={["Accounting", "Reports"]} title={t("Supplier-wise sales")}
        subtitle={t("What each customer bought in a period, split by supplier. Print one customer or many.")}
        actions={<>
          <IconButton kind="pdf" title={t("One PDF for all ticked")} count={picked.size} busy={busy === "one"} disabled={!picked.size || !!busy} onClick={() => print(false)} />
          <button type="button" className="btn-ghost inline-flex items-center gap-2" disabled={!picked.size || !!busy} onClick={() => print(true)}>
            <FolderDown size={16} />{busy === "zip" ? t("Loading…") : t("A separate PDF for each (zip)")}</button>
          <IconButton kind="excel" title={t("Download Excel")} disabled={!shown.length} onClick={excel} />
        </>} />
      <div className="flex flex-wrap items-end gap-3 mb-2">
        <div className="field" style={{ width: 170 }}><label>{t("From")}</label>
          <DateInput className="inp" value={from} max={to} onChange={(e) => setFrom(e.target.value)} /></div>
        <div className="field" style={{ width: 170 }}><label>{t("To")}</label>
          <DateInput className="inp" value={to} onChange={(e) => setTo(e.target.value)} /></div>
        <input className="inp" style={{ width: 260 }} value={q} onChange={(e) => setQ(e.target.value)} placeholder={t("Search code or name…")} />
        <div className="flex gap-1">
          {([[true, "Credit customers"], [false, "All customers"]] as const).map(([v, label]) => (
            <button key={label} type="button" aria-pressed={credit === v} className={`${credit === v ? "btn" : "btn-ghost"} btn-sm`} onClick={() => setCredit(v)}>{t(label)}</button>))}
        </div>
        <label className="flex items-center gap-2 text-[13px] pb-1.5">
          <input type="checkbox" checked={details} onChange={(e) => setDetails(e.target.checked)} />{t("With bill details")}</label>
      </div>
      <div className="muted text-[13px] mb-3">{t("Tick the customers to print. Press a customer's name to see the suppliers.")}</div>
      <TopMessage err={err} />
      {!rows && !err && <p className="muted">{t("Loading…")}</p>}
      {rows && <div className="card table-wrap">
        <table className="tbl" style={{ minWidth: 900 }}>
          <thead><tr>
            <th style={{ width: 36 }}><input type="checkbox" aria-label={t("Tick all shown")} title={t("Tick all shown")} disabled={!shown.length}
              checked={allTicked} onChange={(e) => setPicked((p) => flip(p, shown.map((c) => c.id), e.target.checked))} /></th>
            <th>{t("Code")}</th><th>{t("Customer")}</th><th className="num">{t("Bills")}</th><th className="num">{t("Quantity")}</th>
            <th className="num">{t("Goods")}</th><th className="num">{t("Transport & lifting")}</th><th className="num">{t("Returns")}</th><th className="num">{t("Net total")}</th></tr></thead>
          <tbody>
            {!shown.length && <tr><td colSpan={9} className="muted">{t("No sales in this period.")}</td></tr>}
            {shown.map((c) => {
              const on = open.has(c.id);
              return (
                <Fragment key={c.id}>
                  <tr>
                    <td><input type="checkbox" aria-label={dn(c)} checked={picked.has(c.id)} onChange={(e) => setPicked((p) => flip(p, [c.id], e.target.checked))} /></td>
                    <td className="font-mono text-[12px] whitespace-nowrap">{c.code}</td>
                    <td><button type="button" className="inline-flex items-center gap-1 text-left font-medium" aria-expanded={on} title={t("Show suppliers")}
                      onClick={() => setOpen((o) => flip(o, [c.id], !on))}>{on ? <ChevronDown size={15} /> : <ChevronRight size={15} />}{dn(c)}</button></td>
                    <td className="num">{c.bills}</td><td className="num">{qty(c.qty)}</td><td className="num">{fmtMoney(c.goods)}</td>
                    <td className="num">{Number(c.transport) ? fmtMoney(c.transport) : ""}</td><td className="num">{Number(c.returns) ? fmtMoney(c.returns) : ""}</td>
                    <td className="num font-semibold">{fmtMoney(c.net)}</td>
                  </tr>
                  {on && c.suppliers.map((s) => (
                    <tr key={s.name} style={{ background: "var(--bg)" }}>
                      <td /><td /><td style={{ paddingLeft: 32 }}>{supplier(s.name)}</td><td className="num">{s.bills}</td><td className="num">{qty(s.qty)}</td>
                      <td className="num">{fmtMoney(s.amount)}</td><td className="num muted">{Number(c.goods) ? `${((Number(s.amount) / Number(c.goods)) * 100).toFixed(2)}%` : ""}</td><td /><td />
                    </tr>))}
                </Fragment>);
            })}
          </tbody>
          {shown.length > 0 && <tfoot><tr className="font-semibold"><td /><td colSpan={2}>{t("Total")} ({shown.length})</td>
            <td className="num">{sum("bills")}</td><td className="num">{qty(sum("qty"))}</td><td className="num">{fmtMoney(sum("goods"))}</td>
            <td className="num">{fmtMoney(sum("transport"))}</td><td className="num">{fmtMoney(sum("returns"))}</td><td className="num">{fmtMoney(sum("net"))}</td></tr></tfoot>}
        </table>
      </div>}
    </div>
  );
}
