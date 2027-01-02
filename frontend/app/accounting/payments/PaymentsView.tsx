"use client";
import { today } from "@/lib/fmt";
import Select from "@/components/Select";
import DateInput from "@/components/DateInput";
import { useEffect, useMemo, useRef, useState } from "react";
import Link from "next/link";
import { useAuth } from "@/lib/auth";
import { useI18n } from "@/lib/i18n";
import PageHeader from "@/components/PageHeader";
import SearchSelect, { type Option } from "@/components/SearchSelect";
import BankSelect from "@/components/BankSelect";
import { endpoints, fmtDate, type Supplier, type Customer, type PaymentRow, type PartyOpenItems, type ReceiptNotice, type ShopCashShop } from "@/lib/api";
import TopMessage from "@/components/TopMessage";
import { FilePlus2, ListChecks, History, ScrollText, Hand, ArrowDownNarrowWide, Eraser } from "lucide-react";
import ReceiptNotices from "@/components/ReceiptNotices";
import { useStepCheck, type Problem } from "@/lib/useStepCheck";
import IconButton from "@/components/IconButton";

type Dir = "IN" | "OUT";
const money = (n: number) => Number(n).toLocaleString("en-US", { minimumFractionDigits: 2, maximumFractionDigits: 2 });
const r2 = (n: number) => Math.round(n * 100) / 100;

/** Shared body for the Receipts (dir="IN") and Payments (dir="OUT") pages — direction is fixed for the page's lifetime. */
export default function PaymentsView({ dir }: { dir: Dir }) {
  const { t, dn, lang } = useI18n();
  const { user } = useAuth();
  const [suppliers, setSuppliers] = useState<Supplier[]>([]);
  const [customers, setCustomers] = useState<Customer[]>([]);
  const [rows, setRows] = useState<PaymentRow[]>([]);
  const [loading, setLoading] = useState(false);
  const [q, setQ] = useState("");

  const [partyId, setPartyId] = useState("");
  const [shops, setShops] = useState<ShopCashShop[]>([]);   // receipts only: which shop took the money
  const [shopId, setShopId] = useState("");
  const [date, setDate] = useState(today());
  const [amount, setAmount] = useState("");
  const [method, setMethod] = useState<"CASH" | "BANK">("CASH");
  const [bankLedger, setBankLedger] = useState("");
  const [reference, setReference] = useState("");
  const [note, setNote] = useState("");
  const [items, setItems] = useState<PartyOpenItems | null>(null);
  const [alloc, setAlloc] = useState<Record<string, string>>({});   // billId -> amount; used only when picking by hand
  const [byHand, setHandPick] = useState(false);                     // payments: off = the server settles oldest bill first
  const [onAccount, setOnAccount] = useState(false);                 // receipts: the rest (or all) is an advance, no bill
  const [amountFromBills, setAmountFromBills] = useState(false);     // receipts: Amount follows the ticked bills until it is typed
  const [billQ, setBillQ] = useState("");
  const [msg, setMsg] = useState<{ kind: "ok" | "err"; text: string; id?: string } | null>(null);
  const [busy, setBusy] = useState(false);
  const [notices, setNotices] = useState<{ id: string; lang: string; list: ReceiptNotice[] } | null>(null);   // WhatsApp messages of the receipt just saved

  // ?party=<id> - opened from a supplier bill / customer invoice: preselect the party.
  // The money still settles the oldest bills first.
  const pending = useRef<{ party?: string } | null>(null);
  useEffect(() => {
    const qs = new URLSearchParams(window.location.search);
    const party = qs.get("party");
    if (party) pending.current = { party };
  }, []);

  const isPay = dir === "OUT";
  const handPick = byHand || !isPay;   // money from a customer goes against the bill numbers that are ticked
  const partyType = isPay ? "SUPPLIER" : "CUSTOMER";

  useEffect(() => {
    endpoints.suppliers().then(setSuppliers).catch(() => {});
    endpoints.customers().then(setCustomers).catch(() => {});
    if (dir === "IN") endpoints.shopCashShops().then((s) => { setShops(s); if (s.length === 1) setShopId(s[0].id); }).catch(() => {});
  }, [dir]);

  function loadList(d: Dir) {
    setLoading(true);
    endpoints.paymentList(d).then(setRows).catch(() => setRows([])).finally(() => setLoading(false));
  }
  useEffect(() => {
    loadList(dir);
    if (pending.current?.party) setPartyId(pending.current.party);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  function loadItems(id: string) {
    setAlloc({}); setHandPick(false); setOnAccount(false); setBillQ("");
    if (!id) { setItems(null); return; }
    endpoints.partyOpenItems(partyType, id).then((it) => {
      setItems(it);
      if (pending.current?.party === id) pending.current = null;
    }).catch(() => setItems(null));
  }
  useEffect(() => { loadItems(partyId); }, [partyId]);   // eslint-disable-line react-hooks/exhaustive-deps

  const partyOpts: Option[] = useMemo(
    () => (isPay ? suppliers : customers).map((x: any) => ({
      value: x.id, label: dn(x), sublabel: [x.code, x.mobile].filter(Boolean).join(" · "),
      // find the party by mobile number too (any of its numbers) and by its other-language name
      keywords: [x.mobile, x.mobile2, x.mobile3, x.name, x.nameBn].filter(Boolean).join(" "),
    })),
    [isPay, suppliers, customers, dn]);

  const settles = r2(Number(amount) || 0);
  const picked = handPick && Object.values(alloc).some((v) => v !== "" && Number(v) > 0);
  const allocated = picked ? r2(Object.values(alloc).reduce((s, v) => s + (Number(v) || 0), 0)) : 0;

  /** What each bill would get: the user's picks, else oldest-first preview. */
  const preview: Record<string, number> = useMemo(() => {
    const out: Record<string, number> = {};
    if (!items) return out;
    if (picked || !isPay) { for (const b of items.bills) out[b.id] = Number(alloc[b.id]) || 0; return out; }
    let left = settles;
    for (const b of items.bills) { const take = Math.min(left, Number(b.open)); out[b.id] = r2(Math.max(0, take)); left = r2(left - take); }
    return out;
  }, [items, alloc, picked, settles, isPay]);
  const previewTotal = r2(Object.values(preview).reduce((s, v) => s + v, 0));
  const advance = r2(settles - previewTotal);
  const reached = items ? items.bills.filter((b) => (preview[b.id] ?? 0) > 0) : [];
  const fullyCleared = reached.filter((b) => r2(Number(b.open) - preview[b.id]) <= 0).length;
  const partPaid = reached.length - fullyCleared;
  /** One line of what the money will do, e.g. "1 bill cleared · 1 part paid". */
  function settleSummary(): string {
    const parts: string[] = [];
    if (fullyCleared) parts.push(`${fullyCleared} ${fullyCleared === 1 ? t("bill cleared") : t("bills cleared")}`);
    if (partPaid) parts.push(`${partPaid} ${t("part paid")}`);
    if (advance > 0) parts.push(`${money(advance)} ${t("on account")}`);
    return parts.join(" · ");
  }
  /** Which bills the voucher settles, for the success message (worked out before saving). */
  function settledText(): string {
    return reached.map((b) => {
      const left = r2(Number(b.open) - preview[b.id]);
      return `${b.docNo ?? "—"} ${left <= 0 ? t("cleared") : `${money(preview[b.id])} ${t("paid")} (${money(left)} ${t("left")})`}`;
    }).join(", ");
  }
  const allocErr = picked && allocated > settles ? t("Allocated more than the voucher amount.") : null;
  const over = handPick ? items?.bills.find((b) => Number(alloc[b.id]) > Number(b.open)) : undefined;
  const mustChoose = !isPay && !!items && items.bills.length > 0 && !onAccount && settles > 0 && advance > 0;
  const shownBills = useMemo(() => {
    const s = billQ.trim().toLowerCase();
    return (items?.bills ?? []).filter((b) => !s || (b.docNo ?? "").toLowerCase().includes(s) || Number(alloc[b.id]) > 0);
  }, [items, billQ, alloc]);

  /** Receipts: new amounts against the bills; Amount is their total as long as the user has not typed it. */
  function setPicks(next: Record<string, string>) {
    setAlloc(next);
    if (isPay || (amount !== "" && !amountFromBills)) return;
    const sum = r2(Object.values(next).reduce((s, v) => s + (Number(v) || 0), 0));
    setAmount(sum > 0 ? String(sum) : ""); setAmountFromBills(sum > 0);
  }
  /** Ticking a bill takes all of it, or what is left of the amount that was typed. */
  function tick(b: PartyOpenItems["bills"][number], on: boolean) {
    const { [b.id]: _, ...rest } = alloc;
    if (!on) { setPicks(rest); return; }
    const typed = amount !== "" && !amountFromBills;
    const left = r2(settles - Object.values(rest).reduce((s, v) => s + (Number(v) || 0), 0));
    setPicks({ ...rest, [b.id]: String(typed && left > 0 ? Math.min(left, Number(b.open)) : Number(b.open)) });
  }

  function autoFill() {
    if (!items) return;
    let left = settles; const next: Record<string, string> = {};
    for (const b of items.bills) { const take = r2(Math.min(left, Number(b.open))); if (take > 0) next[b.id] = String(take); left = r2(left - take); }
    setAlloc(next);
  }

  const shown = useMemo(() => {
    const s = q.trim().toLowerCase();
    if (!s) return rows;
    return rows.filter((r) => [r.voucher_no, r.payment_no, r.party_code, r.party_name, r.party_name_bn, r.note, r.reference, r.method]
      .filter(Boolean).some((v) => String(v).toLowerCase().includes(s)));
  }, [rows, q]);
  const total = shown.reduce((s, r) => s + Number(r.amount), 0);

  /** The WhatsApp messages of a receipt. The receipt is saved already: a WhatsApp problem is only shown, never undoes it. */
  function notify(id: string, l: string) {
    setNotices(null);
    endpoints.receiptNotices(id, l).then((list) => setNotices({ id, lang: l, list }))
      .catch((e: any) => setMsg({ kind: "err", text: `${t("Receipt saved, but the WhatsApp messages could not be made:")} ${e.message}` }));
  }

  async function printVoucher(id: string, l: "en" | "bn") {
    try { window.open(URL.createObjectURL(await endpoints.voucherPdf(id, l)), "_blank"); }
    catch (e: any) { setMsg({ kind: "err", text: e.message }); }
  }

  // first thing missing, in form order: party, amount, bank account (bank), allocation
  const problem: Problem =
    !partyId ? { key: "party", text: isPay ? t("Select a supplier.") : t("Select a customer.") }
    : !isPay && shops.length > 0 && !shopId ? { key: "shop", text: t("Select the shop that took the money.") }
    : !(Number(amount) > 0) ? { key: "amount", text: t("Enter the amount.") }
    : method === "BANK" && !bankLedger ? { key: "bankAcc", text: t("Pick a bank account") }
    : allocErr ? { key: "alloc", text: allocErr }
    : over ? { key: "alloc", text: `${over.docNo ?? "—"}: ${t("more than what is open on this bill.")}` }
    : mustChoose ? { key: "alloc", text: picked ? `${money(advance)} ${t("is not set against a bill. Tick another bill, or tick \"Advance, no bill\".")}` : t("Tick the bill number this money is for, or tick \"Advance, no bill\".") }
    : null;
  const check = useStepCheck(problem);

  async function submit() {
    setMsg(null);
    if (check.stop()) return;
    setBusy(true); setNotices(null);
    try {
      const allocations = picked
        ? Object.entries(alloc).filter(([, v]) => Number(v) > 0).map(([billId, v]) => ({ billId, amount: Number(v) }))
        : undefined;
      const done = settledText();
      const p: any = await endpoints.payment({
        direction: dir, partyType, partyId, date, amount: Number(amount),
        discount: 0, ait: 0, vds: 0,
        method, note, reference: reference.trim() || undefined,
        cashAccount: method === "BANK" ? bankLedger || undefined : undefined,
        allocations, shopId: isPay ? undefined : shopId || undefined, onAccount: !isPay && onAccount,
      });
      if (p.pending) setMsg({ kind: "ok", text: `${t("Above the approval limit — sent for approval as")} ${p.requestNo}.` });
      else setMsg({ kind: "ok", text: `${isPay ? t("Payment") : t("Receipt")} ${p.voucherNo ?? p.paymentNo} ${t("recorded.")}${done ? ` ${done}.` : ""}`, id: p.id });
      if (!isPay && p.id) notify(p.id, lang);
      setAmount(""); setAmountFromBills(false); setNote(""); setReference("");
      loadItems(partyId);
      loadList(dir);
    } catch (e: any) { setMsg({ kind: "err", text: e.message }); } finally { setBusy(false); }
  }

  const pname = (r: PaymentRow) => (lang === "bn" && r.party_name_bn ? r.party_name_bn : r.party_name) ?? "—";

  return (
    <div>
      <PageHeader crumbs={["Accounting", "Transactions"]} title={isPay ? t("Payments") : t("Receipts")}
        subtitle={isPay ? t("Payment vouchers to suppliers, settled bill-wise against their open bills.") : t("Receipt vouchers from customers, settled bill-wise against their open bills.")}
        actions={user?.role !== "ACCOUNTS_OFFICER" && <Link className="btn-ghost" href="/accounting/party-statement">{t("Party statement")}</Link>} />

      {/* entry */}
      <div className="card p-5 mb-6">
        <div className={`section-label mb-4 ${isPay ? "tone-warn" : "tone-ok"}`}><FilePlus2 size={16} />{isPay ? t("New payment voucher") : t("New receipt voucher")}</div>
        <div className="form-grid cols-4">
          <div className="field" style={{ gridColumn: "span 2" }}>
            <label>{isPay ? t("Supplier") : t("Customer")} <span className="req">*</span></label>
            <div className={check.bad("party")}><SearchSelect autoFocus required options={partyOpts} value={partyId} onChange={setPartyId} placeholder={t("Select…")} /></div>
            <div className="h-4 leading-4 text-[12px] muted">
              {items && <>{isPay ? t("Payable") : t("Receivable")}: <b>{money(items.balance)}</b>
                {items.advanceTotal > 0 && <> · {t("Advance")}: {money(items.advanceTotal)}</>}</>}
            </div>
          </div>
          <div className="field"><label>{t("Date")} <span className="req">*</span></label>
            <DateInput className="inp" max={today()} value={date} onChange={(e) => setDate(e.target.value)} />
            <div className="h-4 leading-4" /></div>
          <div className="field"><label>{t("Method")}</label>
            <Select className="inp" value={method} onChange={(e) => setMethod(e.target.value as "CASH" | "BANK")}>
              <option value="CASH">{t("Cash")}</option><option value="BANK">{t("Bank")}</option>
            </Select><div className="h-4 leading-4" /></div>
          {!isPay && shops.length > 0 && <div className="field"><label>{t("Shop")} <span className="req">*</span></label>
            <div className={check.bad("shop")}><Select className="inp" value={shopId} onChange={(e) => setShopId(e.target.value)}>
              <option value="">{t("Select a shop")}</option>
              {shops.map((s) => <option key={s.id} value={s.id}>{(lang === "bn" && s.nameBn) || s.name}</option>)}
            </Select></div></div>}
          <div className="field"><label>{t("Amount")} <span className="req">*</span></label>
            <input className={`inp num ${check.bad("amount")}`} type="number" min={0} value={amount} onChange={(e) => { setAmount(e.target.value); setAmountFromBills(false); }} /></div>
          <div className="field" style={{ gridColumn: "span 2" }}><label>{t("Reference")}</label>
            <input className="inp" placeholder={isPay ? t("Supplier bill / money receipt no.") : t("Money receipt no.")}
              value={reference} onChange={(e) => setReference(e.target.value)} /></div>
          {method === "BANK" && (<>
            <div className="field" style={{ gridColumn: "span 2" }}><label>{t("Bank account")} <span className="req">*</span></label>
              <div className={check.bad("bankAcc")}><BankSelect value={bankLedger} onChange={(code) => setBankLedger(code)} /></div>
              <div className="h-4 leading-4" /></div>
          </>)}
        </div>

        {/* receipts: the user ticks the bills. payments: oldest bill (by bill date) first, done by the server; hand-picking only on request */}
        {items && (
          <div className="mt-5">
            <div className="flex flex-wrap items-center gap-2 mb-2">
              <div className="section-label tone-info"><ListChecks size={16} />{isPay ? t("How it will settle") : <>{t("Money is for bill number")} {items.bills.length > 0 && <span className="req">*</span>}</>}</div>
              {isPay && <span className={`filter-btn btn-sm ${picked ? "tone-warn" : "tone-ok"} on`} style={{ cursor: "default" }}>
                {picked ? <Hand size={13} /> : <ArrowDownNarrowWide size={13} />}{picked ? t("Picked bills") : t("Oldest bill first")}
              </span>}
              {!isPay && items.bills.length > 5 && <input className="inp" style={{ width: 220 }} value={billQ} onChange={(e) => setBillQ(e.target.value)} placeholder={t("Search bill number…")} aria-label={t("Search bill number…")} />}
              {settles > 0 && items.bills.length > 0 && <span className="text-[12px] muted">{settleSummary()}</span>}
              <div className="flex-1" />
              {handPick && <>
                <button className="btn-ghost btn-sm" onClick={autoFill} disabled={!items.bills.length || settles <= 0}>
                  <ArrowDownNarrowWide size={14} className="mr-1" />{t("Fill oldest first")}</button>
                <button className="btn-ghost btn-sm" onClick={() => setPicks({})} disabled={!picked}>
                  <Eraser size={14} className="mr-1" />{t("Clear")}</button>
              </>}
              {isPay && items.bills.length > 0 && (
                <button className={`filter-btn btn-sm ${handPick ? "tone-warn on" : "tone-info"}`}
                  onClick={() => { setHandPick(!handPick); setAlloc({}); }}>
                  <Hand size={13} />{handPick ? t("Hide bill picking") : t("Pick bills by hand")}
                </button>
              )}
            </div>
            <div className="table-wrap">
              <table className="tbl" style={{ minWidth: 680 }}>
                <thead><tr>
                  {!isPay && <th style={{ width: 44 }} />}
                  <th style={{ textAlign: "center" }}>{t("Bill no.")}</th>
                  <th style={{ textAlign: "center" }}>{t("Bill date")}</th>
                  <th style={{ textAlign: "center" }}>{t("Due date")}</th>
                  <th style={{ textAlign: "right" }}>{t("Bill amount")}</th>
                  <th style={{ textAlign: "right" }}>{t("Open now")}</th>
                  <th style={{ textAlign: "right", width: 150 }}>{isPay ? t("This payment") : t("This receipt")}</th>
                  <th style={{ textAlign: "right" }}>{t("Left after")}</th>
                </tr></thead>
                <tbody>
                  {shownBills.map((b) => {
                    const overdue = b.dueDate < date;
                    const take = preview[b.id] ?? 0;
                    const left = r2(Number(b.open) - take);
                    const untouched = !handPick && take <= 0;
                    return (
                      <tr key={b.id} style={untouched ? { opacity: 0.55 } : undefined}>
                        {!isPay && <td className="text-center"><input type="checkbox" style={{ width: 20, height: 20 }} checked={b.id in alloc}
                          aria-label={`${t("Bill no.")} ${b.docNo ?? ""}`} onChange={(e) => tick(b, e.target.checked)} /></td>}
                        <td className="font-mono text-[13px] text-center">{b.docNo ?? "—"}{b.sourceType === "OPENING" && <span className="chip ml-2 bg-slate-100 text-slate-500">{t("Opening")}</span>}</td>
                        <td className="text-center">{fmtDate(b.docDate)}</td>
                        <td className="text-center" style={overdue ? { color: "#b91c1c" } : undefined}>{fmtDate(b.dueDate)}</td>
                        <td className="num">{money(b.amount)}</td>
                        <td className="num">{money(b.open)}</td>
                        <td className="num font-medium">
                          {handPick
                            ? <input className="inp num" type="number" min={0} max={b.open} style={{ width: 130 }} aria-label={`${t("This receipt")} ${b.docNo ?? ""}`}
                                value={alloc[b.id] ?? ""} onChange={(e) => {
                                  const { [b.id]: _, ...rest } = alloc;
                                  setPicks(e.target.value === "" ? rest : { ...rest, [b.id]: e.target.value });
                                }} />
                            : take > 0 ? money(take) : "—"}
                        </td>
                        <td className="num">
                          {take <= 0 ? money(b.open)
                            : left <= 0 ? <span className="chip bg-emerald-50 text-emerald-700">{t("Cleared")}</span>
                            : money(left)}
                        </td>
                      </tr>
                    );
                  })}
                  {items.bills.length === 0 && (
                    <tr><td colSpan={isPay ? 7 : 8} className="muted text-sm" style={{ padding: 14 }}>{t("No open bills. The whole amount goes on account as an advance.")}</td></tr>
                  )}
                </tbody>
                <tfoot><tr>
                  <td colSpan={isPay ? 5 : 6} className="text-right">{t("Settled against bills")}</td>
                  <td className="num font-medium">{money(previewTotal)}</td>
                  <td />
                </tr><tr>
                  <td colSpan={isPay ? 5 : 6} className="text-right">{t("Advance / on account")}</td>
                  <td className="num font-medium" style={advance < 0 ? { color: "#b91c1c" } : undefined}>{money(advance)}</td>
                  <td />
                </tr></tfoot>
              </table>
            </div>
            {!isPay && items.bills.length > 0 && <label className="flex items-center gap-2 mt-3" style={{ cursor: "pointer" }}>
              <input type="checkbox" style={{ width: 20, height: 20 }} checked={onAccount} onChange={(e) => setOnAccount(e.target.checked)} />
              <b>{t("Advance, no bill")}</b> <span className="muted text-sm">{t("Money that is not against a bill stays with the customer as an advance.")}</span></label>}
            <div className={`h-4 leading-4 text-[12px] mt-1 ${check.bad("alloc")}`} style={{ color: "#b91c1c" }}>{allocErr ?? ""}</div>
          </div>
        )}

        <div className="field mt-5"><label>{t("Narration")}</label>
          <input className="inp" value={note} onChange={(e) => setNote(e.target.value)} /></div>

        <div className="mt-4 flex flex-wrap items-center gap-3">
          <button className="btn" onClick={submit} disabled={busy}>
            {busy ? t("Recording…") : isPay ? t("Record payment") : t("Record receipt")}
          </button>
          <span className="acct-trace">
            <ScrollText size={13} />
            {isPay ? t("Dr Supplier ledger · Cr Cash / Bank") : t("Dr Cash / Bank · Cr Customer ledger")}
          </span>
        </div>
        <TopMessage msg={check.msg ?? msg}>
          {msg?.id && <span className="flex gap-1.5 shrink-0">
            <IconButton kind="print" title={t("Print in English")} onClick={() => printVoucher(msg.id!, "en")} />
            <IconButton kind="bangla" title={t("Print in Bangla")} onClick={() => printVoucher(msg.id!, "bn")} /></span>}
        </TopMessage>
      </div>

      {notices && <ReceiptNotices id={notices.id} lang={notices.lang} list={notices.list} onClose={() => setNotices(null)} />}

      {/* history */}
      <div className="flex flex-wrap items-center gap-2 mb-3">
        <div className="section-label tone-teal"><History size={16} />{isPay ? t("Past payments") : t("Past receipts")}</div>
        <div className="flex-1" />
        <input className="inp" style={{ maxWidth: 260 }} placeholder={t("Search…")} value={q} onChange={(e) => setQ(e.target.value)} />
      </div>
      <div className="card table-wrap">
        <table className="tbl" style={{ minWidth: 860 }}>
          <thead><tr>
            <th style={{ textAlign: "left" }}>{t("Voucher no.")}</th>
            <th style={{ textAlign: "left" }}>{t("Date")}</th>
            <th style={{ textAlign: "left" }}>{isPay ? t("Supplier") : t("Customer")}</th>
            <th style={{ textAlign: "left" }}>{t("Method")}</th>
            <th style={{ textAlign: "left" }}>{t("Reference")}</th>
            <th style={{ textAlign: "right" }}>{t("Discount")}</th>
            <th style={{ textAlign: "right" }}>{t("Amount")}</th>
            <th />
          </tr></thead>
          <tbody>
            {shown.map((r) => (
              <tr key={r.id}>
                <td className="font-mono text-[13px]">{r.voucher_no ?? r.payment_no}</td>
                <td>{fmtDate(r.payment_date)}</td>
                <td>{pname(r)}{r.party_code && <span className="chip ml-2 bg-slate-100 text-slate-500">{r.party_code}</span>}
                  {r.shop_name && <div className="text-[12px] muted">{t("Shop")}: {(lang === "bn" && r.shop_name_bn) || r.shop_name}</div>}</td>
                <td><span className="chip bg-slate-100 text-slate-600">{r.method === "BANK" ? t("Bank") : t("Cash")}</span>
                  {r.method === "BANK" && r.bank_account_no && <div className="text-[12px] muted mt-1">{r.bank_account_no}{r.bank_branch ? ` · ${r.bank_branch}` : ""}</div>}</td>
                <td className="muted">{r.reference ?? ""}{r.note ? <div className="text-[12px]">{r.note}</div> : null}</td>
                <td className="num">{Number(r.discount) > 0 ? money(Number(r.discount)) : ""}
                  {Number(r.ait) + Number(r.vds) > 0 && (
                    <div className="text-[11px] muted" title={t("Tax deducted at source")}>
                      {t("Tax at source")} {money(Number(r.ait || 0) + Number(r.vds || 0))}</div>)}</td>
                <td className="num font-medium">{money(r.amount)}</td>
                <td style={{ whiteSpace: "nowrap" }}>
                  <span className="inline-flex gap-1">
                    <IconButton kind="print" title={t("Print in English")} onClick={() => printVoucher(r.id, "en")} />
                    <IconButton kind="bangla" title={t("Print in Bangla")} onClick={() => printVoucher(r.id, "bn")} />
                    {!isPay && <IconButton kind="whatsapp" title={t("Send receipt on WhatsApp")} onClick={() => notify(r.id, lang)} />}
                  </span>
                </td>
              </tr>
            ))}
            {!loading && shown.length === 0 && (
              <tr><td colSpan={8} className="muted text-sm" style={{ padding: 20 }}>
                {isPay ? t("No payments yet.") : t("No receipts yet.")}</td></tr>
            )}
            {loading && <tr><td colSpan={8} className="muted text-sm" style={{ padding: 20 }}>{t("Loading…")}</td></tr>}
          </tbody>
          {shown.length > 0 && (
            <tfoot><tr>
              <td colSpan={6} className="text-right font-medium">{t("Total")} ({shown.length})</td>
              <td className="num font-semibold">{money(total)}</td>
              <td />
            </tr></tfoot>
          )}
        </table>
      </div>
    </div>
  );
}
