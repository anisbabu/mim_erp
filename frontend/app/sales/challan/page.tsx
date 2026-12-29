"use client";

import { useEffect, useMemo, useRef, useState, type KeyboardEvent } from "react";
import Select from "@/components/Select";
import { endpoints, type Product, type Warehouse, type Shop, type Customer, type Supplier, type WarehouseStock, type UserView } from "@/lib/api";
import { useAuth } from "@/lib/auth";
import { useI18n } from "@/lib/i18n";
import { salesCustomers } from "@/lib/salesCustomers";
import SearchSelect, { type Option } from "@/components/SearchSelect";
import { TrashIcon } from "@/components/Icons";
import { productKeywords } from "@/lib/productSearch";
import { useProductStock } from "@/lib/productStock";
import TopMessage from "@/components/TopMessage";
import { useStepCheck, type Problem } from "@/lib/useStepCheck";

type Line = { productId: string; warehouseId: string; qty: string; unitPrice: string; discount: string };

/** discount is a % of the line's gross (qty × unit price) — the flat amount the backend expects. */
function lineDiscountAmt(l: Line): number {
  const gross = Number(l.qty) * Number(l.unitPrice) || 0;
  const pct = Number(l.discount) || 0;
  return gross * pct / 100;
}

export default function ChallanPage() {
  const { user, activeShopId } = useAuth();
  const { t, lang, dn, dnBoth } = useI18n();
  const [mode, setMode] = useState<"normal" | "discount">("normal");
  const [products, setProducts]     = useState<Product[]>([]);
  const [warehouses, setWarehouses] = useState<Warehouse[]>([]);
  const [shops, setShops]           = useState<Shop[]>([]);
  const [customers, setCustomers]   = useState<Customer[]>([]);
  const [suppliers, setSuppliers]   = useState<Supplier[]>([]);
  const [salespeople, setSalespeople] = useState<UserView[]>([]);
  const [customerId, setCustomerId]     = useState("");
  const [salespersonId, setSalespersonId] = useState("");
  const [localShopId, setLocalShopId]   = useState("");
  const [lines, setLines] = useState<Line[]>([{ productId: "", warehouseId: "", qty: "", unitPrice: "", discount: "" }]);
  const [msg, setMsg]   = useState<{ kind: "ok" | "err"; text: string } | null>(null);
  const [busy, setBusy] = useState(false);
  const [stockPanel, setStockPanel]       = useState<WarehouseStock[]>([]);
  const [panelProductId, setPanelProductId] = useState("");
  const [panelLineIndex, setPanelLineIndex] = useState<number | null>(null);
  const [stockByProduct, setStockByProduct] = useState<Record<string, WarehouseStock[]>>({});

  useEffect(() => {
    endpoints.products().then(setProducts).catch(() => {});
    endpoints.warehouses().then(setWarehouses).catch(() => {});
    endpoints.shops().then(setShops).catch(() => {});
    endpoints.customers().then(setCustomers).catch(() => {});
    endpoints.suppliers().then(setSuppliers).catch(() => {});
    endpoints.users()
      // admins and managers sell too; only accountants are left out
      .then((u) => setSalespeople(u.filter((x) => x.active && x.role !== "ACCOUNTANT" && x.role !== "INVENTORY" && x.role !== "ACCOUNTS_OFFICER")
        .sort((p, q) => (p.fullName || p.username).localeCompare(q.fullName || q.username))))
      .catch(() => {});
  }, []);

  // a manager/admin is usually the seller: preselect themselves (still changeable)
  useEffect(() => {
    if (!user || user.role === "SALESPERSON" || salespersonId) return;
    const me = salespeople.find((x) => x.username === user.username);
    if (me) setSalespersonId(me.id);
  }, [salespeople, user, salespersonId]);

  const warehouseById = useMemo(() => Object.fromEntries(warehouses.map((w) => [w.id, w])), [warehouses]);
  const saveRef = useRef<HTMLButtonElement>(null);
  const productById   = useMemo(() => Object.fromEntries(products.map((p) => [p.id, p])), [products]);
  const supplierById  = useMemo(() => Object.fromEntries(suppliers.map((s) => [s.id, s])), [suppliers]);
  const stockOf = useProductStock();
  const productOpts: Option[] = useMemo(
    () => products.filter((p) => p.active !== false).map((p) => {
      const supplierName = p.supplierId && supplierById[p.supplierId] ? dn(supplierById[p.supplierId]) : undefined;
      const thickness = p.thicknessLabel ?? (p.thicknessMm != null ? `${p.thicknessMm}mm` : undefined);
      const stock = stockOf(p);
      const sub = [stock.text, p.sku, supplierName, thickness].filter(Boolean).join(" · ");
      return {
        value: p.id, label: lang === "bn" && p.nameBn ? p.nameBn : p.fullName || p.name, sublabel: sub,
        ...stock.option, keywords: productKeywords(p, p.supplierId ? supplierById[p.supplierId] : undefined),
      };
    }),
    [products, supplierById, lang, stockOf]);   // eslint-disable-line react-hooks/exhaustive-deps
  const customerOpts: Option[] = useMemo(
    // day-end challans are billed later on credit, so only party (company) customers can take one
    () => salesCustomers(customers).filter((c) => c.type === "PARTY").map((c) => ({ value: c.id, label: `${dn(c)} (${t(c.type)})`, sublabel: c.mobile, keywords: dnBoth(c) })),
    [customers, lang, dn, dnBoth, t]);
  const needsSalesperson = user?.role !== "SALESPERSON";
  const salespersonOpts: Option[] = useMemo(
    () => salespeople.map((s) => ({ value: s.id, label: s.fullName || s.username })),
    [salespeople]);

  async function selectProduct(i: number, productId: string) {
    update(i, { productId, warehouseId: "" });
    if (!productId) return;
    setPanelProductId(productId);
    setPanelLineIndex(i);
    try {
      const s = await endpoints.availability(productId);
      setStockPanel(s);
      setStockByProduct((m) => ({ ...m, [productId]: s }));
      const stocked = s.filter((x) => x.qty > 0);
      if (stocked.length === 1) update(i, { warehouseId: stocked[0].warehouseId });
    } catch { setStockPanel([]); }
  }

  function pickWarehouseFromPanel(warehouseId: string) {
    if (panelLineIndex == null) return;
    update(panelLineIndex, { warehouseId });
  }

  const update = (i: number, patch: Partial<Line>) =>
    setLines((ls) => ls.map((l, idx) => idx === i ? { ...l, ...patch } : l));
  const addLine    = () => setLines((ls) => [...ls, { productId: "", warehouseId: "", qty: "", unitPrice: "", discount: "" }]);
  // Enter in the last field of the last line (price, or discount % on a discount sale) starts a new line
  const enterAddsLine = (e: KeyboardEvent, i: number) => {
    if (e.key !== "Enter" || i !== lines.length - 1) return;
    e.preventDefault();
    if (!e.repeat) addLine();
  };
  // Enter on a new line's empty product = no more products: drop the blank line, go to the Issue button
  const finishLines = (i: number) => {
    saveRef.current?.focus();
    const l = lines[i];
    if (!l.warehouseId && !l.qty && !l.unitPrice) removeLine(i);
  };
  const removeLine = (i: number) => setLines((ls) => ls.filter((_, idx) => idx !== i));

  function selectMode(m: "normal" | "discount") {
    setMode(m);
    if (m === "normal") setLines((ls) => ls.map((l) => ({ ...l, discount: "" })));
  }

  function bandStatus(l: Line): "out" | "ok" | "none" {
    if (!l.productId || !l.unitPrice) return "none";
    const p = productById[l.productId];
    if (!p || (p.priceLower == null && p.priceUpper == null)) return "none";
    const price = Number(l.unitPrice);
    if (p.priceLower != null && price < p.priceLower) return "out";
    if (p.priceUpper != null && price > p.priceUpper) return "out";
    return "ok";
  }

  const grandGross    = lines.reduce((s, l) => s + Number(l.qty) * Number(l.unitPrice), 0);
  const grandDiscount = lines.reduce((s, l) => s + lineDiscountAmt(l), 0);
  const grandNet      = grandGross - grandDiscount;

  const shopId = activeShopId || localShopId;

  // first thing missing, in form order: shop, customer, salesperson, then per line product -> warehouse -> qty
  const problem: Problem = (() => {
    if (!shopId) return { key: "shop", text: t("Select a shop.") };
    if (!customerId) return { key: "customer", text: t("Select a customer.") };
    if (needsSalesperson && !salespersonId) return { key: "salesperson", text: t("Select a salesperson.") };
    const used = lines.map((l, i) => ({ l, i })).filter(({ l }) => l.productId || l.warehouseId || l.qty);
    const rows = used.length ? used : [{ l: lines[0], i: 0 }];
    for (const { l, i } of rows) {
      const row = lines.length > 1 ? ` (${t("line")} ${i + 1})` : "";
      if (!l.productId) return { key: `product-${i}`, text: t("Select a product.") + row };
      if (!l.warehouseId) return { key: `wh-${i}`, text: t("Select the warehouse.") + row };
      if (!(Number(l.qty) > 0)) return { key: `qty-${i}`, text: t("Enter the quantity.") + row };
    }
    return null;
  })();
  const check = useStepCheck(problem);

  async function submit() {
    setMsg(null);
    if (check.stop()) return;
    const allocations = lines
      .filter((l) => l.productId && l.warehouseId && Number(l.qty) > 0)
      .map((l) => ({
        productId: l.productId, warehouseId: l.warehouseId, qty: Number(l.qty), unitPrice: Number(l.unitPrice),
        discountAmt: mode === "discount" ? lineDiscountAmt(l) : 0,
      }));
    if (!allocations.length) { setMsg({ kind: "err", text: t("Add at least one line with product, warehouse and quantity.") }); return; }

    // A single delivery challan ships from one warehouse (DB constraint) — lines can
    // come from different warehouses, so split into one challan per warehouse.
    const byWarehouse = new Map<string, typeof allocations>();
    for (const a of allocations) {
      const g = byWarehouse.get(a.warehouseId) ?? [];
      g.push(a);
      byWarehouse.set(a.warehouseId, g);
    }

    setBusy(true);
    try {
      const dcNos: string[] = [];
      for (const [warehouseId, allocs] of byWarehouse) {
        const dc: any = await endpoints.issueChallan({
          shopId, customerId, salespersonId: needsSalesperson ? salespersonId : null, warehouseId, allocations: allocs,
          priceOverrideBy: "(not authorised)",
          discountBy: allocs.some((a) => a.discountAmt > 0) ? "MIM Enterprise" : null,
        });
        dcNos.push(dc.dcNo);
      }
      const noun = mode === "discount" ? (dcNos.length > 1 ? "Discount sales" : "Discount sale") : (dcNos.length > 1 ? "Challans" : "Challan");
      setMsg({ kind: "ok", text: `${t(noun)} ${dcNos.join(", ")} ${t("issued.")}` });
      setLines([{ productId: "", warehouseId: "", qty: "", unitPrice: "", discount: "" }]);
    } catch (e: any) { setMsg({ kind: "err", text: e.message }); }
    finally { setBusy(false); }
  }

  return (
    <div>
      {/* Header row: title + stock panel */}
      <div className="flex items-start justify-between gap-4 mb-5">
        <div className="flex items-center gap-3 flex-wrap">
          <h1 className="page-title">{t("Challan")}</h1>
          <div role="tablist" aria-label="Sale mode"
            className="flex items-center rounded-md overflow-hidden text-[12px] leading-none"
            style={{ border: "1px solid var(--border)" }}>
            {([["normal", "Normal Sales"], ["discount", "Discount Sales"]] as const).map(([m, label]) => (
              <button key={m} type="button" role="tab" aria-selected={mode === m}
                onClick={() => selectMode(m)}
                className="px-2.5 py-1.5 font-medium transition-colors"
                style={mode === m
                  ? { background: "var(--brand)", color: "#fff" }
                  : { color: "var(--muted)" }}>
                {t(label)}
              </button>
            ))}
          </div>
        </div>
        {panelProductId && (
          <div className="card overflow-hidden" style={{ minWidth: 200 }}>
            <table className="w-full text-sm">
              <thead>
                <tr style={{ background: "var(--brand)" }}>
                  <th className="text-left text-xs font-semibold px-3 py-2 text-white">{t("Warehouse")}</th>
                  <th className="text-right text-xs font-semibold px-3 py-2 text-white">{t("Qty")}</th>
                </tr>
              </thead>
              <tbody>
                {stockPanel.length === 0 && (
                  <tr><td colSpan={2} className="muted text-xs px-3 py-2">{t("No stock")}</td></tr>
                )}
                {stockPanel.map((s, idx) => {
                  const selected = panelLineIndex != null && lines[panelLineIndex]?.warehouseId === s.warehouseId;
                  return (
                    <tr key={s.warehouseId}
                      onClick={() => s.qty > 0 && pickWarehouseFromPanel(s.warehouseId)}
                      style={{
                        background: selected ? "#d1fae5" : (idx % 2 === 0 ? "var(--surface)" : "var(--bg)"),
                        cursor: s.qty > 0 ? "pointer" : "default",
                      }}>
                      <td className="px-3 py-1.5 text-sm">{warehouseById[s.warehouseId] ? dn(warehouseById[s.warehouseId]) : s.warehouseId}</td>
                      <td className="px-3 py-1.5 text-right tabular-nums font-medium text-sm"
                          style={{ color: s.qty === 0 ? "#b4690e" : "var(--brand)" }}>{s.qty}</td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </div>
        )}
      </div>

      {/* Header fields */}
      <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-3 gap-2 mb-5">
        {!activeShopId && (
          <div className={`field ${check.bad("shop")}`}>
            <label>{t("Shop")} <span className="req">*</span></label>
            <select autoFocus className="inp inp-shop" value={localShopId} onChange={(e) => setLocalShopId(e.target.value)}>
              <option value="">{t("Select shop…")}</option>
              {shops.map((s) => <option key={s.id} value={s.id}>{dn(s)}</option>)}
            </select>
          </div>
        )}
        <div className={`field ${check.bad("customer")}`}>
          <label>{t("Customer")} <span className="req">*</span></label>
          <SearchSelect required autoOpen={!!activeShopId} options={customerOpts} value={customerId}
            onChange={setCustomerId} placeholder={t("Search name or mobile…")} />
        </div>
        {needsSalesperson && (
          <div className={`field ${check.bad("salesperson")}`}>
            <label>{t("Salesperson")} <span className="req">*</span></label>
            <SearchSelect required options={salespersonOpts} value={salespersonId}
              onChange={setSalespersonId} placeholder={t("Search…")} />
          </div>
        )}
      </div>

      {/* Lines — table on md+, cards on mobile */}
      <div className="card overflow-hidden mb-4">

        {/* Desktop table */}
        <div className="hidden md:block overflow-x-auto">
          <table className="tbl w-full">
            <thead>
              <tr>
                <th className="over-inp">{t("Product")}</th>
                <th className="over-inp" style={{ width: 150 }}>{t("Warehouse")}</th>
                <th className="text-right over-inp" style={{ width: 100 }}>{t("Qty")}</th>
                <th className="text-right over-inp" style={{ width: 130 }}>{t("Unit price")}</th>
                {mode === "discount" && <th className="text-right over-inp" style={{ width: 110 }}>{t("Discount")} %</th>}
                {mode === "discount" && <th className="text-right" style={{ width: 120 }}>{t("New Price")}</th>}
                <th className="text-right" style={{ width: 130 }}>{t("Gross total")}</th>
                <th style={{ width: 40 }}></th>
              </tr>
            </thead>
            <tbody>
              {lines.map((l, i) => {
                const p = productById[l.productId];
                const band = bandStatus(l);
                const hasBand = p && (p.priceLower != null || p.priceUpper != null);
                const grossTotal = (Number(l.qty) * Number(l.unitPrice)) || 0;
                const discountAmt = lineDiscountAmt(l);
                const newPrice = Number(l.qty) > 0 ? Math.max(0, grossTotal - discountAmt) / Number(l.qty) : Number(l.unitPrice) || 0;
                const lineStock = l.productId ? stockByProduct[l.productId] : undefined;
                const qtyByWarehouse = Object.fromEntries((lineStock ?? []).map((s) => [s.warehouseId, s.qty]));
                const stockedWarehouses = lineStock ? warehouses.filter((w) => qtyByWarehouse[w.id] > 0) : warehouses;
                return (
                  <tr key={i}>
                    <td className="align-top">
                      <div className={check.bad(`product-${i}`)}><SearchSelect autoOpen={i > 0} required onEnterEmpty={i > 0 ? () => finishLines(i) : undefined}
                        options={productOpts} value={l.productId}
                        onChange={(v) => selectProduct(i, v)} placeholder={t("Search name, code, supplier, mm…")} /></div>
                      <div className="text-[11px] mt-1 h-4 leading-4"
                        style={{ color: band === "out" ? "#b3261e" : "var(--muted)" }}>
                        {hasBand
                          ? `${t("band")} ${p.priceLower ?? "—"}–${p.priceUpper ?? "—"}${band === "out" ? ` · ${t("out of band")}` : ""}`
                          : (p ? t("no band set") : "")}
                      </div>
                    </td>
                    <td className="align-top">
                      <Select className={`inp ${check.bad(`wh-${i}`)}`} value={l.warehouseId} onChange={(e) => update(i, { warehouseId: e.target.value })}>
                        <option value="">{t("Select…")}</option>
                        {stockedWarehouses.map((w) => (
                          <option key={w.id} value={w.id}>
                            {dn(w)}{qtyByWarehouse[w.id] != null ? ` (${qtyByWarehouse[w.id]})` : ""}
                          </option>
                        ))}
                      </Select>
                      <div className="text-[11px] mt-1 h-4 leading-4" style={{ color: "var(--muted)" }}>
                        {l.productId && lineStock && stockedWarehouses.length === 0 ? t("no stock") : ""}
                        {l.warehouseId && qtyByWarehouse[l.warehouseId] != null ? `${t("on hand")}: ${qtyByWarehouse[l.warehouseId]}` : ""}
                      </div>
                    </td>
                    <td className="text-right align-top">
                      <input className={`inp text-right tabular-nums ${check.bad(`qty-${i}`)}`} style={{ width: 80, marginLeft: "auto" }}
                        type="number" min={0} value={l.qty}
                        onChange={(e) => update(i, { qty: e.target.value })} />
                      <div className="h-4 mt-1" />
                    </td>
                    <td className="text-right align-top">
                      <input className="inp text-right tabular-nums"
                        style={{ width: 100, marginLeft: "auto", borderColor: band === "out" ? "#b3261e" : undefined }}
                        type="number" min={0} value={l.unitPrice}
                        onChange={(e) => update(i, { unitPrice: e.target.value })}
                        onKeyDown={(e) => { if (mode === "normal") enterAddsLine(e, i); }} />
                      <div className="text-[11px] mt-1 h-4 leading-4" style={{ color: "#b3261e" }}>
                        {band === "out" ? "✕" : ""}
                      </div>
                    </td>
                    {mode === "discount" && (
                      <td className="text-right align-top">
                        <input className="inp text-right tabular-nums" style={{ width: 90, marginLeft: "auto" }}
                          type="number" min={0} max={100} value={l.discount}
                          onChange={(e) => update(i, { discount: e.target.value })}
                          onKeyDown={(e) => enterAddsLine(e, i)} />
                        <div className="h-4 mt-1" />
                      </td>
                    )}
                    {mode === "discount" && (
                      <td className="text-right tabular-nums align-top">
                        {newPrice > 0 ? newPrice.toFixed(2) : ""}
                        <div className="h-4 mt-1" />
                      </td>
                    )}
                    <td className="text-right tabular-nums font-medium align-top">
                      {grossTotal > 0 ? grossTotal.toFixed(2) : ""}
                    </td>
                    <td className="text-right">
                      {lines.length > 1 && (
                        <button className="btn-icon btn-icon-del" title={t("Remove")} onClick={() => removeLine(i)}>
                          <TrashIcon />
                        </button>
                      )}
                    </td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        </div>

        {/* Mobile cards */}
        <div className="md:hidden divide-y divide-[var(--border)]">
          {lines.map((l, i) => {
            const p = productById[l.productId];
            const band = bandStatus(l);
            const hasBand = p && (p.priceLower != null || p.priceUpper != null);
            const grossTotal = (Number(l.qty) * Number(l.unitPrice)) || 0;
            const discountAmt = lineDiscountAmt(l);
            const newPrice = Number(l.qty) > 0 ? Math.max(0, grossTotal - discountAmt) / Number(l.qty) : Number(l.unitPrice) || 0;
            const lineStock = l.productId ? stockByProduct[l.productId] : undefined;
            const qtyByWarehouse = Object.fromEntries((lineStock ?? []).map((s) => [s.warehouseId, s.qty]));
            const stockedWarehouses = lineStock ? warehouses.filter((w) => qtyByWarehouse[w.id] > 0) : warehouses;
            return (
              <div key={i} className="p-4 flex flex-col gap-3">
                <div className="flex items-center justify-between gap-2">
                  <span className="text-xs muted font-medium">{t("Product")}</span>
                  {lines.length > 1 && (
                    <button onClick={() => removeLine(i)} title={t("Remove")}
                      className="text-[#9a2b22] hover:text-[#7a1c16] transition-colors">
                      <TrashIcon />
                    </button>
                  )}
                </div>
                <div className={check.bad(`product-${i}`)}><SearchSelect autoOpen={i > 0} required onEnterEmpty={i > 0 ? () => finishLines(i) : undefined}
                        options={productOpts} value={l.productId}
                  onChange={(v) => selectProduct(i, v)} placeholder={t("Search name, code, supplier, mm…")} /></div>
                <div className="text-[11px] -mt-1" style={{ color: band === "out" ? "#b3261e" : "var(--muted)" }}>
                  {hasBand
                    ? `${t("band")} ${p.priceLower ?? "—"}–${p.priceUpper ?? "—"}${band === "out" ? ` · ${t("out of band")}` : ""}`
                    : (p ? t("no band set") : "")}
                </div>
                <div className="field">
                  <label className="text-xs muted block mb-1">{t("Warehouse")}</label>
                  <Select className={`inp ${check.bad(`wh-${i}`)}`} value={l.warehouseId} onChange={(e) => update(i, { warehouseId: e.target.value })}>
                    <option value="">{t("Select…")}</option>
                    {stockedWarehouses.map((w) => (
                      <option key={w.id} value={w.id}>
                        {dn(w)}{qtyByWarehouse[w.id] != null ? ` (${qtyByWarehouse[w.id]})` : ""}
                      </option>
                    ))}
                  </Select>
                  <div className="text-[11px] mt-1" style={{ color: "var(--muted)" }}>
                    {l.productId && lineStock && stockedWarehouses.length === 0 ? t("no stock") : ""}
                    {l.warehouseId && qtyByWarehouse[l.warehouseId] != null ? `${t("on hand")}: ${qtyByWarehouse[l.warehouseId]}` : ""}
                  </div>
                </div>
                <div className="grid grid-cols-3 gap-3">
                  <div>
                    <label className="text-xs muted block mb-1">{t("Qty")}</label>
                    <input className={`inp text-right tabular-nums w-full ${check.bad(`qty-${i}`)}`} type="number" min={0}
                      value={l.qty} onChange={(e) => update(i, { qty: e.target.value })} />
                  </div>
                  <div>
                    <label className="text-xs block mb-1" style={{ color: band === "out" ? "#b3261e" : "var(--muted)" }}>
                      {t("Unit price")} {band === "out" ? "✕" : ""}
                    </label>
                    <input className="inp text-right tabular-nums w-full" type="number" min={0}
                      style={{ borderColor: band === "out" ? "#b3261e" : undefined }}
                      value={l.unitPrice} onChange={(e) => update(i, { unitPrice: e.target.value })}
                      onKeyDown={(e) => { if (mode === "normal") enterAddsLine(e, i); }} />
                  </div>
                  <div>
                    <label className="text-xs muted block mb-1">{t("Total")}</label>
                    <div className="inp text-right tabular-nums font-medium bg-transparent border-transparent">
                      {grossTotal > 0 ? grossTotal.toFixed(2) : "—"}
                    </div>
                  </div>
                </div>
                {mode === "discount" && (
                  <div className="grid grid-cols-2 gap-3">
                    <div>
                      <label className="text-xs muted block mb-1">{t("Discount")} %</label>
                      <input className="inp text-right tabular-nums w-full" type="number" min={0} max={100}
                        value={l.discount} onChange={(e) => update(i, { discount: e.target.value })}
                          onKeyDown={(e) => enterAddsLine(e, i)} />
                    </div>
                    <div>
                      <label className="text-xs muted block mb-1">{t("New Price")}</label>
                      <div className="inp text-right tabular-nums font-medium bg-transparent border-transparent">
                        {newPrice > 0 ? newPrice.toFixed(2) : "—"}
                      </div>
                    </div>
                  </div>
                )}
              </div>
            );
          })}
        </div>

        <div className="px-4 py-3 border-t border-[var(--border)]">
          <button className="btn-ghost" onClick={addLine}>+ {t("Add line")}</button>
        </div>
      </div>

      {grandGross > 0 && (
        <div className="mb-4 flex flex-col items-end gap-1">
          <div className="flex items-center gap-6">
            <span className="text-sm muted font-semibold">{t("Total")}</span>
            <span className="tabular-nums font-semibold text-lg">{grandGross.toFixed(2)}</span>
          </div>
          {mode === "discount" && grandDiscount > 0 && (
            <>
              <div className="flex items-center gap-6">
                <span className="text-sm muted">{t("Total discount")}</span>
                <span className="tabular-nums" style={{ color: "#b3261e" }}>-{grandDiscount.toFixed(2)}</span>
              </div>
              <div className="flex items-center gap-6">
                <span className="text-sm muted font-semibold">{t("Net total")}</span>
                <span className="tabular-nums font-semibold text-lg">{grandNet.toFixed(2)}</span>
              </div>
            </>
          )}
        </div>
      )}

      <div className="flex flex-col sm:flex-row sm:items-center gap-3">
        <button ref={saveRef} className="btn w-full sm:w-auto shrink-0" onClick={submit} disabled={busy}>
          {mode === "discount"
            ? (busy ? t("Issuing discount sale…") : t("Issue discount sale"))
            : (busy ? t("Issuing…") : t("Issue Token"))}
        </button>
        <TopMessage msg={check.msg ?? msg} />
      </div>
    </div>
  );
}