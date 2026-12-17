"use client";
import { useEffect, useMemo, useState } from "react";
import Link from "next/link";
import PageHeader from "@/components/PageHeader";
import { StatusChip } from "@/components/PoProgressChips";
import { endpoints, fmtDate, type CustomerInvoiceRow } from "@/lib/api";
import { fmtMoney, today } from "@/lib/fmt";
import { useI18n } from "@/lib/i18n";
import TopMessage from "@/components/TopMessage";

type Filter = "ALL" | "DUE";

/** Every customer's bills — bill no, total, paid and balance due — grouped customer by customer. */
export default function CustomerWiseSalesReportPage() {
  const { t, lang } = useI18n();
  const [rows, setRows] = useState<CustomerInvoiceRow[]>([]);
  const [q, setQ] = useState("");
  const [filter, setFilter] = useState<Filter>("ALL");
  const [err, setErr] = useState("");

  useEffect(() => { endpoints.customerInvoices().then(setRows).catch((e) => setErr(e.message)); }, []);

  const cname = (r: CustomerInvoiceRow) => (lang === "bn" && r.customer_name_bn ? r.customer_name_bn : r.customer_name);
  const overdue = (r: CustomerInvoiceRow) => r.open_amount > 0 && !!r.due_date && r.due_date < today();

  const groups = useMemo(() => {
    const s = q.trim().toLowerCase();
    const matches = (r: CustomerInvoiceRow) =>
      (filter === "ALL" || r.open_amount > 0) &&
      (!s || [r.doc_no, r.bill_no, r.challan_no, r.customer_code, r.customer_name, r.customer_name_bn, r.customer_mobile]
        .filter(Boolean).some((v) => String(v).toLowerCase().includes(s)));

    const byCustomer = new Map<string, { code: string; name: string; nameBn?: string; rows: CustomerInvoiceRow[] }>();
    for (const r of rows) {
      if (!matches(r)) continue;
      if (!byCustomer.has(r.customer_id)) byCustomer.set(r.customer_id, { code: r.customer_code, name: r.customer_name, nameBn: r.customer_name_bn, rows: [] });
      byCustomer.get(r.customer_id)!.rows.push(r);
    }
    return [...byCustomer.entries()]
      .map(([customerId, g]) => ({
        customerId, ...g,
        rows: g.rows.sort((a, b) => a.doc_date.localeCompare(b.doc_date)),
        total: g.rows.reduce((s, r) => s + Number(r.amount), 0),
        paid: g.rows.reduce((s, r) => s + Number(r.paid), 0),
        open: g.rows.reduce((s, r) => s + Math.max(0, Number(r.open_amount)), 0),
      }))
      .sort((a, b) => (lang === "bn" && a.nameBn && b.nameBn ? a.nameBn.localeCompare(b.nameBn) : a.name.localeCompare(b.name)));
  }, [rows, q, filter, lang]);   // eslint-disable-line react-hooks/exhaustive-deps

  const grand = {
    total: groups.reduce((s, g) => s + g.total, 0),
    paid: groups.reduce((s, g) => s + g.paid, 0),
    open: groups.reduce((s, g) => s + g.open, 0),
  };
  const center = { textAlign: "center" as const };
  const right = { textAlign: "right" as const };

  return (
    <div>
      <PageHeader crumbs={["Sales", "Reports"]} title={t("Customer wise sales report")}
        subtitle={t("Every customer's bills: total, paid and balance due.")} />

      <div className="flex flex-wrap items-center gap-2 mb-3">
        <input className="inp" style={{ maxWidth: 260 }} placeholder={t("Search…")} value={q} onChange={(e) => setQ(e.target.value)} />
        <button className={`filter-btn tone-all${filter === "ALL" ? " on" : ""}`} onClick={() => setFilter("ALL")}>{t("All")}</button>
        <button className={`filter-btn tone-warn${filter === "DUE" ? " on" : ""}`} onClick={() => setFilter("DUE")}>{t("Due only")}</button>
        <span className="ml-auto text-[13px] muted">{t("Total due")}: <b className="tabular-nums" style={{ color: "var(--text)" }}>{fmtMoney(grand.open)}</b></span>
      </div>
      <TopMessage err={err} />

      <div className="card table-wrap">
        <table className="tbl" style={{ minWidth: 900 }}>
          <thead><tr>
            <th style={center}>{t("Bill no")}</th>
            <th style={center}>{t("Date")}</th>
            <th style={center}>{t("Due date")}</th>
            <th style={right}>{t("Total amount")}</th>
            <th style={right}>{t("Paid")}</th>
            <th style={right}>{t("Balance")}</th>
            <th style={center}>{t("Status")}</th>
            <th />
          </tr></thead>
          <tbody>
            {groups.map((g) => (
              <>
                <tr key={g.customerId}>
                  <td colSpan={8} className="bg-brand-soft text-brand font-semibold">
                    {lang === "bn" && g.nameBn ? g.nameBn : g.name} <span className="chip ml-1 bg-slate-100 text-slate-500">{g.code}</span>
                  </td>
                </tr>
                {g.rows.map((r) => (
                  <tr key={r.item_id}>
                    <td className="font-mono text-[13px] text-center">{r.source_type === "OPENING" ? r.doc_no : r.bill_no ?? r.challan_no}</td>
                    <td className="text-center">{fmtDate(r.doc_date)}</td>
                    <td className="text-center" style={overdue(r) ? { color: "#b91c1c" } : undefined}>{r.due_date ? fmtDate(r.due_date) : "—"}</td>
                    <td className="num">{fmtMoney(r.amount)}</td>
                    <td className="num">{r.paid > 0 ? fmtMoney(r.paid) : "—"}</td>
                    <td className="num font-medium">{r.open_amount > 0 ? fmtMoney(r.open_amount) : "—"}</td>
                    <td className="text-center whitespace-nowrap">
                      <StatusChip kind="pay" value={r.pay_status} />
                      {overdue(r) && <span className="chip ml-1 status-fail">{t("Overdue")}</span>}
                    </td>
                    <td className="text-right whitespace-nowrap">
                      {r.open_amount > 0 && (
                        <Link className="btn btn-sm" href={`/accounting/receipts?party=${r.customer_id}`}>{t("Receive")}</Link>
                      )}
                    </td>
                  </tr>
                ))}
                <tr key={`${g.customerId}-sub`}>
                  <td colSpan={3} className="text-right font-medium">{t("Subtotal")}</td>
                  <td className="num font-medium">{fmtMoney(g.total)}</td>
                  <td className="num font-medium">{fmtMoney(g.paid)}</td>
                  <td className="num font-medium">{fmtMoney(g.open)}</td>
                  <td colSpan={2} />
                </tr>
              </>
            ))}
            {groups.length === 0 && <tr><td colSpan={8} className="muted text-sm" style={{ padding: 20 }}>{t("No bills found.")}</td></tr>}
          </tbody>
          {groups.length > 0 && (
            <tfoot><tr>
              <td colSpan={3} className="text-right font-semibold">{t("Grand total")}</td>
              <td className="num font-semibold">{fmtMoney(grand.total)}</td>
              <td className="num font-semibold">{fmtMoney(grand.paid)}</td>
              <td className="num font-semibold">{fmtMoney(grand.open)}</td>
              <td colSpan={2} />
            </tr></tfoot>
          )}
        </table>
      </div>
    </div>
  );
}
