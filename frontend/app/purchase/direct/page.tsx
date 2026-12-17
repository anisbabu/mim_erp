"use client";
import { useEffect, useMemo, useRef, useState, type KeyboardEvent } from "react";
import Link from "next/link";
import { endpoints, fmtDate, type DirectPurchaseResult, type Product, type Supplier, type Warehouse } from "@/lib/api";
import { useI18n } from "@/lib/i18n";
import { fmtMoney, today } from "@/lib/fmt";
import { productKeywords } from "@/lib/productSearch";
import { useStepCheck, type Problem } from "@/lib/useStepCheck";
import PageHeader from "@/components/PageHeader";
import SearchSelect, { type Option } from "@/components/SearchSelect";
import Select from "@/components/Select";
import DateInput from "@/components/DateInput";
import QuickSupplier from "@/components/QuickSupplier";
import QuickProduct from "@/components/QuickProduct";
import TopMessage from "@/components/TopMessage";
import { TrashIcon } from "@/components/Icons";

type Line = { productId: string; qty: string; unitPrice: string; free: boolean };
const blank = (): Line => ({ productId: "", qty: "", unitPrice: "", free: false });
const lineTotal = (l: Line) => (l.free ? 0 : Math.round((Number(l.qty) || 0) * (Number(l.unitPrice) || 0) * 100) / 100);

/** Goods in hand: order, stock receipt and supplier bill in one save. The bill is paid later from Payments. */
export default function DirectPurchasePage() {
  const { t, dn, dnBoth } = useI18n();
  const [suppliers, setSuppliers] = useState<Supplier[]>([]);
  const [products, setProducts] = useState<Product[]>([]);
  const [warehouses, setWarehouses] = useState<Warehouse[]>([]);
  const [lastPrices, setLastPrices] = useState<Record<string, number>>({});

  const [supplierId, setSupplierId] = useState("");
  const [date, setDate] = useState(today());
  const [billNo, setBillNo] = useState("");
  const [warehouseId, setWarehouseId] = useState("");
  const [lines, setLines] = useState<Line[]>([blank()]);

  const [msg, setMsg] = useState<{ kind: "ok" | "err"; text: string } | null>(null);
  const [saved, setSaved] = useState<DirectPurchaseResult | null>(null);
  const [busy, setBusy] = useState(false);
  const [newSupplier, setNewSupplier] = useState(false);
  const [newProductLine, setNewProductLine] = useState<number | null>(null);
  const saveRef = useRef<HTMLButtonElement>(null);

  useEffect(() => {
    endpoints.suppliers().then(setSuppliers).catch(() => {});
    endpoints.products().then(setProducts).catch(() => {});
    endpoints.warehouses().then(setWarehouses).catch(() => {});
    endpoints.poLastPrices().then(setLastPrices).catch(() => {});
  }, []);

  const productById = useMemo(() => Object.fromEntries(products.map((p) => [p.id, p])), [products]);
  const supplierById = useMemo(() => Object.fromEntries(suppliers.map((s) => [s.id, s])), [suppliers]);
  const supplierOpts: Option[] = useMemo(
    () => suppliers.map((s) => ({ value: s.id, label: dn(s), sublabel: s.code, keywords: dnBoth(s) })), [suppliers, dn, dnBoth]);
  const productOpts: Option[] = useMemo(
    () => products.filter((p) => !supplierId || p.supplierId === supplierId).map((p) => ({
      value: p.id, label: p.fullName || (dn(p) + (p.thicknessMm ? ` (${p.thicknessMm}mm)` : "")), sublabel: p.sku,
      keywords: productKeywords(p, p.supplierId ? supplierById[p.supplierId] : undefined),
    })),
    [products, dn, supplierId, supplierById]);

  const update = (i: number, patch: Partial<Line>) => setLines((ls) => ls.map((l, k) => (k === i ? { ...l, ...patch } : l)));
  const removeLine = (i: number) => setLines((ls) => ls.filter((_, k) => k !== i));
  const addLine = () => setLines((ls) => [...ls, blank()]);
  // Enter in the last field of the last line starts a new line
  const enterAddsLine = (e: KeyboardEvent, i: number) => {
    if (e.key !== "Enter" || i !== lines.length - 1) return;
    e.preventDefault();
    if (!e.repeat) addLine();
  };
  // Enter on a new line's empty product = no more products: drop the blank line, go to Save
  const finishLines = (i: number) => {
    saveRef.current?.focus();
    if (!lines[i].qty && !lines[i].unitPrice) removeLine(i);
  };

  const totalQty = lines.reduce((s, l) => s + (Number(l.qty) || 0), 0);
  const total = lines.reduce((s, l) => s + lineTotal(l), 0);

  // first thing missing, in the order of the form; completely empty lines are skipped
  const problem = useMemo((): Problem => {
    if (!supplierId) return { key: "supplier", text: t("Select a supplier.") };
    if (!date) return { key: "date", text: t("Enter the purchase date.") };
    if (date > today()) return { key: "date", text: t("The purchase date can't be in the future") };
    if (!billNo.trim()) return { key: "billNo", text: t("Enter the supplier's bill number.") };
    if (!warehouseId) return { key: "warehouse", text: t("Select a warehouse to receive into.") };
    const used = lines.map((l, i) => ({ l, i })).filter(({ l }) => l.productId || l.qty || l.unitPrice);
    for (const { l, i } of used.length ? used : [{ l: lines[0], i: 0 }]) {
      const row = lines.length > 1 ? ` (${t("line")} ${i + 1})` : "";
      if (!l.productId) return { key: `product-${i}`, text: t("Select a product.") + row };
      if (!(Number(l.qty) > 0)) return { key: `qty-${i}`, text: t("Enter the quantity.") + row };
      if (!l.free && !(Number(l.unitPrice) > 0)) return { key: `price-${i}`, text: t("Enter the unit price (or tick Free).") + row };
    }
    return null;
  }, [supplierId, date, billNo, warehouseId, lines, t]);
  const check = useStepCheck(problem);
  const bad = check.bad;

  async function submit() {
    setMsg(null);
    if (check.stop()) return;
    setBusy(true);
    try {
      const r = await endpoints.directPurchase({
        supplierId, warehouseId, date, billNo: billNo.trim(),
        lines: lines.filter((l) => l.productId).map((l) => ({
          productId: l.productId, qty: Number(l.qty), unitPrice: l.free ? 0 : Number(l.unitPrice), freeProduct: l.free,
        })),
      });
      setSaved(r);
      setMsg({ kind: "ok", text: `${t("Direct purchase")} ${r.poNo} ✓ ${t("Stock added, supplier bill")} ${r.billNo} · ${fmtMoney(r.total)} · ${t("Due date")} ${fmtDate(r.dueDate)}` });
      // ready for the next one; date and warehouse stay
      setSupplierId(""); setBillNo(""); setLines([blank()]); check.reset();
    } catch (e: any) { setMsg({ kind: "err", text: e.message }); } finally { setBusy(false); }
  }

  return (
    <div>
      <PageHeader crumbs={["Purchase"]} title={t("Direct purchase")}
        subtitle={t("Goods in hand: stock and supplier bill in one save. Pay the supplier later from Payments.")}
        actions={<Link className="btn-ghost" href="/purchase/orders">{t("Purchase Order List")}</Link>} />

      {saved && (
        <div className="note mb-4 flex flex-wrap items-center gap-2">
          <span className="flex-1 min-w-0">{t("Last saved")}: <Link className="text-brand font-medium" href={`/purchase/orders/${saved.poId}`}>{saved.poNo}</Link>
            {" · "}{saved.grnNo}{" · "}{saved.billNo}{" · "}<b>{fmtMoney(saved.total)}</b>{" · "}{t("Due date")} {fmtDate(saved.dueDate)}</span>
        </div>
      )}

      <div className="form-grid cols-4 mb-5">
        <div className={`field ${bad("supplier")}`}>
          <label className="flex items-center justify-between"><span>{t("Supplier")} <span className="req">*</span></span>
            <button type="button" className="text-[12px] font-medium text-brand" onClick={() => setNewSupplier(true)}>+ {t("New supplier")}</button></label>
          <SearchSelect autoFocus required options={supplierOpts} value={supplierId}
            onChange={(v) => {
              setSupplierId(v);
              setLines((ls) => ls.map((l) => (l.productId && productById[l.productId]?.supplierId !== v ? { ...l, productId: "" } : l)));
            }} placeholder={t("Search…")} /></div>
        <div className="field"><label>{t("Purchase date")} <span className="req">*</span></label>
          <DateInput className={`inp ${bad("date")}`} max={today()} value={date} onChange={(e) => setDate(e.target.value)} /></div>
        <div className="field"><label>{t("Supplier bill no.")} <span className="req">*</span></label>
          <input className={`inp ${bad("billNo")}`} value={billNo} onChange={(e) => setBillNo(e.target.value)}
            placeholder={t("Bill or cash memo no.")} /></div>
        <div className="field"><label>{t("Warehouse")} <span className="req">*</span></label>
          <Select className={`inp ${bad("warehouse")}`} value={warehouseId} onChange={(e) => setWarehouseId(e.target.value)}>
            <option value="">—</option>
            {warehouses.map((w) => <option key={w.id} value={w.id}>{dn(w)}</option>)}
          </Select></div>
      </div>

      <div className="card table-wrap mb-5">
        <table className="tbl">
          <thead><tr>
            <th className="over-inp" style={{ minWidth: 220 }}>{t("Product")}</th>
            <th className="text-center">{t("Free")}</th>
            <th className="num over-inp">{t("Qty")}</th>
            <th className="num over-inp">{t("Unit price")}</th>
            <th className="num">{t("Line total")}</th>
            <th></th>
          </tr></thead>
          <tbody>
            {lines.map((l, i) => (
              <tr key={i}>
                <td>
                  <div className={`flex items-center gap-1 ${bad(`product-${i}`)}`}>
                    <div className="flex-1 min-w-0">
                      <SearchSelect autoOpen={i > 0} required onEnterEmpty={i > 0 ? () => finishLines(i) : undefined}
                        options={productOpts} value={l.productId} placeholder={t("Search…")}
                        onChange={(v) => update(i, {
                          productId: v,
                          unitPrice: l.unitPrice || l.free || lastPrices[v] == null ? l.unitPrice : String(lastPrices[v]),
                        })} /></div>
                    <button type="button" className="btn-ghost h-8 w-8 px-0 text-base leading-none" title={t("New product")}
                      aria-label={t("New product")} onClick={() => setNewProductLine(i)}>+</button>
                  </div>
                </td>
                <td className="text-center">
                  <input type="checkbox" checked={l.free} aria-label={t("Free")}
                    onChange={(e) => update(i, { free: e.target.checked, unitPrice: e.target.checked ? "" : l.unitPrice })} /></td>
                <td className="text-right">
                  <input className={`inp num ${bad(`qty-${i}`)}`} style={{ width: 80, marginLeft: "auto" }} type="number" min={0}
                    value={l.qty} onChange={(e) => update(i, { qty: e.target.value })}
                    onKeyDown={(e) => { if (l.free) enterAddsLine(e, i); }} /></td>
                <td className="text-right">
                  <input className={`inp num ${bad(`price-${i}`)}`} style={{ width: 100, marginLeft: "auto" }} type="number" min={0}
                    value={l.free ? "" : l.unitPrice} disabled={l.free} placeholder={l.free ? t("Free") : ""}
                    onChange={(e) => update(i, { unitPrice: e.target.value })} onKeyDown={(e) => enterAddsLine(e, i)} /></td>
                <td className="num">{l.free ? <span className="muted text-sm">{t("Free")}</span> : fmtMoney(lineTotal(l))}</td>
                <td className="text-right">
                  {lines.length > 1 && (
                    <button type="button" className="btn-icon btn-icon-del" title={t("Remove")} onClick={() => removeLine(i)}><TrashIcon /></button>
                  )}</td>
              </tr>
            ))}
          </tbody>
          <tfoot><tr>
            <td colSpan={2} className="text-right font-medium">{t("Total")}</td>
            <td className="num font-medium over-inp">{totalQty}</td>
            <td></td>
            <td className="num font-medium">{fmtMoney(total)}</td>
            <td></td>
          </tr></tfoot>
        </table>
        <div className="px-4 py-3 border-t border-line flex justify-end">
          <button type="button" className="btn-ghost btn-sm" onClick={addLine}>+ {t("Add")}</button>
        </div>
      </div>

      <button ref={saveRef} className="btn" onClick={submit} disabled={busy}>{busy ? "…" : t("Save")}</button>
      <TopMessage msg={check.msg ?? msg} />

      <QuickSupplier open={newSupplier} onClose={() => setNewSupplier(false)}
        onCreated={(s) => { setSuppliers((ss) => [...ss, s]); setSupplierId(s.id); }} />
      <QuickProduct open={newProductLine !== null} onClose={() => setNewProductLine(null)}
        suppliers={suppliers} initialSupplierId={supplierId}
        onCreated={(p) => {
          setProducts((ps) => [...ps, p]);
          if (newProductLine !== null) update(newProductLine, { productId: p.id });
          setNewProductLine(null);
        }} />
    </div>
  );
}
