"use client";
import { useEffect, useState } from "react";
import DateInput from "@/components/DateInput";
import PageHeader from "@/components/PageHeader";
import BankSelect, { bankLabel } from "@/components/BankSelect";
import TopMessage from "@/components/TopMessage";
import { ReportTitle, Toolbar, savePdf } from "@/components/reports/ReportKit";
import { endpoints, fmtDate, type BankAccountRec, type GeneralLedger } from "@/lib/api";
import { fmtMoney, today } from "@/lib/fmt";
import { useI18n } from "@/lib/i18n";

const monthStart = () => today().slice(0, 8) + "01";

/**
 * Bank book: every deposit and withdrawal on one bank account (or overdraft) for a period, with the running
 * balance. Built on the ledger report, so it always agrees with the books. On an overdraft the balance is
 * shown as the amount owed to the bank.
 */
export default function BankBookPage() {
  const { t, lang } = useI18n();
  const [code, setCode] = useState("");
  const [bank, setBank] = useState<BankAccountRec | null>(null);
  const [from, setFrom] = useState(monthStart());
  const [to, setTo] = useState(today());
  const [gl, setGl] = useState<GeneralLedger | null>(null);
  const [err, setErr] = useState("");

  useEffect(() => {
    if (!bank || !from || !to) return;
    setErr(""); setGl(null);
    endpoints.generalLedger(bank.account_id, from, to).then(setGl).catch((e) => setErr(e.message));
  }, [bank, from, to]);

  const od = bank?.kind === "OD";
  // ledger balances are debit-positive; an overdraft is shown as what we owe (credit-positive)
  const show = (n: number) => fmtMoney(od ? -Number(n) : Number(n), "0.00");

  const sourceLabel = (s?: string) => ({
    RECEIPT: t("Receipt"), PAYMENT: t("Payment"), CONTRA: t("Contra voucher"), SALES_DELIVERY: t("Sale"), SALES_INVOICE: t("Sale"),
    SALES_RETURN: t("Credit note"), PURCHASE_RETURN: t("Debit note"), CHEQUE_BOUNCE: t("Cheque bounced"), CHEQUE_CHARGE: t("Bank charge"),
    REVERSAL: t("Reversal"), JOURNAL: t("Journal"),
  } as Record<string, string>)[s ?? ""] ?? s ?? "";

  return (
    <div>
      <PageHeader crumbs={["Accounting", "Reports"]} title={t("Bank book")}
        subtitle={t("Money in and out of one bank account, with the running balance.")} />

      <Toolbar onPdf={gl && bank ? () => savePdf(() => endpoints.reportPdfQuery("reports/ledger", `accountId=${bank.account_id}&from=${from}&to=${to}`, lang),
        `bank-book-${bank.code}${lang === "bn" ? "-bn" : ""}.pdf`, setErr) : undefined}>
        <div className="field" style={{ minWidth: 340 }}><label>{t("Bank account")}</label>
          <BankSelect value={code} onChange={(c, b) => { setCode(c); setBank(b); }} /></div>
        <div className="field"><label>{t("From")}</label>
          <DateInput className="inp" value={from} max={to} onChange={(e) => setFrom(e.target.value)} /></div>
        <div className="field"><label>{t("To")}</label>
          <DateInput className="inp" value={to} min={from} max={today()} onChange={(e) => setTo(e.target.value)} /></div>
      </Toolbar>

      <TopMessage msg={err ? { kind: "err", text: err } : null} />

      {gl && bank && (
        <div className="report-sheet mb-6">
          <ReportTitle name={`${t("Bank book")}: ${bankLabel(bank)}`}
            period={`${fmtDate(gl.from)} – ${fmtDate(gl.to)}`}
            sub={[bank.branch, od ? `${t("Overdraft")} · ${t("balance = amount owed to the bank")}` : null].filter(Boolean).join(" · ")} />
          <div className="table-wrap">
            <table className="rpt" style={{ minWidth: 820 }}>
              <colgroup><col style={{ width: 94 }} /><col style={{ width: 120 }} /><col style={{ width: 150 }} /><col />
                <col style={{ width: 120 }} /><col style={{ width: 120 }} /><col style={{ width: 130 }} /></colgroup>
              <thead><tr>
                <th className="l">{t("Date")}</th><th className="l">{t("Type")}</th><th className="l">{t("Reference")}</th>
                <th className="l">{t("Narration")}</th>
                <th className="n">{t("Money in")}</th><th className="n">{t("Money out")}</th>
                <th className="n">{od ? t("Owed") : t("Balance")}</th>
              </tr></thead>
              <tbody>
                <tr className="grp">
                  <td colSpan={6} className="l">{t("Opening balance")}</td>
                  <td className="n">{show(gl.openingBalance)}</td>
                </tr>
                {gl.rows.map((r, i) => (
                  <tr key={i}>
                    <td className="l">{fmtDate(r.date)}</td>
                    <td className="l">{sourceLabel(r.sourceType)}</td>
                    <td className="l font-mono text-[12px]" title={r.entryNo}>{r.refNo ?? r.entryNo}</td>
                    <td className="l" title={r.narration}>{r.narration}</td>
                    <td className="n">{fmtMoney(r.debit)}</td><td className="n">{fmtMoney(r.credit)}</td>
                    <td className="n">{show(r.balance)}</td>
                  </tr>
                ))}
                {gl.rows.length === 0 && <tr><td colSpan={7} className="l muted">{t("No transactions in this period.")}</td></tr>}
              </tbody>
              <tfoot><tr>
                <td colSpan={4} className="l">{t("Total / closing balance")}</td>
                <td className="n">{fmtMoney(gl.totalDebit)}</td><td className="n">{fmtMoney(gl.totalCredit)}</td>
                <td className="n">{show(gl.closingBalance)}</td>
              </tr></tfoot>
            </table>
          </div>
        </div>
      )}
    </div>
  );
}
