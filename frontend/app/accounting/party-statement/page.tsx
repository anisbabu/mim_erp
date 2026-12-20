"use client";
import DateInput from "@/components/DateInput";
import { useEffect, useMemo, useState } from "react";
import PageHeader from "@/components/PageHeader";
import SearchSelect, { type Option } from "@/components/SearchSelect";
import { ReportTitle, Toolbar, savePdf } from "@/components/reports/ReportKit";
import Drawer from "@/components/Drawer";
import { useAuth } from "@/lib/auth";
import { endpoints, fmtDate, type Customer, type Supplier, type GeneralLedger, type PartyOpenItems, type PartyItem, type PartySummary } from "@/lib/api";
import { fmtDrCr, fmtMoney, today } from "@/lib/fmt";
import { useI18n } from "@/lib/i18n";
import TopMessage from "@/components/TopMessage";

type PT = "CUSTOMER" | "SUPPLIER";

/** Customer / supplier statement: running ledger with voucher references, plus open bills and advances.
 *  With nobody picked it lists all customers (or suppliers), one line each. */
export default function PartyStatementPage() {
  const { t, dn, dnBoth, lang } = useI18n();
  const [type, setType] = useState<PT>("CUSTOMER");
  const [customers, setCustomers] = useState<Customer[]>([]);
  const [suppliers, setSuppliers] = useState<Supplier[]>([]);
  const [partyId, setPartyId] = useState("");
  const [from, setFrom] = useState("");
  const [to, setTo] = useState(today());
  const [accountId, setAccountId] = useState<string | null>(null);
  const [gl, setGl] = useState<GeneralLedger | null>(null);
  const [items, setItems] = useState<PartyOpenItems | null>(null);
  const [all, setAll] = useState<PartySummary | null>(null);
  const [bySp, setBySp] = useState(true);      // all customers: grouped under their salesperson
  const [spId, setSpId] = useState("");        // one salesperson only; "" = all, "none" = customers without one
  const [err, setErr] = useState("");
  const { user } = useAuth();
  const canMatch = user?.role === "ACCOUNTANT" || user?.role === "ADMIN";
  const [matching, setMatching] = useState<PartyItem | null>(null);   // advance being matched by hand
  const [picks, setPicks] = useState<Record<string, string>>({});
  const [matchErr, setMatchErr] = useState("");
  const [busy, setBusy] = useState(false);
  const reloadItems = () => partyId && endpoints.partyOpenItems(type, partyId).then(setItems).catch(() => {});

  useEffect(() => {
    endpoints.customers().then(setCustomers).catch(() => {});
    endpoints.suppliers().then(setSuppliers).catch(() => {});
    // opened from another page with ?type=CUSTOMER&id=… (e.g. the customer page): show that party at once
    const q = new URLSearchParams(window.location.search);
    if (q.get("type") === "SUPPLIER") setType("SUPPLIER");
    if (q.get("id")) setPartyId(q.get("id")!);
    endpoints.currentYear().then((y) => setFrom(y.startDate)).catch(() => setFrom(today().slice(0, 4) + "-01-01"));
  }, []);

  const opts: Option[] = useMemo(
    () => [{ value: "", label: type === "CUSTOMER" ? t("All Customers") : t("All Suppliers") },
      ...(type === "CUSTOMER" ? customers : suppliers).map((x: any) => ({ value: x.id, label: dn(x), sublabel: x.code, keywords: dnBoth(x) }))],
    [type, customers, suppliers, dn, dnBoth, t]);

  useEffect(() => {
    setGl(null); setItems(null); setAccountId(null); setErr("");
    if (!partyId) return;
    endpoints.partyLedger(type, partyId).then((r) => setAccountId(r.accountId ?? "")).catch((e) => setErr(e.message));
    endpoints.partyOpenItems(type, partyId).then(setItems).catch(() => {});
  }, [type, partyId]);

  // nobody picked: every party of this type, one line each
  useEffect(() => {
    setAll(null);
    if (partyId || !from || !to) return;
    let stale = false;
    setErr("");
    endpoints.partySummary(type, from, to).then((r) => { if (!stale) setAll(r); }).catch((e) => { if (!stale) setErr(e.message); });
    return () => { stale = true; };
  }, [type, partyId, from, to]);

  useEffect(() => {
    if (!accountId || !from || !to) return;
    endpoints.generalLedger(accountId, from, to).then(setGl).catch((e) => setErr(e.message));
  }, [accountId, from, to]);

  const grouped = type === "CUSTOMER" && bySp;
  const spName = (g: { name?: string; nameBn?: string }) => (g.name ? dn({ name: g.name, nameBn: g.nameBn }) : t("No salesperson"));
  const shownGroups = (all?.groups ?? []).filter((g) => !spId || (g.salespersonId || "none") === spId);
  const spOpts: Option[] = [{ value: "", label: t("All salespersons") },
    ...(all?.groups ?? []).map((g) => ({ value: g.salespersonId || "none", label: spName(g), sublabel: g.code, keywords: `${g.name ?? ""} ${g.nameBn ?? ""}` }))];

  const name = gl ? (lang === "bn" && gl.account.name_bn ? gl.account.name_bn : gl.account.name) : "";
  const sourceLabel = (s?: string) => ({
    SALES_DELIVERY: t("Sale"), SALES_INVOICE: t("Sale"), RECEIPT: t("Receipt"), PAYMENT: t("Payment"),
    GRN: t("Goods receipt"), SALES_RETURN: t("Credit note"), PURCHASE_RETURN: t("Debit note"), CHEQUE_BOUNCE: t("Cheque bounced"), CHEQUE_CHARGE: t("Bank charge"),
    REVERSAL: t("Reversal"), JOURNAL: t("Journal"),
  } as Record<string, string>)[s ?? ""] ?? s ?? "";

  /** Open the match drawer for an advance, pre-filled oldest bill first. */
  function startMatch(a: PartyItem) {
    let left = Number(a.open);
    const p: Record<string, string> = {};
    for (const b of items?.bills ?? []) {
      if (left <= 0) break;
      const take = Math.min(left, Number(b.open));
      p[b.id] = String(Math.round(take * 100) / 100);
      left -= take;
    }
    setPicks(p); setMatchErr(""); setMatching(a);
  }
  const picked = Math.round(Object.values(picks).reduce((s, v) => s + (Number(v) || 0), 0) * 100) / 100;

  async function saveMatch() {
    if (!matching) return;
    if (picked > Number(matching.open)) { setMatchErr(t("More than the advance has open.")); return; }
    const allocations = Object.entries(picks).filter(([, v]) => Number(v) > 0).map(([billId, v]) => ({ billId, amount: Number(v) }));
    if (allocations.length === 0) { setMatchErr(t("Enter an amount against at least one bill.")); return; }
    setBusy(true);
    try { await endpoints.matchBills(matching.id, allocations); setMatching(null); await reloadItems(); }
    catch (e: any) { setMatchErr(e.message); } finally { setBusy(false); }
  }

  async function unmatch(id: string) {
    setBusy(true); setErr("");
    try { await endpoints.unmatchItem(id); await reloadItems(); }
    catch (e: any) { setErr(e.message); } finally { setBusy(false); }
  }

  return (
    <div>
      <PageHeader crumbs={["Accounting", "Reports"]} title={t("Party statement")}
        subtitle={t("Customer or supplier account: every voucher with its reference, running balance and open bills.")} />

      <Toolbar onPdf={gl && accountId ? () => savePdf(() => endpoints.reportPdfQuery("reports/ledger", `accountId=${accountId}&from=${from}&to=${to}`, lang),
        `statement-${gl.account.code}${lang === "bn" ? "-bn" : ""}.pdf`, setErr)
        : all ? () => savePdf(() => endpoints.reportPdfQuery("reports/parties", `type=${type}&from=${from}&to=${to}${grouped ? `&bySalesperson=true${spId ? `&salespersonId=${spId}` : ""}` : ""}`, lang),
          `statement-all-${type.toLowerCase()}s${grouped ? "-by-salesperson" : ""}${lang === "bn" ? "-bn" : ""}.pdf`, setErr) : undefined}>
        <div className="field"><label>{t("Party type")}</label>
          <div className="flex gap-1">
            <button className={type === "CUSTOMER" ? "btn" : "btn-ghost"} onClick={() => { setType("CUSTOMER"); setPartyId(""); }}>{t("Customer")}</button>
            <button className={type === "SUPPLIER" ? "btn" : "btn-ghost"} onClick={() => { setType("SUPPLIER"); setPartyId(""); }}>{t("Supplier")}</button>
          </div></div>
        <div className="field" style={{ minWidth: 300 }}><label>{type === "CUSTOMER" ? t("Customer") : t("Supplier")}</label>
          <SearchSelect options={opts} value={partyId} onChange={setPartyId} placeholder={t("Search…")} /></div>
        <div className="field"><label>{t("From")}</label>
          <DateInput className="inp" value={from} onChange={(e) => setFrom(e.target.value)} /></div>
        <div className="field"><label>{t("To")}</label>
          <DateInput className="inp" value={to} onChange={(e) => setTo(e.target.value)} /></div>
        {type === "CUSTOMER" && !partyId && <>
          {bySp && <div className="field" style={{ minWidth: 220 }}><label>{t("Salesperson")}</label>
            <SearchSelect options={spOpts} value={spId} onChange={setSpId} placeholder={t("All salespersons")} /></div>}
          <label className="flex items-center gap-2 text-[13px] pb-1.5">
            <input type="checkbox" checked={bySp} onChange={(e) => { setBySp(e.target.checked); setSpId(""); }} />
            {t("Group by salesperson")}
          </label>
        </>}
      </Toolbar>
      <TopMessage err={err} />
      {!partyId && all && (
        <div className="report-sheet mb-6">
          <ReportTitle name={`${t("Party statement")}: ${type === "CUSTOMER" ? t("All Customers") : t("All Suppliers")}`}
            period={`${fmtDate(all.from)} – ${fmtDate(all.to)}`} />
          <p className="muted text-[12px] mb-2 no-print">{t("Click a row to open that party's full statement.")}</p>
          <div className="table-wrap">
            {grouped ? (
            <table className="rpt" style={{ minWidth: 1080 }}>
              <colgroup><col style={{ width: 100 }} /><col /><col style={{ width: 190 }} /><col style={{ width: 120 }} />
                <col style={{ width: 145 }} /><col style={{ width: 125 }} /><col style={{ width: 125 }} /><col style={{ width: 145 }} /></colgroup>
              <thead><tr>
                <th className="l">{t("Code")}</th><th className="l">{t("Customer")}</th>
                <th className="l">{t("Group")}</th><th className="l">{t("Mobile")}</th>
                <th className="n">{t("Opening balance")}</th><th className="n">{t("Debit")}</th>
                <th className="n">{t("Credit")}</th><th className="n">{t("Closing balance")}</th>
              </tr></thead>
              {shownGroups.map((g) => (
                <tbody key={g.salespersonId || "none"}>
                  <tr style={{ background: "var(--inp-fill)" }}>
                    <td colSpan={8} className="l font-semibold">{spName(g)} ({g.rows.length})</td></tr>
                  {g.rows.map((r) => {
                    const label = dn(r);
                    const under = r.under ? dn({ name: r.under, nameBn: r.underBn }) : "";
                    return (
                      <tr key={r.partyId} style={{ cursor: "pointer" }} onClick={() => setPartyId(r.partyId)}>
                        <td className="l font-mono text-[12px]">{r.code}</td>
                        <td className="l" title={label}>
                          <button type="button" className="text-brand" onClick={() => setPartyId(r.partyId)}>{label}</button></td>
                        <td className="l" title={under}>{under}</td>
                        <td className="l">{r.mobile ?? ""}</td>
                        <td className="n">{fmtDrCr(r.opening)}</td>
                        <td className="n">{fmtMoney(r.debit)}</td><td className="n">{fmtMoney(r.credit)}</td>
                        <td className="n">{fmtDrCr(r.closing)}</td>
                      </tr>
                    );
                  })}
                  <tr className="font-semibold">
                    <td colSpan={4} className="l">{t("Subtotal")}: {spName(g)}</td>
                    <td className="n">{fmtDrCr(g.opening)}</td>
                    <td className="n">{fmtMoney(g.debit)}</td><td className="n">{fmtMoney(g.credit)}</td>
                    <td className="n">{fmtDrCr(g.closing)}</td>
                  </tr>
                </tbody>
              ))}
              {shownGroups.length === 0 && <tbody><tr><td colSpan={8} className="l muted">{t("No transactions in this period.")}</td></tr></tbody>}
              {!spId && <tfoot><tr>
                <td colSpan={4} className="l">{t("Grand total")} ({all.rows.length})</td>
                <td className="n">{fmtDrCr(all.totals.opening)}</td>
                <td className="n">{fmtMoney(all.totals.debit)}</td><td className="n">{fmtMoney(all.totals.credit)}</td>
                <td className="n">{fmtDrCr(all.totals.closing)}</td>
              </tr></tfoot>}
            </table>
            ) : (
            <table className="rpt" style={{ minWidth: 820 }}>
              <colgroup><col style={{ width: 120 }} /><col /><col style={{ width: 150 }} />
                <col style={{ width: 130 }} /><col style={{ width: 130 }} /><col style={{ width: 150 }} /></colgroup>
              <thead><tr>
                <th className="l">{t("Code")}</th><th className="l">{type === "CUSTOMER" ? t("Customer") : t("Supplier")}</th>
                <th className="n">{t("Opening balance")}</th><th className="n">{t("Debit")}</th>
                <th className="n">{t("Credit")}</th><th className="n">{t("Closing balance")}</th>
              </tr></thead>
              <tbody>
                {all.rows.map((r) => {
                  const label = lang === "bn" && r.nameBn ? r.nameBn : r.name;
                  return (
                    <tr key={r.code} style={{ cursor: "pointer" }} onClick={() => setPartyId(r.partyId)}>
                      <td className="l font-mono text-[12px]">{r.code}</td>
                      <td className="l" title={label}>
                        <button type="button" className="text-brand" onClick={() => setPartyId(r.partyId)}>{label}</button></td>
                      <td className="n">{fmtDrCr(r.opening)}</td>
                      <td className="n">{fmtMoney(r.debit)}</td><td className="n">{fmtMoney(r.credit)}</td>
                      <td className="n">{fmtDrCr(r.closing)}</td>
                    </tr>
                  );
                })}
                {all.rows.length === 0 && <tr><td colSpan={6} className="l muted">{t("No transactions in this period.")}</td></tr>}
              </tbody>
              <tfoot><tr>
                <td colSpan={2} className="l">{t("Total")} ({all.rows.length})</td>
                <td className="n">{fmtDrCr(all.totals.opening)}</td>
                <td className="n">{fmtMoney(all.totals.debit)}</td><td className="n">{fmtMoney(all.totals.credit)}</td>
                <td className="n">{fmtDrCr(all.totals.closing)}</td>
              </tr></tfoot>
            </table>
            )}
          </div>
        </div>
      )}
      {partyId && accountId === "" && <p className="muted text-sm">{t("Nothing has been posted to this party yet.")}</p>}

      {gl && (
        <div className="report-sheet mb-6">
          <ReportTitle name={`${t("Party statement")}: ${gl.account.code} · ${name}`}
            period={`${fmtDate(gl.from)} – ${fmtDate(gl.to)}`} />
          <div className="table-wrap">
            <table className="rpt" style={{ minWidth: 820 }}>
              <colgroup><col style={{ width: 94 }} /><col style={{ width: 110 }} /><col style={{ width: 150 }} /><col />
                <col style={{ width: 112 }} /><col style={{ width: 112 }} /><col style={{ width: 130 }} /></colgroup>
              <thead><tr>
                <th className="l">{t("Date")}</th><th className="l">{t("Type")}</th><th className="l">{t("Reference")}</th>
                <th className="l">{t("Narration")}</th>
                <th className="n">{t("Debit")}</th><th className="n">{t("Credit")}</th><th className="n">{t("Balance")}</th>
              </tr></thead>
              <tbody>
                <tr className="grp">
                  <td colSpan={6} className="l">{t("Opening balance")}</td>
                  <td className="n">{fmtDrCr(gl.openingBalance)}</td>
                </tr>
                {gl.rows.map((r, i) => (
                  <tr key={i}>
                    <td className="l">{fmtDate(r.date)}</td>
                    <td className="l">{sourceLabel(r.sourceType)}</td>
                    <td className="l font-mono text-[12px]" title={r.entryNo}>{r.refNo ?? r.entryNo}</td>
                    <td className="l" title={r.narration}>{r.narration}</td>
                    <td className="n">{fmtMoney(r.debit)}</td><td className="n">{fmtMoney(r.credit)}</td>
                    <td className="n">{fmtDrCr(r.balance)}</td>
                  </tr>
                ))}
                {gl.rows.length === 0 && <tr><td colSpan={7} className="l muted">{t("No transactions in this period.")}</td></tr>}
              </tbody>
              <tfoot><tr>
                <td colSpan={4} className="l">{t("Total / closing balance")}</td>
                <td className="n">{fmtMoney(gl.totalDebit)}</td><td className="n">{fmtMoney(gl.totalCredit)}</td>
                <td className="n">
                  {Math.abs(gl.closingBalance) < 0.005 && (gl.totalDebit > 0 || gl.totalCredit > 0)
                    ? <>0.00 <span className="chip ml-1">{t("Fully paid")}</span></>
                    : fmtDrCr(gl.closingBalance)}
                </td>
              </tr></tfoot>
            </table>
          </div>
        </div>
      )}

      {/* open items + Match/Unmatch: on screen only, never on the printed statement */}
      {items && (items.bills.length > 0 || items.advances.length > 0) && (
        <div className="card table-wrap no-print">
          <table className="tbl" style={{ minWidth: 700 }}>
            <thead><tr>
              <th style={{ textAlign: "left" }}>{t("Open item")}</th>
              <th style={{ textAlign: "left" }}>{t("Bill date")}</th>
              <th style={{ textAlign: "left" }}>{t("Due date")}</th>
              <th style={{ textAlign: "right" }}>{t("Amount")}</th>
              <th style={{ textAlign: "right" }}>{t("Open")}</th>
              <th style={{ textAlign: "left" }}>{t("Status")}</th>
              {canMatch && <th />}
            </tr></thead>
            <tbody>
              {items.bills.map((b) => (
                <tr key={b.id}>
                  <td className="font-mono text-[13px]">{b.docNo ?? "—"}</td>
                  <td>{fmtDate(b.docDate)}</td>
                  <td style={b.dueDate < today() ? { color: "#b91c1c" } : undefined}>{fmtDate(b.dueDate)}</td>
                  <td className="num">{fmtMoney(b.amount)}</td>
                  <td className="num font-medium">{fmtMoney(b.open)}</td>
                  <td><span className="chip bg-slate-100 text-slate-600">{b.status === "PART" ? t("Part paid") : t("Unpaid")}</span>
                    {b.held && <span className="chip ml-1 bg-slate-100 text-slate-600" title={t("Kept out of automatic matching; match it by hand")}>{t("Held")}</span>}</td>
                  {canMatch && <td className="text-right">{b.status === "PART" &&
                    <button className="btn-ghost text-xs" disabled={busy} onClick={() => unmatch(b.id)}>{t("Unmatch")}</button>}</td>}
                </tr>
              ))}
              {items.advances.map((a) => (
                <tr key={a.id}>
                  <td className="font-mono text-[13px]">{a.docNo ?? "—"}</td>
                  <td>{fmtDate(a.docDate)}</td>
                  <td />
                  <td className="num">{fmtMoney(a.amount)}</td>
                  <td className="num font-medium">-{fmtMoney(a.open)}</td>
                  <td><span className="chip bg-slate-100 text-slate-600">{t("Advance")}</span>
                    {a.held && <span className="chip ml-1 bg-slate-100 text-slate-600" title={t("Kept out of automatic matching; match it by hand")}>{t("Held")}</span>}</td>
                  {canMatch && <td className="text-right whitespace-nowrap">
                    {items.bills.length > 0 && <button className="btn text-xs" disabled={busy} onClick={() => startMatch(a)}>{t("Match")}</button>}
                    {Number(a.open) < Number(a.amount) &&
                      <button className="btn-ghost text-xs ml-1" disabled={busy} onClick={() => unmatch(a.id)}>{t("Unmatch")}</button>}</td>}
                </tr>
              ))}
              {canMatch && (items.matched ?? []).map((m) => (
                <tr key={m.id} className="muted">
                  <td className="font-mono text-[13px]">{m.docNo ?? "—"}</td>
                  <td>{fmtDate(m.docDate)}</td>
                  <td />
                  <td className="num">{fmtMoney(m.amount)}</td>
                  <td className="num">0.00</td>
                  <td><span className="chip bg-slate-100 text-slate-600">{t("Fully matched")}</span></td>
                  <td className="text-right"><button className="btn-ghost text-xs" disabled={busy} onClick={() => unmatch(m.id)}>{t("Unmatch")}</button></td>
                </tr>
              ))}
            </tbody>
            <tfoot><tr>
              <td colSpan={4} className="text-right font-medium">{type === "CUSTOMER" ? t("Receivable") : t("Payable")}</td>
              <td className="num font-semibold">{fmtMoney(items.balance)}</td>
              <td />
              {canMatch && <td />}
            </tr></tfoot>
          </table>
        </div>
      )}

      <Drawer open={!!matching} onClose={() => setMatching(null)}
        title={`${t("Match advance")} ${matching?.docNo ?? ""}`}
        subtitle={matching ? `${t("Open")} ${fmtMoney(matching.open)} · ${t("matched")} ${fmtMoney(picked)}` : undefined}
        footer={<>
          <button className="btn-ghost" onClick={() => setMatching(null)}>{t("Cancel")}</button>
          <button className="btn" onClick={saveMatch} disabled={busy}>{busy ? "…" : t("Save")}</button>
        </>}>
        <div>
          <table className="tbl">
            <thead><tr>
              <th style={{ textAlign: "left" }}>{t("Bill")}</th>
              <th style={{ textAlign: "left" }}>{t("Due date")}</th>
              <th style={{ textAlign: "right" }}>{t("Open")}</th>
              <th style={{ textAlign: "right" }}>{t("Match")}</th>
            </tr></thead>
            <tbody>
              {(items?.bills ?? []).map((b) => (
                <tr key={b.id}>
                  <td className="font-mono text-[13px]">{b.docNo ?? "—"}<div className="text-[11px] muted">{fmtDate(b.docDate)}</div></td>
                  <td>{fmtDate(b.dueDate)}</td>
                  <td className="num">{fmtMoney(b.open)}</td>
                  <td className="num"><input className="inp num" style={{ width: 110 }} type="number" min={0} max={b.open}
                    value={picks[b.id] ?? ""} onChange={(e) => setPicks({ ...picks, [b.id]: e.target.value })} /></td>
                </tr>
              ))}
            </tbody>
          </table>
          <div className="h-4 leading-4 text-[12px] mt-2" style={{ color: "var(--st-bounced-fg)" }}>{matchErr}</div>
          <p className="text-[12px] muted mt-2">{t("Whatever is not matched stays on the party as an advance. Hand matches are kept if the bills are rebuilt.")}</p>
        </div>
      </Drawer>
    </div>
  );
}
