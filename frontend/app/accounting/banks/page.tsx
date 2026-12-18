"use client";
import { useEffect, useMemo, useState } from "react";
import PageHeader from "@/components/PageHeader";
import Drawer from "@/components/Drawer";
import TopMessage from "@/components/TopMessage";
import { EditIcon } from "@/components/Icons";
import { endpoints, type BankAccountRec, type BankAccountSave } from "@/lib/api";
import { useAuth } from "@/lib/auth";
import { fmtMoney } from "@/lib/fmt";
import { useI18n } from "@/lib/i18n";

const KINDS = ["CURRENT", "SAVINGS", "OD", "FDR"] as const;
const KIND_LABEL: Record<string, string> = { CURRENT: "Current account", SAVINGS: "Savings", OD: "Overdraft (OD)", FDR: "FDR" };

type Form = { bankName: string; branch: string; accountName: string; accountNo: string; kind: string; routingNo: string;
              odLimit: string; note: string; active: boolean; defaultDeposit: boolean; openingBalance: string };
const EMPTY: Form = { bankName: "", branch: "", accountName: "", accountNo: "", kind: "CURRENT", routingNo: "",
                      odLimit: "", note: "", active: true, defaultDeposit: false, openingBalance: "" };

/**
 * Bank accounts: the one list every module picks a bank from. Each account keeps its own ledger (normal accounts
 * under Bank Accounts, overdrafts under Loan Accounts), so adding the details here changes no balance.
 */
export default function BankAccountsPage() {
  const { t } = useI18n();
  const { user } = useAuth();
  const canEdit = user?.role === "ACCOUNTANT" || user?.role === "ADMIN";
  const [rows, setRows] = useState<BankAccountRec[]>([]);
  const [q, setQ] = useState("");
  const [showOd, setShowOd] = useState(true);
  const [showInactive, setShowInactive] = useState(false);
  const [open, setOpen] = useState(false);
  const [editId, setEditId] = useState<string | null>(null);
  const [f, setF] = useState<Form>(EMPTY);
  const [err, setErr] = useState<Record<string, string>>({});
  const [msg, setMsg] = useState<{ kind: "ok" | "err"; text: string } | null>(null);
  const [busy, setBusy] = useState(false);

  const load = () => endpoints.bankAccountList().then(setRows).catch((e) => setMsg({ kind: "err", text: e.message }));
  useEffect(() => { load(); }, []);

  const shown = useMemo(() => rows.filter((r) => {
    if (!showOd && r.kind === "OD") return false;
    if (!showInactive && !r.active) return false;
    const v = q.trim().toLowerCase();
    return !v || [r.bank_name, r.branch, r.account_no, r.account_name, r.code].filter(Boolean).some((x) => String(x).toLowerCase().includes(v));
  }), [rows, q, showOd, showInactive]);
  const inBank = shown.filter((r) => r.kind !== "OD").reduce((s, r) => s + Number(r.balance), 0);
  const owed = shown.filter((r) => r.kind === "OD").reduce((s, r) => s + Number(r.balance), 0);

  function add() { setF(EMPTY); setEditId(null); setErr({}); setOpen(true); }
  function edit(r: BankAccountRec) {
    setF({ bankName: r.bank_name ?? "", branch: r.branch ?? "", accountName: r.account_name ?? "", accountNo: r.account_no ?? "",
           kind: r.kind, routingNo: r.routing_no ?? "", odLimit: r.od_limit != null ? String(r.od_limit) : "", note: r.note ?? "",
           active: r.active, defaultDeposit: r.default_deposit, openingBalance: String(Number(r.opening_balance) || 0) });
    setEditId(r.id); setErr({}); setOpen(true);
  }

  async function save() {
    if (!f.bankName.trim()) { setErr({ bankName: t("Enter the bank name") }); return; }
    setBusy(true); setMsg(null);
    const body: BankAccountSave = {
      bankName: f.bankName, branch: f.branch, accountName: f.accountName, accountNo: f.accountNo, kind: f.kind,
      routingNo: f.routingNo, note: f.note, active: f.active, defaultDeposit: f.kind !== "OD" && f.defaultDeposit,
      odLimit: f.kind === "OD" && f.odLimit !== "" ? Number(f.odLimit) : null,
      openingBalance: f.openingBalance === "" ? null : Number(f.openingBalance),
    };
    try {
      if (editId) await endpoints.updateBankAccount(editId, body); else await endpoints.createBankAccount(body);
      setOpen(false); setMsg({ kind: "ok", text: t("Saved.") }); load();
    } catch (e: any) { setErr({ form: e.message }); } finally { setBusy(false); }
  }

  const od = f.kind === "OD";
  return (
    <div>
      <PageHeader crumbs={["Accounting", "Setup"]} title={t("Bank accounts")}
        subtitle={t("Every bank account and overdraft, with its balance. All modules pick a bank from this list.")}
        actions={canEdit ? <button className="btn" onClick={add}>{t("New bank account")}</button> : undefined} />

      <div className="flex flex-wrap items-center gap-2 mb-3">
        <input className="inp" style={{ maxWidth: 280 }} placeholder={t("Search…")} value={q} onChange={(e) => setQ(e.target.value)} />
        <label className="flex items-center gap-1 text-sm"><input type="checkbox" checked={showOd} onChange={(e) => setShowOd(e.target.checked)} />{t("Overdraft (OD)")}</label>
        <label className="flex items-center gap-1 text-sm"><input type="checkbox" checked={showInactive} onChange={(e) => setShowInactive(e.target.checked)} />{t("Show inactive")}</label>
        <div className="ml-auto text-sm">
          <span className="muted">{t("In bank")}:</span> <b>{fmtMoney(inBank)}</b>
          {showOd && <> · <span className="muted">{t("Overdraft owed")}:</span> <b style={{ color: "#c01c28" }}>{fmtMoney(owed)}</b></>}
        </div>
      </div>
      <TopMessage msg={msg} />

      <div className="card table-wrap">
        <table className="tbl">
          <thead><tr>
            <th style={{ textAlign: "left" }}>{t("Bank")}</th>
            <th style={{ textAlign: "left" }}>{t("Branch")}</th>
            <th style={{ textAlign: "left" }}>{t("Account no.")}</th>
            <th style={{ textAlign: "left" }}>{t("Type")}</th>
            <th style={{ textAlign: "left" }}>{t("Ledger")}</th>
            <th style={{ textAlign: "right" }}>{t("Balance")}</th>
            {canEdit && <th />}
          </tr></thead>
          <tbody>
            {shown.map((r) => (
              <tr key={r.id} style={r.active ? undefined : { opacity: 0.55 }}>
                <td>{r.bank_name}
                  {r.default_deposit && <span className="chip ml-2">{t("Default")}</span>}
                  {!r.active && <span className="chip ml-2">{t("Inactive")}</span>}
                  {r.account_name && <div className="text-[11px] muted">{r.account_name}</div>}</td>
                <td className="muted">{r.branch ?? "—"}</td>
                <td className="font-mono text-[13px]">{r.account_no ?? "—"}</td>
                <td>{r.kind === "OD" ? <span className="chip" style={{ color: "#c01c28" }}>OD</span> : t(KIND_LABEL[r.kind])}</td>
                <td className="font-mono text-[12px] muted">{r.code}</td>
                <td className="num" style={r.kind === "OD" && Number(r.balance) > 0 ? { color: "#c01c28" } : undefined}>
                  {fmtMoney(r.balance)}
                  {r.kind === "OD" && <div className="text-[11px] muted">{t("owed")}{r.od_limit != null ? ` / ${t("limit")} ${fmtMoney(r.od_limit)}` : ""}</div>}
                </td>
                {canEdit && <td className="text-right"><button className="btn-icon btn-icon-edit" title={t("Edit")} onClick={() => edit(r)}><EditIcon /></button></td>}
              </tr>
            ))}
            {shown.length === 0 && <tr><td colSpan={7} className="muted text-sm" style={{ padding: 20 }}>{t("No bank accounts")}</td></tr>}
          </tbody>
        </table>
      </div>

      <Drawer open={open} onClose={() => setOpen(false)} title={editId ? t("Edit bank account") : t("New bank account")}
        subtitle={od ? t("An overdraft is money owed to the bank. Its ledger sits under Loan Accounts.") : t("Its ledger is made under Bank Accounts.")}
        footer={<>
          <button className="btn-ghost" onClick={() => setOpen(false)}>{t("Cancel")}</button>
          <button className="btn" onClick={save} disabled={busy}>{busy ? "…" : t("Save")}</button>
        </>}>
        <form onSubmit={(e) => { e.preventDefault(); save(); }}>
          <div className="field"><label>{t("Type")} <span className="req">*</span></label>
            <select className="inp" value={f.kind}  onChange={(e) => setF({ ...f, kind: e.target.value })}>
              {KINDS.filter((k) => !editId || (k === "OD") === od).map((k) => <option key={k} value={k}>{t(KIND_LABEL[k])}</option>)}
            </select>
            <div className="h-4 leading-4" /></div>
          <div className="field"><label>{t("Bank name")} <span className="req">*</span></label>
            <input className="inp" autoFocus value={f.bankName} onChange={(e) => { setF({ ...f, bankName: e.target.value }); setErr({}); }} />
            <div className="h-4 leading-4 text-[11px]" style={{ color: "#c01c28" }}>{err.bankName}</div></div>
          <div className="field"><label>{t("Branch")}</label>
            <input className="inp" value={f.branch} onChange={(e) => setF({ ...f, branch: e.target.value })} />
            <div className="h-4 leading-4" /></div>
          <div className="field"><label>{t("Account no.")}</label>
            <input className="inp font-mono" value={f.accountNo} onChange={(e) => setF({ ...f, accountNo: e.target.value })} />
            <div className="h-4 leading-4" /></div>
          <div className="field"><label>{t("Account name")}</label>
            <input className="inp" value={f.accountName} placeholder={t("Name the bank holds the account under")} onChange={(e) => setF({ ...f, accountName: e.target.value })} />
            <div className="h-4 leading-4" /></div>
          <div className="field"><label>{t("Routing no.")}</label>
            <input className="inp font-mono" value={f.routingNo} onChange={(e) => setF({ ...f, routingNo: e.target.value })} />
            <div className="h-4 leading-4" /></div>
          {od && <div className="field"><label>{t("Overdraft limit")}</label>
            <input className="inp num" type="number" min="0" step="0.01" value={f.odLimit} onChange={(e) => setF({ ...f, odLimit: e.target.value })} />
            <div className="h-4 leading-4" /></div>}
          <div className="field"><label>{od ? t("Opening amount owed") : t("Opening balance")}</label>
            <input className="inp num" type="number" step="0.01" value={f.openingBalance} onChange={(e) => setF({ ...f, openingBalance: e.target.value })} />
            <div className="h-4 leading-4 text-[11px] muted">{t("At the start of the current financial year")}</div></div>
          <div className="field"><label>{t("Note")}</label>
            <input className="inp" value={f.note} onChange={(e) => setF({ ...f, note: e.target.value })} />
            <div className="h-4 leading-4" /></div>
          {!od && <label className="flex items-center gap-2 text-sm mb-2">
            <input type="checkbox" checked={f.defaultDeposit} onChange={(e) => setF({ ...f, defaultDeposit: e.target.checked })} />
            {t("Default bank (cheques and bank sales go here unless another is picked)")}</label>}
          {editId && <label className="flex items-center gap-2 text-sm">
            <input type="checkbox" checked={f.active} onChange={(e) => setF({ ...f, active: e.target.checked })} />
            {t("Active")}</label>}
          {err.form && <div className="note mt-3" style={{ color: "#c01c28" }}>{err.form}</div>}
          <button type="submit" hidden />
        </form>
      </Drawer>
    </div>
  );
}
