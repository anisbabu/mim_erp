"use client";
import DateInput from "@/components/DateInput";

import { useEffect, useState } from "react";
import { endpoints, fmtDate, type JournalEntryView } from "@/lib/api";
import { useI18n } from "@/lib/i18n";
import PageHeader from "@/components/PageHeader";
import { fmtMoney } from "@/lib/fmt";
import TopMessage from "@/components/TopMessage";
import { BookOpen } from "lucide-react";
import JournalForm from "./JournalForm";

export default function JournalPage() {
  const { t } = useI18n();
  const [register, setRegister] = useState<JournalEntryView[]>([]);
  const [msg, setMsg] = useState<{ kind: "ok" | "err"; text: string } | null>(null);
  const [rf, setRf] = useState("");
  const [rt, setRt] = useState("");
  const [rev, setRev] = useState<{ id: string; entryNo: string; reason: string } | null>(null);

  function loadRegister() { endpoints.journalRegister(100, rf, rt).then(setRegister).catch(() => {}); }
  useEffect(loadRegister, [rf, rt]);

  async function doReverse() {
    if (!rev) return;
    setMsg(null);
    try {
      const r = await endpoints.reverseJournal(rev.id, { reason: rev.reason });
      setMsg({ kind: "ok", text: `${rev.entryNo} ${t("reversed by")} ${r.entryNo}` });
      setRev(null); loadRegister();
    } catch (e: any) { setMsg({ kind: "err", text: e.message }); }
  }

  return (
    <div>
      <PageHeader crumbs={["Accounting", "Transactions"]} title={t("Journal entry")}
        subtitle={t("Post a manual double-entry journal. Debits must equal credits.")} />

      <JournalForm onPosted={loadRegister} />
      <TopMessage msg={msg} />

      <div className="flex flex-wrap items-end justify-between gap-3 mb-3">
        <div className="section-label tone-teal"><BookOpen size={16} />{t("Journal register")}</div>
        <div className="flex items-end gap-2">
          <div className="field"><label>{t("From")}</label><DateInput className="inp" value={rf} onChange={(e) => setRf(e.target.value)} /></div>
          <div className="field"><label>{t("To")}</label><DateInput className="inp" value={rt} onChange={(e) => setRt(e.target.value)} /></div>
        </div>
      </div>
      <p className="text-[12px] muted mb-3">{t("Posted entries can't be edited or deleted. To correct one, reverse it and post the right entry.")}</p>
      {rev && (
        <div className="card p-4 mb-4">
          <div className="text-sm mb-2">{t("Reverse entry")} <b>{rev.entryNo}</b></div>
          <input className="inp mb-3" placeholder={t("Reason (required)")} value={rev.reason} onChange={(e) => setRev({ ...rev, reason: e.target.value })} />
          <div className="flex gap-2">
            <button className="btn" disabled={!rev.reason.trim()} onClick={doReverse}>{t("Post reversal")}</button>
            <button className="btn-ghost" onClick={() => setRev(null)}>{t("Cancel")}</button>
          </div>
        </div>
      )}
      <div className="space-y-3">
        {register.map((e, idx) => (
          <div key={idx} className="card table-wrap">
            <div className="flex items-center justify-between px-4 py-2.5 border-b border-slate-200 bg-slate-50/60">
              <div className="text-sm min-w-0"><span className="font-mono text-xs muted mr-2">{e.entryNo}</span>{e.narration}
                {e.reversedByNo && <span className="status-chip status-fail ml-2">{t("Reversed by")} {e.reversedByNo}</span>}
                {e.reversalOfNo && <span className="status-chip status-info ml-2">{t("Reversal of")} {e.reversalOfNo}</span>}</div>
              <div className="text-xs muted whitespace-nowrap flex items-center gap-3">
                <span>{fmtDate(e.entryDate)} · {e.sourceType}{e.createdBy ? ` · ${e.createdBy}` : ""}</span>
                {!e.reversedByNo && !e.reversalOfNo && e.sourceType !== "YEAR_CLOSE" &&
                  <button className="btn-ghost btn-sm" onClick={() => setRev({ id: e.id, entryNo: e.entryNo, reason: "" })}>{t("Reverse")}</button>}
              </div>
            </div>
            <table className="tbl">
              <tbody>
                {e.lines.map((ln, j) => (
                  <tr key={j}>
                    <td className="font-mono text-[13px] w-20">{ln.code}</td>
                    <td>{ln.name}</td>
                    <td className="num w-32">{Number(ln.debit) > 0 ? fmtMoney(ln.debit) : ""}</td>
                    <td className="num w-32">{Number(ln.credit) > 0 ? fmtMoney(ln.credit) : ""}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        ))}
        {register.length === 0 && <div className="muted text-sm">No entries yet.</div>}
      </div>
    </div>
  );
}
