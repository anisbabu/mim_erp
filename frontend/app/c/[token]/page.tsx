"use client";
import { useEffect, useState } from "react";
import { FileText, Phone } from "lucide-react";
import { fmtDate } from "@/lib/api";
import { fmtMoney } from "@/lib/fmt";
import { useI18n } from "@/lib/i18n";

type View = {
  lang: "en" | "bn"; name: string; nameBn?: string | null; code: string; shop?: string | null; asOf: string;
  salesperson?: string | null; salespersonBn?: string | null; salespersonMobile?: string | null;
  owes: number; advance: number; overdueSince: string | null;
  aging: { d0_30: number; d31_60: number; d61_90: number; over90: number };
  waiting: { so_no: string; order_date: string; product: string; qty: number; qty_pending: number }[];
  cheques: { cheque_no: string; bank_name: string; amount: number; maturity_date: string; status: string }[];
  bills: { no: string; date: string; amount: number; open: number; pdf: string }[];
};

const n = (v: unknown) => Number(v) || 0;

/** The customer's own page, from the link sent on WhatsApp: no login, phone-first, read only. */
export default function CustomerLinkPage({ params }: { params: { token: string } }) {
  const { t, lang, setLang } = useI18n();
  const [v, setV] = useState<View | null>(null);
  const [err, setErr] = useState("");

  useEffect(() => {
    fetch(`/public/c/${encodeURIComponent(params.token)}`)
      .then(async (r) => {
        if (!r.ok) throw new Error((await r.json().catch(() => null))?.message ?? "This link has expired");
        return r.json() as Promise<View>;
      })
      .then((d) => { setV(d); setLang(d.lang); })
      .catch((e) => setErr(e.message));
  }, [params.token]);   // eslint-disable-line react-hooks/exhaustive-deps

  if (err) return <Frame><div className="card p-6 text-center">{t(err)}<div className="text-sm muted mt-2">{t("Ask your salesperson for a new link.")}</div></div></Frame>;
  if (!v) return <Frame><div className="p-6 text-center muted">{t("Loading…")}</div></Frame>;

  const name = lang === "bn" && v.nameBn ? v.nameBn : v.name;
  const sp = (lang === "bn" && v.salespersonBn) || v.salesperson;
  const owes = n(v.owes);
  const aging = [
    { k: t("0–30 days"), v: n(v.aging.d0_30) }, { k: t("31–60 days"), v: n(v.aging.d31_60) },
    { k: t("61–90 days"), v: n(v.aging.d61_90) }, { k: t("Over 90 days"), v: n(v.aging.over90) },
  ].filter((a) => a.v > 0);

  return (
    <Frame>
      <div className="flex justify-between items-start mb-3">
        <div>
          <div className="text-xs muted">{v.shop ?? "MIM Enterprise"}</div>
          <div className="text-xl font-semibold" style={{ color: "var(--brand)" }}>{name}</div>
          <div className="text-xs muted">{v.code} · {t("as of")} {fmtDate(v.asOf)}</div>
        </div>
        <button className="btn-ghost text-sm" onClick={() => setLang(lang === "bn" ? "en" : "bn")}>{lang === "bn" ? "English" : "বাংলা"}</button>
      </div>

      <div className="card p-4 mb-3 text-center">
        <div className="text-sm muted">{owes > 0 ? t("You owe") : owes < 0 ? t("Your advance") : t("Balance")}</div>
        <div className="text-3xl font-semibold tabular-nums" style={{ color: owes > 0 ? "#c62828" : "#1b7f3b" }}>{fmtMoney(Math.abs(owes), "0")}</div>
        {v.overdueSince && <div className="text-xs mt-1" style={{ color: "#c62828" }}>{t("Overdue since")} {fmtDate(v.overdueSince)}</div>}
        {aging.length > 1 && (
          <div className="text-xs muted mt-2 flex flex-wrap justify-center gap-x-4">{aging.map((a) => <span key={a.k}>{a.k}: {fmtMoney(a.v)}</span>)}</div>
        )}
      </div>

      {v.waiting.length > 0 && (
        <Box title={t("Goods still to collect")}>
          {v.waiting.map((w, i) => (
            <div key={i} className="flex justify-between gap-3 py-2 border-t first:border-t-0" style={{ borderColor: "var(--border)" }}>
              <div><div className="text-sm">{w.product}</div><div className="text-xs muted">{w.so_no} · {fmtDate(w.order_date)}</div></div>
              <div className="text-right whitespace-nowrap"><b>{n(w.qty_pending)}</b><div className="text-xs muted">{t("of")} {n(w.qty)}</div></div>
            </div>
          ))}
        </Box>
      )}

      {v.cheques.length > 0 && (
        <Box title={t("Your cheques waiting to clear")}>
          {v.cheques.map((c, i) => (
            <div key={i} className="flex justify-between gap-3 py-2 border-t first:border-t-0" style={{ borderColor: "var(--border)" }}>
              <div><div className="text-sm">{c.cheque_no}</div><div className="text-xs muted">{c.bank_name} · {fmtDate(c.maturity_date)}</div></div>
              <div className="tabular-nums">{fmtMoney(c.amount)}</div>
            </div>
          ))}
        </Box>
      )}

      <Box title={t("Your recent bills")}>
        {v.bills.length === 0 && <div className="text-sm muted py-2">{t("No bills yet.")}</div>}
        {v.bills.map((b, i) => (
          <a key={i} href={b.pdf} target="_blank" rel="noopener" className="flex justify-between items-center gap-3 py-2 border-t first:border-t-0" style={{ borderColor: "var(--border)" }}>
            <div className="flex items-center gap-2"><FileText size={16} className="text-brand" />
              <div><div className="text-sm text-brand">{b.no}</div><div className="text-xs muted">{fmtDate(b.date)}</div></div></div>
            <div className="text-right tabular-nums">{fmtMoney(b.amount)}
              {n(b.open) > 0 && <div className="text-xs" style={{ color: "#c62828" }}>{t("Due")} {fmtMoney(b.open)}</div>}</div>
          </a>
        ))}
      </Box>

      {sp && (
        <div className="card p-4 flex justify-between items-center">
          <div><div className="text-xs muted">{t("Your salesperson")}</div><div>{sp}</div></div>
          {v.salespersonMobile && <a className="btn btn-print" href={`tel:${v.salespersonMobile}`}><Phone size={14} className="inline mr-1" />{t("Call")}</a>}
        </div>
      )}
    </Frame>
  );
}

function Frame({ children }: { children: React.ReactNode }) {
  return <div className="min-h-screen" style={{ background: "var(--bg)" }}><div className="max-w-md mx-auto p-4">{children}</div></div>;
}

function Box({ title, children }: { title: string; children: React.ReactNode }) {
  return <div className="card p-4 mb-3"><div className="section-label mb-1">{title}</div>{children}</div>;
}
