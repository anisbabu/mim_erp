"use client";

import { useEffect, useMemo, useRef, useState } from "react";
import { ArrowRight } from "lucide-react";
import DateInput from "@/components/DateInput";
import SearchSelect, { type Option } from "@/components/SearchSelect";
import TopMessage from "@/components/TopMessage";
import { endpoints, type Employee, type LedgerRow } from "@/lib/api";
import { fmtMoney, today } from "@/lib/fmt";
import { useI18n } from "@/lib/i18n";
import { useStepCheck, type Problem } from "@/lib/useStepCheck";

export type SalaryMode = "DUE" | "PAID";

const SALARY_LEDGER = "A-SA-";   // group "Salary Advance": one ledger per employee, named "<employee> (Salary)"
const isOpen = (l: LedgerRow) => l.code.startsWith(SALARY_LEDGER) && !/^\(close/i.test(l.name);
const key = (s: string) => s.replace(/\s*\(salary\)\.?\s*$/i, "").trim().toLowerCase();
const round = (n: number) => Math.round(n * 100) / 100;

/**
 * Salary for all active employees in one entry, on each employee's own salary ledger.
 *   DUE:  debit Salary & Wages (total)  · credit every employee
 *   PAID: debit every employee          · credit cash / bank (total)
 * An employee ledger in credit = salary we still owe; in debit = advance taken.
 */
export default function SalaryForm({ mode, ledgers, onPosted }: { mode: SalaryMode; ledgers: LedgerRow[]; onPosted: () => void }) {
  const { t, lang, dnBoth } = useI18n();
  const due = mode === "DUE";
  const [employees, setEmployees] = useState<Employee[] | null>(null);
  const [failed, setFailed] = useState(false);
  const [amounts, setAmounts] = useState<Record<string, string>>({});   // ledger id -> amount
  const [otherId, setOtherId] = useState(() => ledgers.find((l) => l.code === (due ? "5300" : "1000"))?.id ?? "");
  const [entryDate, setEntryDate] = useState(today());
  const [note, setNote] = useState<string | null>(null);                // null = use the suggested narration
  const [q, setQ] = useState("");
  const [msg, setMsg] = useState<{ kind: "ok" | "err"; text: string } | null>(null);
  const [busy, setBusy] = useState(false);
  const table = useRef<HTMLTableElement>(null);

  function load() {
    setFailed(false);
    endpoints.employees().then(setEmployees).catch(() => setFailed(true));
  }
  useEffect(load, []);

  const month = entryDate ? new Date(entryDate + "T00:00:00").toLocaleDateString(lang === "bn" ? "bn-BD" : "en-GB", { month: "long", year: "numeric" }) : "";
  const narration = note ?? `${due ? t("Salary due") : t("Salary paid")} - ${month}`;

  const { rows, missing } = useMemo(() => {
    const byName = new Map(ledgers.filter(isOpen).map((l) => [key(l.name), l]));
    const active = (employees ?? []).filter((e) => e.active).sort((a, b) => a.name.localeCompare(b.name));
    return {
      rows: active.flatMap((e) => { const l = byName.get(key(e.name)); return l ? [{ e, l, now: Number(l.closing) }] : []; }),
      missing: active.filter((e) => !byName.has(key(e.name))),
    };
  }, [employees, ledgers]);
  const ename = (e: Employee) => (lang === "bn" && e.nameBn ? e.nameBn : e.name);
  const words = q.toLowerCase().split(/\s+/).filter(Boolean);
  const shown = rows.filter(({ e }) => words.every((w) => `${e.name} ${e.nameBn ?? ""} ${e.code} ${e.designation ?? ""}`.toLowerCase().includes(w)));

  const others: Option[] = useMemo(() => {
    const cash = (l: LedgerRow) => /^(10\d\d|1300)$/.test(l.code);   // cash, banks, petty cash first
    const list = ledgers.filter((l) => !l.party_type && l.type === (due ? "EXPENSE" : "ASSET") && !l.code.startsWith(SALARY_LEDGER));
    return [...list.filter(cash), ...list.filter((l) => !cash(l))].map((l) => ({
      value: l.id, label: `${l.code} · ${lang === "bn" && l.name_bn ? l.name_bn : l.name}`, keywords: dnBoth(l) }));
  }, [ledgers, due, lang, dnBoth]);

  const val = (id: string) => Number(amounts[id]) || 0;
  const filled = rows.filter(({ l }) => val(l.id) > 0);
  const total = round(filled.reduce((s, { l }) => s + val(l.id), 0));
  const other = ledgers.find((l) => l.id === otherId);
  const otherNow = Number(other?.closing ?? 0);
  const otherAfter = round(otherNow + (due ? total : -total));

  const suggestion = (r: (typeof rows)[number]) => (due
    ? Number(r.e.grossSalary ?? 0) || Number(r.e.basicSalary) + Number(r.e.transport)
    : Math.max(0, -r.now));
  const canFill = rows.some((r) => suggestion(r) > 0);
  const fillAll = () => setAmounts(Object.fromEntries(rows.filter((r) => suggestion(r) > 0).map((r) => [r.l.id, String(round(suggestion(r)))])));

  const negative = rows.find(({ l }) => val(l.id) < 0);
  const problem: Problem = !otherId ? { key: "other", text: t("Select a ledger.") }
    : negative ? { key: "amounts", text: `${ename(negative.e)}: ${t("Amount must be positive.")}` }
    : filled.length === 0 ? { key: "amounts", text: t("Enter the amount for at least one employee.") } : null;
  const check = useStepCheck(problem);

  async function post() {
    setMsg(null);
    if (check.stop()) return;
    setBusy(true);
    const line = (accountId: string, amount: number, debit: boolean) => ({ accountId, debit: debit ? amount : 0, credit: debit ? 0 : amount });
    const people = filled.map(({ l }) => line(l.id, val(l.id), !due));
    const sum = line(otherId, total, due);
    try {
      const res = await endpoints.postJournal({ entryDate, narration, lines: due ? [sum, ...people] : [...people, sum] });
      setMsg({ kind: "ok", text: `${t("Journal entry")} ${res.entryNo} ✓` });
      setAmounts({}); setNote(null);
      onPosted();
    } catch (e: any) { setMsg({ kind: "err", text: e.message }); } finally { setBusy(false); }
  }

  /** Enter goes to the next employee's amount. */
  function next(el: HTMLInputElement) {
    const all = Array.from(table.current?.querySelectorAll<HTMLInputElement>("input[data-amt]") ?? []);
    all[all.indexOf(el) + 1]?.focus();
  }

  const balance = (n: number) => (Math.abs(n) < 0.005 ? <span className="muted">0.00</span>
    : <span className="chip" style={n < 0 ? { background: "var(--st-today-bg)", color: "var(--st-today-fg)" } : { background: "var(--st-pending-bg)", color: "var(--st-pending-fg)" }}>
        {n < 0 ? t("Due") : t("Advance")} {fmtMoney(Math.abs(n))}</span>);
  const stick = { position: "sticky" as const, top: 0, zIndex: 1, background: "var(--surface)" };

  return (
    <div>
      <p className="text-[13px] mb-4">{due
        ? t("Records the salary earned this month but not paid yet. Salary expense goes up (debit), and each employee's due goes up (credit).")
        : t("Records salary paid to employees. Each employee's due goes down (debit), and cash or bank goes down (credit).")}</p>

      <div className="form-grid cols-3 mb-2">
        <div className="field"><label>{t("Date")}</label>
          <DateInput className="inp" value={entryDate} onChange={(e) => setEntryDate(e.target.value)} /></div>
        <div className={`field ${check.bad("other")}`}><label>{due ? t("Salary expense ledger (debit)") : t("Paid from (credit)")} <span className="req">*</span></label>
          <SearchSelect options={others} value={otherId} onChange={setOtherId} placeholder={t("Search ledger by name or code…")} /></div>
        <div className="field"><label>{t("Narration")}</label>
          <input className="inp" value={narration} onChange={(e) => setNote(e.target.value)} /></div>
      </div>

      {failed && <div className="note mb-3 flex flex-wrap items-center gap-3" role="alert">
        <span>{t("Could not load the employee list.")}</span>
        <button type="button" className="btn-ghost btn-sm" onClick={load}>{t("Try again")}</button></div>}

      <div className="flex flex-wrap items-center gap-2 mb-2">
        <input className="inp" style={{ maxWidth: 260 }} placeholder={t("Search employee…")} value={q} onChange={(e) => setQ(e.target.value)} />
        <span className="chip bg-slate-100 text-slate-600">{rows.length} {t("active employees")}</span>
        <div className="flex-1" />
        <button type="button" className="btn-ghost btn-sm" disabled={!canFill} onClick={fillAll}
          title={canFill ? undefined : due ? t("No salary amounts are saved in HR yet.") : t("Nobody has salary due.")}>
          {due ? t("Fill monthly salary from HR") : t("Fill all due amounts")}</button>
        <button type="button" className="btn-ghost btn-sm" onClick={() => setAmounts({})}>{t("Clear")}</button>
      </div>

      <div className={`table-wrap ${check.bad("amounts")}`} style={{ maxHeight: "60vh", overflowY: "auto" }}>
        <table className="tbl" style={{ minWidth: 680 }} ref={table}>
          <thead><tr>
            <th className="text-center" style={{ ...stick, width: 40 }}>#</th>
            <th style={{ ...stick, textAlign: "left" }}>{t("Employee")}</th>
            <th style={{ ...stick, width: 170, textAlign: "right" }}>{t("Balance now")}</th>
            <th className="num over-inp" style={{ ...stick, width: 160 }}>{due ? t("Salary") : t("Paid now")}</th>
            <th style={{ ...stick, width: 190, textAlign: "right" }}>{t("Balance after")}</th>
          </tr></thead>
          <tbody>
            {shown.map(({ e, l, now }, i) => (
              <tr key={e.id}>
                <td className="muted text-center">{i + 1}</td>
                <td>{ename(e)} <span className="text-[12px] muted ml-1">{e.code}{e.designation ? ` · ${e.designation}` : ""}</span></td>
                <td className="num">{balance(now)}</td>
                <td><input data-amt className="inp num" style={{ width: "100%" }} type="number" min={0} step="0.01" aria-label={`${ename(e)} ${t("Amount")}`}
                  value={amounts[l.id] ?? ""} onChange={(ev) => setAmounts((a) => ({ ...a, [l.id]: ev.target.value }))}
                  onKeyDown={(ev) => { if (ev.key === "Enter") { ev.preventDefault(); next(ev.currentTarget); } }} /></td>
                <td className="num">{val(l.id) > 0 ? <span className="inline-flex items-center gap-1"><ArrowRight size={13} className="muted" />{balance(round(now + (due ? -val(l.id) : val(l.id))))}</span> : ""}</td>
              </tr>
            ))}
            {employees && shown.length === 0 && <tr><td colSpan={5} className="muted" style={{ padding: 16 }}>{t("No matches")}</td></tr>}
            {!employees && !failed && <tr><td colSpan={5} className="muted" style={{ padding: 16 }}>{t("Loading…")}</td></tr>}
          </tbody>
        </table>
      </div>
      {missing.length > 0 && <p className="text-[12px] muted mt-2">{t("No salary ledger, so not listed")}: {missing.map(ename).join(", ")}</p>}

      <div className="mt-4 flex flex-wrap items-center gap-3">
        <div className="text-[13px]">
          <div><b>{filled.length}</b> {t("employees")} · {t("Total")} <b>{fmtMoney(total, "0.00")}</b></div>
          <div className="muted">{due
            ? `${t("Debit")} ${other?.name ?? "—"} ${fmtMoney(total, "0.00")} · ${t("Credit")} ${t("employees")} ${fmtMoney(total, "0.00")}`
            : `${t("Debit")} ${t("employees")} ${fmtMoney(total, "0.00")} · ${t("Credit")} ${other?.name ?? "—"} ${fmtMoney(total, "0.00")}`}</div>
          {!due && other && <div className="muted">{other.name}: {t("Balance now")} {fmtMoney(otherNow, "0.00")} → {t("Balance after")} {fmtMoney(otherAfter, "0.00")}
            {total > 0 && otherAfter < 0 && <span className="chip ml-2" style={{ background: "var(--st-today-bg)", color: "var(--st-today-fg)" }}>{t("Balance goes below zero. Check the amount.")}</span>}</div>}
        </div>
        <div className="flex-1" />
        <button type="button" className="btn" onClick={post} disabled={busy || !employees}>{busy ? "…" : t("Post")}</button>
      </div>
      <TopMessage msg={check.msg ?? msg} />
    </div>
  );
}
