"use client";
import { today } from "@/lib/fmt";
import Select from "@/components/Select";
import DateInput from "@/components/DateInput";

import { useEffect, useMemo, useState } from "react";
import { useSearchParams } from "next/navigation";
import { endpoints, fmtDate, type PoView, type Warehouse, type Product, type ReceiptView, type PurchaseOrder, type Supplier } from "@/lib/api";
import { useI18n } from "@/lib/i18n";
import { ReceiveIcon } from "@/components/Icons";
import SearchSelect, { type Option } from "@/components/SearchSelect";
import { productKeywords } from "@/lib/productSearch";
import TopMessage, { type Msg } from "@/components/TopMessage";
import { useStepCheck, type Problem } from "@/lib/useStepCheck";
import { History, ReceiptText } from "lucide-react";

export default function ReceivePage() {
  const { t, dn, dnBoth } = useI18n();
  const searchParams = useSearchParams();
  const [allPosList, setAllPosList] = useState<PurchaseOrder[]>([]);
  const [suppliers, setSuppliers] = useState<Supplier[]>([]);
  const [warehouses, setWarehouses] = useState<Warehouse[]>([]);
  const [products, setProducts] = useState<Product[]>([]);
  const [poId, setPoId] = useState(searchParams.get("poId") ?? "");
  const [warehouseId, setWarehouseId] = useState("");
  const [po, setPo] = useState<PoView | null>(null);
  const [history, setHistory] = useState<ReceiptView[]>([]);
  const [recv, setRecv] = useState<Record<string, string>>({});
  const [recvProduct, setRecvProduct] = useState<Record<string, string>>({});
  const [received, setReceived] = useState<Record<string, boolean>>({});  // per-line received flag
  const [bill, setBill] = useState({ billNo: "", billDate: "", freight: "", freightOnBill: true });
  const [receiptDate, setReceiptDate] = useState(today());   // goods arrived on; an earlier date = late entry
  const [billNow, setBillNow] = useState(true);   // the supplier's bill came with the goods: post it with the receipt
  const [challanNo, setChallanNo] = useState("");   // the supplier's delivery challan no.
  const [msg, setMsg] = useState<Msg>(null);
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    endpoints.allPos()
      .then((r) => setAllPosList([...r].sort((a, b) => (b.createdAt ?? "").localeCompare(a.createdAt ?? "") || b.poNo.localeCompare(a.poNo))))
      .catch(() => {});
    endpoints.warehouses().then(setWarehouses).catch(() => {});
    endpoints.products().then(setProducts).catch(() => {});
    endpoints.suppliers().then(setSuppliers).catch(() => {});
  }, []);

  const supplierById = useMemo(() => Object.fromEntries(suppliers.map((s) => [s.id, s])), [suppliers]);
  // only the PO supplier's own products can arrive on its PO (plus whatever was ordered)
  const productOpts: Option[] = useMemo(() => {
    const ordered = new Set(po?.lines.map((l) => l.productId));
    return products.filter((p) => po && (p.supplierId === po.supplierId || ordered.has(p.id))).map((p) => ({
      value: p.id, label: p.fullName || (dn(p) + (p.thicknessMm ? ` (${p.thicknessMm}mm)` : "")), sublabel: p.sku,
      keywords: productKeywords(p, p.supplierId ? supplierById[p.supplierId] : undefined),
    }));
  }, [products, po, dn, supplierById]);

  function seed(v: PoView) {
    const sq: Record<string, string> = {}, sp: Record<string, string> = {}, sr: Record<string, boolean> = {};
    v.lines.forEach((l) => {
      sq[l.poLineId] = String(l.qtyBalance); sp[l.poLineId] = l.productId; sr[l.poLineId] = l.qtyBalance > 0;
    });
    setRecv(sq); setRecvProduct(sp); setReceived(sr);
    setBill({ billNo: "", billDate: "", freight: "", freightOnBill: true });
    setChallanNo("");
  }
  function loadPo(id: string) {
    if (!id) { setPo(null); setHistory([]); return; }
    endpoints.receiveView(id).then((v) => { setPo(v); seed(v); });
    endpoints.receipts(id).then(setHistory).catch(() => {});
  }
  useEffect(() => { loadPo(poId); }, [poId]);

  const isClosed = po?.status === "CLOSED";
  const pending = !!po?.pricePending;   // supplier has not given prices: estimates now, bill later
  const withBill = billNow && !pending;
  const priceOf = (l: PoView["lines"][number]) => (l.freeProduct ? 0 : l.unitPrice);   // always the order price
  const goodsValue = (po?.lines ?? []).reduce((s, l) => s + (received[l.poLineId] ? Number(recv[l.poLineId] || 0) * priceOf(l) : 0), 0);
  const freight = Number(bill.freight) || 0;
  const money = (n: number) => n.toLocaleString("en-US", { minimumFractionDigits: 2, maximumFractionDigits: 2 });

  const setQty = (id: string, val: string) => setRecv((r) => ({ ...r, [id]: val }));
  const setProd = (id: string, val: string) => setRecvProduct((r) => ({ ...r, [id]: val }));
  const toggle = (id: string, on: boolean, bal: number) => {
    setReceived((r) => ({ ...r, [id]: on }));
    setRecv((r) => ({ ...r, [id]: on ? String(bal) : "0" }));
  };

  // first thing missing, in form order: warehouse, a ticked line with qty, bill no.
  const anyLine = (po?.lines ?? []).some((l) => received[l.poLineId] && Number(recv[l.poLineId] || 0) > 0);
  const problem: Problem =
    !warehouseId ? { key: "warehouse", text: t("Select a warehouse to receive into.") }
    : !challanNo.trim() ? { key: "challan", text: t("Enter the supplier's Challan No.") }
    : !anyLine ? { key: "lines", text: t("Tick at least one line as received with a quantity.") }
    : withBill && !bill.billNo.trim() ? { key: "billNo", text: t("Enter the supplier's bill number, or untick 'bill came with the goods'.") }
    : null;
  const check = useStepCheck(problem);

  async function submit() {
    if (check.stop()) return;
    // only checked ("received") lines with qty > 0 are sent; unchecked = not received
    const lines = (po?.lines ?? [])
      .filter((l) => received[l.poLineId])
      .map((l) => ({
        poLineId: l.poLineId, qtyReceived: Number(recv[l.poLineId] || 0), receivedProductId: recvProduct[l.poLineId] || l.productId,
      }))
      .filter((l) => l.qtyReceived > 0);
    if (lines.length === 0) { setMsg({ kind: "err", text: t("Tick at least one line as received with a quantity.") }); return; }
    if (withBill && !bill.billNo.trim()) { setMsg({ kind: "err", text: t("Enter the supplier's bill number, or untick 'bill came with the goods'.") }); return; }
    setBusy(true); setMsg(null);
    try {
      const grn = await endpoints.receive(poId, {
        warehouseId, lines, receiptDate: receiptDate || undefined,   // blank = today
        billNo: withBill ? bill.billNo.trim() || null : null, billDate: withBill ? bill.billDate || null : null,   // due = bill date + supplier credit days
        supplierChallanNo: challanNo.trim() || null,
        freight: Number(bill.freight) || 0, freightOnBill: bill.freightOnBill,
        vat: 0,
        createBill: withBill,
      });
      setMsg({ kind: "ok", text: `${grn.grnNo} · ` + (pending
        ? t("Goods received at estimated prices. Enter the real prices in Supplier bill (prices) when the bill comes.")
        : withBill
        ? t("Goods received. Stock created, PO balance updated and the supplier bill posted.")
        : t("Goods received. Stock created and PO balance updated. Enter the supplier bill in Accounting when it arrives.")) });
      const v = await endpoints.receiveView(poId); setPo(v); seed(v); setReceiptDate(today());
      endpoints.receipts(poId).then(setHistory);
      endpoints.allPos()
        .then((r) => setAllPosList([...r].sort((a, b) => (b.createdAt ?? "").localeCompare(a.createdAt ?? "") || b.poNo.localeCompare(a.poNo))))
        .catch(() => {});
    } catch (e: any) { setMsg({ kind: "err", text: e.message }); } finally { setBusy(false); }
  }

  return (
    <div>
      <h1 className="page-title mb-1">{t("Receive")}</h1>
      <p className="text-sm muted mb-6">
        {t("Tick the lines the supplier actually delivered. Untick a line if it wasn't received - only ticked lines are taken in. A line can arrive as a different colour/SKU; price and balance stay tied to the invoice.")}
      </p>

      <div className="form-grid cols-4 mb-6">
        <div className="field"><label>{t("Purchase orders")}</label>
          <SearchSelect autoFocus={!poId} required
            options={allPosList.map((p) => {
              const sup = supplierById[p.supplierId];
              return { value: p.id, label: sup ? `${p.poNo} · ${dn(sup)}` : p.poNo, sublabel: p.status, keywords: dnBoth(sup) };
            })}
            value={poId}
            onChange={setPoId}
            placeholder={t("Search…")}
          /></div>
        <div className="field"><label>{t("Receive date")}</label>
          <DateInput className="inp" value={receiptDate} max={today()} disabled={isClosed}
            onChange={(e) => setReceiptDate(e.target.value)} /></div>
        <div className="field"><label>{t("Warehouse")} <span className="req">*</span></label>
          <Select className={`inp ${check.bad("warehouse")}`} value={warehouseId} onChange={(e) => setWarehouseId(e.target.value)} disabled={isClosed}>
            <option value="">—</option>
            {warehouses.map((w) => <option key={w.id} value={w.id}>{dn(w)}</option>)}
          </Select></div>
        <div className="field"><label>{t("Challan No")} <span className="req">*</span></label>
          <input className={`inp ${check.bad("challan")}`} value={challanNo} maxLength={60} disabled={isClosed}
            onChange={(e) => setChallanNo(e.target.value)} placeholder={t("The challan the goods came with")} /></div>
      </div>

      {po && (
        <div className="card table-wrap mb-6">
          <table className="tbl">
            <thead><tr>
              <th className="text-center" style={{ width: 90 }} title={t("Received")}>
                <ReceiveIcon size={16} className="inline-block" />
              </th>
              <th style={{ maxWidth: 180 }}>{t("Product")}</th>
              <th className="over-inp">{t("Receiving")} ↔</th>
              <th className="text-center">{t("Ordered")}</th>
              <th className="text-center">{t("Balance")}</th>
              <th className="text-center">{t("Qty")}</th>
              <th className="text-center">{t("New bal.")}</th>
              <th className="text-right">{pending ? t("Estimated price") : t("PO price")}</th>
              <th className="text-right">{t("Amount")}</th>
            </tr></thead>
            <tbody>
              {po.lines.map((l) => {
                const on = !!received[l.poLineId];
                const r = on ? Number(recv[l.poLineId] || 0) : 0;
                const newBal = l.qtyBalance - r;
                const invalid = on && (r < 0 || r > l.qtyBalance);
                const sub = (recvProduct[l.poLineId] || l.productId) !== l.productId;
                return (
                  <tr key={l.poLineId} style={{ opacity: on ? 1 : 0.45 }}>
                    <td className="text-center">
                      <input type="checkbox" checked={on} disabled={isClosed || l.qtyBalance === 0}
                        onChange={(e) => toggle(l.poLineId, e.target.checked, l.qtyBalance)} /></td>
                    <td style={{ maxWidth: 180 }}>
                      <div className="truncate" title={l.productName}>{l.productName}</div>
                      {sub && <span className="chip bg-amber-50 text-amberwarn">sub</span>}
                    </td>
                    <td>
                      <SearchSelect options={productOpts} value={recvProduct[l.poLineId] || l.productId}
                        onChange={(v) => setProd(l.poLineId, v)} placeholder={t("Search…")} disabled={!on} /></td>
                    <td className="num text-center">{l.qtyOrdered}</td>
                    <td className="num text-center">{l.qtyBalance}</td>
                    <td className="text-center" style={{ verticalAlign: "middle" }}>
                      <input className="inp num text-center" style={{ width: 90, marginLeft: "auto", marginRight: "auto", borderColor: invalid ? "#b45309" : undefined }}
                        type="text" inputMode="numeric" disabled={!on}
                        value={on ? (recv[l.poLineId] ?? "") : "0"}
                        onChange={(e) => setQty(l.poLineId, e.target.value.replace(/[^0-9]/g, ""))} /></td>
                    <td className="num text-center">
                      <div style={{ width: 90, marginLeft: "auto", marginRight: "auto", color: newBal === 0 ? "var(--brand)" : undefined }}>{newBal}</div>
                    </td>
                    <td className="num">{l.freeProduct ? t("Free") : money(l.unitPrice)}</td>
                    <td className="num">{money(r * priceOf(l))}</td>
                  </tr>
                );
              })}
            </tbody>
          </table>
          {!isClosed && (
            <div className="px-4 py-4 border-t border-slate-200">
              <div className="flex flex-wrap items-center justify-between gap-2 mb-3">
                <div className="section-label tone-warn"><ReceiptText size={16} />{t("Supplier bill")}</div>
                {pending
                  ? <span className="chip" style={{ background: "#fff4cc", color: "#8a6100" }}>{t("Price not given")}</span>
                  : <label className="flex items-center gap-1.5 text-[13px]">
                      <input type="checkbox" checked={billNow} onChange={(e) => setBillNow(e.target.checked)} />
                      {t("Supplier bill came with the goods")}
                    </label>}
              </div>
              {pending && <div className="note mb-3">{t("The supplier has not given prices. Goods are taken in at the estimated price; enter the real prices in Supplier bill (prices) when the bill comes.")}</div>}
              <div className="form-grid cols-3">
                {!pending && <>
                <div className="field"><label>{t("Supplier bill no.")}{billNow && <span className="req"> *</span>}</label>
                  <input className={`inp ${check.bad("billNo")}`} value={bill.billNo} onChange={(e) => setBill({ ...bill, billNo: e.target.value })}
                    placeholder={billNow ? "" : t("Can be keyed later")} />
                  <div className="h-4 leading-4 text-[11px] muted">{billNow ? t("Posted as the supplier bill") : t("Bill entered later in Accounting")}</div></div>
                <div className="field"><label>{t("Bill date")}</label>
                  <DateInput className="inp" value={bill.billDate} max={today()}
                    onChange={(e) => setBill({ ...bill, billDate: e.target.value })} /></div>
                </>}
                <div className="field"><label>{t("Freight / carriage")}</label>
                  <input className="inp num" type="text" inputMode="decimal" value={bill.freight}
                    onChange={(e) => setBill({ ...bill, freight: e.target.value.replace(/[^0-9.]/g, "") })} />
                  <div className="h-4 leading-4 text-[11px] muted">{t("Added to the stock cost")}</div></div>
                {freight > 0 && (
                  <div className="field" style={{ gridColumn: "span 2" }}><label>{t("Freight paid")}</label>
                    <Select className="inp" value={bill.freightOnBill ? "BILL" : "CASH"}
                      onChange={(e) => setBill({ ...bill, freightOnBill: e.target.value === "BILL" })}>
                      <option value="BILL">{t("Charged by the supplier on this bill")}</option>
                      <option value="CASH">{t("Paid to the carrier in cash")}</option>
                    </Select></div>
                )}
              </div>
              <div className="flex justify-end gap-6 text-sm mt-2">
                <span className="muted">{t("Goods")}: <b className="num">{money(goodsValue)}</b></span>
                {freight > 0 && <span className="muted">{t("Freight")}: <b className="num">{money(freight)}</b></span>}
                <span>{withBill ? t("Payable to supplier") : t("Goods received, not billed")}: <b className="num">{money(goodsValue + (bill.freightOnBill ? freight : 0))}</b></span>
              </div>
            </div>
          )}
          <div className="flex items-center justify-between px-4 py-3 border-t border-slate-200">
            <span className="text-xs muted">{t("PI")} {po.poNo} · {t(po.status)}</span>
            {!isClosed && (
              <button className="btn inline-flex items-center gap-1.5" onClick={submit} disabled={busy}>
                {busy ? "…" : <><ReceiveIcon /> {t("Receive")}</>}
              </button>
            )}
          </div>
        </div>
      )}

      <TopMessage msg={check.msg ?? msg} />

      {po && (
        <>
          <div className="section-label tone-teal mb-3"><History size={16} />{t("Receipt history")}</div>
          <div className="card table-wrap">
            <table className="tbl">
              <thead><tr><th>{t("Date")}</th><th>GRN</th><th>{t("Challan No")}</th><th>{t("Product")}</th><th>{t("Warehouse")}</th><th className="text-right">{t("Qty")}</th></tr></thead>
              <tbody>
                {history.map((h, i) => (
                  <tr key={i}>
                    <td>{fmtDate(h.receiptDate)}</td>
                    <td className="font-mono text-[13px]">{h.grnNo}</td>
                    <td className="font-mono text-[13px]">{h.supplierChallanNo ?? "—"}</td>
                    <td>{h.productName}</td>
                    <td>{h.warehouseId ? (warehouses.find((w) => w.id === h.warehouseId)?.name ?? "—") : "—"}</td>
                    <td className="num">{h.qtyReceived}</td>
                  </tr>
                ))}
                {history.length === 0 && <tr><td colSpan={6} className="muted text-sm">{t("No receipts yet against this PI.")}</td></tr>}
              </tbody>
            </table>
          </div>
        </>
      )}
    </div>
  );
}
