"use client";
import { useEffect, useMemo, useState } from "react";
import Link from "next/link";
import { useRouter, useSearchParams } from "next/navigation";
import { MessageCircle, Phone } from "lucide-react";
import PageHeader from "@/components/PageHeader";
import SearchSelect, { type Option } from "@/components/SearchSelect";
import TopMessage, { type Msg } from "@/components/TopMessage";
import { endpoints, fmtDate, type Customer, type CustomerOverview } from "@/lib/api";
import { fmtMoney } from "@/lib/fmt";
import { useI18n } from "@/lib/i18n";

const n = (v: unknown) => Number(v) || 0;

/** Everything about one customer on one screen: what they buy, what they owe, goods still to take, cheques. */
export default function CustomerPage() {
  const { t, dn, lang } = useI18n();
  const router = useRouter();
  const params = useSearchParams();
  const id = params.get("c") ?? "";
  const [customers, setCustomers] = useState<Customer[]>([]);
  const [data, setData] = useState<CustomerOverview | null>(null);
  const [msg, setMsg] = useState<Msg>(null);
  const [busy, setBusy] = useState(false);

  useEffect(() => { endpoints.customers().then(setCustomers).catch(() => {}); }, []);
  useEffect(() => {
    setData(null);
    if (id) endpoints.customerOverview(id).then(setData).catch((e) => setMsg({ kind: "err", text: e.message }));
  }, [id]);

  const options: Option[] = useMemo(() => customers.map((c) => ({
    value: c.id, label: dn(c), sublabel: [c.code, c.mobile].filter(Boolean).join(" · "),
    keywords: [c.name, c.nameBn, c.mobile, c.code].filter(Boolean).join(" "),
  })), [customers, dn]);

  /** The customer's own page link, opened in WhatsApp on their number with the message typed in. */
  async function sendLink() {
    if (!data) return;
    const tab = window.open("about:blank", "_blank");   // opened inside the click, so it is not blocked
    setBusy(true); setMsg(null);
    try {
      const r = await endpoints.customerLink(data.id, lang);
      if (r.waUrl && tab) { tab.location.href = r.waUrl; setMsg({ kind: "ok", text: `${t("WhatsApp opened for")} ${r.sentTo}. ${t("Press Send there.")}` }); }
      else {
        tab?.close();
        await navigator.clipboard?.writeText(r.url).catch(() => {});
        setMsg({ kind: "err", text: `${t("No valid mobile number on file for this customer.")} ${t("Link copied")}: ${r.url}` });
      }
    } catch (e: any) { tab?.close(); setMsg({ kind: "err", text: e.message }); } finally { setBusy(false); }
  }

  const d = data;
  const used = d && n(d.credit_limit) > 0 ? Math.round((n(d.owes) / n(d.credit_limit)) * 100) : null;
  const vsLastYear = d && n(d.bought.last_year_same) > 0 ? Math.round(((n(d.bought.year) - n(d.bought.last_year_same)) / n(d.bought.last_year_same)) * 100) : null;
  const aging = d ? [
    { k: t("0–30 days"), v: n(d.aging.d0_30), c: "var(--role-print)" },
    { k: t("31–60 days"), v: n(d.aging.d31_60), c: "#b26a00" },
    { k: t("61–90 days"), v: n(d.aging.d61_90), c: "#c2410c" },
    { k: t("Over 90 days"), v: n(d.aging.over90), c: "#c62828" },
  ] : [];
  const agingTotal = aging.reduce((s, a) => s + a.v, 0);

  return (
    <div>
      <TopMessage msg={msg} />
      <PageHeader crumbs={["Sales"]} title={t("Customer page")}
        subtitle={t("Everything about one customer: what they buy, what they owe, goods still to take.")}
        actions={d ? <>
          {d.mobile && <a className="btn-ghost" href={`tel:${d.mobile}`}><Phone size={14} className="inline mr-1" />{t("Call")}</a>}
          <button className="btn btn-share" onClick={sendLink} disabled={busy}>
            <MessageCircle size={14} className="inline mr-1" />{t("Send customer link on WhatsApp")}
          </button>
        </> : null} />

      <div className="mb-4 max-w-xl">
        <SearchSelect options={options} value={id} autoOpen={!id} placeholder={t("Search customer by name, code or mobile…")}
          onChange={(v) => router.replace(v ? `/sales/customer?c=${v}` : "/sales/customer")} />
      </div>

      {!id && <div className="card p-6 muted">{t("Pick a customer to see their page.")}</div>}
      {id && !d && !msg && <div className="card p-6 muted">{t("Loading…")}</div>}

      {d && (<>
        <div className="card p-4 mb-4 flex flex-wrap gap-x-8 gap-y-2 items-baseline">
          <div>
            <div className="text-xl font-semibold" style={{ color: "var(--brand)" }}>{lang === "bn" && d.name_bn ? d.name_bn : d.name}</div>
            <div className="text-sm muted">{d.code}{d.mobile ? ` · ${d.mobile}` : ""}{d.address ? ` · ${d.address}` : ""}</div>
          </div>
          <div className="text-sm"><span className="muted">{t("Salesperson")}: </span>{(lang === "bn" && d.salesperson_bn) || d.salesperson || "—"}</div>
          <div className="text-sm"><span className="muted">{t("Last bought")}: </span>{d.bought.last_bill ? fmtDate(d.bought.last_bill) : "—"}</div>
          <Link className="text-sm text-brand hover:underline" href={`/accounting/party-statement?type=CUSTOMER&id=${d.id}`}>{t("Full statement")} →</Link>
        </div>

        <div className="grid gap-4 mb-4" style={{ gridTemplateColumns: "repeat(auto-fit, minmax(210px, 1fr))" }}>
          <Stat label={t("Bought this month")} value={fmtMoney(d.bought.month)} />
          <Stat label={t("Bought this year")} value={fmtMoney(d.bought.year)}
            note={vsLastYear === null ? t("No sales same time last year") : `${vsLastYear >= 0 ? "▲" : "▼"} ${Math.abs(vsLastYear)}% ${t("vs same time last year")}`}
            noteColor={vsLastYear === null ? undefined : vsLastYear >= 0 ? "#1b7f3b" : "#c62828"} />
          <Stat label={t("Owes us")} value={fmtMoney(d.owes)} color={n(d.owes) > 0 ? "#c62828" : "#1b7f3b"}
            note={d.overdueSince ? `${t("Overdue since")} ${fmtDate(d.overdueSince)}` : n(d.advance) > 0 ? `${t("Advance")} ${fmtMoney(d.advance)}` : t("Nothing overdue")} />
          <Stat label={t("Credit limit used")} value={used === null ? t("No limit set") : `${used}%`}
            color={used !== null && used >= 90 ? "#c62828" : undefined}
            note={n(d.credit_limit) > 0 ? `${t("Limit")} ${fmtMoney(d.credit_limit)}` : undefined} />
        </div>

        {agingTotal > 0 && (
          <div className="card p-4 mb-4">
            <div className="section-label mb-2">{t("How old the dues are")}</div>
            <div className="flex h-4 rounded overflow-hidden mb-2" role="img" aria-label={t("How old the dues are")}>
              {aging.filter((a) => a.v > 0).map((a) => <div key={a.k} style={{ width: `${(a.v / agingTotal) * 100}%`, background: a.c }} />)}
            </div>
            <div className="flex flex-wrap gap-x-6 gap-y-1 text-sm">
              {aging.map((a) => <span key={a.k}><span className="inline-block w-3 h-3 rounded-sm mr-1 align-middle" style={{ background: a.c }} />{a.k}: <b className="tabular-nums">{fmtMoney(a.v)}</b></span>)}
            </div>
          </div>
        )}

        <div className="grid gap-4 mb-4" style={{ gridTemplateColumns: "repeat(auto-fit, minmax(420px, 1fr))" }}>
          <Section title={t("Goods still to take")} empty={t("Nothing waiting.")} count={d.waiting.length}>
            <table className="tbl"><thead><tr><th>{t("SO no")}</th><th>{t("Product")}</th><th className="num">{t("Still to take")}</th></tr></thead>
              <tbody>{d.waiting.map((w, i) => (
                <tr key={i}><td className="font-mono text-[13px] whitespace-nowrap">{w.so_no}<div className="text-[11px] muted">{fmtDate(w.order_date)}</div></td>
                  <td>{w.product}</td><td className="num"><b>{n(w.qty_pending)}</b> <span className="muted">/ {n(w.qty)}</span></td></tr>
              ))}</tbody></table>
          </Section>
          <Section title={t("What they usually buy")} empty={t("No purchases in the last 12 months.")} count={d.usual.length}>
            <table className="tbl"><thead><tr><th>{t("Product")}</th><th className="num">{t("Qty (12 months)")}</th><th className="num">{t("Last price")}</th></tr></thead>
              <tbody>{d.usual.map((u, i) => (
                <tr key={i}><td>{u.product}<div className="text-[11px] muted">{u.sku} · {u.times}× · {t("last")} {fmtDate(u.last_date)}</div></td>
                  <td className="num">{n(u.qty)}</td><td className="num">{fmtMoney(u.last_price)}</td></tr>
              ))}</tbody></table>
          </Section>
          <Section title={t("Cheques waiting to clear")} empty={t("No cheques waiting.")} count={d.cheques.length}>
            <table className="tbl"><thead><tr><th>{t("Cheque")}</th><th>{t("Due date")}</th><th className="num">{t("Amount")}</th></tr></thead>
              <tbody>{d.cheques.map((c, i) => (
                <tr key={i}><td>{c.cheque_no}<div className="text-[11px] muted">{c.bank_name}</div></td><td>{fmtDate(c.maturity_date)}</td><td className="num">{fmtMoney(c.amount)}</td></tr>
              ))}</tbody></table>
          </Section>
          <Section title={t("Recent sales")} empty={t("No sales yet.")} count={d.recent.length}>
            <table className="tbl"><thead><tr><th>{t("SO no")}</th><th>{t("Date")}</th><th>{t("Status")}</th></tr></thead>
              <tbody>{d.recent.map((r) => (
                <tr key={r.id}><td className="font-mono text-[13px]">{r.so_no}</td><td>{fmtDate(r.order_date)}</td><td><span className="chip">{t(r.status)}</span></td></tr>
              ))}</tbody></table>
          </Section>
        </div>
      </>)}
    </div>
  );
}

function Stat({ label, value, note, color, noteColor }: { label: string; value: string; note?: string; color?: string; noteColor?: string }) {
  return (
    <div className="card p-4">
      <div className="text-xs muted mb-1">{label}</div>
      <div className="text-2xl font-semibold tabular-nums" style={{ color }}>{value}</div>
      {note && <div className="text-xs mt-1" style={{ color: noteColor }}>{note}</div>}
    </div>
  );
}

function Section({ title, empty, count, children }: { title: string; empty: string; count: number; children: React.ReactNode }) {
  return (
    <div className="card overflow-hidden">
      <div className="section-label px-4 pt-3 pb-2">{title}{count ? ` (${count})` : ""}</div>
      {count ? <div className="table-wrap">{children}</div> : <div className="px-4 pb-4 text-sm muted">{empty}</div>}
    </div>
  );
}
