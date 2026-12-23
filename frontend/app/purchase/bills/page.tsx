"use client";
import { Fragment, useEffect, useMemo, useState } from "react";
import DateInput from "@/components/DateInput";
import PageHeader from "@/components/PageHeader";
import SearchSelect, { type Option } from "@/components/SearchSelect";
import TopMessage from "@/components/TopMessage";
import { endpoints, fmtDate, type UnbilledGrn, type UnbilledGrnLine } from "@/lib/api";
import { fmtMoney, today } from "@/lib/fmt";
import { useI18n } from "@/lib/i18n";
import { useStepCheck, type Problem } from "@/lib/useStepCheck";

const r2 = (n: number) => Math.round(n * 100) / 100;
const AMBER = { background: "#fff4cc", color: "#8a6100" };

/**
 * Supplier bill with a price for every line: for goods received at an estimated price (the supplier gave a
 * challan, no prices) and for any receipt whose bill prices differ. The real price fixes the stock cost; what was
 * already sold gets the real cost too. One bill covers receipts of one purchase invoice.
 */
export default function SupplierBillPricesPage() {
  const { t, lang } = useI18n();
  const [grns, setGrns] = useState<UnbilledGrn[]>([]);
  const [lines, setLines] = useState<UnbilledGrnLine[]>([]);
  const [supplierId, setSupplierId] = useState("");
  const [picked, setPicked] = useState<Set<string>>(new Set());      // grn ids on this bill
  const [price, setPrice] = useState<Record<string, string>>({});   // grn line id -> bill price
  const [invoice, setInvoice] = useState("");
  const [billDate, setBillDate] = useState(today());
  const [note, setNote] = useState("");
  const [err, setErr] = useState("");
  const [ok, setOk] = useState("");
  const [busy, setBusy] = useState(false);
  // opened from the list with ?po=: the supplier is filled in, so its list stays closed
  const [fromList] = useState(() => typeof window !== "undefined" && new URLSearchParams(window.location.search).has("po"));

  const loadGrns = () => endpoints.unbilledGrns().then((rows) => {
    setGrns(rows);
    const po = new URLSearchParams(window.location.search).get("po");
    const g = po ? rows.find((r) => r.po_id === po) : undefined;
    if (g && !supplierId) pickSupplier(g.supplier_id, rows.filter((r) => r.po_id === po).map((r) => r.grn_id));
  }).catch((e) => setErr(e.message));
  useEffect(() => { loadGrns(); }, []);   // eslint-disable-line react-hooks/exhaustive-deps

  function pickSupplier(id: string, grnIds: string[] = []) {
    setSupplierId(id); setPicked(new Set(grnIds)); setErr(""); setLines([]); setPrice({});
    if (id) endpoints.unbilledGrnLines(id).then((ls) => {
      setLines(ls);
      setPrice(Object.fromEntries(ls.map((l) => [l.grn_line_id, l.free ? "" : String(Number(l.unit_price))])));
    }).catch((e) => setErr(e.message));
  }

  const sname = (g: UnbilledGrn) => (lang === "bn" && g.supplier_name_bn) || g.supplier_name;
  const supplierOpts: Option[] = useMemo(() => {
    const seen = new Map<string, Option & { pending: boolean }>();
    for (const g of grns) {
      const o = seen.get(g.supplier_id);
      if (o) { o.pending ||= !!g.price_pending; continue; }
      seen.set(g.supplier_id, { value: g.supplier_id, label: sname(g), sublabel: g.supplier_code, pending: !!g.price_pending,
        keywords: [g.supplier_name, g.supplier_name_bn].filter(Boolean).join(" ") });
    }
    return Array.from(seen.values()).map((o) => ({ ...o, sublabel: o.pending ? `${o.sublabel} · ${t("Price not given")}` : o.sublabel }));
  }, [grns, lang, t]);   // eslint-disable-line react-hooks/exhaustive-deps

  const mine = grns.filter((g) => g.supplier_id === supplierId);
  const byPo = useMemo(() => {
    const m = new Map<string, UnbilledGrn[]>();
    for (const g of mine) m.set(g.po_no, [...(m.get(g.po_no) ?? []), g]);
    return Array.from(m.entries());
  }, [mine]);
  const linesOf = (grnId: string) => lines.filter((l) => l.grn_line_id && l.grn_id === grnId);
  const pickedPo = mine.find((g) => picked.has(g.grn_id))?.po_id;

  function toggle(g: UnbilledGrn) {
    setErr(""); setOk("");
    setPicked((p) => {
      const n = new Set(pickedPo && pickedPo !== g.po_id ? [] : Array.from(p));   // one bill = one purchase invoice
      if (n.has(g.grn_id)) n.delete(g.grn_id); else n.add(g.grn_id);
      return n;
    });
  }

  // bill amount of a receipt = its value + (bill price - estimate) x qty on each line
  const amountOf = (g: UnbilledGrn) => r2(Number(g.to_bill) + linesOf(g.grn_id).reduce((s, l) =>
    s + (l.free ? 0 : ((Number(price[l.grn_line_id]) || 0) - Number(l.unit_price)) * Number(l.qty_received)), 0));
  const onBill = mine.filter((g) => picked.has(g.grn_id));
  const received = r2(onBill.reduce((s, g) => s + Number(g.to_bill), 0));
  const billed = r2(onBill.reduce((s, g) => s + amountOf(g), 0));
  const variance = r2(billed - received);

  const badLine = onBill.flatMap((g) => linesOf(g.grn_id)).find((l) => !l.free && !(Number(price[l.grn_line_id]) > 0));
  const problem: Problem =
    !supplierId ? { key: "supplier", text: t("Pick a supplier") }
    : onBill.length === 0 ? { key: "grn", text: t("Pick at least one goods receipt to bill") }
    : !invoice.trim() ? { key: "invoice", text: t("Enter the supplier's bill number") }
    : badLine ? { key: `price-${badLine.grn_line_id}`, text: `${t("Enter the bill price of")} ${badLine.product_name}` }
    : null;
  const check = useStepCheck(problem);

  async function save() {
    if (check.stop()) return;
    setBusy(true); setErr(""); setOk("");
    try {
      const r = await endpoints.createSupplierBill({
        supplierInvoiceNo: invoice.trim(), billDate: billDate || null, note: note.trim() || null,
        lines: onBill.map((g) => ({ grnId: g.grn_id, prices: linesOf(g.grn_id).filter((l) => !l.free)
          .map((l) => ({ grnLineId: l.grn_line_id, price: Number(price[l.grn_line_id]) })) })),
      });
      setOk(`${t("Bill posted")} ${r.billNo} · ${fmtMoney(r.total)}`);
      setInvoice(""); setNote(""); check.reset();
      await loadGrns();
      pickSupplier(supplierId);
    } catch (e: any) { setErr(e.message); } finally { setBusy(false); }
  }

  return (
    <div>
      <PageHeader crumbs={["Purchase"]} title={t("Supplier bill (prices)")}
        subtitle={t("Enter the supplier's bill with the real price of each line. Goods taken in at an estimated price get their real cost.")}
        actions={<button className="btn" onClick={save} disabled={busy}>{busy ? "…" : t("Post bill")}</button>} />

      <form className="card p-5 mb-4" onSubmit={(e) => { e.preventDefault(); save(); }}>
        <div className="form-grid">
          <div className={`field ${check.bad("supplier")}`} style={{ gridColumn: "span 2" }}><label>{t("Supplier")} <span className="req">*</span></label>
            <SearchSelect autoOpen={!fromList} required options={supplierOpts} value={supplierId} onChange={(v) => pickSupplier(v)}
              placeholder={t("Suppliers with goods not billed…")} />
            <div className="h-4 leading-4 text-[11px] muted">{supplierId ? `${mine.length} ${t("receipts not billed")}` : ""}</div></div>
          <div className="field"><label>{t("Supplier invoice no.")} <span className="req">*</span></label>
            <input className={`inp ${check.bad("invoice")}`} value={invoice} onChange={(e) => setInvoice(e.target.value)} />
            <div className="h-4 leading-4" /></div>
          <div className="field"><label>{t("Bill date")}</label>
            <DateInput className="inp" max={today()} value={billDate} onChange={(e) => setBillDate(e.target.value)} />
            <div className="h-4 leading-4" /></div>
        </div>
        <div className="field mt-3"><label>{t("Narration")}</label>
          <input className="inp" value={note} onChange={(e) => setNote(e.target.value)} />
          <div className="h-4 leading-4" /></div>
        <button type="submit" hidden />
      </form>

      <TopMessage msg={check.msg ?? (ok ? { kind: "ok", text: ok } : null)} err={check.msg ? null : err} />

      {supplierId && (
        <div className="card table-wrap mb-4">
          <table className="tbl">
            <thead><tr>
              <th style={{ width: 36 }} />
              <th style={{ textAlign: "left" }}>{t("Goods receipt")} / {t("Product")}</th>
              <th style={{ textAlign: "left" }}>{t("Supplier challan no.")}</th>
              <th style={{ textAlign: "right" }}>{t("Qty")}</th>
              <th style={{ textAlign: "right" }}>{t("Estimated price")}</th>
              <th style={{ textAlign: "right" }}>{t("Bill price")}</th>
              <th style={{ textAlign: "right" }}>{t("Amount")}</th>
            </tr></thead>
            <tbody>
              {byPo.map(([po, list]) => (
                <Fragment key={po}>
                  <tr><td colSpan={7} className="font-mono text-[12px] muted" style={{ background: "var(--bg)" }}>{t("Purchase Invoice")} {po}</td></tr>
                  {list.map((g) => {
                    const on = picked.has(g.grn_id);
                    return (
                      <Fragment key={g.grn_id}>
                        <tr>
                          <td><input type="checkbox" checked={on} onChange={() => toggle(g)} /></td>
                          <td className="font-mono text-[13px]">{g.grn_no} <span className="muted">· {fmtDate(g.receipt_date)}</span>
                            {g.price_pending && <span className="chip ml-2" style={AMBER}>{t("Price not given")}</span>}</td>
                          <td className="font-mono text-[13px]">{g.supplier_challan_no ?? "—"}</td>
                          <td /><td />
                          <td />
                          <td className="num font-medium">{on ? fmtMoney(amountOf(g)) : fmtMoney(g.to_bill)}</td>
                        </tr>
                        {on && linesOf(g.grn_id).map((l) => {
                          const changed = !l.free && Number(price[l.grn_line_id]) !== Number(l.unit_price);
                          return (
                            <tr key={l.grn_line_id} style={l.price_pending ? { background: "var(--tbl-stripe, #fffbea)" } : undefined}>
                              <td />
                              <td className="pl-6">{(lang === "bn" && l.product_name_bn) || l.product_name}
                                {l.sku && <span className="text-[12px] muted ml-2">{l.sku}</span>}</td>
                              <td />
                              <td className="num">{Number(l.qty_received)}</td>
                              <td className="num">{l.free ? t("Free") : fmtMoney(l.unit_price)}</td>
                              <td className="num">
                                {l.free ? "—" : (
                                  <input className={`inp num ${check.bad(`price-${l.grn_line_id}`)}`} style={{ width: 110, marginLeft: "auto" }}
                                    type="number" step="0.01" min="0" disabled={Number(l.qty_returned) > 0}
                                    title={Number(l.qty_returned) > 0 ? t("Some went back to the supplier, so the price stays") : undefined}
                                    value={price[l.grn_line_id] ?? ""} onChange={(e) => setPrice({ ...price, [l.grn_line_id]: e.target.value })} />
                                )}
                              </td>
                              <td className="num" style={changed ? { color: "#b45309" } : undefined}>
                                {l.free ? "—" : fmtMoney(r2((Number(price[l.grn_line_id]) || 0) * Number(l.qty_received)))}</td>
                            </tr>
                          );
                        })}
                      </Fragment>
                    );
                  })}
                </Fragment>
              ))}
              {mine.length === 0 && <tr><td colSpan={7} className="muted text-sm" style={{ padding: 20 }}>{t("Nothing left to bill for this supplier.")}</td></tr>}
            </tbody>
            {onBill.length > 0 && (
              <tfoot>
                <tr>
                  <td colSpan={6} className="text-right font-medium">{t("Value received")} {fmtMoney(received)} · {t("Bill total")}</td>
                  <td className="num font-medium">{fmtMoney(billed)}</td>
                </tr>
                {variance !== 0 && (
                  <tr><td colSpan={7} className="text-right text-[12px]" style={{ color: "#b45309" }}>
                    {t("Price difference")} {variance > 0 ? "+" : ""}{fmtMoney(variance)} — {t("stock still on hand gets the real cost; what was already sold goes to cost of goods sold")}
                  </td></tr>
                )}
              </tfoot>
            )}
          </table>
        </div>
      )}
      <p className="text-[12px] muted">{t("One bill covers receipts of one purchase invoice. Freight on the bill is already in the value received.")}</p>
    </div>
  );
}
