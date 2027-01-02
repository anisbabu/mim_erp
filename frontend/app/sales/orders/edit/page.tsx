"use client";
import { useEffect, useMemo, useState } from "react";
import Link from "next/link";
import { useRouter, useSearchParams } from "next/navigation";
import { endpoints, type Customer, type Product, type SoEditView } from "@/lib/api";
import { useI18n } from "@/lib/i18n";
import TransportRows, { transportSum } from "@/components/TransportRows";
import { useAuth } from "@/lib/auth";
import SearchSelect, { type Option } from "@/components/SearchSelect";
import PageHeader from "@/components/PageHeader";
import TopMessage from "@/components/TopMessage";
import { TrashIcon } from "@/components/Icons";
import { fmtMoney } from "@/lib/fmt";
import { useProductStock } from "@/lib/productStock";

/** One line on the form. id/delivered: a line of the sale (delivered = qty that has already gone out). */
type Line = { id?: string; productId: string; name?: string; qty: string; unitPrice: string; discount: string; delivered: number };

const n = (s: string) => Number(s) || 0;

/**
 * Edit a sale (Manager / Admin): only what has not been delivered changes. Also Cancel (nothing delivered)
 * or Close the rest (partly delivered). Every change needs a reason.
 */
export default function EditSalePage() {
  const { t, dn } = useI18n();
  const { user } = useAuth();
  const router = useRouter();
  const soId = useSearchParams().get("so") ?? "";
  const [view, setView] = useState<SoEditView | null>(null);
  const [customers, setCustomers] = useState<Customer[]>([]);
  const [products, setProducts] = useState<Product[]>([]);
  const [customerId, setCustomerId] = useState("");
  const [lines, setLines] = useState<Line[]>([]);
  const [transport, setTransport] = useState<string[]>([""]);
  const [lifting, setLifting] = useState("");
  const [reason, setReason] = useState("");
  const [busy, setBusy] = useState(false);
  const [msg, setMsg] = useState<{ kind: "ok" | "err"; text: string } | null>(null);
  const [loadErr, setLoadErr] = useState<string | null>(null);
  const [confirm, setConfirm] = useState<"cancel" | "close" | null>(null);

  const allowed = user?.role === "MANAGER" || user?.role === "ADMIN" || user?.role === "ACCOUNTS_OFFICER";

  useEffect(() => {
    if (!soId) return;
    endpoints.soEditView(soId).then((v) => {
      setView(v);
      setCustomerId(v.customerId);
      const tl = Number(v.transportAndLifting ?? 0), lf = v.lifting == null ? 0 : Number(v.lifting);
      setTransport([tl - lf ? String(tl - lf) : ""]); setLifting(lf ? String(lf) : "");
      setLines(v.lines.map((l) => ({ id: l.id, productId: l.productId, name: l.productName, qty: String(l.qty),
        unitPrice: String(l.unitPrice), discount: l.discountAmt ? String(l.discountAmt) : "", delivered: Number(l.delivered) })));
    }).catch((e) => setLoadErr(e?.message || t("Failed to load")));
    endpoints.customers().then(setCustomers).catch(() => {});
    endpoints.products().then(setProducts).catch(() => {});
  }, [soId]); // eslint-disable-line react-hooks/exhaustive-deps

  const customerOpts: Option[] = useMemo(() => customers.map((c) => ({ value: c.id, label: dn(c), sublabel: c.code })), [customers, dn]);
  const stockOf = useProductStock();
  const productOpts: Option[] = useMemo(() => products.filter((p) => !p.service || p.active !== false)
    .map((p) => ({ value: p.id, label: p.fullName || dn(p), ...stockOf(p).option,
      sublabel: [stockOf(p).text, p.sku].filter(Boolean).join(" · ") })), [products, dn, stockOf]);

  const isService = (l: Line) => !!products.find((p) => p.id === l.productId)?.service;   // e.g. Pasting
  const update = (i: number, patch: Partial<Line>) => setLines((ls) => ls.map((l, k) => (k === i ? { ...l, ...patch } : l)));
  const lineTotal = (l: Line) => Math.round(n(l.qty) * n(l.unitPrice) * 100) / 100 - n(l.discount);
  const goods = lines.reduce((s, l) => s + (l.productId ? lineTotal(l) : 0), 0);
  const total = goods + transportSum(transport) + n(lifting);
  const anyDelivered = lines.some((l) => l.delivered > 0);

  /** First thing wrong, in the order of the form. */
  function problem(): string | null {
    const used = lines.filter((l) => l.productId || l.qty);
    if (used.length === 0) return t("Add at least one product.");
    for (const [i, l] of used.entries()) {
      const row = ` (${t("line")} ${i + 1})`;
      if (!l.productId) return t("Select a product.") + row;
      if (!(n(l.qty) > 0)) return t("Enter the quantity.") + row;
      if (l.delivered > 0 && n(l.qty) < l.delivered)
        return `${t("Already delivered")}: ${l.delivered}. ${t("The quantity can't be less than that.")}` + row;
      if (isService(l) && !(n(l.unitPrice) > 0)) return t("Enter the unit price.") + row;
      if (n(l.discount) > n(l.qty) * n(l.unitPrice)) return t("The discount can't be more than the total.") + row;
    }
    if (used.every(isService)) return t("Add a product. Pasting can't be sold alone.");
    if (!reason.trim()) return t("Write the reason for the change.");
    return null;
  }

  async function save() {
    const p = problem();
    if (p) { setMsg({ kind: "err", text: p }); return; }
    setBusy(true); setMsg(null);
    const me = user?.fullName || user?.username || null;   // a manager / admin editing authorises what they type; for an accounts officer the server keeps the credit limit
    try {
      await endpoints.editSo(soId, {
        customerId, reason: reason.trim(), priceOverrideBy: me, creditOverrideBy: me,
        transportAndLifting: transportSum(transport) + n(lifting), lifting: transportSum(transport) + n(lifting) ? n(lifting) : null,
        lines: lines.filter((l) => l.productId && n(l.qty) > 0).map((l) => ({
          id: l.id ?? null, productId: l.productId, qty: n(l.qty), unitPrice: n(l.unitPrice), discountAmt: n(l.discount) || null,
        })),
      });
      router.push("/sales/orders?saved=1");
    } catch (e: any) { setMsg({ kind: "err", text: e.message }); setBusy(false); }
  }

  async function finish(kind: "cancel" | "close") {
    if (!reason.trim()) { setMsg({ kind: "err", text: t("Write the reason for the change.") }); return; }
    setBusy(true); setMsg(null);
    try {
      if (kind === "cancel") await endpoints.cancelSo(soId, reason.trim());
      else await endpoints.closeSo(soId, reason.trim());
      router.push(`/sales/orders?${kind === "cancel" ? "cancelled" : "closed"}=1`);
    } catch (e: any) { setMsg({ kind: "err", text: e.message }); setBusy(false); setConfirm(null); }
  }

  if (!allowed) return <TopMessage err={t("Only a manager, an admin or an accounts officer can change a sale.")} />;
  if (loadErr) return <div><TopMessage err={loadErr} /><Link className="btn-ghost btn-sm" href="/sales/orders">{t("← Back")}</Link></div>;
  if (!view) return <div className="muted">{t("Loading…")}</div>;
  if (!view.editable) return (
    <div>
      <TopMessage err={view.status === "CANCELLED" ? t("This sale is cancelled.")
        : t("Everything on this sale has been delivered. Use a sales return instead.")} />
      <Link className="btn-ghost btn-sm" href="/sales/orders">{t("← Back")}</Link>
    </div>
  );

  return (
    <div>
      <PageHeader crumbs={["Sales"]} title={`${t("Edit sale")} ${view.soNo}`}
        subtitle={t("Only what has not been delivered can change. Delivered goods stay as they are.")} />

      {anyDelivered && <div className="note mb-4">{t("Goods have gone out on this sale. The customer, and the product and price of what went out, stay as they are.")}</div>}
      {view.paymentMode !== "CREDIT" && <div className="note mb-4">{t("Cash sale: the money already taken does not change. If the new total is lower, the difference stays on the customer's account; if higher, take the rest with a money receipt.")}</div>}

      <div className="form-grid cols-3 mb-5">
        <div className="field"><label>{t("Customer")} <span className="req">*</span></label>
          <SearchSelect options={customerOpts} value={customerId} onChange={setCustomerId} disabled={anyDelivered} placeholder={t("Search…")} /></div>
        <div className="field"><label>{t("Payment")}</label>
          <div className="inp" style={{ background: "transparent" }}>{t(view.paymentMode === "CREDIT" ? "Credit (party)" : view.paymentMode === "BANK" ? "Bank" : "Cash")}</div></div>
      </div>

      <div className="card table-wrap mb-4">
        <table className="tbl">
          <thead><tr>
            <th className="over-inp" style={{ minWidth: 260 }}>{t("Product")}</th>
            <th className="num">{t("Delivered")}</th>
            <th className="num over-inp">{t("Qty")}</th>
            <th className="num over-inp">{t("Unit price")}</th>
            <th className="num over-inp">{t("Discount")}</th>
            <th className="num">{t("Line total")}</th>
            <th />
          </tr></thead>
          <tbody>
            {lines.map((l, i) => {
              const fixed = l.delivered > 0;
              return (
                <tr key={l.id ?? `new-${i}`}>
                  <td style={{ verticalAlign: "top" }}>
                    {fixed || (l.id && !productOpts.some((o) => o.value === l.productId))
                      ? <div className="pt-1.5">{l.name}</div>
                      : <SearchSelect options={productOpts} value={l.productId} autoOpen={!l.id}
                          onChange={(v) => update(i, { productId: v, name: products.find((p) => p.id === v)?.fullName })} placeholder={t("Search…")} />}
                  </td>
                  <td className="num" style={{ verticalAlign: "top" }}><div className="pt-1.5">{l.delivered || "—"}</div></td>
                  <td className="text-right" style={{ verticalAlign: "top" }}>
                    <input className="inp num" style={{ width: 80, marginLeft: "auto" }} type="number" min={l.delivered}
                      value={l.qty} onChange={(e) => update(i, { qty: e.target.value })} />
                    <div className="h-4 leading-4 mt-1 text-[11px] muted whitespace-nowrap">{fixed ? `${t("To deliver")} ${Math.max(0, n(l.qty) - l.delivered)}` : ""}</div>
                  </td>
                  <td className="text-right" style={{ verticalAlign: "top" }}>
                    <input className="inp num" style={{ width: 100, marginLeft: "auto" }} type="number" min={0} disabled={fixed}
                      value={l.unitPrice} onChange={(e) => update(i, { unitPrice: e.target.value })} />
                  </td>
                  <td className="text-right" style={{ verticalAlign: "top" }}>
                    <input className="inp num" style={{ width: 90, marginLeft: "auto" }} type="number" min={0} disabled={fixed}
                      value={l.discount} onChange={(e) => update(i, { discount: e.target.value })} />
                  </td>
                  <td className="num" style={{ verticalAlign: "top" }}><div className="pt-1.5">{fmtMoney(lineTotal(l))}</div></td>
                  <td className="text-right" style={{ verticalAlign: "top" }}>
                    {!fixed && lines.length > 1 && (
                      <button className="btn-icon btn-icon-del" title={t("Remove")} onClick={() => setLines((ls) => ls.filter((_, k) => k !== i))}><TrashIcon /></button>
                    )}
                  </td>
                </tr>
              );
            })}
          </tbody>
          <tfoot>
            <tr><td colSpan={5} className="text-right" style={{ verticalAlign: "top" }}>{t("Transport charge")}</td>
              <td className="text-right"><TransportRows rows={transport} onChange={setTransport} width={100} /></td><td /></tr>
            <tr><td colSpan={5} className="text-right">{t("Lifting charge")}</td>
              <td className="text-right"><input className="inp num" style={{ width: 100, marginLeft: "auto" }} type="number" min={0}
                value={lifting} onChange={(e) => setLifting(e.target.value)} /></td><td /></tr>
            <tr><td colSpan={5} className="text-right font-medium">{t("Net total")}</td>
              <td className="num font-medium">{fmtMoney(total)}</td><td /></tr>
          </tfoot>
        </table>
        <div className="px-4 py-3 border-t border-line flex justify-end">
          <button className="btn-ghost btn-sm" onClick={() => setLines((ls) => [...ls, { productId: "", qty: "", unitPrice: "", discount: "", delivered: 0 }])}>+ {t("Add")}</button>
        </div>
      </div>

      <div className="field mb-5"><label>{t("Reason for the change")} <span className="req">*</span></label>
        <input className="inp" value={reason} maxLength={255} onChange={(e) => setReason(e.target.value)} placeholder={t("e.g. customer wants 2 fewer")} /></div>

      <div className="flex flex-wrap items-center gap-2">
        <button className="btn" onClick={save} disabled={busy}>{busy ? "…" : t("Save")}</button>
        <Link className="btn-ghost" href="/sales/orders">{t("Back")}</Link>
        <span className="flex-1" />
        {!anyDelivered && <button className="btn btn-danger" disabled={busy} onClick={() => setConfirm("cancel")}>{t("Cancel sale")}</button>}
        {anyDelivered && <button className="btn btn-danger" disabled={busy} onClick={() => setConfirm("close")}>{t("Close the rest")}</button>}
      </div>

      {confirm && (
        <div className="card p-4 mt-4" style={{ maxWidth: 620 }}>
          <div className="text-sm mb-3">{confirm === "cancel"
            ? t("The sale will be cancelled and everything it put in the accounts is reversed. Money taken on a cash sale goes back to the customer.")
            : t("What has not been delivered will never go. What went out stays as it is. On a cash sale the money for the rest stays on the customer's account.")}</div>
          <div className="flex gap-2">
            <button className="btn btn-danger" disabled={busy} onClick={() => finish(confirm)}>{busy ? "…" : confirm === "cancel" ? t("Yes, cancel the sale") : t("Yes, close the rest")}</button>
            <button className="btn-ghost" onClick={() => setConfirm(null)}>{t("Back")}</button>
          </div>
        </div>
      )}
      <TopMessage msg={msg} />
    </div>
  );
}
