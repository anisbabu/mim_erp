"use client";
import { useEffect, useMemo, useState } from "react";
import DateInput from "@/components/DateInput";
import PageHeader from "@/components/PageHeader";
import TopMessage from "@/components/TopMessage";
import SearchSelect, { type Option } from "@/components/SearchSelect";
import { savePdf } from "@/components/reports/ReportKit";
import { endpoints, fmtDate, type Supplier, type SupplierPoLine } from "@/lib/api";
import { today } from "@/lib/fmt";
import { downloadXlsx } from "@/lib/xlsx";
import { useI18n } from "@/lib/i18n";

type Row = {
  kind: "supplier" | "po" | "item" | "sub";   // supplier heading, one PO, one item of a PO, supplier total
  date?: string; poNo?: string; name: string; due: number; received: number; balance: number;
};

/** Supplier-wise PO report: for each supplier, every purchase order with the quantity due (ordered),
 *  received so far and the balance still to come; optionally the items of each PO. */
export default function SupplierPoReportPage() {
  const { t, lang, dn } = useI18n();
  const bn = lang === "bn";
  const [suppliers, setSuppliers] = useState<Supplier[]>([]);
  const [supplierId, setSupplierId] = useState("");   // "" = all suppliers
  const [from, setFrom] = useState(today().slice(0, 5) + "01-01");
  const [to, setTo] = useState(today());
  const [showItems, setShowItems] = useState(false);
  const [openOnly, setOpenOnly] = useState(false);     // only POs with something still to receive
  const [lines, setLines] = useState<SupplierPoLine[] | null>(null);
  const [err, setErr] = useState("");

  useEffect(() => { endpoints.suppliers().then(setSuppliers).catch((e) => setErr(e.message)); }, []);
  useEffect(() => {
    setLines(null); setErr("");
    if (!from || !to) return;
    let stop = false;
    endpoints.supplierPoReport(from, to, supplierId || undefined)
      .then((r) => { if (!stop) setLines(r); }).catch((e) => { if (!stop) setErr(e.message); });
    return () => { stop = true; };
  }, [supplierId, from, to]);

  const digits = (s: string) => (bn ? s.replace(/[0-9]/g, (d) => "০১২৩৪৫৬৭৮৯"[Number(d)]) : s);
  const qty = (n: number) => digits(Number(n).toLocaleString("en-IN", { maximumFractionDigits: 2 }));
  const date = (d?: string) => (d ? digits(fmtDate(d)) : "");
  const supplier = suppliers.find((s) => s.id === supplierId);
  const supplierOpts: Option[] = useMemo(() => [{ value: "", label: t("All suppliers") },
    ...[...suppliers].sort((a, b) => dn(a).localeCompare(dn(b)))
      .map((s) => ({ value: s.id, label: dn(s), sublabel: s.code, keywords: `${s.name} ${s.nameBn ?? ""} ${s.code}` }))],
  // eslint-disable-next-line react-hooks/exhaustive-deps
  [suppliers, lang]);

  const sheet = useMemo(() => {
    if (!lines) return null;
    // supplier -> PO -> items, in the server's order (supplier name, PO date, PO no)
    const bySup = new Map<string, { name: string; pos: Map<string, SupplierPoLine[]> }>();
    for (const l of lines) {
      const s = bySup.get(l.supplier_id) ?? { name: dn({ name: l.supplier_name, nameBn: l.supplier_name_bn ?? undefined }), pos: new Map() };
      s.pos.set(l.po_id, [...(s.pos.get(l.po_id) ?? []), l]);
      bySup.set(l.supplier_id, s);
    }
    const rows: Row[] = [];
    const sum = (ls: SupplierPoLine[], k: "ordered" | "received" | "balance") => ls.reduce((x, l) => x + Number(l[k]), 0);
    let gd = 0, gr = 0, gb = 0, pos = 0;
    for (const s of bySup.values()) {
      const keep = [...s.pos.values()].filter((ls) => !openOnly || sum(ls, "balance") > 0.0001);
      if (!keep.length) continue;
      rows.push({ kind: "supplier", name: s.name, due: 0, received: 0, balance: 0 });
      let sd = 0, sr = 0, sb = 0;
      for (const ls of keep) {
        const d = sum(ls, "ordered"), r = sum(ls, "received"), b = sum(ls, "balance");
        rows.push({ kind: "po", date: ls[0].order_date, poNo: ls[0].po_no, name: "", due: d, received: r, balance: b });
        if (showItems) for (const l of ls) rows.push({ kind: "item", name: `${dn({ name: l.product_name, nameBn: l.product_name_bn ?? undefined })} (${t(l.unit)})`,
          due: Number(l.ordered), received: Number(l.received), balance: Number(l.balance) });
        sd += d; sr += r; sb += b; pos++;
      }
      rows.push({ kind: "sub", name: t("Subtotal"), due: sd, received: sr, balance: sb });
      gd += sd; gr += sr; gb += sb;
    }
    return { rows, pos, total: { due: gd, received: gr, balance: gb } };
  // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [lines, lang, showItems, openOnly]);

  const title = t("Supplier-wise PO report");
  const heading = () => `${t("Supplier")}: ${supplier ? dn(supplier) : t("All suppliers")}${openOnly ? `  ·  ${t("Only with balance")}` : ""}`;
  const period = () => `${date(from)} ${t("to")} ${date(to)}`;
  const file = () => `supplier-po-${(supplier?.code ?? "all").replace(/[^A-Za-z0-9]+/g, "-")}-${from}-${to}${bn ? "-bn" : ""}`;
  const cols = () => [t("Date"), t("PO No"), ...(showItems ? [t("Item")] : []), t("Due qty"), t("Received"), t("Balance")];
  const cells = (r: Row): string[] => {
    const n = [qty(r.due), qty(r.received), qty(r.balance)];
    // supplier name and its total go in the widest text column (Item, else PO No) so they don't wrap
    if (r.kind === "supplier") return [r.name, "", ...(showItems ? [""] : []), "", "", ""];   // printed across the whole row
    if (r.kind === "sub") return ["", r.name, ...(showItems ? [""] : []), ...n];
    if (r.kind === "item") return ["", "", r.name, ...n];
    return [date(r.date), digits(r.poNo ?? ""), ...(showItems ? [""] : []), ...n];
  };
  const totalCells = () => { const x = sheet!.total; return ["", t("Grand total"), ...(showItems ? [""] : []), qty(x.due), qty(x.received), qty(x.balance)]; };

  function downloadPdf() {
    if (!sheet) return;
    const size = showItems ? 9 : 11;
    const rows = sheet.rows.map(cells);
    const total = totalCells();
    const heads = cols();
    // each column as wide as its longest value or heading (bold, so a little extra), no more;
    // the Item column takes what is left of the A4 width at most
    const textW = (v: string) => [...v].reduce((w, ch) => w + (/[\u0980-\u09FF]/.test(ch) ? 0.62 : 0.56), 0) * size * 1.1 + 10;
    const measured = sheet.rows.map((r, i) => ({ r, cells: rows[i] })).filter((x) => x.r.kind !== "supplier").map((x) => x.cells);
    const widths = heads.map((h, ci) => Math.max(textW(h), ...[...measured, total].map((c) => textW(c[ci] ?? ""))));
    if (showItems) {
      const rest = 539 - widths.reduce((x, w, ci) => x + (ci === 2 ? 0 : w), 0);
      widths[2] = Math.min(widths[2], rest);
    }
    savePdf(() => endpoints.stockTablePdf({
      title, subtitle: `${heading()}  ·  ${period()}`,
      columns: heads.map((label, i) => ({ label, align: i < (showItems ? 3 : 2) ? "L" : "R", weight: widths[i] })),
      rows, total,
      boldRows: sheet.rows.flatMap((r, i) => (r.kind === "supplier" || r.kind === "sub" || (showItems && r.kind === "po") ? [i] : [])),
      spanRows: sheet.rows.flatMap((r, i) => (r.kind === "supplier" ? [i] : [])),
      fixedWidths: true,
      fontSize: size,
    }, bn ? "bn" : "en"), `${file()}.pdf`, setErr);
  }
  function downloadExcel() {
    if (!sheet) return;
    const num = (v: number) => (bn ? qty(v) : Math.round(v * 100) / 100);
    downloadXlsx(`${file()}.xlsx`, [
      { cells: [title], bold: true }, [heading()], [period()], [],
      { cells: cols(), bold: true },
      ...sheet.rows.map((r) => {
        if (r.kind === "supplier") return { cells: [r.name], bold: true };
        const n = [num(r.due), num(r.received), num(r.balance)];
        if (r.kind === "sub") return { cells: ["", r.name, ...(showItems ? [""] : []), ...n], bold: true };
        if (r.kind === "item") return { cells: ["", "", r.name, ...n] };
        return { cells: [date(r.date), digits(r.poNo ?? ""), ...(showItems ? [""] : []), ...n], bold: showItems };
      }),
      { cells: totalCells(), bold: true },
    ], t("Supplier-wise PO report"));
  }

  const span = showItems ? 3 : 2;
  const N = ({ v, b }: { v: number; b?: boolean }) => <td className={`num ${b ? "font-semibold" : ""}`}>{qty(v)}</td>;
  return (
    <div>
      <PageHeader crumbs={["Purchase", "Reports"]} title={title}
        subtitle={t("Each supplier's purchase orders: quantity due, received and balance still to come.")}
        actions={<>
          <button type="button" className="btn btn-print" disabled={!sheet} onClick={downloadPdf}>{t("Download PDF")}</button>
          <button type="button" className="btn btn-print" disabled={!sheet} onClick={downloadExcel}>{t("Download Excel")}</button>
        </>} />
      <div className="flex flex-wrap items-end gap-3 mb-3">
        <div className="field" style={{ width: 360 }}><label>{t("Supplier")}</label>
          <SearchSelect options={supplierOpts} value={supplierId} onChange={setSupplierId} placeholder={t("All suppliers")} /></div>
        <div className="field" style={{ width: 160 }}><label>{t("From")}</label>
          <DateInput className="inp" value={from} onChange={(e) => setFrom(e.target.value)} /></div>
        <div className="field" style={{ width: 160 }}><label>{t("To")}</label>
          <DateInput className="inp" value={to} onChange={(e) => setTo(e.target.value)} /></div>
        <button type="button" aria-pressed={showItems} className={`${showItems ? "btn" : "btn-ghost"} btn-sm mb-1`}
          onClick={() => setShowItems((v) => !v)}>{showItems ? "✓ " : ""}{t("Show items")}</button>
        <button type="button" aria-pressed={openOnly} className={`${openOnly ? "btn" : "btn-ghost"} btn-sm mb-1`}
          onClick={() => setOpenOnly((v) => !v)}>{openOnly ? "✓ " : ""}{t("Only with balance")}</button>
      </div>
      <TopMessage err={err} />
      {!sheet && !err && <p className="muted">{t("Loading…")}</p>}
      {sheet && sheet.pos === 0 && <p className="muted">{t("No purchase orders in this period.")}</p>}
      {sheet && sheet.pos > 0 && (
        <div className="card table-wrap">
          <table className="tbl tbl-striped">
            <thead><tr>
              <th>{t("Date")}</th><th>{t("PO No")}</th>{showItems && <th>{t("Item")}</th>}
              <th className="text-right">{t("Due qty")}</th><th className="text-right">{t("Received")}</th><th className="text-right">{t("Balance")}</th>
            </tr></thead>
            <tbody>
              {sheet.rows.map((r, i) => r.kind === "supplier" ? (
                <tr key={i} style={{ background: "var(--inp-fill)" }}><td colSpan={span + 3} className="font-semibold">{r.name}</td></tr>
              ) : r.kind === "sub" ? (
                <tr key={i}><td /><td colSpan={span - 1} className="font-semibold">{r.name}</td>
                  <N v={r.due} b /><N v={r.received} b /><N v={r.balance} b /></tr>
              ) : r.kind === "item" ? (
                <tr key={i}><td /><td /><td>{r.name}</td><N v={r.due} /><N v={r.received} /><N v={r.balance} /></tr>
              ) : (
                <tr key={i} className={showItems ? "font-semibold" : undefined}>
                  <td style={{ whiteSpace: "nowrap" }}>{date(r.date)}</td><td>{digits(r.poNo ?? "")}</td>{showItems && <td />}
                  <N v={r.due} /><N v={r.received} /><N v={r.balance} b /></tr>
              ))}
              <tr style={{ background: "var(--inp-fill)" }}>
                <td colSpan={span} className="font-semibold">{t("Grand total")}</td>
                <N v={sheet.total.due} b /><N v={sheet.total.received} b /><N v={sheet.total.balance} b />
              </tr>
            </tbody>
          </table>
        </div>
      )}
    </div>
  );
}
