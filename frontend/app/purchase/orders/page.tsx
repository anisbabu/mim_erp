"use client";
import { useEffect, useState, useMemo } from "react";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { endpoints, fmtDate, type PurchaseOrder, type Supplier, type PoProgress } from "@/lib/api";
import { fmtMoney } from "@/lib/fmt";
import PoProgressChips from "@/components/PoProgressChips";
import { ReceiveIcon } from "@/components/Icons";
import { useI18n } from "@/lib/i18n";

const PAGE_SIZE = 20;

type Filter = "ALL" | "PRICE" | "BILL" | "OPEN" | "CLOSED";
const FILTERS: { key: Filter; label: string }[] = [
  { key: "ALL", label: "All" },
  { key: "PRICE", label: "Price not given" },
  { key: "BILL", label: "Bill not given" },
  { key: "OPEN", label: "OPEN" },
  { key: "CLOSED", label: "CLOSED" },
];

export default function PoListPage() {
  const { t, dn } = useI18n();
  const [pos, setPos] = useState<PurchaseOrder[]>([]);
  const [suppliers, setSuppliers] = useState<Record<string, Supplier>>({});
  const [progress, setProgress] = useState<Record<string, PoProgress>>({});
  const [search, setSearch] = useState("");
  const [statusFilter, setStatusFilter] = useState<Filter>("ALL");
  const [page, setPage] = useState(1);
  const router = useRouter();

  useEffect(() => {
    endpoints.allPos()
      .then((r) => setPos([...r].sort((a, b) => (b.createdAt ?? "").localeCompare(a.createdAt ?? "") || b.poNo.localeCompare(a.poNo))))
      .catch(() => {});
    endpoints.poProgress().then((r) => setProgress(Object.fromEntries(r.map((x) => [x.poId, x])))).catch(() => {});
    endpoints.suppliers()
      .then((s) => setSuppliers(Object.fromEntries(s.map((x) => [x.id, x]))))
      .catch(() => {});
  }, []);

  const matches = (p: PurchaseOrder, f: Filter) => {
    const pr = progress[p.id];
    return f === "ALL" ? true
      : f === "PRICE" ? pr?.priceStatus === "NOT_GIVEN"
      : f === "BILL" ? (pr?.unbilled ?? 0) > 0
      : p.status === f;
  };
  const filtered = useMemo(() => {
    const q = search.trim().toLowerCase();
    const byStatus = pos.filter((p) => matches(p, statusFilter));
    if (!q) return byStatus;
    return byStatus.filter((p) => {
      const sup = suppliers[p.supplierId];
      return (
        p.poNo.toLowerCase().includes(q) ||
        (progress[p.id]?.challans ?? "").toLowerCase().includes(q) ||
        (sup?.name ?? "").toLowerCase().includes(q) ||
        (sup?.mobile ?? "").includes(q) ||
        p.orderDate.includes(q)
      );
    });
  }, [pos, suppliers, search, statusFilter, progress]);   // eslint-disable-line react-hooks/exhaustive-deps

  useEffect(() => { setPage(1); }, [search, statusFilter]);

  const totalPages = Math.max(1, Math.ceil(filtered.length / PAGE_SIZE));
  const pageItems = filtered.slice((page - 1) * PAGE_SIZE, page * PAGE_SIZE);

  return (
    <div>
      <div className="flex items-center justify-between mb-4">
        <h1 className="page-title">{t("Purchase Invoice List")}</h1>
        <div className="flex gap-2">
          <Link href="/purchase/bills" className="btn-ghost">{t("Supplier bill (prices)")}</Link>
          <Link href="/purchase/orders/new" className="btn">{t("New purchase order")}</Link>
        </div>
      </div>

      <div className="flex flex-wrap items-center gap-2 mb-4">
        <input
          className="inp max-w-sm"
          placeholder={t("Search PO no, challan no, supplier, mobile, date…")}
          value={search}
          onChange={(e) => setSearch(e.target.value)}
        />
        {FILTERS.map((f) => {
          const n = f.key === "ALL" ? pos.length : pos.filter((p) => matches(p, f.key)).length;
          return (
            <button key={f.key} className={statusFilter === f.key ? "btn btn-sm" : "btn-ghost btn-sm"} onClick={() => setStatusFilter(f.key)}>
              {t(f.label)} <span className="opacity-70">({n})</span>
            </button>
          );
        })}
      </div>

      <div className="border border-line rounded-xl bg-surface overflow-hidden">
        <div className="table-wrap">
        <table className="tbl">
          <thead><tr>
            <th style={{ textAlign: "center" }}>{t("PO no")}</th>
            <th style={{ textAlign: "center" }}>{t("Supplier")}</th>
            <th style={{ textAlign: "center" }}>{t("Date")}</th>
            <th style={{ textAlign: "center" }}>{t("Status")}</th>
            <th style={{ textAlign: "left" }}>{t("Progress")}</th>
            <th style={{ textAlign: "right" }}>{t("Billed")}</th>
            <th style={{ textAlign: "right" }}>{t("Paid")}</th>
            <th style={{ textAlign: "right" }}>{t("Remaining")}</th>
            <th style={{ textAlign: "center" }}>{t("Receive")}</th>
          </tr></thead>
          <tbody>
            {pageItems.length === 0 && (
              <tr><td colSpan={9} className="text-[var(--muted)]">
                {search ? t("No matching orders.") : t("No purchase orders yet.")}
              </td></tr>
            )}
            {pageItems.map((p) => {
              const sup = suppliers[p.supplierId];
              const pr = progress[p.id];
              return (
                <tr key={p.id} className="cursor-pointer"
                    onClick={() => router.push(`/purchase/orders/${p.id}`)}>
                  <td className="font-mono text-[13px] text-brand text-center">{p.poNo}
                    {pr?.challans && <div className="text-[11px] muted" title={t("Supplier challan no.")}>{t("Challan")}: {pr.challans}</div>}</td>
                  <td className="text-center">
                    <div>{sup ? dn(sup) : "—"}</div>
                    {sup?.mobile && (
                      <div className="text-[12px] text-[var(--muted)]">{sup.mobile}</div>
                    )}
                  </td>
                  <td className="text-center">{fmtDate(p.orderDate)}</td>
                  <td className="text-center">
                    <span className="text-xs px-2 py-0.5 rounded-full"
                      style={{ background: p.status === "OPEN" ? "var(--chip-open-bg)" : "var(--chip-other-bg)",
                               color:      p.status === "OPEN" ? "var(--chip-open-fg)" : "var(--chip-other-fg)" }}>
                      {t(p.status)}
                    </span>
                  </td>
                  <td><PoProgressChips p={pr} /></td>
                  <td className="num" style={pr && pr.billed > 0 ? { color: "var(--role-print)", fontWeight: 600 } : undefined}>
                    {pr && pr.billed > 0 ? fmtMoney(pr.billed) : "—"}</td>
                  <td className="num" style={pr && pr.paid > 0 ? { color: "var(--role-save)", fontWeight: 600 } : undefined}>
                    {pr && pr.paid > 0 ? fmtMoney(pr.paid) : "—"}</td>
                  <td className="num" style={pr && pr.remaining > 0 ? { color: "var(--role-danger)", fontWeight: 600 } : undefined}>
                    {pr && pr.remaining > 0 ? fmtMoney(pr.remaining) : "—"}</td>
                  <td className="text-center whitespace-nowrap">
                    {(pr?.unbilled ?? 0) > 0 && (
                      <Link className="btn btn-share btn-sm mr-1" title={t("Enter the supplier bill with prices")}
                        href={`/purchase/bills?po=${p.id}`} onClick={(e) => e.stopPropagation()}>{t("Enter bill")}</Link>
                    )}
                    {p.status === "OPEN" && pr?.receiptStatus !== "DONE" && (
                      <Link className="btn-icon btn-icon-edit" title={t("Receive")}
                        href={`/purchase/receive?poId=${p.id}`}
                        onClick={(e) => e.stopPropagation()}>
                        <ReceiveIcon size={16} />
                      </Link>
                    )}
                  </td>
                </tr>
              );
            })}
          </tbody>
        </table>
        </div>
      </div>

      {totalPages > 1 && (
        <div className="flex items-center justify-between mt-4 text-sm text-[var(--muted)]">
          <span>{filtered.length} {t("orders")} · {t("page")} {page} {t("of")} {totalPages}</span>
          <div className="flex gap-2">
            <button className="btn-ghost px-3 py-1"
              onClick={() => setPage((p) => Math.max(1, p - 1))}
              disabled={page === 1}>← {t("Prev")}</button>
            <button className="btn-ghost px-3 py-1"
              onClick={() => setPage((p) => Math.min(totalPages, p + 1))}
              disabled={page === totalPages}>{t("Next")} →</button>
          </div>
        </div>
      )}
    </div>
  );
}