"use client";
import { useEffect, useMemo, useState } from "react";
import Link from "next/link";
import PageHeader from "@/components/PageHeader";
import TopMessage, { type Msg } from "@/components/TopMessage";
import { endpoints, fmtDate, type CustomerRanking, type RankedCustomer } from "@/lib/api";
import { fmtMoney } from "@/lib/fmt";
import { useI18n } from "@/lib/i18n";

const TIER = {
  GOLD:    { label: "Gold",    bg: "#fff4cc", fg: "#8a6100" },
  SILVER:  { label: "Silver",  bg: "#eceff3", fg: "#4a5563" },
  REGULAR: { label: "Regular", bg: "transparent", fg: "var(--muted)" },
} as const;

/** Best customers of the last 12 months, and regular buyers who have stopped buying. */
export default function TopCustomersPage() {
  const { t, lang } = useI18n();
  const [data, setData] = useState<CustomerRanking | null>(null);
  const [quietDays, setQuietDays] = useState(30);
  const [view, setView] = useState<"top" | "quiet">("top");
  const [q, setQ] = useState("");
  const [msg, setMsg] = useState<Msg>(null);

  useEffect(() => { endpoints.customerRanking(quietDays).then(setData).catch((e) => setMsg({ kind: "err", text: e.message })); }, [quietDays]);

  const rows = useMemo(() => {
    const list = (view === "top" ? data?.customers : data?.quiet) ?? [];
    const s = q.trim().toLowerCase();
    return s ? list.filter((r) => [r.name, r.name_bn, r.code, r.mobile, r.salesperson].some((x) => x?.toLowerCase().includes(s))) : list;
  }, [data, view, q]);
  const nm = (r: RankedCustomer) => (lang === "bn" && r.name_bn) || r.name;

  return (
    <div>
      <TopMessage msg={msg} />
      <PageHeader crumbs={["Sales", "Reports"]} title={t("Top customers")}
        subtitle={t("Who buys the most in the last 12 months, who pays well, and regular buyers who have gone quiet.")} />

      <div className="flex flex-wrap items-center gap-2 mb-3">
        <input className="inp max-w-xs" placeholder={t("Search name, code, mobile…")} value={q} onChange={(e) => setQ(e.target.value)} />
        <button className={view === "top" ? "btn" : "btn-ghost"} onClick={() => setView("top")}>
          {t("Top customers")} {data ? `(${data.customers.length})` : ""}</button>
        <button className={view === "quiet" ? "btn" : "btn-ghost"} onClick={() => setView("quiet")}>
          {t("Gone quiet")} {data ? `(${data.quiet.length})` : ""}</button>
        {view === "quiet" && (
          <span className="flex items-center gap-1 text-sm">{t("No purchase for")}
            {[30, 60, 90].map((d) => <button key={d} className={`chip ${quietDays === d ? "" : "opacity-60"}`}
              style={quietDays === d ? { background: "var(--action)", color: "#fff" } : undefined} onClick={() => setQuietDays(d)}>{d} {t("days")}</button>)}
          </span>
        )}
      </div>
      {view === "quiet" && <div className="note mb-3">{t("Customers with 3 or more bills in the year who have not bought lately. A call from their salesperson may bring them back.")}</div>}

      <div className="card table-wrap">
        <table className="tbl">
          <thead><tr>
            <th className="num">#</th><th>{t("Customer")}</th><th>{t("Salesperson")}</th>
            <th className="num">{t("Bought (12 months)")}</th><th className="num">{t("Bills")}</th>
            <th>{t("Last bought")}</th><th className="num">{t("Owes us")}</th><th>{t("Payment")}</th>
          </tr></thead>
          <tbody>
            {!data && <tr><td colSpan={8} className="muted">{t("Loading…")}</td></tr>}
            {data && rows.length === 0 && <tr><td colSpan={8} className="muted">{view === "quiet" ? t("No regular customer has gone quiet.") : t("No sales in the last 12 months.")}</td></tr>}
            {rows.map((r) => {
              const tier = TIER[r.tier];
              return (
                <tr key={r.id}>
                  <td className="num muted">{r.rank}</td>
                  <td>
                    <Link className="text-brand hover:underline" href={`/sales/customer?c=${r.id}`}>{nm(r)}</Link>
                    {r.tier !== "REGULAR" && <span className="chip ml-2 text-[11px]" style={{ background: tier.bg, color: tier.fg, borderColor: tier.fg }}>{t(tier.label)}</span>}
                    <div className="text-[11px] muted">{r.code}{r.mobile ? ` · ${r.mobile}` : ""}</div>
                  </td>
                  <td className="text-sm">{r.salesperson ?? "—"}</td>
                  <td className="num">{fmtMoney(r.bought)}</td>
                  <td className="num">{r.bills}</td>
                  <td className="whitespace-nowrap">{fmtDate(r.last_bill)}
                    <div className="text-[11px]" style={{ color: r.daysSince >= quietDays ? "#c62828" : "var(--muted)" }}>{r.daysSince} {t("days ago")}</div></td>
                  <td className="num">{fmtMoney(r.owes)}</td>
                  <td>{r.paysWell
                    ? <span className="chip" style={{ color: "#1b7f3b", borderColor: "#1b7f3b" }}>{t("Pays well")}</span>
                    : <span className="chip" style={{ color: "#c62828", borderColor: "#c62828" }}>{t("Late over 60 days")}</span>}</td>
                </tr>
              );
            })}
          </tbody>
        </table>
      </div>
    </div>
  );
}
