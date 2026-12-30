"use client";

import { Fragment, useCallback, useEffect, useMemo, useState } from "react";
import { ArrowRight, Lightbulb, Scale } from "lucide-react";
import DateInput from "@/components/DateInput";
import { TrashIcon } from "@/components/Icons";
import SearchSelect, { type Option } from "@/components/SearchSelect";
import TopMessage from "@/components/TopMessage";
import { endpoints, type LedgerRow } from "@/lib/api";
import { fmtMoney, today } from "@/lib/fmt";
import { useI18n } from "@/lib/i18n";
import { useStepCheck, type Problem } from "@/lib/useStepCheck";
import SalaryForm, { type SalaryMode } from "./SalaryForm";

type Side = "debit" | "credit";
/** auto = the user has not typed this line's amount, so the form keeps it at whatever balances the entry.
 *  side = the only side the line takes an amount on: the first line is a debit, the second a credit. */
type Line = { id: number; accountId: string; debit: string; credit: string; auto: boolean; side: Side; prefer?: string };
let lineId = 0;
const blank = (side: Side): Line => ({ id: ++lineId, accountId: "", debit: "", credit: "", auto: true, side });

/** Ready-made entries: ledger codes of the debit and credit line; `type:X` = let the user pick, type X listed first.
 *  `salary` opens the sheet with all active employees instead. */
const TEMPLATES: { label: string; dr?: string; cr?: string; salary?: SalaryMode }[] = [
  { label: "Expense paid in cash", dr: "type:EXPENSE", cr: "1000" },
  { label: "Salary due (not paid yet)", salary: "DUE" },
  { label: "Due salary paid", salary: "PAID" },
  { label: "Bank charge", dr: "5600", cr: "type:ASSET" },
  { label: "Owner puts money in", dr: "1000", cr: "3000" },
  { label: "Owner takes money out", dr: "3000", cr: "1000" },
  { label: "Loan received", dr: "1000", cr: "2500" },
];

const TYPE_LABEL: Record<string, string> = { ASSET: "Asset", LIABILITY: "Liability", EQUITY: "Equity", INCOME: "Income", EXPENSE: "Expense" };
const CASH = ["1000", "1300"];
/** Cash ledgers (Cash, Petty Cash, ".cash") are not offered in the journal's ledger list; only a quick-start button puts cash on a line. */
const isCash = (l?: LedgerRow) => !!l && !l.party_type && (CASH.includes(l.code) || /^\W*cash\W*$/i.test(l.name));
const round = (n: number) => Math.round(n * 100) / 100;
const net = (l: Line) => (Number(l.debit) || 0) - (Number(l.credit) || 0);

/** Put the missing difference on the last line the user has not typed in (never on line `except`).
 *  A line of the wrong side cannot take it and is left empty; the one before it is tried. */
function rebalance(lines: Line[], except = -1): Line[] {
  let out = lines;
  for (let j = lines.length - 1; j >= 0; j--) {
    if (!lines[j].auto || j === except) continue;
    const rest = round(out.reduce((s, l, i) => (i === j ? s : s + net(l)), 0));
    const fits = rest === 0 || lines[j].side === (rest < 0 ? "debit" : "credit");
    out = out.map((l, i) => (i !== j ? l
      : { ...l, debit: fits && rest < 0 ? String(-rest) : "", credit: fits && rest > 0 ? String(rest) : "" }));
    if (fits) break;
  }
  return out;
}

/** New debit lines go below the debit lines, so the entry reads debits first; new credit lines go last. */
function withLine(lines: Line[], side: Side): Line[] {
  let at = lines.length;
  if (side === "debit") {
    at = 0;
    lines.forEach((l, i) => { if (l.side === "debit") at = i + 1; });
  }
  return rebalance([...lines.slice(0, at), blank(side), ...lines.slice(at)]);
}

/** What a debit / credit does to this ledger, in plain words. */
function effect(l: LedgerRow, debit: boolean): string {
  if (l.party_type === "CUSTOMER") return debit ? "Customer owes us more" : "Customer owes us less";
  if (l.party_type === "SUPPLIER") return debit ? "We owe the supplier less" : "We owe the supplier more";
  if (CASH.includes(l.code)) return debit ? "Money comes in" : "Money goes out";
  const up = debit === (l.type === "ASSET" || l.type === "EXPENSE");
  return `${TYPE_LABEL[l.type] ?? "Asset"} goes ${up ? "up" : "down"}`;
}

export default function JournalForm({ onPosted }: { onPosted: () => void }) {
  const { t, lang, dnBoth } = useI18n();
  const [ledgers, setLedgers] = useState<LedgerRow[]>([]);
  const [load, setLoad] = useState<"loading" | "ready" | "failed">("loading");
  const [entryDate, setEntryDate] = useState(today());
  const [narration, setNarration] = useState("");
  const [lines, setLines] = useState<Line[]>([blank("debit"), blank("credit")]);
  const [msg, setMsg] = useState<{ kind: "ok" | "err"; text: string } | null>(null);
  const [busy, setBusy] = useState(false);
  const [salary, setSalary] = useState<SalaryMode | null>(null);

  // a server that is just restarting answers within seconds: try a few times before giving up
  const [attempt, setAttempt] = useState(0);
  useEffect(() => {
    let stop = false;
    let timer: ReturnType<typeof setTimeout>;
    const go = (left: number) => endpoints.coaLedgers()
      .then((r) => { if (!stop) { setLedgers(r); setLoad("ready"); } })
      .catch(() => {
        if (stop) return;
        if (left > 0) timer = setTimeout(() => go(left - 1), 3000);
        else setLoad("failed");
      });
    setLoad("loading");
    go(4);
    return () => { stop = true; clearTimeout(timer); };
  }, [attempt]);

  const byId = useMemo(() => new Map(ledgers.map((l) => [l.id, l])), [ledgers]);
  const name = useCallback((l: LedgerRow) => (lang === "bn" && l.name_bn ? l.name_bn : l.name), [lang]);
  const drcr = useCallback((n: number) =>
    (Math.abs(n) < 0.005 ? "0.00" : `${fmtMoney(Math.abs(n))} ${n > 0 ? t("Dr") : t("Cr")}`), [t]);

  const toOption = useCallback((l: LedgerRow): Option => ({
    value: l.id, label: `${l.code} · ${name(l)}`,
    sublabel: `${t(TYPE_LABEL[l.type] ?? l.type)} · ${t("Balance now")} ${drcr(Number(l.closing))}`, keywords: dnBoth(l),
  }), [name, drcr, dnBoth, t]);
  const options = useMemo(() => ledgers.filter((l) => !isCash(l)).map(toOption), [ledgers, toOption]);
  // template lines that still need a ledger list the fitting type first
  const preferred = useMemo(() => {
    const m: Record<string, Option[]> = {};
    for (const type of ["EXPENSE", "ASSET"]) {
      const fits = (o: Option) => byId.get(o.value)?.type === type && !byId.get(o.value)?.party_type;
      m[type] = [...options.filter(fits), ...options.filter((o) => !fits(o))];
    }
    return m;
  }, [options, byId]);

  /** A line that a quick-start button filled with cash must still show it. */
  function optionsOf(l: Line): Option[] {
    const own = byId.get(l.accountId);
    const list = l.prefer ? preferred[l.prefer] ?? options : options;
    return own && isCash(own) ? [toOption(own), ...list] : list;
  }

  function setAmount(i: number, side: Side, v: string) {
    setLines((ls) => rebalance(ls.map((l, k) => (k !== i ? l
      : { ...l, debit: "", credit: "", [side]: v, auto: v === "" })), i));
  }
  const setLedger = (i: number, v: string) => setLines((ls) => ls.map((l, k) => (k === i ? { ...l, accountId: v } : l)));
  const [added, setAdded] = useState(0);   // the line just added opens its ledger list
  function addLine(side: Side) {
    const next = withLine(lines, side);
    setLines(next);
    setAdded(next.find((l) => !lines.some((o) => o.id === l.id))?.id ?? 0);
  }
  const removeLine = (i: number) => setLines((ls) => rebalance(ls.filter((_, k) => k !== i)));
  const clear = () => { setLines([blank("debit"), blank("credit")]); setNarration(""); };

  function applyTemplate(tp: (typeof TEMPLATES)[number]) {
    setMsg(null); check.reset();
    setSalary(tp.salary ?? null);
    if (!tp.dr || !tp.cr) return;
    const amount = lines.map((l) => l.debit || l.credit).find(Boolean) ?? "";
    const mk = (code: string, side: Side, auto: boolean): Line => ({
      ...blank(side), [side]: amount, auto,
      ...(code.startsWith("type:") ? { prefer: code.slice(5) } : { accountId: ledgers.find((l) => l.code === code)?.id ?? "" }),
    });
    setLines([mk(tp.dr, "debit", amount === ""), mk(tp.cr, "credit", true)]);
    setNarration((n) => (n.trim() === "" || TEMPLATES.some((x) => t(x.label) === n) ? t(tp.label) : n));
  }

  const totalDr = round(lines.reduce((s, l) => s + (Number(l.debit) || 0), 0));
  const totalCr = round(lines.reduce((s, l) => s + (Number(l.credit) || 0), 0));
  const diff = round(totalDr - totalCr);
  const balanced = diff === 0 && totalDr > 0;

  // first thing missing, line by line: ledger -> amount; then two lines; then balance
  const problem: Problem = (() => {
    for (let i = 0; i < lines.length; i++) {
      const l = lines[i];
      const amt = Number(l.debit) > 0 || Number(l.credit) > 0;
      if (amt && !l.accountId) return { key: `acct-${i}`, text: `${t("Select a ledger.")} (${t("line")} ${i + 1})` };
      if (l.accountId && !amt) return { key: `amt-${i}`, text: `${t("Enter a debit or credit amount.")} (${t("line")} ${i + 1})` };
    }
    const done = lines.filter((l) => l.accountId).length;
    if (done < 2) {
      const i = Math.max(0, lines.findIndex((l) => !l.accountId));
      return { key: `acct-${i}`, text: t("A journal needs at least two lines.") };
    }
    if (!balanced) return { key: "balance", text: t("Not balanced") };
    return null;
  })();
  const check = useStepCheck(problem);

  /** Refresh the register and the ledger balances, which have just moved. */
  function posted() { onPosted(); endpoints.coaLedgers().then(setLedgers).catch(() => {}); }

  async function post() {
    setMsg(null);
    if (check.stop()) return;
    setBusy(true);
    try {
      const res = await endpoints.postJournal({
        entryDate, narration,
        lines: lines.filter((l) => l.accountId && net(l) !== 0)
          .map((l) => ({ accountId: l.accountId, debit: Number(l.debit) || 0, credit: Number(l.credit) || 0 })),
      });
      setMsg({ kind: "ok", text: `${t("Journal entry")} ${res.entryNo} ✓` });
      clear();
      posted();
    } catch (e: any) { setMsg({ kind: "err", text: e.message }); } finally { setBusy(false); }
  }

  /** The explanation under a line: what has come so far, what this line does, the balance after it. */
  function explain(l: Line, i: number) {
    const a = byId.get(l.accountId);
    if (!a) return <span className="muted">{net(l) !== 0 ? t("Now pick the ledger for this amount.") : t("Pick a ledger to see its balance and what debit or credit does to it.")}</span>;
    const n = net(l);
    const now = Number(a.closing);
    // the same ledger may be used on an earlier line of this entry: count that too
    const after = round(now + lines.slice(0, i + 1).filter((x) => x.accountId === l.accountId).reduce((s, x) => s + net(x), 0));
    const opening = Number(a.opening_debit) - Number(a.opening_credit);
    const debitAdds = a.type === "ASSET" || a.type === "EXPENSE";
    return (
      <>
        <div className="muted">
          <b>{t("So far this year")}:</b> {t("Opening")} {drcr(opening)} · {t("Debit")} {fmtMoney(a.period_debit, "0.00")} · {t("Credit")} {fmtMoney(a.period_credit, "0.00")} · <b>{t("Balance now")} {drcr(now)}</b>
        </div>
        {n === 0
          ? <div className="muted">{t(TYPE_LABEL[a.type] ?? a.type)}: {debitAdds ? t("debit increases it, credit decreases it.") : t("credit increases it, debit decreases it.")}</div>
          : <div className="flex flex-wrap items-center gap-x-2">
              <span className="chip" style={n > 0 ? { background: "var(--st-pending-bg)", color: "var(--st-pending-fg)" } : { background: "var(--st-hold-bg)", color: "var(--st-hold-fg)" }}>
                {n > 0 ? t("Debit") : t("Credit")}</span>
              <b>{t(effect(a, n > 0))}</b> <span>{fmtMoney(Math.abs(n))}</span>
              <ArrowRight size={14} className="muted" /> <span>{t("Balance after")} <b>{drcr(after)}</b></span>
              {n < 0 && after < 0 && CASH.includes(a.code) &&
                <span className="chip" style={{ background: "var(--st-today-bg)", color: "var(--st-today-fg)" }}>{t("Cash goes below zero. Check the amount.")}</span>}
            </div>}
      </>
    );
  }

  const placeholder = load === "loading" ? t("Loading ledgers…") : t("Search ledger by name or code…");
  return (
    <div className="card p-5 mb-6">
      <div className="flex flex-wrap items-center gap-2 mb-4">
        <span className="text-sm muted inline-flex items-center gap-1"><Lightbulb size={15} />{t("Quick start")}:</span>
        {TEMPLATES.map((tp) => (
          <button key={tp.label} type="button" className={`${salary && tp.salary === salary ? "btn" : "btn-ghost"} btn-sm`} disabled={load !== "ready"} onClick={() => applyTemplate(tp)}>{t(tp.label)}</button>
        ))}
        {salary && <button type="button" className="btn-ghost btn-sm" onClick={() => setSalary(null)}>{t("Back to journal")}</button>}
      </div>

      {load === "failed" && (
        <div className="note mb-4 flex flex-wrap items-center gap-3" role="alert">
          <span>{t("Could not load the ledger list.")}</span>
          <button type="button" className="btn-ghost btn-sm" onClick={() => setAttempt((n) => n + 1)}>{t("Try again")}</button>
        </div>
      )}

      {salary ? <SalaryForm key={salary} mode={salary} ledgers={ledgers} onPosted={posted} /> : <>
      <div className="form-grid cols-2 mb-4">
        <div className="field"><label>{t("Date")}</label>
          <DateInput autoFocus className="inp" value={entryDate} onChange={(e) => setEntryDate(e.target.value)} /></div>
        <div className="field"><label>{t("Narration")}</label>
          <input className="inp" value={narration} onChange={(e) => setNarration(e.target.value)} placeholder={t("What is this entry for?")} /></div>
      </div>

      <div className="table-wrap">
        <table className="tbl" style={{ minWidth: 640 }}>
          <thead><tr>
            <th className="text-center" style={{ width: 36 }}>#</th>
            <th className="over-inp">{t("Ledger")} <span className="req">*</span></th>
            <th className="num over-inp" style={{ width: 150 }}>{t("Debit")}</th>
            <th className="num over-inp" style={{ width: 150 }}>{t("Credit")}</th>
            <th style={{ width: 44 }} />
          </tr></thead>
          <tbody>
            {lines.map((l, i) => (
              <Fragment key={l.id}>
                <tr>
                  <td className="muted text-center" style={{ borderBottom: 0 }}>{i + 1}</td>
                  <td style={{ borderBottom: 0 }}><div className={check.bad(`acct-${i}`)}>
                    <SearchSelect autoOpen={l.id === added} options={optionsOf(l)} value={l.accountId} disabled={load !== "ready"}
                      onChange={(v) => setLedger(i, v)} placeholder={placeholder} /></div></td>
                  {(["debit", "credit"] as const).map((side) => (
                    <td key={side} style={{ borderBottom: 0 }}>
                      {l.side === side && <input className={`inp num ${check.bad(`amt-${i}`)}`} style={{ width: "100%" }} type="number" min={0} step="0.01"
                        aria-label={`${t(side === "debit" ? "Debit" : "Credit")} ${i + 1}`}
                        value={l[side]} onChange={(e) => setAmount(i, side, e.target.value)}
                        onKeyDown={(e) => {
                          // D = new debit line, C = new credit line; e.code so a Bangla keyboard works too
                          const add = e.ctrlKey || e.metaKey || e.altKey ? null
                            : e.key.toLowerCase() === "d" || e.code === "KeyD" ? "debit"
                            : e.key.toLowerCase() === "c" || e.code === "KeyC" ? "credit" : null;
                          if (add) { e.preventDefault(); if (!e.repeat) addLine(add); return; }
                          // last line and still not balanced: Enter adds a line for the difference
                          if (e.key !== "Enter" || e.repeat || i !== lines.length - 1 || diff === 0) return;
                          e.preventDefault();
                          addLine(diff > 0 ? "credit" : "debit");
                        }} />}</td>
                  ))}
                  <td className="text-right" style={{ borderBottom: 0 }}>
                    {lines.filter((x) => x.side === l.side).length > 1 && <button type="button" className="btn-icon btn-icon-del" title={t("Remove")} aria-label={t("Remove")} onClick={() => removeLine(i)}><TrashIcon /></button>}</td>
                </tr>
                <tr>
                  <td />
                  <td colSpan={4} style={{ paddingTop: 0 }}><div className="text-[13px]" style={{ minHeight: 42 }}>{explain(l, i)}</div></td>
                </tr>
              </Fragment>
            ))}
          </tbody>
          <tfoot><tr>
            <td />
            <td className="text-right font-medium">{t("Total")}</td>
            <td className="num font-medium over-inp">{fmtMoney(totalDr, "0.00")}</td>
            <td className="num font-medium over-inp">{fmtMoney(totalCr, "0.00")}</td>
            <td />
          </tr></tfoot>
        </table>
      </div>

      <div className="mt-4 flex flex-wrap items-center gap-2">
        <button type="button" className="btn-ghost btn-sm" onClick={() => addLine("debit")}>+ {t("Add debit line")} (D)</button>
        <button type="button" className="btn-ghost btn-sm" onClick={() => addLine("credit")}>+ {t("Add credit line")} (C)</button>
        <button type="button" className="btn-ghost btn-sm" onClick={clear}>{t("Clear")}</button>
        <div className="flex-1" />
        <span className={`chip ${check.bad("balance")}`} role="status" style={!problem
          ? { background: "var(--st-posted-bg)", color: "var(--st-posted-fg)" }
          : { background: "var(--st-today-bg)", color: "var(--st-today-fg)" }}>
          <Scale size={14} className="mr-1" />
          {!problem ? t("Balanced. Ready to post.") : balanced ? t("Balanced. Now pick a ledger on every line.") : diff === 0 ? t("Enter an amount. The other side fills by itself.")
            : `${diff > 0 ? t("Credit is short by") : t("Debit is short by")} ${fmtMoney(Math.abs(diff))}`}
        </span>
        {diff !== 0 && <button type="button" className="btn-ghost btn-sm" onClick={() => addLine(diff > 0 ? "credit" : "debit")}>{t("Add a line for the difference")}</button>}
        <button type="button" className="btn" onClick={post} disabled={busy || load !== "ready"}>{busy ? "…" : t("Post")}</button>
      </div>

      <details className="mt-4 text-[13px]">
        <summary className="text-brand cursor-pointer">{t("Debit or credit? The simple rule")}</summary>
        <ul className="mt-2 space-y-1 muted list-disc pl-5">
          <li><b>{t("Asset")}, {t("Expense")}:</b> {t("debit increases it, credit decreases it.")}</li>
          <li><b>{t("Liability")}, {t("Equity")}, {t("Income")}:</b> {t("credit increases it, debit decreases it.")}</li>
          <li>{t("One entry can have many debit lines and many credit lines.")}</li>
          <li>{t("Every entry has both sides, and total debit always equals total credit.")}</li>
        </ul>
      </details>
      </>}
      <TopMessage msg={check.msg ?? msg} />
    </div>
  );
}
