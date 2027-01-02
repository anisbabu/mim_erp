"use client";

import { useCallback, useEffect, useMemo, useState } from "react";
import DateInput from "@/components/DateInput";
import Drawer from "@/components/Drawer";
import { EditIcon, TrashIcon } from "@/components/Icons";
import PageHeader from "@/components/PageHeader";
import TopMessage from "@/components/TopMessage";
import { endpoints, fmtDate, type OldBill, type OldBillParty } from "@/lib/api";
import { fmtMoney } from "@/lib/fmt";
import { useI18n } from "@/lib/i18n";

type Row = { no: string; date: string; amount: string };
type Form = { billNo: string; refNo: string; billDate: string; dueDate: string; amount: string; receipts: Row[] };
type Detail = Awaited<ReturnType<typeof endpoints.oldBills>>;
const EMPTY: Form = { billNo: "", refNo: "", billDate: "", dueDate: "", amount: "", receipts: [] };
const m = (n: number) => fmtMoney(n, "0.00");

/** Unpaid bills of the old software, by number, under each customer's opening balance. */
export default function OldBillsPage() {
  const { t, lang } = useI18n();
  const [parties, setParties] = useState<OldBillParty[]>([]);
  const [q, setQ] = useState("");
  const [only, setOnly] = useState<"ALL" | "REST" | "DONE">("ALL");
  const [party, setParty] = useState<OldBillParty | null>(null);
  const [detail, setDetail] = useState<Detail | null>(null);
  const [edit, setEdit] = useState<{ id?: string; f: Form } | null>(null);
  const [err, setErr] = useState<Record<string, string>>({});
  const [busy, setBusy] = useState(false);
  const [msg, setMsg] = useState<{ kind: "ok" | "err"; text: string } | null>(null);
  const fail = (e: any) => setMsg({ kind: "err", text: e.message });
  const name = (p: OldBillParty) => (lang === "bn" && p.name_bn ? p.name_bn : p.name);

  const load = useCallback(() => { endpoints.oldBillParties().then(setParties).catch(fail); }, []);
  useEffect(load, [load]);
  function open(p: OldBillParty) { setParty(p); setDetail(null); endpoints.oldBills(p.party_id).then(setDetail).catch(fail); }

  const shown = useMemo(() => {
    const s = q.trim().toLowerCase();
    return parties.filter((p) => (only === "ALL" || (only === "REST") === Number(p.rest) > 0)
      && (!s || [p.code, p.name, p.name_bn].some((v) => (v ?? "").toLowerCase().includes(s))));
  }, [parties, q, only]);
  const sum = (k: "opening" | "entered" | "rest") => shown.reduce((a, p) => a + Number(p[k]), 0);

  function start(b?: OldBill) {
    setErr({}); setMsg(null);
    setEdit(b ? { id: b.id, f: { billNo: b.billNo, refNo: b.refNo ?? "", billDate: b.billDate, dueDate: b.dueDate, amount: String(b.amount),
      receipts: b.receipts.map((r) => ({ no: r.no ?? "", date: r.date ?? "", amount: String(r.amount) })) } } : { f: EMPTY });
  }
  const set = (x: Partial<Form>) => setEdit((e) => e && { ...e, f: { ...e.f, ...x } });
  const setReceipt = (i: number, x: Partial<Row>) => edit && set({ receipts: edit.f.receipts.map((r, k) => (k === i ? { ...r, ...x } : r)) });

  async function save() {
    if (!edit || !party || busy) return;
    const f = edit.f, e: Record<string, string> = {};
    if (!f.billNo.trim()) e.billNo = t("Required");
    if (!f.billDate) e.billDate = t("Required");
    if (!(Number(f.amount) > 0)) e.amount = t("Enter the amount.");
    setErr(e);
    if (Object.keys(e).length) return;
    setBusy(true);
    try {
      const body = { billNo: f.billNo, refNo: f.refNo || undefined, billDate: f.billDate, dueDate: f.dueDate || undefined, amount: Number(f.amount),
        receipts: f.receipts.filter((r) => Number(r.amount) > 0).map((r) => ({ no: r.no || null, date: r.date || null, amount: Number(r.amount) })) };
      if (edit.id) await endpoints.changeOldBill(edit.id, body); else await endpoints.addOldBill(party.party_id, body);
      setEdit(null); setMsg({ kind: "ok", text: t("Saved.") }); open(party); load();
    } catch (x: any) { setErr({ form: x.message }); } finally { setBusy(false); }
  }
  async function remove(b: OldBill) {
    if (!party || !confirm(`${t("Delete this bill?")} ${b.billNo}`)) return;
    try { await endpoints.deleteOldBill(b.id); setMsg({ kind: "ok", text: t("Deleted.") }); open(party); load(); } catch (x) { fail(x); }
  }

  const hint = (k: string) => <div className="h-4 leading-4 text-[11px]" style={{ color: "#c01c28" }}>{err[k]}</div>;
  return (
    <div>
      <PageHeader crumbs={["Accounting", "Setup"]} title={t("Old bills")}
        subtitle={t("Unpaid bills of the old software, by their number. They are part of the opening balance; the customer's due does not change.")}
        actions={party && <>
          <button className="btn-ghost" onClick={() => { setParty(null); setDetail(null); }}>{t("All customers")}</button>
          <button className="btn" onClick={() => start()} disabled={!detail || Number(detail.rest) <= 0}>+ {t("Add old bill")}</button></>} />
      <TopMessage msg={msg} />

      {!party && <div className="card p-5">
        <div className="flex flex-wrap items-center gap-2 mb-4">
          <input className="inp" autoFocus style={{ width: 280 }} value={q} onChange={(e) => setQ(e.target.value)} placeholder={t("Search customer…")} />
          {([["ALL", "All"], ["REST", "Without bill number"], ["DONE", "All bills entered"]] as const).map(([k, l]) => (
            <button key={k} className={`filter-btn btn-sm ${only === k ? "tone-info on" : ""}`} onClick={() => setOnly(k)}>{t(l)}</button>))}
          <span className="muted text-sm">{shown.length} {t("customers")}</span>
        </div>
        <div className="table-wrap"><table className="tbl">
          <thead><tr><th>{t("Code")}</th><th>{t("Customer")}</th><th className="num">{t("Opening balance")}</th><th className="num">{t("Bills")}</th>
            <th className="num">{t("Open on old bills")}</th><th className="num">{t("Without bill number")}</th></tr></thead>
          <tbody>
            {shown.map((p) => (
              <tr key={p.party_id} style={{ cursor: "pointer" }} onClick={() => open(p)}>
                <td className="font-mono text-[13px]">{p.code}</td>
                <td><button className="text-brand text-left" onClick={(e) => { e.stopPropagation(); open(p); }}>{name(p)}</button></td>
                <td className="num">{m(p.opening)}</td><td className="num">{p.bills}</td><td className="num">{m(p.entered)}</td><td className="num">{m(p.rest)}</td>
              </tr>))}
            {shown.length === 0 && <tr><td colSpan={6} className="muted">{t("Nothing found.")}</td></tr>}
          </tbody>
          <tfoot><tr><td colSpan={2} className="text-right font-medium">{t("Total")}</td><td className="num font-medium">{m(sum("opening"))}</td><td />
            <td className="num font-medium">{m(sum("entered"))}</td><td className="num font-medium">{m(sum("rest"))}</td></tr></tfoot>
        </table></div>
      </div>}

      {party && <div className="card p-5">
        <div className="flex flex-wrap items-center gap-3 mb-4">
          <b className="text-lg">{name(party)}</b><span className="muted font-mono">{party.code}</span><div className="flex-1" />
          {detail && <><span className="chip">{t("Opening balance")}: {m(detail.opening)}</span><span className="chip">{t("Open on old bills")}: {m(detail.entered)}</span>
            <span className="chip">{t("Without bill number")}: {m(detail.rest)}</span></>}
        </div>
        <div className="table-wrap"><table className="tbl" style={{ minWidth: 860 }}>
          <thead><tr><th>{t("Bill no.")}</th><th>{t("Ref no")}</th><th>{t("Bill date")}</th><th>{t("Due date")}</th><th className="num">{t("Bill amount")}</th>
            <th className="num">{t("Received before")}</th><th className="num">{t("Received here")}</th><th className="num">{t("Open now")}</th><th style={{ width: 84 }} /></tr></thead>
          <tbody>
            {detail?.bills.map((b) => (
              <tr key={b.id}><td className="font-mono text-[13px]">{b.billNo}</td><td>{b.refNo}</td><td>{fmtDate(b.billDate)}</td><td>{fmtDate(b.dueDate)}</td>
                <td className="num">{m(b.amount)}</td><td className="num">{m(b.receivedBefore)}</td><td className="num">{m(b.receivedNow)}</td><td className="num font-medium">{m(b.open)}</td>
                <td className="text-right whitespace-nowrap">
                  <button className="btn-icon" title={t("Edit")} aria-label={`${t("Edit")} ${b.billNo}`} onClick={() => start(b)}><EditIcon /></button>
                  {Number(b.receivedNow) === 0 && <button className="btn-icon btn-icon-del" title={t("Delete")} aria-label={`${t("Delete")} ${b.billNo}`} onClick={() => remove(b)}><TrashIcon /></button>}</td></tr>))}
            {detail && detail.bills.length === 0 && <tr><td colSpan={9} className="muted">{t("No old bill is entered yet. The whole opening balance is one line without a bill number.")}</td></tr>}
            {!detail && <tr><td colSpan={9} className="muted">{t("Loading…")}</td></tr>}
          </tbody>
        </table></div>
      </div>}

      <Drawer open={!!edit} onClose={() => setEdit(null)} title={edit?.id ? t("Edit old bill") : t("Add old bill")} subtitle={party ? name(party) : undefined}
        footer={<><button className="btn-ghost" onClick={() => setEdit(null)}>{t("Cancel")}</button><button className="btn" onClick={save} disabled={busy}>{busy ? "…" : t("Save")}</button></>}>
        {edit && <form onSubmit={(e) => { e.preventDefault(); save(); }}>
          <div className="field"><label>{t("Bill no.")} <span className="req">*</span></label>
            <input className="inp" autoFocus value={edit.f.billNo} onChange={(e) => set({ billNo: e.target.value })} />{hint("billNo")}</div>
          <div className="field"><label>{t("Ref no")}</label><input className="inp" value={edit.f.refNo} onChange={(e) => set({ refNo: e.target.value })} /><div className="h-4" /></div>
          <div className="field"><label>{t("Bill date")} <span className="req">*</span></label>
            <DateInput className="inp" value={edit.f.billDate} onChange={(e) => set({ billDate: e.target.value })} />{hint("billDate")}</div>
          <div className="field"><label>{t("Due date")}</label>
            <DateInput className="inp" value={edit.f.dueDate} onChange={(e) => set({ dueDate: e.target.value })} /><div className="h-4 leading-4 text-[11px] muted">{t("Empty = same as the bill date")}</div></div>
          <div className="field"><label>{t("Bill amount")} <span className="req">*</span></label>
            <input className="inp num" type="number" min={0} step="0.01" value={edit.f.amount} onChange={(e) => set({ amount: e.target.value })} />{hint("amount")}</div>
          <div className="section-label mt-2 mb-2">{t("Received before, in the old software")}</div>
          {edit.f.receipts.map((r, i) => (
            <div key={i} className="flex items-center gap-2 mb-2">
              <input className="inp" style={{ width: 110 }} placeholder={t("Receipt no.")} aria-label={t("Receipt no.")} value={r.no} onChange={(e) => setReceipt(i, { no: e.target.value })} />
              <DateInput className="inp" value={r.date} onChange={(e) => setReceipt(i, { date: e.target.value })} />
              <input className="inp num" type="number" min={0} step="0.01" style={{ width: 110 }} placeholder={t("Amount")} aria-label={t("Amount")} value={r.amount} onChange={(e) => setReceipt(i, { amount: e.target.value })} />
              <button type="button" className="btn-icon btn-icon-del" title={t("Remove")} aria-label={t("Remove")} onClick={() => set({ receipts: edit.f.receipts.filter((_, k) => k !== i) })}><TrashIcon /></button>
            </div>))}
          <button type="button" className="btn-ghost btn-sm" onClick={() => set({ receipts: [...edit.f.receipts, { no: "", date: "", amount: "" }] })}>+ {t("Add money received")}</button>
          <div className="mt-4">{t("Open now")}: <b>{m((Number(edit.f.amount) || 0) - edit.f.receipts.reduce((s, r) => s + (Number(r.amount) || 0), 0))}</b></div>
          {err.form && <div className="note mt-3" role="alert" style={{ color: "#c01c28" }}>{err.form}</div>}
          <button type="submit" hidden />
        </form>}
      </Drawer>
    </div>
  );
}
