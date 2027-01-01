"use client";

import { Fragment, useEffect, useState } from "react";
import DateInput from "@/components/DateInput";
import Select from "@/components/Select";
import PageHeader from "@/components/PageHeader";
import TopMessage from "@/components/TopMessage";
import { ReportTitle, Toolbar, savePdf } from "@/components/reports/ReportKit";
import { endpoints, fmtDate, type CashBook, type CashBookRow, type ShopCashShop } from "@/lib/api";
import { useAuth } from "@/lib/auth";
import { today } from "@/lib/fmt";
import { useI18n } from "@/lib/i18n";

const num = (n: number) => Number(n).toLocaleString("en-US", { minimumFractionDigits: 2, maximumFractionDigits: 2 });
const some = (n: number) => (Number(n) ? num(n) : "");
const drCr = (n: number) => `${num(Math.abs(Number(n)))} ${Number(n) < 0 ? "Cr" : "Dr"}`;
const KIND: Record<string, string> = {
  CONTRA: "Contra", PAYMENT: "Payment", SHOP_PURCHASE: "Product buy", TO_OFFICE: "To office", PETTY_CASH: "Shop expense", RECEIPT: "Receipt",
  SALES_DELIVERY: "Sales Invoice", SALES_INVOICE: "Sales Invoice", SALES_RETURN: "Sales return",
};

/** Cash Book (Detail): every voucher that moved cash, who it was with, and the balance after it.
 *  ALL = main cash and every shop; a shop = its sales, receipts, expenses, products bought, and the sale money sent to main cash. */
export default function CashBookPage() {
  const { t, lang } = useI18n();
  const { user } = useAuth();
  const officer = user?.role === "ACCOUNTS_OFFICER";   // own shops and the main cash only
  const [account, setAccount] = useState("");
  const [shops, setShops] = useState<ShopCashShop[]>([]);
  useEffect(() => { 
    if (!user) return;
    if (!officer) setAccount((a) => a || "ALL");
    endpoints.shopCashShops().then((s) => { setShops(s); if (officer) setAccount((a) => a || s[0]?.account || "1000"); })
      .catch(() => setAccount((a) => a || "1000"));
  }, [user, officer]);
  const [from, setFrom] = useState(today());
  const [to, setTo] = useState(today());
  const [rep, setRep] = useState<CashBook | null>(null);
  const [err, setErr] = useState("");

  useEffect(() => {
    if (!account || !from || !to) return;
    let stop = false;
    setRep(null); setErr("");
    endpoints.cashBook(account, from, to).then((r) => { if (!stop) setRep(r); }).catch((e) => { if (!stop) setErr(e.message); });
    return () => { stop = true; };
  }, [account, from, to]);

  const pick = (x: { name: string; nameBn?: string | null }) => (lang === "bn" && x.nameBn) || x.name;
  const who = (r: CashBookRow) => r.details.length > 1 ? t("As per Details") : r.details.length ? pick(r.details[0]) : r.narration;
  const shop = shops.find((s) => s.account === account);
  const ledger = shop ? pick(shop) : t(account === "ALL" ? "All shops" : account === "1300" ? "Petty cash" : "Main cash");
  const closing = Number(rep?.closing ?? 0);

  return (
    <div>
      <div className="no-print">
        <PageHeader crumbs={["Accounting", "Reports"]} title={t("Cash book")}
          subtitle={t("Every voucher that moved cash, with the balance after each one.")} />
      </div>
      <Toolbar onPdf={rep ? () => savePdf(() => endpoints.reportPdfQuery("reports/cash-book", `account=${account}&from=${from}&to=${to}`, lang),
        `cash-book-${from}${to !== from ? `-to-${to}` : ""}${lang === "bn" ? "-bn" : ""}.pdf`, setErr) : undefined}>
        <div className="field"><label>{t("From")}</label>
          <DateInput className="inp" value={from} onChange={(e) => { const v = e.target.value; setFrom(v); if (v && to < v) setTo(v); }} /></div>
        <div className="field"><label>{t("To")}</label>
          <DateInput className="inp" value={to} onChange={(e) => { const v = e.target.value; setTo(v); if (v && v < from) setFrom(v); }} /></div>
        {([["ALL", "All shops"], ["1000", "Main cash"], ["1300", "Petty cash"]] as const).filter(([c]) => c !== "ALL" || !officer).map(([c, label]) => (
          <button key={c} type="button" className={`${account === c ? "btn" : "btn-ghost"} btn-sm`} onClick={() => setAccount(c)}>{t(label)}</button>))}
        {shops.length > 0 && <div className="field" style={{ minWidth: 220 }}><label>{t("Shop")}</label>
          <Select className="inp" value={shops.some((s) => s.account === account) ? account : ""} onChange={(e) => setAccount(e.target.value || (officer ? "1000" : "ALL"))}>
            <option value="">{t("Select a shop")}</option>
            {shops.map((s) => <option key={s.id} value={s.account}>{pick(s)}</option>)}
          </Select></div>}
      </Toolbar>
      <TopMessage err={err} />

      <div className="report-sheet">
        <ReportTitle name={`${t("Cash Book (Detail)")} - ${ledger}`}
          period={from === to ? fmtDate(from) : `${fmtDate(from)} – ${fmtDate(to)}`} />
        {!rep && !err && <p className="muted">{t("Loading…")}</p>}
        {rep && <div className="table-wrap">
          <table className="rpt" style={{ minWidth: 900 }}>
            <colgroup><col style={{ width: 100 }} /><col /><col style={{ width: 130 }} /><col style={{ width: 150 }} />
              <col style={{ width: 130 }} /><col style={{ width: 130 }} /><col style={{ width: 155 }} /></colgroup>
            <thead><tr>
              <th className="l">{t("Date")}</th><th className="l">{t("Particulars")}</th><th className="l">{t("Voucher type")}</th>
              <th className="l">{t("Voucher number")}</th><th className="n">{t("Debit")}</th><th className="n">{t("Credit")}</th><th className="n">{t("Balance")}</th>
            </tr></thead>
            <tbody>
              <tr className="grp"><td colSpan={6} className="l">{t("Opening balance")}</td><td className="n">{drCr(rep.opening)}</td></tr>
              {rep.rows.length === 0 && <tr><td colSpan={7} className="l muted">{t("No transactions in this period.")}</td></tr>}
              {rep.rows.map((r) => (
                <Fragment key={r.entryNo}>
                  <tr><td className="l">{fmtDate(r.date)}</td><td className="l" title={r.narration ?? undefined}>{who(r)}
                    {account === "ALL" && r.shop && <div className="muted text-[12px]">{pick({ name: r.shop, nameBn: r.shopBn })}</div>}</td>
                    <td className="l">{t(KIND[r.kind] ?? "Journal")}{r.reversal && ` (${t("reversed")})`}</td><td className="l">{r.voucher}</td>
                    <td className="n">{some(r.debit)}</td><td className="n">{some(r.credit)}</td><td className="n">{drCr(r.balance)}</td></tr>
                  {r.details.length > 1 && r.details.map((d, i) => (
                    <tr key={i}><td /><td className="l muted" style={{ paddingLeft: 28 }}>{pick(d)}</td><td /><td className="n muted">{drCr(d.amount)}</td><td /><td /><td /></tr>))}
                </Fragment>))}
              <tr className="grp"><td colSpan={4} className="l">{t("Current total")}</td>
                <td className="n">{num(rep.totalDebit)}</td><td className="n">{num(rep.totalCredit)}</td><td /></tr>
              <tr><td colSpan={4} className="l">{t("Balance c/d")}</td>
                <td className="n">{closing < 0 ? num(-closing) : ""}</td><td className="n">{closing < 0 ? "" : num(closing)}</td><td /></tr>
              <tr className="grp"><td colSpan={4} className="l">{t("Total (with opening balance)")}</td>
                <td className="n">{num(rep.grandTotal)}</td><td className="n">{num(rep.grandTotal)}</td><td /></tr>
            </tbody>
            <tfoot><tr><td colSpan={6} className="l">{t("Closing balance")}</td><td className="n">{drCr(closing)}</td></tr></tfoot>
          </table>
        </div>}
      </div>
    </div>
  );
}
