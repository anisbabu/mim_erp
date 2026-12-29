"use client";
import { useEffect, useMemo, useState } from "react";
import DateInput from "@/components/DateInput";
import PageHeader from "@/components/PageHeader";
import TopMessage from "@/components/TopMessage";
import Select from "@/components/Select";
import SearchSelect, { type Option } from "@/components/SearchSelect";
import { savePdf } from "@/components/reports/ReportKit";
import { endpoints, fmtDate, type LedgerLine, type Product, type StoreLedger, type Warehouse } from "@/lib/api";
import { today } from "@/lib/fmt";
import { downloadXlsx } from "@/lib/xlsx";
import { useI18n } from "@/lib/i18n";
import IconButton from "@/components/IconButton";

const VOUCHER: Record<string, string> = {
  OPENING: "Stock opening", GRN: "Purchase receive", SALE: "Sales challan", SALE_RETURN: "Sales return",
  PURCHASE_RETURN: "Purchase return", COUNT: "Stock count", DAMAGE: "Damage", TRANSFER_IN: "Transfer in", TRANSFER_OUT: "Transfer out",
};

type Row = {
  kind: "item" | "line" | "sub";   // item heading (all items), a movement / opening line, item total
  date?: string; ledger: string; ref: string; voucher: string; warehouse: string;
  inQty: number; inRate: number; inAmt: number; outQty: number; outRate: number; outAmt: number;
  balQty: number; balRate: number; balAmt: number;
};

/** Store ledger of one item, or of every Board / Hardware item one after another: opening, every receipt and issue with its party and document, and the running
 *  balance (quantity, average rate and value at FIFO cost) - for one warehouse or all of them. */
export default function StoreLedgerPage() {
  const { t, lang, dn } = useI18n();
  const bn = lang === "bn";
  const [products, setProducts] = useState<Product[]>([]);
  const [warehouses, setWarehouses] = useState<Warehouse[]>([]);
  const [kind, setKind] = useState<"BOARD" | "HARDWARE">("BOARD");   // Board / Hardware filter for the item list
  const [productId, setProductId] = useState("");            // "" = All items
  const [movedOnly, setMovedOnly] = useState(true);           // all items: only those with a movement in the period
  const [warehouseId, setWarehouseId] = useState("");
  const [from, setFrom] = useState(today().slice(0, 8) + "01");
  const [to, setTo] = useState(today());
  const [led, setLed] = useState<StoreLedger | null>(null);
  const [err, setErr] = useState("");

  useEffect(() => {
    Promise.all([endpoints.products(), endpoints.warehouses()])
      .then(([p, w]) => { setProducts(p); setWarehouses(w); }).catch((e) => setErr(e.message));
  }, []);
  useEffect(() => {
    setLed(null); setErr("");
    if (!from || !to) return;
    let stop = false;
    endpoints.storeLedger(productId ? { productId } : { type: kind }, from, to, warehouseId || undefined)
      .then((r) => { if (!stop) setLed(r); }).catch((e) => { if (!stop) setErr(e.message); });
    return () => { stop = true; };
  }, [productId, kind, warehouseId, from, to]);

  const digits = (s: string) => (bn ? s.replace(/[0-9]/g, (d) => "০১২৩৪৫৬৭৮৯"[Number(d)]) : s);
  const money = (n: number) => digits(Number(n).toLocaleString("en-IN", { minimumFractionDigits: 2, maximumFractionDigits: 2 }));
  const qty = (n: number) => digits(Number(n).toLocaleString("en-IN", { minimumFractionDigits: 2, maximumFractionDigits: 2 }));
  const date = (d?: string) => (d ? digits(fmtDate(d)) : "");
  const pName = (p: Product) => dn({ name: p.fullName || p.name, nameBn: p.nameBn });
  const product = products.find((p) => p.id === productId);
  const warehouse = warehouses.find((w) => w.id === warehouseId);
  const allWh = !warehouseId;

  const productOpts: Option[] = useMemo(() => [{ value: "", label: t("All items") },
    ...products.filter((p) => p.type === kind).map((p) => ({
    value: p.id, label: pName(p), sublabel: p.sku, keywords: `${p.fullName ?? ""} ${p.name} ${p.nameBn ?? ""} ${p.sku}` }))],
  // eslint-disable-next-line react-hooks/exhaustive-deps
  [products, kind, lang]);

  // who / what the movement was with: party, the other warehouse of a transfer, or the adjustment's reason
  function ledgerName(l: LedgerLine) {
    if (l.party) return dn({ name: l.party, nameBn: l.partyBn });
    if (l.otherWarehouse) return `${l.type === "TRANSFER_IN" ? t("From") : t("To")} ${dn({ name: l.otherWarehouse, nameBn: l.otherWarehouseBn })}`;
    return l.reason ?? "";
  }

  const sheet = useMemo(() => {
    if (!led) return null;
    const all = !productId;
    const rate = (q: number, v: number) => (Math.abs(q) > 0.0001 ? v / q : 0);
    const blank = { ledger: "", ref: "", voucher: "", warehouse: "", inQty: 0, inRate: 0, inAmt: 0, outQty: 0, outRate: 0, outAmt: 0 };
    const opening = new Map(led.openings.map((o) => [o.productId, o]));
    const linesOf = new Map<string, LedgerLine[]>();
    led.lines.forEach((l) => linesOf.set(l.productId, [...(linesOf.get(l.productId) ?? []), l]));
    // one item: that item even if nothing moved; all items: those that moved (or, unticked, also those with stock)
    const ids = all ? [...new Set([...linesOf.keys(), ...(movedOnly ? [] : opening.keys())])] : [productId];
    const byId = new Map(products.map((p) => [p.id, p]));
    const items = ids.map((id) => byId.get(id)).filter((p): p is Product => !!p).sort((a, b) => pName(a).localeCompare(pName(b)));
    const rows: Row[] = [];
    let iq = 0, ia = 0, oq = 0, oa = 0, tq = 0, tv = 0;
    items.forEach((p) => {
      const o = opening.get(p.id);
      let bq = Number(o?.qty ?? 0), bv = Number(o?.value ?? 0);
      let xiq = 0, xia = 0, xoq = 0, xoa = 0;
      if (all) rows.push({ kind: "item", ...blank, ledger: pName(p), balQty: 0, balRate: 0, balAmt: 0 });
      rows.push({ kind: "line", ...blank, voucher: t("Stock opening"), balQty: bq, balRate: rate(bq, bv), balAmt: bv });
      (linesOf.get(p.id) ?? []).forEach((l) => {
        const q = Number(l.qty), c = Number(l.unitCost), amt = q * c;
        bq += q; bv += amt;
        if (q > 0) { xiq += q; xia += amt; } else { xoq -= q; xoa -= amt; }
        rows.push({ kind: "line", date: l.date, ledger: ledgerName(l), ref: l.refNo ?? "", voucher: t(VOUCHER[l.type] ?? l.type),
          warehouse: dn({ name: l.warehouse, nameBn: l.warehouseBn }),
          inQty: q > 0 ? q : 0, inRate: q > 0 ? c : 0, inAmt: q > 0 ? amt : 0,
          outQty: q < 0 ? -q : 0, outRate: q < 0 ? c : 0, outAmt: q < 0 ? -amt : 0,
          balQty: bq, balRate: rate(bq, bv), balAmt: bv });
      });
      if (all) rows.push({ kind: "sub", ...blank, ledger: t("Item total"),
        inQty: xiq, inAmt: xia, outQty: xoq, outAmt: xoa, balQty: bq, balRate: rate(bq, bv), balAmt: bv });
      iq += xiq; ia += xia; oq += xoq; oa += xoa; tq += bq; tv += bv;
    });
    return { rows, items: items.length, total: { iq, ia, oq, oa, bq: tq, bv: tv } };
  // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [led, lang, products, productId, movedOnly]);

  const title = t("Store ledger");
  const heading = () => `${t("Warehouse")}: ${warehouse ? dn(warehouse) : t("All warehouses")}  ·  ${kind === "BOARD" ? t("Board") : t("Hardware")}  ·  ${t("Item")}: ${product ? pName(product) : t("All items")}`;
  const period = () => `${date(from)} ${t("to")} ${date(to)}`;
  const file = () => `store-ledger-${(product?.sku ?? `all-${kind.toLowerCase()}`).replace(/[^A-Za-z0-9]+/g, "-")}-${from}-${to}${bn ? "-bn" : ""}`;
  const cols = () => [
    t("Date"), t("Ledger name"), t("Ref. no"), t("Voucher type"), ...(allWh ? [t("Warehouse")] : []),
    `${t("Inward")} ${t("Qty")}`, `${t("Inward")} ${t("Rate")}`, `${t("Inward")} ${t("Amount")}`,
    `${t("Outward")} ${t("Qty")}`, `${t("Outward")} ${t("Rate")}`, `${t("Outward")} ${t("Amount")}`,
    `${t("Balance")} ${t("Qty")}`, `${t("Balance")} ${t("Rate")}`, `${t("Balance")} ${t("Amount")}`,
  ];
  const z = (n: number, f: (n: number) => string) => (n ? f(n) : "");
  const cells = (r: Row) => r.kind === "item" ? ["", r.ledger, ...Array(cols().length - 2).fill("")]
    : r.kind === "sub" ? ["", r.ledger, "", "", ...(allWh ? [""] : []), qty(r.inQty), "", money(r.inAmt), qty(r.outQty), "", money(r.outAmt), qty(r.balQty), money(r.balRate), money(r.balAmt)]
    : [date(r.date), r.ledger, r.ref, r.voucher, ...(allWh ? [r.warehouse] : []),
    qty(r.inQty), money(r.inRate), money(r.inAmt), qty(r.outQty), money(r.outRate), money(r.outAmt),
    qty(r.balQty), money(r.balRate), money(r.balAmt)];
  const totalCells = () => {
    const x = sheet!.total;
    return ["", t("Grand total"), "", "", ...(allWh ? [""] : []), qty(x.iq), "", money(x.ia), qty(x.oq), "", money(x.oa), qty(x.bq), "", money(x.bv)];
  };

  function downloadPdf() {
    if (!sheet) return;
    const n = cols().length;
    savePdf(() => endpoints.stockTablePdf({
      title, subtitle: `${heading()}  ·  ${period()}`,
      columns: cols().map((label, i) => ({ label, align: i < (allWh ? 5 : 4) ? "L" : "R",
        weight: i === 0 ? 1.5 : i === 1 ? 3.2 : i === 2 ? 1.6 : i === 3 ? 1.7 : allWh && i === 4 ? 2 : 1.45 })),
      rows: sheet.rows.map(cells),
      total: totalCells(),
      boldRows: sheet.rows.flatMap((r, i) => (r.kind === "line" ? [] : [i])),
      fontSize: n > 13 ? 6.5 : 7,
    }, bn ? "bn" : "en"), `${file()}.pdf`, setErr);
  }
  function downloadExcel() {
    if (!sheet) return;
    const num = (v: number) => (bn ? money(v) : Math.round(v * 100) / 100);
    downloadXlsx(`${file()}.xlsx`, [
      { cells: [title], bold: true }, [heading()], [period()], [],
      { cells: cols(), bold: true },
      ...sheet.rows.map((r) => (r.kind === "item" ? { cells: ["", r.ledger], bold: true }
        : { bold: r.kind === "sub", cells: [date(r.date), r.ledger, r.ref, r.voucher, ...(allWh ? [r.warehouse] : []),
          num(r.inQty), num(r.inRate), num(r.inAmt), num(r.outQty), num(r.outRate), num(r.outAmt), num(r.balQty), num(r.balRate), num(r.balAmt)] })),
      { cells: totalCells(), bold: true },
    ], t("Store ledger"));
  }

  const R = ({ v, b }: { v: string; b?: boolean }) => <td className={`num ${b ? "font-semibold" : ""}`}>{v}</td>;

  return (
    <div>
      <PageHeader crumbs={["Inventory", "Reports"]} title={title}
        subtitle={t("Every receipt and issue of each item, with the running balance at cost.")}
        actions={<>
          <IconButton kind="pdf" title={t("Download PDF")} disabled={!sheet} onClick={downloadPdf} />
          <IconButton kind="excel" title={t("Download Excel")} disabled={!sheet} onClick={downloadExcel} />
        </>} />
      <div className="flex flex-wrap items-end gap-3 mb-3">
        <div className="flex gap-1 pb-0.5" role="group" aria-label={t("Board / Hardware")}>
          {(["BOARD", "HARDWARE"] as const).map((k) => (
            <button key={k} type="button" aria-pressed={kind === k} className={kind === k ? "btn" : "btn-ghost"}
              onClick={() => { setKind(k); setProductId(""); }}>{k === "BOARD" ? t("Board") : t("Hardware")}</button>
          ))}
        </div>
        <div className="field" style={{ width: 380 }}><label>{t("Item")}</label>
          <SearchSelect options={productOpts} value={productId} onChange={setProductId} placeholder={t("Search…")} /></div>
        <div className="field" style={{ width: 240 }}><label>{t("Warehouse")}</label>
          <Select className="inp" value={warehouseId} onChange={(e) => setWarehouseId(e.target.value)}>
            <option value="">{t("All warehouses")}</option>
            {[...warehouses].sort((a, b) => dn(a).localeCompare(dn(b))).map((w) => <option key={w.id} value={w.id}>{dn(w)}</option>)}
          </Select></div>
        <div className="field" style={{ width: 160 }}><label>{t("From")}</label>
          <DateInput className="inp" value={from} onChange={(e) => setFrom(e.target.value)} /></div>
        <div className="field" style={{ width: 160 }}><label>{t("To")}</label>
          <DateInput className="inp" value={to} onChange={(e) => setTo(e.target.value)} /></div>
        {!productId && <label className="flex items-center gap-2 text-[13px] pb-1.5">
          <input type="checkbox" checked={movedOnly} onChange={(e) => setMovedOnly(e.target.checked)} />
          {t("Only items with movement")}
        </label>}
      </div>
      <TopMessage err={err} />
      {!sheet && !err && <p className="muted">{t("Loading…")}</p>}
      {sheet && sheet.items === 0 && <p className="muted">{t("No movement in this period.")}</p>}
      {sheet && sheet.items > 0 && (
        <div className="card table-wrap">
          <table className="tbl" style={{ minWidth: 1200 }}>
            <thead>
              <tr>
                <th colSpan={allWh ? 5 : 4}>{t("Particulars")}</th>
                <th colSpan={3} className="text-center">{t("Inward")}</th>
                <th colSpan={3} className="text-center">{t("Outward")}</th>
                <th colSpan={3} className="text-center">{t("Balance")}</th>
              </tr>
              <tr>
                <th>{t("Date")}</th><th>{t("Ledger name")}</th><th>{t("Ref. no")}</th><th>{t("Voucher type")}</th>
                {allWh && <th>{t("Warehouse")}</th>}
                {[0, 1, 2].map((k) => [t("Qty"), t("Rate"), t("Amount")].map((h) => <th key={`${k}${h}`} className="text-right">{h}</th>))}
              </tr>
            </thead>
            <tbody>
              {sheet.rows.map((r, i) => r.kind === "item" ? (
                <tr key={i} style={{ background: "var(--inp-fill)" }}>
                  <td colSpan={allWh ? 14 : 13} className="font-semibold">{r.ledger}</td>
                </tr>
              ) : r.kind === "sub" ? (
                <tr key={i}>
                  <td /><td colSpan={allWh ? 4 : 3} className="font-semibold">{r.ledger}</td>
                  <R v={z(r.inQty, qty)} b /><td /><R v={z(r.inAmt, money)} b />
                  <R v={z(r.outQty, qty)} b /><td /><R v={z(r.outAmt, money)} b />
                  <R v={qty(r.balQty)} b /><R v={money(r.balRate)} /><R v={money(r.balAmt)} b />
                </tr>
              ) : (
                <tr key={i}>
                  <td style={{ whiteSpace: "nowrap" }}>{date(r.date)}</td><td>{r.ledger}</td><td>{r.ref}</td><td>{r.voucher}</td>
                  {allWh && <td>{r.warehouse}</td>}
                  <R v={z(r.inQty, qty)} /><R v={z(r.inRate, money)} /><R v={z(r.inAmt, money)} />
                  <R v={z(r.outQty, qty)} /><R v={z(r.outRate, money)} /><R v={z(r.outAmt, money)} />
                  <R v={qty(r.balQty)} b /><R v={money(r.balRate)} /><R v={money(r.balAmt)} b />
                </tr>
              ))}
              <tr style={{ background: "var(--inp-fill)" }}>
                <td colSpan={allWh ? 5 : 4} className="font-semibold">{t("Grand total")}</td>
                <R v={qty(sheet.total.iq)} b /><td /><R v={money(sheet.total.ia)} b />
                <R v={qty(sheet.total.oq)} b /><td /><R v={money(sheet.total.oa)} b />
                <R v={qty(sheet.total.bq)} b /><td /><R v={money(sheet.total.bv)} b />
              </tr>
            </tbody>
          </table>
        </div>
      )}
    </div>
  );
}
