"use client";
import DateInput from "@/components/DateInput";
import Select from "@/components/Select";
import { useEffect, useMemo, useState } from "react";
import { useI18n } from "@/lib/i18n";
import PageHeader from "@/components/PageHeader";
import SearchSelect, { type Option } from "@/components/SearchSelect";
import { savePdf } from "@/components/reports/ReportKit";
import { today } from "@/lib/fmt";
import {
  endpoints, fmtDate, type Account, type Customer, type Returnable, type SalesOrder, type SalesReturnRow,
} from "@/lib/api";
import TopMessage from "@/components/TopMessage";
import { nextField } from "@/lib/enterNav";
import { useStepCheck, type Problem } from "@/lib/useStepCheck";
import { History, Printer, ScrollText, Undo2 } from "lucide-react";

const money = (n: number) => Number(n).toLocaleString("en-US", { minimumFractionDigits: 2, maximumFractionDigits: 2 });
const DELIVERED = ["DELIVERED", "PARTIALLY_DELIVERED", "INVOICED", "CLOSED"];

export default function SalesReturnsPage() {
  const { t, dn, dnBoth, lang } = useI18n();
  const [rows, setRows] = useState<SalesReturnRow[]>([]);
  const [orders, setOrders] = useState<SalesOrder[]>([]);
  const [customers, setCustomers] = useState<Record<string, Customer>>({});
  const [q, setQ] = useState("");
  const [open, setOpen] = useState(false);

  const [soId, setSoId] = useState("");
  const [data, setData] = useState<Returnable | null>(null);
  const [qty, setQty] = useState<Record<string, string>>({});
  const [reason, setReason] = useState("");
  const [settlement, setSettlement] = useState<"CREDIT_NOTE" | "CASH_REFUND">("CREDIT_NOTE");
  const [returnDate, setReturnDate] = useState(today());
  const [refundFrom, setRefundFrom] = useState("1000");
  const [banks, setBanks] = useState<Account[]>([]);
  const [msg, setMsg] = useState<{ kind: "ok" | "err"; text: string; id?: string } | null>(null);
  const [busy, setBusy] = useState(false);

  const loadList = () => endpoints.salesReturns().then(setRows).catch(() => setRows([]));
  useEffect(() => {
    loadList();
    endpoints.salesOrders().then(setOrders).catch(() => {});
    endpoints.customers().then((c) => setCustomers(Object.fromEntries(c.map((x) => [x.id, x])))).catch(() => {});
    endpoints.chequeBankAccounts().then(setBanks).catch(() => {});
  }, []);

  const orderOpts: Option[] = useMemo(
    () => orders.filter((o) => DELIVERED.includes(o.status)).map((o) => ({
      value: o.id, label: `${o.soNo} · ${customers[o.customerId] ? dn(customers[o.customerId]) : ""}`,
      sublabel: fmtDate(o.orderDate), keywords: dnBoth(customers[o.customerId]),
    })), [orders, customers, dn, dnBoth]);

  useEffect(() => {
    setData(null); setQty({}); setMsg(null);
    if (!soId) return;
    endpoints.returnable(soId).then((r) => {
      setData(r);
      setSettlement(r.order.payment_mode === "CASH" ? "CASH_REFUND" : "CREDIT_NOTE");
    }).catch((e) => setMsg({ kind: "err", text: e.message }));
  }, [soId]);

  const total = (data?.lines ?? []).reduce((s, l) => s + (Number(qty[l.dc_line_id]) || 0) * l.net_unit_price, 0);
  const cash = data?.order.payment_mode === "CASH";

  // first thing missing: a return qty, then the reason
  const firstQtyLine = (data?.lines.find((l) => l.qty_available > 0) ?? data?.lines[0])?.dc_line_id;
  const problem: Problem = !data ? null
    : !data.lines.some((l) => Number(qty[l.dc_line_id]) > 0) ? { key: `qty-${firstQtyLine}`, text: t("Enter a return quantity for at least one line.") }
    : !reason.trim() ? { key: "reason", text: t("Give the reason for the return.") }
    : null;
  const check = useStepCheck(problem);

  // the lines have arrived and the cursor still waits on the picker: go to the first return qty
  useEffect(() => {
    const el = document.activeElement;
    if (data && el instanceof HTMLButtonElement && el.classList.contains("inp")) nextField(el, false);
  }, [data]);

  async function submit() {
    if (!data) return;
    setMsg(null);
    if (check.stop()) return;
    const lines = data.lines.filter((l) => Number(qty[l.dc_line_id]) > 0)
      .map((l) => ({ dcLineId: l.dc_line_id, qty: Number(qty[l.dc_line_id]) }));
    setBusy(true);
    try {
      const r = await endpoints.createSalesReturn({
        soId, reason: reason.trim(), settlement, lines, returnDate,
        refundAccount: settlement === "CASH_REFUND" ? refundFrom : null,
      });
      setMsg({ kind: "ok", id: r.id, text: `${r.creditNoteNo ?? r.returnNo} ${t("recorded.")}` });
      setReason(""); setQty({});
      endpoints.returnable(soId).then(setData).catch(() => {});
      loadList();
    } catch (e: any) { setMsg({ kind: "err", text: e.message }); } finally { setBusy(false); }
  }

  const shown = useMemo(() => {
    const s = q.trim().toLowerCase();
    if (!s) return rows;
    return rows.filter((r) => [r.return_no, r.credit_note_no, r.so_no, r.customer_code, r.customer_name, r.reason]
      .filter(Boolean).some((v) => String(v).toLowerCase().includes(s)));
  }, [rows, q]);

  const pdf = (id: string, no: string) =>
    savePdf(() => endpoints.creditNotePdf(id, lang), `${no}${lang === "bn" ? "-bn" : ""}.pdf`, (m) => setMsg({ kind: "err", text: m }));
  const pname = (l: { product_name: string; product_name_bn?: string }) => (lang === "bn" && l.product_name_bn ? l.product_name_bn : l.product_name);

  return (
    <div>
      <PageHeader crumbs={["Sales", "Transactions"]} title={t("Sales returns & credit notes")}
        subtitle={t("Take goods back from a delivered order. Stock returns to its original cost layer and the sale is reversed.")}
        actions={<button autoFocus className="btn" onClick={() => setOpen((v) => !v)}>{open ? t("Close") : t("New return")}</button>} />

      {open && (
        <div className="card p-5 mb-6">
          <div className="section-label tone-warn mb-3"><Undo2 size={16} />{t("New return")}</div>
          <div className="form-grid cols-4">
            <div className="field" style={{ gridColumn: "span 2" }}>
              <label>{t("Sales order")} <span className="req">*</span></label>
              <SearchSelect autoOpen required enterNext={false} options={orderOpts} value={soId} onChange={setSoId} placeholder={t("Select…")} />
            </div>
            {data && (
              <div className="field" style={{ gridColumn: "span 2" }}>
                <label>{t("Customer")}</label>
                <div className="inp" style={{ display: "flex", alignItems: "center", gap: 8 }}>
                  {lang === "bn" && data.order.customer_name_bn ? data.order.customer_name_bn : data.order.customer_name}
                  <span className="chip bg-slate-100 text-slate-500">{data.order.customer_code}</span>
                  <span className="chip bg-slate-100 text-slate-600">{cash ? t("Cash sale") : t("Credit sale")}</span>
                </div>
              </div>
            )}
          </div>

          {data && (
            <>
              <div className="card table-wrap mt-4">
                <table className="tbl" style={{ minWidth: 820 }}>
                  <thead><tr>
                    <th style={{ textAlign: "left" }}>{t("Product")}</th>
                    <th style={{ textAlign: "left" }}>{t("Challan")}</th>
                    <th style={{ textAlign: "right" }}>{t("Delivered")}</th>
                    <th style={{ textAlign: "right" }}>{t("Returned")}</th>
                    <th style={{ textAlign: "right" }}>{t("Available")}</th>
                    <th style={{ textAlign: "right" }}>{t("Unit price")}</th>
                    <th className="num over-inp" style={{ width: 120 }}>{t("Return qty")}</th>
                    <th style={{ textAlign: "right" }}>{t("Amount")}</th>
                  </tr></thead>
                  <tbody>
                    {data.lines.map((l) => {
                      const v = Number(qty[l.dc_line_id]) || 0;
                      const bad = v > l.qty_available || v < 0;
                      return (
                        <tr key={l.dc_line_id}>
                          <td>{pname(l)}</td>
                          <td className="font-mono text-[13px]">{l.dc_no}</td>
                          <td className="num">{l.qty_delivered}</td>
                          <td className="num">{l.qty_returned}</td>
                          <td className="num">{l.qty_available}</td>
                          <td className="num">{money(l.net_unit_price)}</td>
                          <td><input className={`inp num ${check.bad(`qty-${l.dc_line_id}`)}`} type="number" min={0} max={l.qty_available}
                            disabled={l.qty_available <= 0} value={qty[l.dc_line_id] ?? ""}
                            style={bad ? { borderColor: "#b91c1c" } : undefined}
                            onChange={(e) => setQty({ ...qty, [l.dc_line_id]: e.target.value })} /></td>
                          <td className="num">{money(v * l.net_unit_price)}</td>
                        </tr>
                      );
                    })}
                    {data.lines.length === 0 && (
                      <tr><td colSpan={8} className="muted text-sm" style={{ padding: 20 }}>{t("Nothing delivered on this order yet.")}</td></tr>
                    )}
                  </tbody>
                  <tfoot><tr>
                    <td colSpan={7} className="text-right font-medium">{t("Total to credit")}</td>
                    <td className="num font-semibold">{money(total)}</td>
                  </tr></tfoot>
                </table>
              </div>

              <div className="form-grid cols-4 mt-4">
                <div className="field" style={{ gridColumn: "span 2" }}>
                  <label>{t("Reason for return")} <span className="req">*</span></label>
                  <input className={`inp ${check.bad("reason")}`} value={reason} onChange={(e) => setReason(e.target.value)} />
                </div>
                <div className="field">
                  <label>{t("Return date")} <span className="req">*</span></label>
                  <DateInput className="inp" value={returnDate} max={today()}
                    min={data.order.order_date ? String(data.order.order_date).slice(0, 10) : undefined}
                    onChange={(e) => setReturnDate(e.target.value)} />
                </div>
                <div className="field">
                  <label>{t("Settle by")}</label>
                  <Select className="inp" value={settlement} disabled={!cash}
                    onChange={(e) => setSettlement(e.target.value as "CREDIT_NOTE" | "CASH_REFUND")}>
                    <option value="CREDIT_NOTE">{t("Credit note (reduces customer balance)")}</option>
                    {cash && <option value="CASH_REFUND">{t("Cash refund")}</option>}
                  </Select>
                </div>
                {settlement === "CASH_REFUND" && (
                  <div className="field" style={{ gridColumn: "span 2" }}>
                    <label>{t("Refund from")}</label>
                    <Select className="inp" value={refundFrom} onChange={(e) => setRefundFrom(e.target.value)}>
                      <option value="1000">{t("Cash")} (1000)</option>
                      {banks.map((b) => <option key={b.code} value={b.code}>{(lang === "bn" && b.nameBn) || b.name} ({b.code})</option>)}
                    </Select>
                  </div>
                )}
              </div>
              <div className="mt-4 flex items-center gap-3">
                <button className="btn" onClick={submit} disabled={busy}>{busy ? t("Recording…") : t("Record return")}</button>
                <span className="acct-trace"><ScrollText size={13} className="inline -mt-0.5 mr-1" />
                  {settlement === "CREDIT_NOTE"
                    ? t("Dr Sales · Cr Customer ledger; Dr Inventory · Cr Cost of sales")
                    : t("Dr Sales · Cr Cash/Bank; Dr Inventory · Cr Cost of sales")}
                </span>
              </div>
            </>
          )}
          <TopMessage msg={check.msg ?? msg}>
            {msg?.id && <button className="btn btn-print btn-sm shrink-0" onClick={() => pdf(msg.id!, "credit-note")}>{t("Download PDF")}</button>}
          </TopMessage>
        </div>
      )}

      <div className="flex flex-wrap items-center gap-2 mb-3">
        <div className="section-label tone-teal"><History size={16} />{t("Past returns")}</div>
        <div className="flex-1" />
        <input data-no-enter className="inp" style={{ maxWidth: 260 }} placeholder={t("Search…")} value={q} onChange={(e) => setQ(e.target.value)} />
      </div>
      <div className="card table-wrap">
        <table className="tbl" style={{ minWidth: 900 }}>
          <thead><tr>
            <th style={{ textAlign: "left" }}>{t("Return no.")}</th>
            <th style={{ textAlign: "left" }}>{t("Credit note")}</th>
            <th style={{ textAlign: "left" }}>{t("Date")}</th>
            <th style={{ textAlign: "left" }}>{t("Customer")}</th>
            <th style={{ textAlign: "left" }}>{t("Order")}</th>
            <th style={{ textAlign: "left" }}>{t("Reason")}</th>
            <th style={{ textAlign: "right" }}>{t("Amount")}</th>
            <th />
          </tr></thead>
          <tbody>
            {shown.map((r) => (
              <tr key={r.id}>
                <td className="font-mono text-[13px]">{r.return_no}</td>
                <td className="font-mono text-[13px]">
                  {r.credit_note_no ?? <span className="chip bg-slate-100 text-slate-600">{t("Cash refund")}</span>}
                </td>
                <td>{fmtDate(r.return_date)}</td>
                <td>{lang === "bn" && r.customer_name_bn ? r.customer_name_bn : r.customer_name}
                  <span className="chip ml-2 bg-slate-100 text-slate-500">{r.customer_code}</span></td>
                <td className="font-mono text-[13px]">{r.so_no}</td>
                <td className="muted">{r.reason}</td>
                <td className="num font-medium">{money(r.goods_value)}</td>
                <td><button className="btn btn-print btn-sm" onClick={() => pdf(r.id, r.credit_note_no ?? r.return_no)}><Printer size={13} className="mr-1" />{t("PDF")}</button></td>
              </tr>
            ))}
            {shown.length === 0 && (
              <tr><td colSpan={8} className="muted text-sm" style={{ padding: 20 }}>{t("No returns yet.")}</td></tr>
            )}
          </tbody>
        </table>
      </div>
    </div>
  );
}
