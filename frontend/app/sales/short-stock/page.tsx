"use client";
import { useEffect, useMemo, useState } from "react";
import PageHeader from "@/components/PageHeader";
import TopMessage, { type Msg } from "@/components/TopMessage";
import IconButton from "@/components/IconButton";
import { savePdf } from "@/components/reports/ReportKit";
import { endpoints, fmtDate, type ShortStock } from "@/lib/api";
import { fmtMoney } from "@/lib/fmt";
import { useI18n } from "@/lib/i18n";

const qty = (n: number) => Number(n).toLocaleString("en-IN", { maximumFractionDigits: 2 });
const short = { color: "var(--role-danger)" };

/** Sales orders taken although the stock was not enough: what to order from suppliers, and who is waiting. */
export default function ShortStockPage() {
  const { t, lang } = useI18n();
  const [rep, setRep] = useState<ShortStock | null>(null);
  const [q, setQ] = useState("");
  const [msg, setMsg] = useState<Msg>(null);

  useEffect(() => {
    endpoints.shortStock().then(setRep).catch((e) => setMsg({ kind: "err", text: e.message }));
  }, []);

  const { products, lines } = useMemo(() => {
    const s = q.trim().toLowerCase();
    const has = (...x: (string | null | undefined)[]) => !s || x.some((v) => v?.toLowerCase().includes(s));
    return {
      products: (rep?.products ?? []).filter((p) => has(p.product, p.productBn, p.sku, p.supplier, p.supplierBn)),
      lines: (rep?.lines ?? []).filter((r) => has(r.soNo, r.customer, r.customerBn, r.mobile, r.product, r.productBn, r.sku, r.salesperson)),
    };
  }, [rep, q]);

  const nm = (bn: string | null | undefined, en: string) => (lang === "bn" && bn) || en;
  const pdf = (l: "en" | "bn") => savePdf(() => endpoints.shortStockPdf(l), `insufficient-stock${l === "bn" ? "-bn" : ""}.pdf`,
    (text) => setMsg({ kind: "err", text }));
  const none = (cols: number) => <tr><td colSpan={cols} className="muted">{!rep ? t("Loading…") : q ? t("No matches") : t("No order is short of stock.")}</td></tr>;

  return (
    <div>
      <TopMessage msg={msg} />
      <PageHeader crumbs={["Sales", "Reports"]} title={t("Insufficient stock")}
        subtitle={t("Sales order is taken, but the stock is not enough. A line goes away when the goods come in.")}
        actions={<>
          <IconButton kind="pdf" title={t("Download PDF in English")} onClick={() => pdf("en")} />
          <IconButton kind="bangla" title={t("Download PDF in Bangla")} onClick={() => pdf("bn")} />
        </>} />

      <div className="flex flex-wrap items-center gap-3 mb-3">
        <input className="inp max-w-xs" placeholder={t("Search")} value={q} onChange={(e) => setQ(e.target.value)} />
        {rep && <>
          <span className="chip" style={short}>{t("Insufficient products")}: {rep.productCount}</span>
          <span className="chip">{t("Total short")}: {Object.entries(rep.shortByUnit).map(([u, n]) => `${qty(n)} ${u}`).join(", ") || 0}</span>
          <span className="chip">{t("Orders waiting")}: {rep.orderCount}</span>
          <span className="chip">{t("Customers waiting")}: {rep.customerCount}</span>
          <span className="chip">{t("Sale value waiting")}: {fmtMoney(rep.value, "0.00")}</span>
        </>}
      </div>

      <div className="section-label mb-2">{t("What to order")}</div>
      <div className="card table-wrap mb-5">
        <table className="tbl">
          <thead><tr>
            <th>{t("Product")}</th>
            <th>{t("Supplier")}</th>
            <th className="num">{t("Short")}</th>
            <th className="num">{t("In stock")}</th>
            <th className="num">{t("Coming (PO)")}</th>
            <th className="num">{t("Order now")}</th>
            <th className="num">{t("Orders")}</th>
            <th className="num">{t("Days waiting")}</th>
            <th className="num">{t("Sale value")}</th>
          </tr></thead>
          <tbody>
            {products.length === 0 && !msg && none(9)}
            {products.map((p) => (
              <tr key={p.productId}>
                <td>{nm(p.productBn, p.product)}<span className="text-[12px] muted ml-2">{p.sku}</span></td>
                <td>{p.supplier ? nm(p.supplierBn, p.supplier) : <i className="muted">{t("No supplier")}</i>}
                  {p.supplierMobile && <div className="text-[12px] muted">{p.supplierMobile}</div>}</td>
                <td className="num whitespace-nowrap">{qty(p.short)} {p.unit}</td>
                <td className="num">{qty(p.onHand)}</td>
                <td className="num">{qty(p.onOrder)}</td>
                <td className="num font-semibold whitespace-nowrap" style={p.toOrder > 0 ? short : { color: "var(--muted)" }}>
                  {p.toOrder > 0 ? `${qty(p.toOrder)} ${p.unit}` : t("Already ordered")}</td>
                <td className="num">{p.orders}</td>
                <td className="num">{p.days}</td>
                <td className="num">{fmtMoney(p.value, "0.00")}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>

      <div className="section-label mb-2">{t("Customers waiting")}</div>
      <div className="card table-wrap">
        <table className="tbl">
          <thead><tr>
            <th>{t("Date")}</th>
            <th>{t("Invoice no")}</th>
            <th>{t("Customer")}</th>
            <th>{t("Salesperson")}</th>
            <th>{t("Product")}</th>
            <th className="num">{t("Ordered")}</th>
            <th className="num">{t("Delivered")}</th>
            <th className="num">{t("Balance")}</th>
            <th className="num">{t("Short")}</th>
            <th className="num">{t("Sale value")}</th>
          </tr></thead>
          <tbody>
            {lines.length === 0 && !msg && none(10)}
            {lines.map((r, i) => (
              <tr key={i}>
                <td className="whitespace-nowrap">{fmtDate(r.orderDate)}<div className="text-[12px] muted">{r.days} {t("days")}</div></td>
                <td className="font-mono text-[13px] whitespace-nowrap">{r.soNo}</td>
                <td>{nm(r.customerBn, r.customer)}{r.mobile && <div className="text-[12px] muted">{r.mobile}</div>}</td>
                <td>{r.salesperson ?? "—"}</td>
                <td>{nm(r.productBn, r.product)}<span className="text-[12px] muted ml-2">{r.sku}</span></td>
                <td className="num">{qty(r.ordered)}</td>
                <td className="num">{qty(r.delivered)}</td>
                <td className="num">{qty(r.pending)}</td>
                <td className="num font-semibold whitespace-nowrap" style={short}>{qty(r.short)} {r.unit}</td>
                <td className="num">{fmtMoney(r.value, "0.00")}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      <p className="text-[12px] muted mt-2">{t("Stock is counted for the oldest order first.")}</p>
    </div>
  );
}
