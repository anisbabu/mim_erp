"use client";
import { useEffect, useMemo, useState } from "react";
import DateInput from "@/components/DateInput";
import PageHeader from "@/components/PageHeader";
import SearchSelect, { type Option } from "@/components/SearchSelect";
import TopMessage from "@/components/TopMessage";
import { savePdf } from "@/components/reports/ReportKit";
import { endpoints, fmtDate, type CreditCustomer } from "@/lib/api";
import { fmtDrCr, today } from "@/lib/fmt";
import { downloadXlsx } from "@/lib/xlsx";
import { useI18n } from "@/lib/i18n";

type Filter = "ALL" | "PAID" | "DUE";

/** Every credit customer with the balance on a date; prints the New Year letter: dues cleared, or the amount due. */
export default function CreditCustomersPage() {
  const { t, lang, dn } = useI18n();
  const [upTo, setUpTo] = useState(today());
  const [letterDate, setLetterDate] = useState(today());
  const [due, setDue] = useState(false);   // which letter: false = all dues cleared, true = states the amount due
  const [letterhead, setLetterhead] = useState(true);
  const [rows, setRows] = useState<CreditCustomer[] | null>(null);
  const [filter, setFilter] = useState<Filter>("ALL");
  const [groupId, setGroupId] = useState("");
  const [soldOnly, setSoldOnly] = useState(false);
  const [q, setQ] = useState("");
  const [picked, setPicked] = useState<Set<string>>(new Set());
  const [busy, setBusy] = useState(false);
  const [err, setErr] = useState("");

  useEffect(() => {
    if (!upTo) return;
    let stop = false;
    setRows(null); setErr(""); setPicked(new Set());   // who is paid up depends on the date
    endpoints.creditCustomers(upTo).then((r) => { if (!stop) setRows(r); }).catch((e) => { if (!stop) setErr(e.message); });
    return () => { stop = true; };
  }, [upTo]);

  const owes = (c: CreditCustomer) => Number(c.balance) > 0;
  const groupName = (c: CreditCustomer) => (c.group ? dn({ name: c.group, nameBn: c.groupBn }) : "");
  const groupOpts: Option[] = useMemo(() => {
    const m = new Map((rows ?? []).filter((c) => c.groupId).map((c) => [c.groupId!, groupName(c)]));
    return [{ value: "", label: t("All groups") }, ...[...m].sort((a, b) => a[1].localeCompare(b[1])).map(([value, label]) => ({ value, label }))];
  // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [rows, lang]);

  // everything but the paid / due choice, so its buttons can show how many each holds
  const base = useMemo(() => {
    const words = q.toLowerCase().split(/\s+/).filter(Boolean);
    return (rows ?? []).filter((c) => (!groupId || c.groupId === groupId) && (!soldOnly || c.lastSale)
      && words.every((w) => `${c.code} ${c.name} ${c.nameBn ?? ""} ${c.mobile ?? ""}`.toLowerCase().includes(w)));
  }, [rows, q, groupId, soldOnly]);
  const shown = base.filter((c) => filter === "ALL" || (filter === "DUE") === owes(c));
  const count = (f: Filter) => base.filter((c) => f === "ALL" || (f === "DUE") === owes(c)).length;
  const fits = (c: CreditCustomer) => owes(c) === due;   // the chosen letter is true for this customer
  const free = shown.filter(fits);
  const allTicked = free.length > 0 && free.every((c) => picked.has(c.id));
  const total = shown.reduce((s, c) => s + Number(c.balance), 0);
  const status = (c: CreditCustomer) => (owes(c) ? t("Due") : Number(c.balance) < 0 ? t("Advance") : t("Paid in full"));

  const toggle = (ids: string[], on: boolean) => setPicked((p) => { const n = new Set(p); ids.forEach((i) => (on ? n.add(i) : n.delete(i))); return n; });

  async function letters() {
    setBusy(true); setErr("");
    await savePdf(() => endpoints.customerLettersPdf({ customerIds: [...picked], letterDate, paidUpTo: upTo, letterhead, due }), `customer-letters-${due ? "due" : "paid"}-${letterDate}.pdf`, setErr);
    setBusy(false);
  }
  const heads = () => ["#", t("Code"), t("Customer"), t("Group"), t("Mobile"), t("Last credit sale"), t("Balance"), t("Status")];
  const sub = () => [`${t("As at")} ${fmtDate(upTo)}`, groupId ? groupOpts.find((g) => g.value === groupId)?.label : "", filter === "PAID" ? t("Paid in full") : filter === "DUE" ? t("Has due") : ""].filter(Boolean).join("  ·  ");
  const file = `credit-customers-${upTo}${lang === "bn" ? "-bn" : ""}`;
  const listPdf = () => savePdf(() => endpoints.stockTablePdf({
    title: t("Credit customer list"), subtitle: sub(), noAsOf: true, fontSize: 8,
    columns: heads().map((label, i) => ({ label, align: i === 6 ? "R" : "L", weight: [0.6, 1, 4, 2.6, 1.6, 1.5, 1.9, 1.4][i] })),
    rows: shown.map((c, i) => [String(i + 1), c.code, dn(c), groupName(c), c.mobile ?? "", c.lastSale ? fmtDate(c.lastSale) : "", fmtDrCr(c.balance), status(c)]),
    total: ["", "", `${t("Total")} (${shown.length})`, "", "", "", fmtDrCr(total), ""],
  }, lang), `${file}.pdf`, setErr);
  const excel = () => downloadXlsx(`${file}.xlsx`, [
    { cells: [t("Credit customer list")], bold: true }, [sub()], [], { cells: heads(), bold: true },
    ...shown.map((c, i) => [i + 1, c.code, dn(c), groupName(c), c.mobile, c.lastSale ? fmtDate(c.lastSale) : "", Number(c.balance), status(c)]),
    { cells: ["", "", t("Total"), "", "", "", total, ""], bold: true }], "Credit customers");

  return (
    <div>
      <PageHeader crumbs={["Accounting", "Reports"]} title={t("Credit customers & letters")}
        subtitle={t("Every credit customer with the balance on a date, and New Year letters to print.")}
        actions={<>
          <button type="button" className="btn btn-print" disabled={!shown.length} onClick={listPdf}>{t("Download PDF")}</button>
          <button type="button" className="btn btn-print" disabled={!shown.length} onClick={excel}>{t("Download Excel")}</button>
        </>} />
      <div className="flex flex-wrap items-end gap-3 mb-3">
        <div className="field" style={{ width: 170 }}><label>{t("Balance as at")}</label>
          <DateInput className="inp" value={upTo} max={today()} onChange={(e) => setUpTo(e.target.value)} /></div>
        <div className="field" style={{ minWidth: 260 }}><label>{t("Group")}</label>
          <SearchSelect options={groupOpts} value={groupId} onChange={setGroupId} placeholder={t("All groups")} /></div>
        <input className="inp" style={{ width: 260 }} value={q} onChange={(e) => setQ(e.target.value)} placeholder={t("Search name, code or mobile…")} />
        <div className="flex gap-1">
          {([["ALL", "All"], ["PAID", "Paid in full"], ["DUE", "Has due"]] as const).map(([k, label]) => (
            <button key={k} type="button" aria-pressed={filter === k} className={`${filter === k ? "btn" : "btn-ghost"} btn-sm`}
              onClick={() => setFilter(k)}>{t(label)} ({count(k)})</button>))}
        </div>
        <label className="flex items-center gap-2 text-[13px] pb-1.5">
          <input type="checkbox" checked={soldOnly} onChange={(e) => setSoldOnly(e.target.checked)} />{t("Only with credit sales here")}</label>
      </div>
      <div className="card p-3 mb-3">
        <div className="flex flex-wrap items-end gap-4">
          <div className="field"><label>{t("Letter")}</label>
            <div className="flex gap-1">
              {([[false, "Dues cleared"], [true, "Amount due"]] as const).map(([d, label]) => (
                <button key={label} type="button" aria-pressed={due === d} className={due === d ? "btn" : "btn-ghost"}
                  onClick={() => { setDue(d); setFilter(d ? "DUE" : "PAID"); setPicked(new Set()); }}>{t(label)}</button>))}
            </div></div>
          <div className="field" style={{ width: 170 }}><label>{t("Letter date")}</label>
            <DateInput className="inp" value={letterDate} onChange={(e) => setLetterDate(e.target.value)} /></div>
          <label className="flex items-center gap-2 text-[13px] pb-1.5" title={t("Untick when printing on the company pad")}>
            <input type="checkbox" checked={letterhead} onChange={(e) => setLetterhead(e.target.checked)} />{t("Print letterhead")}
            <span className="muted">({t("Untick when printing on the company pad")})</span></label>
          <button type="button" className="btn btn-print" disabled={busy || !picked.size || !letterDate} onClick={letters}>
            {busy ? t("Generating…") : `${t("Download letters")} (${picked.size})`}</button>
        </div>
        <div className="h-4 leading-4 text-[11px] muted mt-1">{due ? t("This letter states the amount due and asks for payment. Only customers with a due can be ticked.") : t("The letter says all dues are paid, so customers with a due cannot be ticked.")}</div>
      </div>
      <TopMessage err={err} />
      {!rows && !err && <p className="muted">{t("Loading…")}</p>}
      {rows && <div className="card table-wrap">
        <table className="tbl tbl-striped" style={{ minWidth: 960 }}>
          <thead><tr>
            <th style={{ width: 36 }}><input type="checkbox" aria-label={t("Tick all shown")} title={t("Tick all shown")} disabled={!free.length}
              checked={allTicked} onChange={(e) => toggle(free.map((c) => c.id), e.target.checked)} /></th>
            <th>{t("Code")}</th><th>{t("Customer")}</th><th>{t("Group")}</th><th>{t("Mobile")}</th><th>{t("Last credit sale")}</th>
            <th className="num">{t("Balance")}</th><th>{t("Status")}</th></tr></thead>
          <tbody>
            {!shown.length && <tr><td colSpan={8} className="muted">{t("No customers found.")}</td></tr>}
            {shown.map((c) => (
              <tr key={c.id}>
                <td><input type="checkbox" aria-label={dn(c)} disabled={!fits(c)} checked={picked.has(c.id)} onChange={(e) => toggle([c.id], e.target.checked)} /></td>
                <td className="font-mono text-[12px] whitespace-nowrap">{c.code}</td><td>{dn(c)}</td><td>{groupName(c)}</td><td>{c.mobile}</td>
                <td>{c.lastSale ? fmtDate(c.lastSale) : ""}</td><td className="num">{fmtDrCr(c.balance)}</td>
                <td><span className="chip whitespace-nowrap" style={owes(c) ? { color: "var(--role-danger)" } : undefined}>{status(c)}</span></td>
              </tr>))}
          </tbody>
          {shown.length > 0 && <tfoot><tr className="font-semibold"><td /><td colSpan={5}>{t("Total")} ({shown.length})</td><td className="num">{fmtDrCr(total)}</td><td /></tr></tfoot>}
        </table>
      </div>}
    </div>
  );
}
