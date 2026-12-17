"use client";

import { useEffect, useMemo, useState } from "react";
import Select from "@/components/Select";
import { useI18n } from "@/lib/i18n";
import { endpoints, type DeliveryChallan, type Customer, type ChallanLineView, type UserView, type Warehouse, type Account } from "@/lib/api";
import TopMessage from "@/components/TopMessage";

type LineEdit = { unitPrice: string };

function bandStatus(l: ChallanLineView, edit: LineEdit): "out" | "ok" | "none" {
  const price = Number(edit.unitPrice);
  if (!price) return "none";
  if (l.priceLower == null && l.priceUpper == null) return "none";
  if (l.priceLower != null && price < l.priceLower) return "out";
  if (l.priceUpper != null && price > l.priceUpper) return "out";
  return "ok";
}

export default function ConsolidatePage() {
  const { t, dn } = useI18n();
  const [challans, setChallans]   = useState<DeliveryChallan[]>([]);
  const [customers, setCustomers] = useState<Record<string, Customer>>({});
  const [warehouseById, setWarehouseById] = useState<Record<string, Warehouse>>({});
  const [authorisers, setAuthorisers] = useState<UserView[]>([]);
  const [customerId, setCustomerId]   = useState("");
  const [paymentMode, setPaymentMode] = useState<"CASH" | "BANK" | "CREDIT">("CASH");
  const [banks, setBanks]             = useState<Account[]>([]);
  const [bankLedger, setBankLedger]   = useState("");
  const [overrideBy, setOverrideBy]   = useState("");
  const [discount, setDiscount]       = useState("");
  const [transport, setTransport]     = useState("");
  const [lifting, setLifting]         = useState("");
  const [lines, setLines]             = useState<ChallanLineView[]>([]);
  const [edits, setEdits]             = useState<Record<string, LineEdit>>({});
  const [linesLoading, setLinesLoading] = useState(false);
  const [msg, setMsg]   = useState<{ kind: "ok" | "err"; text: string } | null>(null);
  const [busy, setBusy] = useState(false);

  function loadChallans() {
    endpoints.openChallans().then(setChallans).catch(() => {});
  }
  useEffect(() => {
    loadChallans();
    endpoints.warehouses()
      .then((ws) => setWarehouseById(Object.fromEntries(ws.map((w) => [w.id, w]))))
      .catch(() => {});
    endpoints.customers()
      .then((c) => setCustomers(Object.fromEntries(c.map((x) => [x.id, x]))))
      .catch(() => {});
    endpoints.users()
      .then((u) => setAuthorisers(u.filter((x) => x.active && (x.role === "MANAGER" || x.role === "ADMIN"))))
      .catch(() => {});
    endpoints.chequeBankAccounts().then((b) => { setBanks(b); if (b[0]) setBankLedger(b[0].code); }).catch(() => {});
  }, []);

  async function selectCustomer(cid: string) {
    setCustomerId(cid);
    setLines([]); setEdits({}); setMsg(null);
    if (!cid) return;
    setLinesLoading(true);
    try {
      const ls = await endpoints.openChallanLines(cid);
      setLines(ls);
      const init: Record<string, LineEdit> = {};
      for (const l of ls) init[l.dcLineId] = { unitPrice: String(l.unitPrice) };
      setEdits(init);
    } catch { setLines([]); }
    finally { setLinesLoading(false); }
  }

  function updateEdit(dcLineId: string, patch: Partial<LineEdit>) {
    setEdits((e) => ({ ...e, [dcLineId]: { ...e[dcLineId], ...patch } }));
  }

  const byCustomer = useMemo(() => {
    const m: Record<string, DeliveryChallan[]> = {};
    for (const dc of challans) (m[dc.customerId] ??= []).push(dc);
    return m;
  }, [challans]);

  const grouped = useMemo(() => {
    const m: Record<string, ChallanLineView[]> = {};
    for (const l of lines) (m[l.dcNo] ??= []).push(l);
    return m;
  }, [lines]);

  const anyOut = lines.some((l) => bandStatus(l, edits[l.dcLineId] ?? { unitPrice: String(l.unitPrice) }) === "out");

  const grandGross = lines.reduce((s, l) => {
    const e = edits[l.dcLineId];
    return s + l.qty * Number(e?.unitPrice ?? l.unitPrice);
  }, 0);
  const totalDiscount = Math.min(Number(discount) || 0, grandGross);
  const totalLifting = Number(lifting) || 0;
  const totalTransport = (Number(transport) || 0) + totalLifting;   // both charges
  const netTotal = grandGross - totalDiscount + totalTransport;

  async function submit() {
    setMsg(null);
    if (!customerId) { setMsg({ kind: "err", text: t("Select a customer.") }); return; }
    // out-of-band is a warning only; saves with a placeholder authoriser for the backend audit column
    setBusy(true);
    try {
      const r: any = await endpoints.consolidate({
        customerId, paymentMode,
        cashAccount: paymentMode === "BANK" ? (bankLedger || null) : null,
        creditOverrideBy: overrideBy || null,
        priceOverrideBy:  anyOut ? (overrideBy.trim() || "(not authorised)") : null,
        discountBy:       totalDiscount > 0 ? (overrideBy || null) : null,
        transportAndLifting: totalTransport || null,
        lifting:          totalTransport ? totalLifting : null,
        lineOverrides: lines.map((l) => {
          const lineGross = l.qty * Number(edits[l.dcLineId]?.unitPrice ?? l.unitPrice);
          const lineDisc  = grandGross > 0 ? (lineGross / grandGross) * totalDiscount : 0;
          return {
            dcLineId:    l.dcLineId,
            unitPrice:   Number(edits[l.dcLineId]?.unitPrice ?? l.unitPrice),
            discountAmt: Math.round(lineDisc * 100) / 100,
          };
        }),
      });
      setMsg({ kind: "ok", text: `${t("Invoice")} ${r.soNo} · ${r.challanIds.length} ${t("challan(s)")} · ${t("net")} ${Number(r.totalValue).toFixed(2)}` });
      setCustomerId(""); setLines([]); setEdits({}); setOverrideBy(""); setDiscount(""); setTransport(""); setLifting("");
      loadChallans();
    } catch (e: any) { setMsg({ kind: "err", text: e.message }); }
    finally { setBusy(false); }
  }

  return (
    <div>
      <h1 className="page-title mb-5">{t("Day-end consolidate")}</h1>

      {/* Customer picker */}
      <div className="card overflow-hidden mb-6">
        <div className="px-4 py-2 text-xs font-semibold muted border-b border-[var(--border)] uppercase tracking-wide">
          {t("Open challans by customer")}
        </div>
        <table className="tbl w-full">
          <thead><tr><th></th><th>{t("Customer")}</th><th className="text-right">{t("Open challans")}</th></tr></thead>
          <tbody>
            {Object.keys(byCustomer).length === 0 && (
              <tr><td colSpan={3} className="muted">{t("No open challans.")}</td></tr>
            )}
            {Object.keys(byCustomer).map((cid) => (
              <tr key={cid} className="cursor-pointer" onClick={() => selectCustomer(cid)}
                style={{ background: customerId === cid ? "var(--brand-muted, #e6efe9)" : undefined }}>
                <td><input type="radio" readOnly checked={customerId === cid} /></td>
                <td>
                  {customers[cid] ? dn(customers[cid]) : cid}
                  {customers[cid] && <span className="text-xs muted ml-2">({t(customers[cid].type)})</span>}
                </td>
                <td className="text-right tabular-nums">{byCustomer[cid].length}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>

      {/* Line review form */}
      {customerId && (
        <>
          {linesLoading && <div className="muted text-sm mb-4">{t("Loading lines…")}</div>}

          {!linesLoading && lines.length > 0 && (
            <div className="card overflow-hidden mb-4">
              <div className="px-4 py-2 text-xs font-semibold muted border-b border-[var(--border)] uppercase tracking-wide">
                {t("Review & edit lines before invoicing")}
              </div>
              <div className="overflow-x-auto">
                <table className="tbl w-full">
                  <thead>
                    <tr>
                      <th>{t("Challan")}</th>
                      <th>{t("Product")}</th>
                      <th style={{ width: 130 }}>{t("Warehouse")}</th>
                      <th className="text-right" style={{ width: 70 }}>{t("Qty")}</th>
                      <th className="text-right over-inp" style={{ width: 120 }}>{t("Unit price")}</th>
                      <th className="text-right" style={{ width: 110 }}>{t("Net")}</th>
                    </tr>
                  </thead>
                  <tbody>
                    {Object.entries(grouped).map(([dcNo, dcLines]) =>
                      dcLines.map((l, idx) => {
                        const e = edits[l.dcLineId] ?? { unitPrice: String(l.unitPrice) };
                        const band = bandStatus(l, e);
                        const hasBand = l.priceLower != null || l.priceUpper != null;
                        const gross = l.qty * Number(e.unitPrice);
                        return (
                          <tr key={l.dcLineId}>
                            {idx === 0 && (
                              <td rowSpan={dcLines.length}
                                className="text-xs font-mono font-semibold muted align-top pt-3">
                                {dcNo}
                              </td>
                            )}
                            <td className="align-top">
                              <div className="text-sm">{l.productName}</div>
                              <div className="text-[11px] mt-0.5 h-4 leading-4"
                                style={{ color: band === "out" ? "#b3261e" : "var(--muted)" }}>
                                {hasBand
                                  ? `${t("band")} ${l.priceLower ?? "—"}–${l.priceUpper ?? "—"}${band === "out" ? ` · ${t("out of band")}` : ""}`
                                  : t("no band")}
                              </div>
                            </td>
                            <td className="align-top pt-1 text-sm">
                              {l.warehouseId && warehouseById[l.warehouseId] ? dn(warehouseById[l.warehouseId]) : "—"}
                            </td>
                            <td className="text-right tabular-nums align-top pt-1">{l.qty}</td>
                            <td className="text-right align-top">
                              <input className="inp text-right tabular-nums"
                                style={{ width: 100, marginLeft: "auto", borderColor: band === "out" ? "#b3261e" : undefined }}
                                type="number" min={0} value={e.unitPrice}
                                onChange={(ev) => updateEdit(l.dcLineId, { unitPrice: ev.target.value })} />
                              <div className="h-4 mt-0.5" />
                            </td>
                            <td className="text-right tabular-nums align-top pt-1 font-medium">
                              {gross.toFixed(2)}
                            </td>
                          </tr>
                        );
                      })
                    )}
                  </tbody>
                  <tfoot>
                    <tr>
                      <td colSpan={4} className="text-right text-sm muted">{t("Gross")}</td>
                      <td colSpan={2} className="text-right tabular-nums muted">{grandGross.toFixed(2)}</td>
                    </tr>
                    <tr>
                      <td colSpan={4} className="text-right text-sm muted">{t("Discount")}</td>
                      <td colSpan={2} className="text-right">
                        <input className="inp text-right tabular-nums"
                          style={{ width: 100, marginLeft: "auto" }}
                          type="number" min={0} max={grandGross} placeholder="0"
                          value={discount}
                          onChange={(e) => setDiscount(e.target.value)} />
                      </td>
                    </tr>
                    <tr>
                      <td colSpan={4} className="text-right text-sm muted">{t("Transport charge")}</td>
                      <td colSpan={2} className="text-right">
                        <input className="inp text-right tabular-nums"
                          style={{ width: 100, marginLeft: "auto" }}
                          type="number" min={0} placeholder="0"
                          value={transport}
                          onChange={(e) => setTransport(e.target.value)} />
                      </td>
                    </tr>
                    <tr>
                      <td colSpan={4} className="text-right text-sm muted">{t("Lifting charge")}</td>
                      <td colSpan={2} className="text-right">
                        <input className="inp text-right tabular-nums"
                          style={{ width: 100, marginLeft: "auto" }}
                          type="number" min={0} placeholder="0"
                          value={lifting}
                          onChange={(e) => setLifting(e.target.value)} />
                      </td>
                    </tr>
                    <tr>
                      <td colSpan={4} className="text-right font-semibold">{t("Net total")}</td>
                      <td colSpan={2} className="text-right tabular-nums font-bold text-base" style={{ color: "var(--brand)" }}>
                        {netTotal.toFixed(2)}
                      </td>
                    </tr>
                  </tfoot>
                </table>
              </div>
            </div>
          )}

          {/* Payment + authorisers + submit */}
          <div className="flex flex-wrap items-end gap-4 mb-4">
            <div className="field">
              <label>{t("Payment")}</label>
              <Select className="inp mt-1" value={paymentMode} onChange={(e) => setPaymentMode(e.target.value as "CASH" | "BANK" | "CREDIT")}>
                <option value="CASH">{t("Cash")}</option>
                <option value="BANK">{t("Bank")}</option>
                <option value="CREDIT">{t("Credit (party)")}</option>
              </Select>
            </div>
            {paymentMode === "BANK" && (
              <div className="field">
                <label>{t("Bank ledger")}</label>
                <Select className="inp mt-1" value={bankLedger} onChange={(e) => setBankLedger(e.target.value)}>
                  {banks.map((b) => <option key={b.id} value={b.code}>{dn(b as any)} ({b.code})</option>)}
                </Select>
              </div>
            )}
            {(anyOut || paymentMode === "CREDIT") && (
              <div className="field flex-1" style={{ minWidth: 200 }}>
                <label>{t("Authoriser")} {anyOut ? t("(price out of band)") : t("(credit limit)")}</label>
                <Select className="inp mt-1" value={overrideBy} onChange={(e) => setOverrideBy(e.target.value)}
                  style={{ borderColor: (anyOut || paymentMode === "CREDIT") && !overrideBy ? "#b3261e" : undefined }}>
                  <option value="">{t("Select…")}</option>
                  {authorisers.map((u) => (
                    <option key={u.id} value={u.fullName || u.username}>{u.fullName || u.username} ({t(u.role)})</option>
                  ))}
                </Select>
              </div>
            )}
            <button className="btn" onClick={submit} disabled={busy || linesLoading}>
              {busy ? t("Consolidating…") : t("Consolidate to invoice")}
            </button>
          </div>
        </>
      )}

      <TopMessage msg={msg} />
    </div>
  );
}