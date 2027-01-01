"use client";

import { useCallback, useEffect, useMemo, useState } from "react";
import Link from "next/link";
import { ShoppingCart, Wallet } from "lucide-react";
import DateInput from "@/components/DateInput";
import Drawer from "@/components/Drawer";
import IconButton from "@/components/IconButton";
import PageHeader from "@/components/PageHeader";
import QuickSupplier from "@/components/QuickSupplier";
import SearchSelect, { type Option } from "@/components/SearchSelect";
import Select from "@/components/Select";
import TopMessage, { type Msg } from "@/components/TopMessage";
import { TrashIcon } from "@/components/Icons";
import { endpoints, fmtDate, type Product, type ShopCashBook, type ShopCashRow, type ShopCashShop, type ShopExpenseLedger,
  type Supplier, type Warehouse } from "@/lib/api";
import { useAuth } from "@/lib/auth";
import { fmtMoney, today } from "@/lib/fmt";
import { useI18n } from "@/lib/i18n";
import { productKeywords } from "@/lib/productSearch";
import { useStepCheck, type Problem } from "@/lib/useStepCheck";

/** Where products bought from outside shops are kept until they are sold: WAREHOUSE (MARKET). */
const MARKET = "WH4";
const KIND: Record<string, string> = { CONTRA: "Contra", PAYMENT: "Payment", SHOP_PURCHASE: "Product buy", PETTY_CASH: "Shop expense" };

type Doc = { what: "expense" | "purchase"; id: string };
type Line = { productId: string; qty: string; unitPrice: string };
const blankLine = (): Line => ({ productId: "", qty: "", unitPrice: "" });
const lineTotal = (l: Line) => Math.round((Number(l.qty) || 0) * (Number(l.unitPrice) || 0) * 100) / 100;

/** The shop's own cash: what the office gave, what the shop spent, and products bought from outside shops. */
export default function ShopCashPage() {
  const { user, activeShopId } = useAuth();
  const { t, lang } = useI18n();
  const [shops, setShops] = useState<ShopCashShop[] | null>(null);
  const [shopId, setShopId] = useState("");
  const [from, setFrom] = useState(today().slice(0, 8) + "01");
  const [to, setTo] = useState(today());
  const [book, setBook] = useState<ShopCashBook | null>(null);
  const [form, setForm] = useState<"expense" | "buy" | null>(null);
  const [cancel, setCancel] = useState<ShopCashRow | null>(null);
  const [msg, setMsg] = useState<Msg>(null);
  const [saved, setSaved] = useState<Doc | null>(null);   // what the last message is about: offer its print, and the sale after a purchase

  const pick = (x?: { name: string; nameBn?: string | null }) => (x ? (lang === "bn" && x.nameBn) || x.name : "");

  useEffect(() => {
    endpoints.shopCashShops().then((s) => {
      setShops(s);
      setShopId((s.find((x) => x.id === activeShopId) ?? s[0])?.id ?? "");
    }).catch((e) => { setShops([]); setMsg({ kind: "err", text: e.message }); });
  }, []);   // eslint-disable-line react-hooks/exhaustive-deps

  const [turn, setTurn] = useState(0);   // raised after a save: read the list again
  useEffect(() => {
    if (!shopId || !from || !to) return;
    let stop = false;
    setBook(null);
    endpoints.shopCashBook(shopId, from, to).then((b) => { if (!stop) setBook(b); })
      .catch((e) => { if (!stop) setMsg({ kind: "err", text: e.message }); });
    return () => { stop = true; };
  }, [shopId, from, to, turn]);

  const done = useCallback((text: string, doc?: Doc) => {
    setForm(null); setCancel(null); setSaved(doc ?? null);
    setMsg({ kind: "ok", text }); setTurn((n) => n + 1);
  }, []);
  async function print(what: Doc["what"], id: string, l: "en" | "bn") {
    try { window.open(URL.createObjectURL(await endpoints.shopCashPdf(what, id, l)), "_blank"); }
    catch (e: any) { setMsg({ kind: "err", text: e.message }); }
  }
  const closeForm = useCallback(() => setForm(null), []);
  const closeCancel = useCallback(() => setCancel(null), []);

  const shop = shops?.find((s) => s.id === shopId);
  const canGive = user?.role === "ADMIN" || user?.role === "ACCOUNTANT";
  const who = (r: ShopCashRow) => (r.kind === "CONTRA" && Number(r.debit) > 0 ? t("Money given by office") : r.details.map(pick).join(", "));
  const balance = Number(book?.balance ?? 0);

  return (
    <div>
      <PageHeader crumbs={["Accounting", "Transactions"]} title={t("Shop cash")}
        subtitle={t("Expenses of a shop, and products it buys from outside shops, paid from the shop's own cash.")}
        actions={<>
          {canGive && <Link className="btn-ghost" href={`/accounting/contra${shop ? `?to=${encodeURIComponent(shop.account)}` : ""}`}>{t("Give money to the shop")}</Link>}
          <button className="btn" disabled={!shop} onClick={() => setForm("expense")}><Wallet size={16} className="mr-1.5" /> {t("Expense")}</button>
          <button className="btn" disabled={!shop} onClick={() => setForm("buy")}><ShoppingCart size={16} className="mr-1.5" /> {t("Buy products")}</button>
        </>} />
      <TopMessage msg={msg}>
        {saved && <button type="button" className="btn btn-print btn-sm" onClick={() => print(saved.what, saved.id, lang === "bn" ? "bn" : "en")}>{t("Print")}</button>}
        {saved?.what === "purchase" && <Link className="btn btn-sm" href="/sales/new">{t("Make sales invoice")}</Link>}
      </TopMessage>

      {shops?.length === 0 && <div className="note">{t("No shop is assigned to you. Ask the admin.")}</div>}
      {shop && <>
        <div className="flex flex-wrap items-end gap-3 mb-4">
          <div className="field" style={{ minWidth: 220 }}><label>{t("Shop")}</label>
            {shops!.length > 1
              ? <Select className="inp" value={shopId} onChange={(e) => setShopId(e.target.value)}>
                  {shops!.map((s) => <option key={s.id} value={s.id}>{pick(s)}</option>)}
                </Select>
              : <div className="font-medium py-1.5">{pick(shop)}</div>}</div>
          <div className="field"><label>{t("From")}</label>
            <DateInput className="inp" value={from} onChange={(e) => { const v = e.target.value; setFrom(v); if (v && to < v) setTo(v); }} /></div>
          <div className="field"><label>{t("To")}</label>
            <DateInput className="inp" value={to} onChange={(e) => { const v = e.target.value; setTo(v); if (v && v < from) setFrom(v); }} /></div>
          <div className="ml-auto text-right">
            <div className="muted text-sm">{t("Cash in hand")}</div>
            <div className="text-2xl font-semibold">{book ? fmtMoney(balance, "0.00") : "…"}</div>
          </div>
        </div>

        <div className="card table-wrap mb-5">
          <table className="tbl">
            <thead><tr>
              <th>{t("Date")}</th><th>{t("Voucher number")}</th><th>{t("Particulars")}</th>
              <th className="num">{t("Money in")}</th><th className="num">{t("Money out")}</th><th className="num">{t("Balance")}</th><th></th>
            </tr></thead>
            <tbody>
              {!book && <tr><td colSpan={7} className="muted">{t("Loading…")}</td></tr>}
              {book && <tr><td colSpan={5} className="muted">{t("Opening balance")}</td><td className="num">{fmtMoney(book.opening, "0.00")}</td><td></td></tr>}
              {book?.rows.length === 0 && <tr><td colSpan={7} className="muted">{t("No transactions in this period.")}</td></tr>}
              {book?.rows.map((r) => (
                <tr key={r.entryNo}>
                  <td className="whitespace-nowrap">{fmtDate(r.date)}</td>
                  <td className="whitespace-nowrap">{r.voucher}</td>
                  <td><div>{who(r)}</div>
                    <div className="muted text-[12px]">{t(KIND[r.kind] ?? "Journal")}{r.reversal && ` (${t("reversed")})`}{r.narration && ` · ${r.narration}`}</div></td>
                  <td className="num">{Number(r.debit) ? fmtMoney(r.debit) : ""}</td>
                  <td className="num">{Number(r.credit) ? fmtMoney(r.credit) : ""}</td>
                  <td className="num">{fmtMoney(r.balance, "0.00")}</td>
                  <td className="text-right whitespace-nowrap">
                    {r.expenseId && !r.reversal && <span className="inline-flex items-center gap-1">
                      <IconButton kind="print" title={t("Print in English")} onClick={() => print("expense", r.expenseId!, "en")} />
                      <IconButton kind="bangla" title={t("Print in Bangla")} onClick={() => print("expense", r.expenseId!, "bn")} />
                      {r.cancelled ? <span className="chip">{t("Cancelled")}</span>
                        : <button type="button" className="btn-ghost btn-sm" onClick={() => setCancel(r)}>{t("Cancel")}</button>}
                    </span>}</td>
                </tr>))}
            </tbody>
          </table>
        </div>

        {!!book?.purchases.length && <>
          <div className="section-label mb-2">{t("Bought from outside shops")}</div>
          <div className="card table-wrap">
            <table className="tbl">
              <thead><tr><th>{t("Date")}</th><th>{t("Outside shop")}</th><th>{t("Goods")}</th><th className="num">{t("Total")}</th><th>{t("Payment")}</th><th></th></tr></thead>
              <tbody>{book.purchases.map((p) => (
                <tr key={p.id}>
                  <td className="whitespace-nowrap">{fmtDate(p.date)}</td>
                  <td>{pick({ name: p.supplier, nameBn: p.supplierBn })}<div className="muted text-[12px]">{p.poNo}</div></td>
                  <td>{p.goods}</td><td className="num">{fmtMoney(p.total)}</td>
                  <td><span className="chip">{Number(p.due) > 0 ? `${t("Due")} ${fmtMoney(p.due)}` : t("Paid")}</span></td>
                  <td className="text-right whitespace-nowrap"><span className="inline-flex gap-1">
                    <IconButton kind="print" title={t("Print in English")} onClick={() => print("purchase", p.id, "en")} />
                    <IconButton kind="bangla" title={t("Print in Bangla")} onClick={() => print("purchase", p.id, "bn")} />
                  </span></td>
                </tr>))}</tbody>
            </table>
          </div>
        </>}

        <ExpenseForm key={`e-${shopId}`} open={form === "expense"} shop={shop} balance={balance} onClose={closeForm} onDone={done} />
        <BuyForm key={`b-${shopId}`} open={form === "buy"} shop={shop} balance={balance} onClose={closeForm} onDone={done} />
        <CancelForm row={cancel} onClose={closeCancel} onDone={done} />
      </>}
    </div>
  );
}

type FormProps = { open: boolean; shop: ShopCashShop; balance: number; onClose: () => void; onDone: (text: string, doc?: Doc) => void };

function ExpenseForm({ open, shop, balance, onClose, onDone }: FormProps) {
  const { t, lang } = useI18n();
  const [ledgers, setLedgers] = useState<ShopExpenseLedger[]>([]);
  const [expenseId, setExpenseId] = useState("");
  const [amount, setAmount] = useState("");
  const [note, setNote] = useState("");
  const [date, setDate] = useState(today());
  const [busy, setBusy] = useState(false);
  const [err, setErr] = useState<Msg>(null);
  useEffect(() => { if (open) endpoints.shopExpenseLedgers().then(setLedgers).catch((e) => setErr({ kind: "err", text: e.message })); }, [open]);
  const opts: Option[] = useMemo(() => ledgers.map((l) => ({
    value: l.id, label: (lang === "bn" && l.nameBn) || l.name, sublabel: l.group ?? undefined, keywords: `${l.name} ${l.nameBn ?? ""} ${l.code}` })), [ledgers, lang]);

  const problem: Problem =
    !expenseId ? { key: "expense", text: t("Select what the money was spent on.") }
    : !(Number(amount) > 0) ? { key: "amount", text: t("Amount must be positive.") }
    : Number(amount) > balance ? { key: "amount", text: t("Not enough shop cash. Ask the office for money.") }
    : !date || date > today() ? { key: "date", text: t("The date can't be in the future.") }
    : null;
  const check = useStepCheck(problem);

  async function save() {
    setErr(null);
    if (check.stop()) return;
    setBusy(true);
    try {
      const r = await endpoints.shopExpense({ shopId: shop.id, date, expenseAccountId: expenseId, amount: Number(amount), note: note.trim() || undefined });
      setExpenseId(""); setAmount(""); setNote(""); check.reset();
      onDone(`${t("Expense saved")}: ${r.voucherNo} · ${t("Cash in hand")} ${fmtMoney(r.balance, "0.00")}`, { what: "expense", id: r.id });
    } catch (e: any) { setErr({ kind: "err", text: e.message }); } finally { setBusy(false); }
  }

  return (
    <Drawer open={open} title={t("New expense")} subtitle={t("Paid from the shop's own cash.")} onClose={onClose}
      footer={<>
        <button className="btn-ghost" onClick={onClose}>{t("Cancel")}</button>
        <button className="btn" onClick={save} disabled={busy}>{busy ? t("Saving…") : t("Save")}</button>
      </>}>
      <CashLine balance={balance} />
      <div className={`field mt-3 ${check.bad("expense")}`}><label>{t("What for")} <span className="req">*</span></label>
        <SearchSelect required options={opts} value={expenseId} onChange={setExpenseId} /></div>
      <div className="field mt-3"><label>{t("Amount")} <span className="req">*</span></label>
        <input className={`inp num ${check.bad("amount")}`} type="number" min={0} step="0.01" value={amount} onChange={(e) => setAmount(e.target.value)} /></div>
      <div className="field mt-3"><label>{t("Note")}</label>
        <input className="inp" maxLength={255} value={note} onChange={(e) => setNote(e.target.value)} /></div>
      <div className="field mt-3"><label>{t("Date")} <span className="req">*</span></label>
        <DateInput className={`inp ${check.bad("date")}`} max={today()} value={date} onChange={(e) => setDate(e.target.value)} /></div>
      <TopMessage msg={check.msg ?? err} />
    </Drawer>
  );
}

function BuyForm({ open, shop, balance, onClose, onDone }: FormProps) {
  const { t, dn, dnBoth } = useI18n();
  const [suppliers, setSuppliers] = useState<Supplier[]>([]);
  const [products, setProducts] = useState<Product[]>([]);
  const [warehouses, setWarehouses] = useState<Warehouse[]>([]);
  const [supplierId, setSupplierId] = useState("");
  const [lines, setLines] = useState<Line[]>([blankLine()]);
  const [paidNow, setPaidNow] = useState(true);
  const [warehouseId, setWarehouseId] = useState("");
  const [billNo, setBillNo] = useState("");
  const [date, setDate] = useState(today());
  const [newSupplier, setNewSupplier] = useState(false);
  const [busy, setBusy] = useState(false);
  const [err, setErr] = useState<Msg>(null);

  useEffect(() => {
    if (!open) return;
    const fail = (e: any) => setErr({ kind: "err", text: e.message });
    endpoints.suppliers().then(setSuppliers).catch(fail);
    endpoints.products().then(setProducts).catch(fail);
    endpoints.warehouses().then((ws) => {
      setWarehouses(ws);
      setWarehouseId((id) => id || ws.find((w) => w.code === MARKET)?.id || "");
    }).catch(fail);
  }, [open]);

  const supplierOpts: Option[] = useMemo(() => suppliers.map((s) => ({ value: s.id, label: dn(s), sublabel: s.code, keywords: dnBoth(s) })), [suppliers, dn, dnBoth]);
  // every product, not only those of this supplier: an outside shop sells the same goods
  const productOpts: Option[] = useMemo(() => {
    const byId = new Map(suppliers.map((s) => [s.id, s]));
    return products.filter((p) => !p.service).map((p) => ({ value: p.id, label: p.fullName || dn(p), sublabel: p.sku,
      keywords: productKeywords(p, p.supplierId ? byId.get(p.supplierId) : undefined) }));
  }, [products, suppliers, dn]);

  const update = (i: number, patch: Partial<Line>) => setLines((ls) => ls.map((l, k) => (k === i ? { ...l, ...patch } : l)));
  const used = lines.filter((l) => l.productId || l.qty || l.unitPrice);
  const total = used.reduce((s, l) => s + lineTotal(l), 0);

  const problem = ((): Problem => {
    if (!supplierId) return { key: "supplier", text: t("Select the shop you bought from.") };
    for (let i = 0; i < lines.length; i++) {
      const l = lines[i];
      if (used.length && !used.includes(l)) continue;   // an empty line is skipped
      const row = lines.length > 1 ? ` (${t("line")} ${i + 1})` : "";
      if (!l.productId) return { key: `product-${i}`, text: t("Select a product.") + row };
      if (!(Number(l.qty) > 0)) return { key: `qty-${i}`, text: t("Enter the quantity.") + row };
      if (!(Number(l.unitPrice) > 0)) return { key: `price-${i}`, text: t("Enter the unit price.") + row };
    }
    if (paidNow && total > balance) return { key: "pay", text: t("Not enough shop cash. Ask the office for money or choose Pay later.") };
    if (!warehouseId) return { key: "warehouse", text: t("Select a warehouse to receive into.") };
    if (!date || date > today()) return { key: "date", text: t("The date can't be in the future.") };
    return null;
  })();
  const check = useStepCheck(problem);

  async function save() {
    setErr(null);
    if (check.stop()) return;
    setBusy(true);
    try {
      const r = await endpoints.shopPurchase({ shopId: shop.id, date, supplierId, warehouseId, billNo: billNo.trim() || undefined, paidNow,
        lines: used.map((l) => ({ productId: l.productId, qty: Number(l.qty), unitPrice: Number(l.unitPrice) })) });
      setSupplierId(""); setLines([blankLine()]); setBillNo(""); check.reset();
      onDone(`${t("Products are in stock")}: ${r.poNo} · ${fmtMoney(r.total)} · ${t(r.paid ? "Paid" : "Due")} · ${t("Cash in hand")} ${fmtMoney(r.balance, "0.00")}`, { what: "purchase", id: r.poId });
    } catch (e: any) { setErr({ kind: "err", text: e.message }); } finally { setBusy(false); }
  }

  // Esc belongs to the new supplier drawer while it is open
  const close = useCallback(() => { if (!newSupplier) onClose(); }, [newSupplier, onClose]);

  return (
    <>
      <Drawer open={open} title={t("Buy products")} subtitle={t("Products go into stock now and can be sold at once.")} onClose={close}
        footer={<>
          <button className="btn-ghost" onClick={close}>{t("Cancel")}</button>
          <button className="btn" onClick={save} disabled={busy}>{busy ? t("Saving…") : t("Save")}</button>
        </>}>
        <CashLine balance={balance} />
        <div className={`field mt-3 ${check.bad("supplier")}`}>
          <label className="flex items-center justify-between w-full"><span>{t("Outside shop")} <span className="req">*</span></span>
            <button type="button" className="ml-4 text-[13px] font-medium text-brand" onClick={() => setNewSupplier(true)}>+ {t("New")}</button></label>
          <SearchSelect required options={supplierOpts} value={supplierId} onChange={setSupplierId} /></div>

        {lines.map((l, i) => (
          <div key={i} className="mt-3 pt-3 border-t border-line">
            <div className={`field ${check.bad(`product-${i}`)}`}>
              <label className="flex items-center justify-between w-full"><span>{t("Product")}{lines.length > 1 && ` ${i + 1}`} <span className="req">*</span></span>
                {lines.length > 1 && <button type="button" className="btn-icon btn-icon-del" title={t("Remove")} aria-label={t("Remove")}
                  onClick={() => setLines((ls) => ls.filter((_, k) => k !== i))}><TrashIcon /></button>}</label>
              <SearchSelect required options={productOpts} value={l.productId} onChange={(v) => update(i, { productId: v })} /></div>
            <div className="grid grid-cols-3 gap-3 mt-2">
              <div className="field"><label>{t("Qty")} <span className="req">*</span></label>
                <input className={`inp num ${check.bad(`qty-${i}`)}`} type="number" min={0} value={l.qty} onChange={(e) => update(i, { qty: e.target.value })} /></div>
              <div className="field"><label>{t("Unit price")} <span className="req">*</span></label>
                <input className={`inp num ${check.bad(`price-${i}`)}`} type="number" min={0} step="0.01" value={l.unitPrice} onChange={(e) => update(i, { unitPrice: e.target.value })} /></div>
              <div className="field"><label>{t("Total")}</label><div className="num py-1.5">{fmtMoney(lineTotal(l), "0.00")}</div></div>
            </div>
          </div>))}
        <div className="flex items-center justify-between mt-3">
          <button type="button" className="btn-ghost btn-sm" onClick={() => setLines((ls) => [...ls, blankLine()])}>+ {t("Add product")}</button>
          <span>{t("Total")}: <b className="text-lg">{fmtMoney(total, "0.00")}</b></span>
        </div>

        <div className={`field mt-4 ${check.bad("pay")}`}><label>{t("How will it be paid")}</label>
          <div className="grid grid-cols-2 gap-2 mt-1" role="group">
            {([[true, "Paid now"], [false, "Pay later"]] as const).map(([v, label]) => (
              <button key={label} type="button" aria-pressed={paidNow === v} className={paidNow === v ? "btn" : "btn-ghost"} onClick={() => setPaidNow(v)}>
                {paidNow === v && "✓ "}{t(label)}</button>))}
          </div></div>
        <div className={`field mt-4 ${check.bad("warehouse")}`}><label>{t("Warehouse")} <span className="req">*</span></label>
          <Select className="inp" value={warehouseId} onChange={(e) => setWarehouseId(e.target.value)}>
            <option value="">—</option>
            {warehouses.map((w) => <option key={w.id} value={w.id}>{dn(w)}</option>)}
          </Select></div>
        <div className="grid grid-cols-2 gap-3 mt-3">
          <div className="field"><label>{t("Memo no.")}</label>
            <input className="inp" maxLength={30} placeholder={t("Automatic if empty")} value={billNo} onChange={(e) => setBillNo(e.target.value)} /></div>
          <div className="field"><label>{t("Date")} <span className="req">*</span></label>
            <DateInput className={`inp ${check.bad("date")}`} max={today()} value={date} onChange={(e) => setDate(e.target.value)} /></div>
        </div>
        <TopMessage msg={check.msg ?? err} />
      </Drawer>
      <QuickSupplier open={open && newSupplier} onClose={() => setNewSupplier(false)}
        onCreated={(s) => { setSuppliers((ss) => [...ss, s]); setSupplierId(s.id); }} />
    </>
  );
}

function CancelForm({ row, onClose, onDone }: { row: ShopCashRow | null; onClose: () => void; onDone: (text: string) => void }) {
  const { t } = useI18n();
  const [reason, setReason] = useState("");
  const [busy, setBusy] = useState(false);
  const [err, setErr] = useState<Msg>(null);
  useEffect(() => { setReason(""); setErr(null); }, [row]);
  const check = useStepCheck(reason.trim() ? null : { key: "reason", text: t("Write the reason.") });

  async function save() {
    if (!row?.expenseId || check.stop()) return;
    setBusy(true); setErr(null);
    try {
      const r = await endpoints.cancelShopExpense(row.expenseId, reason.trim());
      onDone(`${t("Expense cancelled")}: ${r.voucherNo} · ${t("Cash in hand")} ${fmtMoney(r.balance, "0.00")}`);
    } catch (e: any) { setErr({ kind: "err", text: e.message }); } finally { setBusy(false); }
  }

  return (
    <Drawer open={!!row} title={`${t("Cancel this expense")} - ${row?.voucher ?? ""}`} onClose={onClose}
      subtitle={t("The money goes back to the shop's cash. The entry stays in the list as cancelled.")}
      footer={<>
        <button className="btn-ghost" onClick={onClose}>{t("Keep it")}</button>
        <button className="btn btn-danger" onClick={save} disabled={busy}>{busy ? t("Saving…") : t("Cancel this expense")}</button>
      </>}>
      <div className="mb-3">{t("Amount")}: <b>{fmtMoney(row?.credit)}</b></div>
      <div className="field"><label>{t("Reason")} <span className="req">*</span></label>
        <input className={`inp ${check.bad("reason")}`} maxLength={200} value={reason} onChange={(e) => setReason(e.target.value)} /></div>
      <TopMessage msg={check.msg ?? err} />
    </Drawer>
  );
}

function CashLine({ balance }: { balance: number }) {
  const { t } = useI18n();
  return <div className="note">{t("Cash in hand")}: <b>{fmtMoney(balance, "0.00")}</b></div>;
}
