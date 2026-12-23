"use client";
import { useEffect, useMemo, useState } from "react";
import DateInput from "@/components/DateInput";
import PageHeader from "@/components/PageHeader";
import TopMessage, { type Msg } from "@/components/TopMessage";
import { endpoints, type ProfitBy, type ProfitKind, type ProfitReport } from "@/lib/api";
import { fmtMoney, today } from "@/lib/fmt";
import { useI18n } from "@/lib/i18n";

const BYS: { key: ProfitBy; label: string; col: string }[] = [
  { key: "product", label: "By product", col: "Product" },
  { key: "customer", label: "By customer", col: "Customer" },
  { key: "shop", label: "By shop", col: "Shop" },
  { key: "salesperson", label: "By salesperson", col: "Salesperson" },
  { key: "supplier", label: "By supplier", col: "Supplier" },
];

const KINDS: { key: ProfitKind; label: string }[] = [
  { key: "all", label: "All customers" },
  { key: "cash", label: "Cash customers" },
  { key: "credit", label: "Credit customers" },
];

const pctText = (p: number | null) => p == null ? "—" : `${Number(p).toFixed(2)}%`;
const lossStyle = (n: number) => Number(n) < 0 ? { color: "var(--role-danger)" } : undefined;

/** Sales profit: sold amount, our cost, profit and profit % — grouped by product, customer, shop or salesperson. */
export default function SalesProfitPage() {
  const { t, lang } = useI18n();
  const [from, setFrom] = useState(today().slice(0, 8) + "01");
  const [to, setTo] = useState(today());
  const [by, setBy] = useState<ProfitBy>("product");
  const [kind, setKind] = useState<ProfitKind>("all");
  const [rep, setRep] = useState<ProfitReport | null>(null);
  const [q, setQ] = useState("");
  const [msg, setMsg] = useState<Msg>(null);

  useEffect(() => {
    if (!from || !to) return;
    setRep(null); setMsg(null);
    endpoints.profitReport(from, to, by, by === "customer" ? kind : "all").then(setRep).catch((e) => setMsg({ kind: "err", text: e.message }));
  }, [from, to, by, kind]);

  const rows = useMemo(() => {
    const s = q.trim().toLowerCase();
    const list = rep?.rows ?? [];
    return s ? list.filter((r) => [r.name, r.nameBn, r.code].some((x) => x?.toLowerCase().includes(s))) : list;
  }, [rep, q]);

  const col = BYS.find((b) => b.key === by)!.col;

  return (
    <div>
      <TopMessage msg={msg} />
      <PageHeader crumbs={["Sales", "Reports"]} title={t("Sales profit")}
        subtitle={t("What was sold, what it cost us, and the profit — by product, customer, shop, salesperson or supplier.")} />

      <div className="flex flex-wrap items-end gap-3 mb-3">
        <div className="field"><label>{t("From")}</label>
          <DateInput className="inp" value={from} max={to} onChange={(e) => setFrom(e.target.value)} /></div>
        <div className="field"><label>{t("To")}</label>
          <DateInput className="inp" value={to} min={from} max={today()} onChange={(e) => setTo(e.target.value)} /></div>
        <div className="flex flex-wrap gap-2">
          {BYS.map((b) => (
            <button key={b.key} className={by === b.key ? "btn btn-sm" : "btn-ghost btn-sm"} onClick={() => setBy(b.key)}>{t(b.label)}</button>
          ))}
        </div>
        {by === "customer" && (
          <div className="flex flex-wrap gap-2">
            {KINDS.map((k) => (
              <button key={k.key} className={kind === k.key ? "btn btn-sm" : "btn-ghost btn-sm"} onClick={() => setKind(k.key)}>{t(k.label)}</button>
            ))}
          </div>
        )}
        <input className="inp max-w-xs" placeholder={t("Search")} value={q} onChange={(e) => setQ(e.target.value)} />
      </div>

      {rep && (
        <div className="flex flex-wrap gap-3 mb-3">
          <span className="chip">{t("Sold amount")}: {fmtMoney(rep.amount, "0.00")}</span>
          <span className="chip">{t("Our cost")}: {fmtMoney(rep.cost, "0.00")}</span>
          <span className="chip" style={lossStyle(rep.profit)}>{t("Profit")}: {fmtMoney(rep.profit, "0.00")}</span>
          <span className="chip" style={lossStyle(rep.profit)}>{t("Profit %")}: {pctText(rep.profitPct)}</span>
        </div>
      )}

      <div className="card table-wrap">
        <table className="tbl">
          <thead><tr>
            <th>{t(col)}</th>
            {by === "product" && <th className="num">{t("Qty")}</th>}
            <th className="num">{t("Tokens")}</th>
            <th className="num">{t("Sold amount")}</th>
            <th className="num">{t("Our cost")}</th>
            <th className="num">{t("Profit")}</th>
            <th className="num">{t("Profit %")}</th>
          </tr></thead>
          <tbody>
            {!rep && !msg && <tr><td colSpan={7} className="muted">{t("Loading…")}</td></tr>}
            {rep && rows.length === 0 && <tr><td colSpan={7} className="muted">{t("Nothing sold in this period.")}</td></tr>}
            {rows.map((r) => (
              <tr key={r.id ?? r.name}>
                <td>{!r.id && by === "supplier" ? <i className="muted">{t("No supplier")}</i> : (lang === "bn" && r.nameBn) || r.name}{r.code && <span className="text-[12px] muted ml-2">{r.code}</span>}</td>
                {by === "product" && <td className="num">{Number(r.qty).toLocaleString("en-IN", { maximumFractionDigits: 2 })}</td>}
                <td className="num">{r.tokens}</td>
                <td className="num">{fmtMoney(r.amount, "0.00")}</td>
                <td className="num">{fmtMoney(r.cost, "0.00")}</td>
                <td className="num" style={lossStyle(r.profit)}>{fmtMoney(r.profit, "0.00")}</td>
                <td className="num" style={lossStyle(r.profit)}>{pctText(r.profitPct)}</td>
              </tr>
            ))}
          </tbody>
          {rep && rows.length > 1 && !q && (
            <tfoot><tr>
              <td>{t("Grand Total")}</td>
              {by === "product" && <td />}
              <td />
              <td className="num">{fmtMoney(rep.amount, "0.00")}</td>
              <td className="num">{fmtMoney(rep.cost, "0.00")}</td>
              <td className="num" style={lossStyle(rep.profit)}>{fmtMoney(rep.profit, "0.00")}</td>
              <td className="num" style={lossStyle(rep.profit)}>{pctText(rep.profitPct)}</td>
            </tr></tfoot>
          )}
        </table>
      </div>
      <p className="text-[12px] muted mt-2">{t("Counted when goods leave on a token. Returns are taken off. Transport is not included.")}</p>
    </div>
  );
}
