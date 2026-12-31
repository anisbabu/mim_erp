"use client";
import { useEffect, useMemo, useState } from "react";
import Link from "next/link";
import SearchSelect, { type Option } from "@/components/SearchSelect";
import { endpoints, type GatePass, type Product } from "@/lib/api";
import { useI18n } from "@/lib/i18n";
import { salesListOrder, useProductStock } from "@/lib/productStock";
import IconButton from "@/components/IconButton";

type Row = { productId: string; qty: string; unitPrice: string; discountAmt: string; stock?: number | null };

/**
 * Change product before pickup — shown only to the salesperson of the sale, the person who created it, an accounts officer of the shop, a manager or an admin (the server checks it too).
 * The rows are the full new list for this token; it starts as what is on the token now. Saving cancels the old
 * token and issues a new one from the same warehouse.
 * On the gate page, and in a drawer on Sales orders (soId given: the new token, challan and invoice print from here).
 */
export default function ChangeProducts({ token, g, onDone, soId, onMade }: {
  token: string; g: GatePass; onDone: () => void; soId?: string; onMade?: (dcId: string) => void;
}) {
  const { t, lang } = useI18n();
  const [products, setProducts] = useState<Product[]>([]);
  const [rows, setRows] = useState<Row[]>(() => g.items.map((it) => ({
    productId: it.productId, qty: String(it.qty), unitPrice: String(it.unitPrice ?? ""), discountAmt: String(it.discountAmt ?? 0),
  })));
  const [reason, setReason] = useState("");
  const [err, setErr] = useState("");
  const [busy, setBusy] = useState(false);
  const [made, setMade] = useState<{ dcId: string; tokenNo: string | null; gateToken: string } | null>(null);

  useEffect(() => { endpoints.products().then(setProducts).catch(() => {}); }, []);
  useEffect(() => { rows.forEach((r, i) => { if (r.productId && r.stock === undefined) loadStock(i, r.productId); }); },   // eslint-disable-line react-hooks/exhaustive-deps
    []);

  const stockOf = useProductStock();
  const opts: Option[] = useMemo(() => salesListOrder(products.filter((p) => p.active !== false && !p.service), stockOf).map((p) => ({
    value: p.id, label: (lang === "bn" && p.nameBn) || p.fullName || p.name, sublabel: [stockOf(p).text, p.sku].filter(Boolean).join(" · "),
    ...stockOf(p).option,
    keywords: [p.name, p.nameBn, p.fullName, p.sku].filter(Boolean).join(" "),
  })), [products, lang, stockOf]);

  async function loadStock(i: number, productId: string) {
    try {
      const s = await endpoints.availability(productId);
      const here = s.find((x) => x.warehouseId === g.warehouseId);
      // what is on the old token goes back to this warehouse first, so it can be taken again
      const back = g.items.filter((it) => it.productId === productId).reduce((n, it) => n + Number(it.qty), 0);
      setRows((rs) => rs.map((r, j) => j === i ? { ...r, stock: (here ? Number(here.qty) : 0) + back } : r));
    } catch { /* stock hint only */ }
  }
  function set(i: number, p: Partial<Row>) { setErr(""); setRows((rs) => rs.map((r, j) => j === i ? { ...r, ...p } : r)); }
  function pick(i: number, productId: string) {
    const p = products.find((x) => x.id === productId);
    set(i, { productId, stock: undefined, unitPrice: p?.priceLower != null ? String(p.priceLower) : "", discountAmt: "0" });
    if (productId) loadStock(i, productId);
  }

  async function save() {
    const lines = rows.filter((r) => r.productId);
    if (lines.length === 0) { setErr(t("Add at least one product.")); return; }
    if (lines.some((r) => !(Number(r.qty) > 0))) { setErr(t("Every quantity must be more than zero")); return; }
    if (!reason.trim()) { setErr(t("Write the reason for the change")); return; }
    setBusy(true); setErr("");
    try {
      const res = await endpoints.changeTokenProducts(token, {
        reason: reason.trim(),
        lines: lines.map((r) => ({ productId: r.productId, qty: Number(r.qty), unitPrice: Number(r.unitPrice) || 0, discountAmt: Number(r.discountAmt) || 0 })),
      });
      setMade(res);
      onMade?.(res.dcId);
    } catch (e: any) { setErr(e.message); } finally { setBusy(false); }
  }

  async function open(blob: Promise<Blob>) {
    try { window.open(URL.createObjectURL(await blob), "_blank"); }
    catch (e: any) { setErr(e.message); }
  }
  const docs: [string, (l: "en" | "bn") => Promise<Blob>][] = made && soId ? [
    ["Token", (l) => endpoints.challanTokenBlob(made.dcId, l)],
    ["Challan", (l) => endpoints.orderChallanBlob(soId, l, [made.dcId])],
    ["Invoice", (l) => endpoints.invoiceBlob(soId, l)],
  ] : [];

  if (made) return (
    <div className="card p-5 mt-4 text-center">
      <div className="text-lg font-bold" style={{ color: "#1a7f37" }}>{t("New token made")}: <span className="font-mono">{made.tokenNo}</span></div>
      <div className="text-sm muted mt-1">{t("The old token is cancelled. Give the customer the new token.")}</div>
      {docs.map(([label, get]) => (
        <div key={label} className="flex items-center justify-center gap-2 mt-3">
          <span className="text-sm font-medium" style={{ width: 90, textAlign: "left" }}>{t(label)}</span>
          <IconButton kind="print" title={`${t(label)}: ${t("Print in English")}`} onClick={() => open(get("en"))} />
          <IconButton kind="bangla" title={`${t(label)}: ${t("Print in Bangla")}`} onClick={() => open(get("bn"))} />
        </div>
      ))}
      {soId ? <button className="btn-ghost mt-5" onClick={onDone}>{t("Close")}</button> : <div className="flex gap-2 justify-center mt-4">
        <button className="btn btn-print" onClick={() => open(endpoints.challanTokenBlob(made.dcId, lang))}>{t("Print token")}</button>
        <Link className="btn-ghost" href={`/gate/${made.gateToken}`} onClick={onDone}>{t("Open new token")}</Link>
      </div>}
      {err && <div className="text-[12px] mt-2" style={{ color: "#c01c28" }}>{err}</div>}
    </div>
  );

  return (
    <div className="card p-5 mt-4">
      <div className="section-label">{t("Change product")}</div>
      <div className="text-[12px] muted mb-3">{t("This list becomes the new token, from the same warehouse. The old token will be cancelled.")}</div>
      {rows.map((r, i) => (
        <div key={i} className="mb-3 pb-3" style={{ borderBottom: "1px solid var(--border)" }}>
          <div className="flex gap-2 items-start">
            <div className="flex-1"><SearchSelect options={opts} value={r.productId} onChange={(v) => pick(i, v)} placeholder={t("Product")} /></div>
            <button className="btn-ghost btn-sm" title={t("Remove")} onClick={() => setRows((rs) => rs.filter((_, j) => j !== i))}>×</button>
          </div>
          <div className="grid grid-cols-3 gap-2 mt-2">
            <div className="field"><label>{t("Qty")}</label>
              <input className="inp num" type="number" min="0" step="any" value={r.qty} onChange={(e) => set(i, { qty: e.target.value })} /></div>
            <div className="field"><label>{t("Unit price")}</label>
              <input className="inp num" type="number" min="0" step="0.01" value={r.unitPrice} onChange={(e) => set(i, { unitPrice: e.target.value })} /></div>
            <div className="field"><label>{t("Discount")}</label>
              <input className="inp num" type="number" min="0" step="0.01" value={r.discountAmt} onChange={(e) => set(i, { discountAmt: e.target.value })} /></div>
          </div>
          <div className="h-4 leading-4 text-[11px]" style={r.stock != null && Number(r.qty) > r.stock ? { color: "#c01c28" } : undefined}>
            {r.productId && r.stock != null ? `${t("In this warehouse")}: ${r.stock}` : ""}</div>
        </div>
      ))}
      <button className="text-brand text-sm" onClick={() => setRows((rs) => [...rs, { productId: "", qty: "1", unitPrice: "", discountAmt: "0" }])}>+ {t("Add product")}</button>
      <div className="field mt-3"><label>{t("Reason")} <span className="req">*</span></label>
        <input className="inp" value={reason} placeholder={t("e.g. customer wants 18mm instead of 12mm")} onChange={(e) => { setReason(e.target.value); setErr(""); }} />
        <div className="h-4 leading-4 text-[11px]" style={{ color: "#c01c28" }}>{err}</div></div>
      <div className="flex gap-2 justify-end mt-2">
        <button className="btn-ghost" onClick={onDone}>{t("Cancel")}</button>
        <button className="btn" onClick={save} disabled={busy}>{busy ? "…" : t("Save and make new token")}</button>
      </div>
    </div>
  );
}
