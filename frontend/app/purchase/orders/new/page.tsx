"use client";
import { useEffect, useMemo, useRef, useState, type KeyboardEvent } from "react";
import { useRouter, useSearchParams } from "next/navigation";
import { endpoints, type Product, type Supplier } from "@/lib/api";
import { useI18n } from "@/lib/i18n";
import SearchSelect, { type Option } from "@/components/SearchSelect";
import QuickSupplier from "@/components/QuickSupplier";
import QuickProduct from "@/components/QuickProduct";
import { productKeywords } from "@/lib/productSearch";
import { TrashIcon } from "@/components/Icons";
import DateInput from "@/components/DateInput";
import { today } from "@/lib/fmt";
import TopMessage from "@/components/TopMessage";
import { useStepCheck, type Problem } from "@/lib/useStepCheck";

/** id/received: set on a line of the order being edited (received = qty that has already arrived). */
type Line = { productId: string; qty: string; unitPrice: string; free: boolean; id?: string; received?: number };

export default function NewPoPage() {
  const { t, dn, dnBoth } = useI18n();
  const [suppliers, setSuppliers] = useState<Supplier[]>([]);
  const [products, setProducts]   = useState<Product[]>([]);
  const [lastPrices, setLastPrices] = useState<Record<string, number>>({});
  const [supplierId, setSupplierId] = useState("");
  const [note, setNote]   = useState("");
  const [poNo, setPoNo]   = useState("");
  const [orderDate, setOrderDate] = useState(today());   // purchase date; earlier dates allowed, not future
  const [pricePending, setPricePending] = useState(false);   // supplier has not given prices: estimates until the bill
  const [lines, setLines] = useState<Line[]>([{ productId: "", qty: "", unitPrice: "", free: false }]);
  const [msg, setMsg]     = useState<{ kind: "ok" | "err"; text: string } | null>(null);
  const [busy, setBusy]   = useState(false);
  const [newSupplier, setNewSupplier] = useState(false);
  const [newProductLine, setNewProductLine] = useState<number | null>(null);
  const poNoRef = useRef<HTMLInputElement>(null);
  const noteRef = useRef<HTMLInputElement>(null);
  // ?edit=<id>: change an open order; what has already arrived stays as it is
  const router = useRouter();
  const editId = useSearchParams().get("edit") ?? "";
  const [editNo, setEditNo] = useState("");
  const [reason, setReason] = useState("");
  const [locked, setLocked] = useState(false);   // goods have arrived: supplier and date stay
  const [loadErr, setLoadErr] = useState<string | null>(null);

  useEffect(() => {
    if (!editId) return;
    endpoints.poDetails(editId).then((d) => {
      if (d.status !== "OPEN") { setLoadErr(t("This order can't be changed.")); return; }
      const got = d.lines.some((l) => l.qtyReceived > 0);
      if (got && d.lines.every((l) => l.qtyBalance === 0)) { setLoadErr(t("Everything on this order has been received. Use a purchase return instead.")); return; }
      setEditNo(d.poNo); setPoNo(d.poNo); setOrderDate(d.orderDate); setSupplierId(d.supplierId ?? ""); setNote(d.note ?? "");
      setLocked(got);
      setPricePending(!!d.pricePending);
      setLines(d.lines.map((l) => ({ id: l.poLineId, productId: l.productId, qty: String(l.qtyOrdered),
        unitPrice: l.freeProduct ? "" : String(l.unitPrice), free: l.freeProduct, received: l.qtyReceived })));
    }).catch((e) => setLoadErr(e?.message || t("Failed to load purchase order")));
  }, [editId]); // eslint-disable-line react-hooks/exhaustive-deps

  // keyboard-only entry: the cursor starts in PO no, Enter walks through the rest
  useEffect(() => { poNoRef.current?.focus(); }, []);

  useEffect(() => {
    endpoints.suppliers().then(setSuppliers).catch(() => {});
    endpoints.products().then(setProducts).catch(() => {});
    endpoints.poLastPrices().then(setLastPrices).catch(() => {});
  }, []);

  const productById  = useMemo(() => Object.fromEntries(products.map((p) => [p.id, p])), [products]);
  const supplierOpts: Option[] = useMemo(
    () => suppliers.map((s) => ({ value: s.id, label: dn(s), sublabel: s.code, keywords: dnBoth(s) })), [suppliers, dn, dnBoth]);
  const supplierById = useMemo(() => Object.fromEntries(suppliers.map((s) => [s.id, s])), [suppliers]);
  const productOpts: Option[] = useMemo(
    () => products
      .filter((p) => !supplierId || p.supplierId === supplierId)
      .map((p) => ({
        value: p.id, label: p.fullName || (dn(p) + (p.thicknessMm ? ` (${p.thicknessMm}mm)` : "")), sublabel: p.sku,
        keywords: productKeywords(p, p.supplierId ? supplierById[p.supplierId] : undefined),
      })),
    [products, dn, supplierId, supplierById]);

  const update     = (i: number, patch: Partial<Line>) =>
    setLines((ls) => ls.map((l, idx) => (idx === i ? { ...l, ...patch } : l)));
  const addLine    = () => setLines((ls) => [...ls, { productId: "", qty: "", unitPrice: "", free: false }]);
  // Enter in the last field of the last line (price, or qty when Free) starts a new line
  const enterAddsLine = (e: KeyboardEvent, i: number) => {
    if (e.key !== "Enter" || i !== lines.length - 1) return;
    e.preventDefault();
    if (!e.repeat) addLine();
  };
  const removeLine = (i: number) => setLines((ls) => ls.filter((_, idx) => idx !== i));

  // Enter on a new line's empty product = no more products: drop the blank line, go to Narration
  const finishLines = (i: number) => {
    noteRef.current?.focus();
    const l = lines[i];
    if (!l.qty && !l.unitPrice) removeLine(i);
  };

  const totalQty   = lines.reduce((s, l) => s + (Number(l.qty) || 0), 0);
  const totalValue = lines.reduce((s, l) => s + (l.free ? 0 : (Number(l.qty) * Number(l.unitPrice) || 0)), 0);

  /**
   * First thing missing, in the order of the form: supplier, purchase date, then line by line
   * product -> qty -> unit price. A line left completely empty is skipped (unless it is the only one).
   */
  const problem = useMemo((): Problem => {
    if (!poNo.trim()) return { key: "poNo", text: t("Enter the PO number.") };
    if (!supplierId) return { key: "supplier", text: t("Select a supplier.") };
    if (!orderDate) return { key: "date", text: t("Enter the purchase date.") };
    if (orderDate > today()) return { key: "date", text: t("The purchase date can't be in the future") };
    const used = lines.map((l, i) => ({ l, i })).filter(({ l }) => l.productId || l.qty || l.unitPrice);
    const check = used.length ? used : [{ l: lines[0], i: 0 }];
    for (const { l, i } of check) {
      const row = check.length > 1 || lines.length > 1 ? ` (${t("line")} ${i + 1})` : "";
      if (!l.productId) return { key: `product-${i}`, text: t("Select a product.") + row };
      if (!(Number(l.qty) > 0)) return { key: `qty-${i}`, text: t("Enter the quantity.") + row };
      if ((l.received ?? 0) > 0 && Number(l.qty) < l.received!)
        return { key: `qty-${i}`, text: `${t("Already received")}: ${l.received}. ${t("The quantity can't be less than that.")}` + row };
      if (!l.free && !(Number(l.unitPrice) > 0))
        return { key: `price-${i}`, text: (pricePending ? t("Enter an estimated price (the last purchase price is used when known).") : t("Enter the unit price (or tick Free).")) + row };
    }
    if (editId && !reason.trim()) return { key: "reason", text: t("Write the reason for the change.") };
    return null;
  }, [poNo, supplierId, orderDate, lines, t, editId, reason, pricePending]);

  const check = useStepCheck(problem);
  const bad = check.bad;

  async function submit() {
    setMsg(null);
    if (check.stop()) return;

    const payload = {
      supplierId, note,
      manualPoNo: poNo.trim() || undefined,
      orderDate: orderDate || undefined,
      pricePending,
      lines: lines.filter((l) => l.productId && Number(l.qty) > 0).map((l) => ({
        productId: l.productId, qty: Number(l.qty),
        unitPrice: l.free ? 0 : Number(l.unitPrice), freeProduct: l.free,
      })),
    };
    setBusy(true);
    if (editId) {
      try {
        await endpoints.editPo(editId, {
          supplierId, poNo: poNo.trim(), orderDate, note, reason: reason.trim(), pricePending,
          lines: lines.filter((l) => l.productId && Number(l.qty) > 0).map((l) => ({
            id: l.id ?? null, productId: l.productId, qty: Number(l.qty),
            unitPrice: l.free ? 0 : Number(l.unitPrice), freeProduct: l.free,
          })),
        });
        router.push(`/purchase/orders/${editId}?saved=1`);
      } catch (e: any) { setMsg({ kind: "err", text: e.message }); setBusy(false); }
      return;
    }
    try {
      const po: any = await endpoints.createPo(payload);
      setMsg({ kind: "ok", text: `${t("New purchase order")} ${po.poNo} ✓` });
      setLines([{ productId: "", qty: "", unitPrice: "", free: false }]); setNote(""); setPoNo(""); setPricePending(false); check.reset();
      poNoRef.current?.focus();   // ready for the next order
    } catch (e: any) { setMsg({ kind: "err", text: e.message }); } finally { setBusy(false); }
  }

  return (
    <div>
      <h1 className="page-title mb-5">{editId ? <>{t("Edit purchase order")} <span className="font-mono">{editNo}</span></> : t("New purchase order")}</h1>
      {loadErr && <TopMessage err={loadErr} />}
      {editId && locked && <div className="note mb-4">{t("Goods have arrived on this order. The supplier, the date and the products already received stay as they are.")}</div>}

      <div className="form-grid cols-3 mb-5">
        <div className={`field ${bad("poNo")}`}><label>{t("PO no")} <span className="req">*</span></label>
          <input ref={poNoRef} className="inp" value={poNo} onChange={(e) => setPoNo(e.target.value)}
            placeholder={t("Supplier's PO number")} /></div>
        <div className="field"><label>{t("Purchase date")} <span className="req">*</span></label>
          <DateInput className={`inp ${bad("date")}`} max={today()} value={orderDate} disabled={locked} onChange={(e) => setOrderDate(e.target.value)} /></div>
        <div className={`field ${bad("supplier")}`}>
          <label className="flex items-center justify-between"><span>{t("Supplier")} <span className="req">*</span></span>
            <button type="button" className="text-[12px] font-medium" style={{ color: "var(--brand)" }} onClick={() => setNewSupplier(true)}>+ {t("New supplier")}</button></label>
          <SearchSelect required options={supplierOpts} value={supplierId} disabled={locked}
            onChange={(v) => {
              setSupplierId(v);
              setLines((ls) => ls.map((l) => (l.productId && productById[l.productId]?.supplierId !== v)
                ? { ...l, productId: "" } : l));
            }} placeholder={t("Search…")} /></div>
      </div>

      <label className="flex items-center gap-2 mb-1 cursor-pointer w-fit">
        <input type="checkbox" checked={pricePending} disabled={locked} onChange={(e) => setPricePending(e.target.checked)} />
        <span className="font-medium">{t("Supplier has not given prices")}</span>
      </label>
      <div className="h-4 leading-4 mb-3 text-[12px] muted">
        {pricePending ? t("Prices below are estimates (last purchase price). Enter the real prices later in Supplier bill (prices).") : ""}
      </div>

      <div className="card table-wrap mb-4">
        <table className="tbl">
          <thead><tr>
            <th className="over-inp" style={{ minWidth: 220 }}>{t("Product")}</th>
            <th className="text-center">{t("Free")}</th>
            <th className="num over-inp">{t("Qty")}</th>
            <th className="num over-inp">{pricePending ? t("Estimated price") : t("Unit price")}</th>
            <th className="num">{t("Line total")}</th>
            <th></th>
          </tr></thead>
          <tbody>
            {lines.map((l, i) => {
              return (
                <tr key={i}>
                  <td className="align-top">
                    <div className={bad(`product-${i}`)}>
                      <div className="flex items-center gap-1">
                        <div className="flex-1 min-w-0">
                          <SearchSelect autoOpen={i > 0 && !l.id} required disabled={(l.received ?? 0) > 0} onEnterEmpty={i > 0 ? () => finishLines(i) : undefined}
                            options={productOpts} value={l.productId}
                            onChange={(v) => update(i, {
                              productId: v,
                              unitPrice: l.unitPrice ? l.unitPrice : (lastPrices[v] != null ? String(lastPrices[v]) : l.unitPrice),
                            })} placeholder={t("Search…")} /></div>
                        <button type="button" className="btn-ghost h-8 w-8 px-0 text-base leading-none" title={t("New product")}
                          aria-label={t("New product")} onClick={() => setNewProductLine(i)}>+</button>
                      </div>
                    </div>
                    <div className="h-4 mt-1" />
                  </td>
                  <td className="text-center align-top pt-2">
                    <input type="checkbox" checked={l.free}
                      onChange={(e) => update(i, { free: e.target.checked, unitPrice: e.target.checked ? "" : l.unitPrice })} />
                    <div className="h-4 mt-1" />
                  </td>
                  <td className="text-right align-top">
                    <input className={`inp num ${bad(`qty-${i}`)}`} style={{ width: 80, marginLeft: "auto" }} type="number" min={0}
                      value={l.qty} onChange={(e) => update(i, { qty: e.target.value })}
                      onKeyDown={(e) => { if (l.free) enterAddsLine(e, i); }} />
                    <div className="h-4 leading-4 mt-1 text-[11px] muted whitespace-nowrap">{(l.received ?? 0) > 0 ? `${t("Received")} ${l.received}` : ""}</div>
                  </td>
                  <td className="text-right align-top">
                    <input className={`inp num ${bad(`price-${i}`)}`} style={{ width: 100, marginLeft: "auto" }}
                      type="number" min={0}
                      value={l.free ? "" : l.unitPrice} disabled={l.free}
                      onChange={(e) => update(i, { unitPrice: e.target.value })}
                      onKeyDown={(e) => enterAddsLine(e, i)}
                      placeholder={l.free ? t("Free") : ""} />
                    <div className="h-4 mt-1" />
                  </td>
                  <td className="num align-top">
                    {l.free
                      ? <span className="muted text-sm">{t("Free")}</span>
                      : (Number(l.qty) * Number(l.unitPrice) || 0).toFixed(2)}
                    <div className="h-4 mt-1" />
                  </td>
                  <td className="text-right align-top pt-2">
                    {lines.length > 1 && !((l.received ?? 0) > 0) && (
                      <button className="btn-icon btn-icon-del" title="Remove" onClick={() => removeLine(i)}><TrashIcon /></button>
                    )}
                    <div className="h-4 mt-1" />
                  </td>
                </tr>
              );
            })}
          </tbody>
          <tfoot>
            <tr>
              <td colSpan={2} className="text-right font-medium">{t("Total")}</td>
              <td className="num font-medium over-inp">{totalQty}</td>
              <td></td>
              <td className="num font-medium">{totalValue.toFixed(2)}</td>
              <td></td>
            </tr>
          </tfoot>
        </table>
        <div className="px-4 py-3 border-t border-line flex justify-end">
          <button className="btn-ghost btn-sm" onClick={addLine}>+ {t("Add")}</button>
        </div>
      </div>

      <div className="field mb-5"><label>{t("Narration")}</label>
        <input ref={noteRef} className="inp" value={note} onChange={(e) => setNote(e.target.value)} placeholder={t("optional narration")} /></div>

      {editId && (
        <div className={`field mb-5 ${bad("reason")}`}><label>{t("Reason for the change")} <span className="req">*</span></label>
          <input className="inp" value={reason} onChange={(e) => setReason(e.target.value)} maxLength={255}
            placeholder={t("e.g. supplier changed the price")} /></div>
      )}

      <div className="flex gap-2">
        <button className="btn" onClick={submit} disabled={busy || !!loadErr}>{busy ? "…" : t("Save")}</button>
        {editId && <button className="btn-ghost" onClick={() => router.push(`/purchase/orders/${editId}`)}>{t("Cancel")}</button>}
      </div>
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