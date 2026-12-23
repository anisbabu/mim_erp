"use client";
import Link from "next/link";
import { useCallback, useEffect, useLayoutEffect, useRef, useState } from "react";
import { api } from "@/lib/api";
import { useI18n } from "@/lib/i18n";
import { useAuth } from "@/lib/auth";
import { fmtMoney } from "@/lib/fmt";

/** One home-screen box from GET /api/dashboard. cols: "$" = money column, "#" = number column. */
type Card = {
  key: string; value: number; money: boolean; tone: "red" | "amber" | "green" | "blue"; href?: string | null;
  sub: Record<string, any>; cols: string[]; rows: any[][];
  drill?: Record<string, Card>;   // warnings: the list behind a row, shown when the row is clicked
};
type Dashboard = {
  role: string; cards: Card[]; chart?: [string, number][]; top?: [string, number][];
  warehouses?: { id: string; name: string }[]; warehouseId?: string | null;
};

// words for this screen only: [English, Bangla]
const W: Record<string, [string, string]> = {
  toLoad: ["Orders to load", "লোড করার অর্ডার"], loadedToday: ["Loaded today", "আজ লোড হয়েছে"],
  waitingStock: ["Orders not yet delivered", "ডেলিভারি বাকি অর্ডার"], comingIn: ["Goods coming in", "আসছে এমন মাল"],
  runningLow: ["Running low", "স্টক কমে যাচ্ছে"], mySalesToday: ["My sales today", "আমার আজকের বিক্রয়"],
  mySalesMonth: ["My sales this month", "আমার এ মাসের বিক্রয়"], myDues: ["My customers' dues", "আমার গ্রাহকদের বকেয়া"],
  nearLimit: ["Near credit limit", "ক্রেডিট সীমার কাছে"], openQuotes: ["Open quotations", "খোলা কোটেশন"],
  billsToday: ["Bills made today", "আজ তৈরি বিল"], receivedToday: ["Money received today", "আজ টাকা এসেছে"],
  paidToday: ["Money paid today", "আজ টাকা দেওয়া হয়েছে"], cashInHand: ["Cash in hand", "হাতে নগদ"],
  customerDues: ["Customer dues", "গ্রাহকের বকেয়া"], supplierDue: ["Supplier bills due (7 days)", "সরবরাহকারীর বিল (৭ দিনে)"],
  notBilled: ["Goods received, not billed", "মাল এসেছে, বিল হয়নি"], salesToday: ["Sales today", "আজকের বিক্রয়"],
  overrides: ["Overrides & edits today", "আজকের অনুমোদন ও সংশোধন"], purchasesToday: ["Purchases today", "আজকের ক্রয়"],
  collectedToday: ["Collected today", "আজ আদায়"], profitMonth: ["Gross profit this month", "এ মাসের মোট লাভ"],
  customersOwe: ["Customers owe us", "গ্রাহকদের কাছে পাওনা"], weOwe: ["We owe suppliers", "সরবরাহকারীদের দেনা"],
  stockValue: ["Stock value", "স্টকের মূল্য"], warnings: ["Warnings", "সতর্কতা"],
  // column and row words
  Token: ["Token", "টোকেন"], "Sales invoice": ["Sales invoice", "বিক্রয় চালান"], Customer: ["Customer", "গ্রাহক"],
  Items: ["Items", "পরিমাণ"], Waiting: ["Waiting", "অপেক্ষা"], "Loaded at": ["Loaded at", "লোডের সময়"],
  By: ["By", "যিনি"], Product: ["Product", "পণ্য"], "Still to deliver": ["Still to deliver", "ডেলিভারি বাকি"],
  "Purchase order": ["Purchase Invoice", "ক্রয় ইনভয়েস"], "Purchase Invoice": ["Purchase Invoice", "ক্রয় ইনভয়েস"], Supplier: ["Supplier", "সরবরাহকারী"], "Still to receive": ["Still to receive", "আসা বাকি"],
  "Ordered on": ["Ordered on", "অর্ডারের তারিখ"], "In stock": ["In stock", "স্টকে"], "Sold in 30 days": ["Sold in 30 days", "৩০ দিনে বিক্রি"],
  Amount: ["Amount", "পরিমাণ (টাকা)"], Payment: ["Payment", "পরিশোধ"], Sales: ["Sales", "বিক্রয়"], "Credit limit": ["Credit limit", "ক্রেডিট সীমা"],
  "Used %": ["Used %", "ব্যবহৃত %"], Slip: ["Slip", "স্লিপ"], "Made on": ["Made on", "তৈরির তারিখ"], Due: ["Due", "বকেয়া"],
  Overdue: ["Overdue", "মেয়াদোত্তীর্ণ"], "Overdue since": ["Overdue since", "যেদিন থেকে মেয়াদোত্তীর্ণ"], "Bill no.": ["Bill no.", "বিল নং"],
  Type: ["Type", "ধরন"], Party: ["Party", "পক্ষ"], Entry: ["Entry", "এন্ট্রি"], Details: ["Details", "বিবরণ"], Ledger: ["Ledger", "খতিয়ান"],
  Balance: ["Balance", "জের"], "Bill date": ["Bill date", "বিলের তারিখ"], Entries: ["Entries", "এন্ট্রি সংখ্যা"],
  OPENING: ["Opening balance", "প্রারম্ভিক জের"], Products: ["Products", "পণ্য সংখ্যা"], Ordered: ["Ordered", "অর্ডার"],
  Delivered: ["Delivered", "ডেলিভারি হয়েছে"], Qty: ["Qty", "পরিমাণ"], Price: ["Price", "দাম"],
  "Price band": ["Price band", "দামের সীমা"], "Approved by": ["Approved by", "অনুমোদনকারী"], Cost: ["Cost", "খরচ"], Profit: ["Profit", "লাভ"], rowHint: ["Click a row to see its list.", "তালিকা দেখতে একটি সারিতে ক্লিক করুন।"], "Due date": ["Due date", "পরিশোধের তারিখ"], "Goods receipt": ["Goods receipt", "মাল গ্রহণ"],
  Value: ["Value", "মূল্য"], Received: ["Received", "গৃহীত"], Salesperson: ["Salesperson", "বিক্রয়কর্মী"], Today: ["Today", "আজ"],
  Yesterday: ["Yesterday", "গতকাল"], What: ["What", "কী"], Why: ["Why", "কারণ"], Shop: ["Shop", "দোকান"], "This month": ["This month", "এ মাসে"],
  Warehouse: ["Warehouse", "গুদাম"], Warning: ["Warning", "সতর্কতা"], Detail: ["Detail", "বিবরণ"],
  "Cost of goods sold": ["Cost of goods sold", "বিক্রিত মালের খরচ"], "Gross profit": ["Gross profit", "মোট লাভ"],
  "Opening balance difference": ["Opening balance difference", "প্রারম্ভিক জেরের পার্থক্য"], "Failed logins (7 days)": ["Failed logins (7 days)", "ব্যর্থ লগইন (৭ দিন)"],
  "Goods received, not billed": ["Goods received, not billed", "মাল এসেছে, বিল হয়নি"], "Products running low": ["Products running low", "স্টক কমে যাওয়া পণ্য"],
  "Price outside band": ["Price outside band", "দামের সীমার বাইরে"], "Credit limit passed": ["Credit limit passed", "ক্রেডিট সীমা পার"],
  "Sale edited": ["Sale edited", "বিক্রয় সংশোধিত"], "Sale cancelled": ["Sale cancelled", "বিক্রয় বাতিল"], Supplier_: ["Supplier", "সরবরাহকারী"],
  // other screen words
  open: ["Open full list →", "পুরো তালিকা →"], nothing: ["Nothing here - all clear.", "কিছু নেই - সব ঠিক আছে।"],
  "Products out of stock": ["Products out of stock", "স্টক শেষ হয়ে গেছে এমন পণ্য"],
  outOfStock: ["Products out of stock", "স্টক শেষ হয়ে গেছে এমন পণ্য"],
  "Last sold": ["Last sold", "শেষ বিক্রি"], "Last received": ["Last received", "শেষ মাল এসেছে"],
  showList: ["Click to see the list", "তালিকা দেখতে ক্লিক করুন"],
  more: ["Showing the first rows - open the full list for all.", "প্রথম কয়েকটি দেখানো হচ্ছে - সব দেখতে পুরো তালিকা খুলুন।"],
  myWh: ["My warehouse", "আমার গুদাম"], allWh: ["All warehouses", "সব গুদাম"], chart: ["Sales - last 7 days", "বিক্রয় - গত ৭ দিন"],
  top: ["Top 5 products this month", "এ মাসের সেরা ৫ পণ্য"], updated: ["Updated", "হালনাগাদ"],
  title_INVENTORY: ["Warehouse - today", "গুদাম - আজ"], title_SALESPERSON: ["My sales - today", "আমার বিক্রয় - আজ"],
  title_ACCOUNTS_OFFICER: ["Sales entry - today", "বিক্রয় এন্ট্রি - আজ"],
  title_ACCOUNTANT: ["Accounts - today", "হিসাব - আজ"], title_MANAGER: ["My shop - today", "আমার দোকান - আজ"], title_ADMIN: ["Whole business - today", "পুরো ব্যবসা - আজ"],
};

const TONE: Record<Card["tone"], string> = { red: "#c62828", amber: "#b26a00", green: "#1b7f3b", blue: "var(--brand)" };

/** Home-screen number boxes for the signed-in role; click a box to see what is behind it. Refreshes every minute. */
export default function RoleDashboard() {
  const { lang } = useI18n();
  const { user } = useAuth();
  const w = useCallback((k: string) => (W[k] ? W[k][lang === "bn" ? 1 : 0] : k), [lang]);
  const [data, setData] = useState<Dashboard | null>(null);
  const [pick, setPick] = useState(0);
  const panelRef = useRef<HTMLDivElement>(null);
  const [drill, setDrill] = useState<string | null>(null);   // warning row opened (its list is shown)
  const [at, setAt] = useState<Date | null>(null);

  const load = useCallback(() => {
    api.get<Dashboard>("/api/dashboard").then((d) => { setData(d); setAt(new Date()); }).catch(() => {});
  }, []);
  useEffect(() => {
    if (!user) return;
    load();
    const id = setInterval(load, 60_000);
    return () => clearInterval(id);
  }, [user, load]);

  /** Bring the list under the boxes into view if it is off screen. */
  const showPanel = () => setTimeout(() => {
    const el = panelRef.current;
    if (el && (el.getBoundingClientRect().top > window.innerHeight - 120 || el.getBoundingClientRect().top < 0))
      el.scrollIntoView({ behavior: "smooth", block: "start" });
  }, 30);

  if (!data || data.cards.length === 0) return null;
  const picked = data.cards[Math.min(pick, data.cards.length - 1)];
  const card = (drill && picked.drill?.[drill]) || picked;
  /** Minutes as "38 min", "27 h" or "23 days". */
  const ago = (m: number) => {
    const bn = lang === "bn";
    if (m < 60) return bn ? `${m} মিনিট` : `${m} min`;
    if (m < 2880) return bn ? `${Math.floor(m / 60)} ঘণ্টা` : `${Math.floor(m / 60)} h`;
    return bn ? `${Math.floor(m / 1440)} দিন` : `${Math.floor(m / 1440)} days`;
  };
  const num = (v: any) => (typeof v === "number" ? v.toLocaleString("en-IN") : v);

  /** The small line under a box's number. */
  function hint(c: Card): string {
    const s = c.sub ?? {}, tk = (v: any) => `৳ ${fmtMoney(v, "0")}`;
    const bn = lang === "bn";
    switch (c.key) {
      case "toLoad": return bn ? "গেটে অপেক্ষমাণ টোকেন" : "Tokens waiting at the gate";
      case "loadedToday": return bn ? "গেট পাস নিশ্চিত" : "Gate pass confirmed";
      case "waitingStock": return bn ? `${s.lines ?? 0}টি লাইন বাকি` : `${s.lines ?? 0} lines still to go`;
      case "comingIn": return bn ? "গ্রহণ বাকি ক্রয় ইনভয়েস" : "Purchase Invoices to receive";
      case "runningLow": return bn ? "এক সপ্তাহের বিক্রির কম স্টক" : "Less than a week's sales left";
      case "mySalesToday": case "mySalesMonth": case "receivedToday": case "paidToday": case "collectedToday":
        return (s.month != null ? (bn ? `এ মাসে ${tk(s.month)} · ` : `This month ${tk(s.month)} · `) : "") + (bn ? `${s.count ?? 0}টি` : `${s.count ?? 0} ${s.count === 1 ? "entry" : "entries"}`);
      case "myDues": case "customerDues": case "customersOwe": return bn ? `${tk(s.overdue)} মেয়াদোত্তীর্ণ` : `${tk(s.overdue)} overdue`;
      case "nearLimit": return bn ? "৯০% এর বেশি ব্যবহৃত" : "Above 90% of the limit used";
      case "openQuotes": return bn ? "গত ৩০ দিনে, বিক্রি হয়নি" : "Last 30 days, not yet sold";
      case "billsToday": return bn ? `${s.sales ?? 0} বিক্রয়, ${s.supplier ?? 0} সরবরাহকারী` : `${s.sales ?? 0} sales, ${s.supplier ?? 0} supplier`;
      case "cashInHand": return bn ? `ব্যাংকে ${tk(s.bank)}` : `Bank ${tk(s.bank)}`;
      case "supplierDue": return bn ? `${s.suppliers ?? 0} সরবরাহকারী (মেয়াদোত্তীর্ণ সহ)` : `${s.suppliers ?? 0} suppliers, overdue included`;
      case "notBilled": return bn ? "সরবরাহকারীর বিল লিখুন" : "Enter the supplier's bill";
      case "salesToday":
        if (s.month != null) return bn ? `এ মাসে ${tk(s.month)}` : `This month ${tk(s.month)}`;
        return s.change == null ? (bn ? `গতকাল ${tk(s.yesterday)}` : `Yesterday ${tk(s.yesterday)}`)
          : `${s.change >= 0 ? "▲" : "▼"} ${Math.abs(s.change)}% ${bn ? "গতকালের তুলনায়" : "vs yesterday"}`;
      case "overrides": return bn ? "দয়া করে দেখুন" : "Please check";
      case "purchasesToday": return bn ? `এ মাসে ${tk(s.month)}` : `This month ${tk(s.month)}`;
      case "profitMonth": return s.margin == null ? "" : (bn ? `লাভের হার ${s.margin}%` : `Margin ${s.margin}%`);
      case "weOwe": return (bn ? `৭ দিনে দিতে হবে ${tk(s.dueWeek)}` : `${tk(s.dueWeek)} due in 7 days`)
        + (Number(s.advance) > 0 ? (bn ? ` · অগ্রিম দেওয়া ${tk(s.advance)}` : ` · advance paid ${tk(s.advance)}`) : "");
      case "stockValue": return bn ? `${s.low ?? 0}টি পণ্য কমে যাচ্ছে` : `${s.low ?? 0} products running low`;
      case "warnings": return bn ? "আপনার নজর দরকার" : "Need your attention";
      default: return "";
    }
  }

  async function chooseWarehouse(id: string) {
    const d = await api.put<Dashboard>("/api/dashboard/my-warehouse", { warehouseId: id || null });
    setData(d); setAt(new Date());
  }

  const chartMax = Math.max(1, ...(data.chart ?? []).map((x) => Number(x[1])));
  return (
    <div className="mb-6">
      <div className="flex flex-wrap items-end justify-between gap-3 mb-3">
        <div>
          <h1 className="page-title" style={{ fontSize: 22 }}>{w(`title_${data.role}`)}</h1>
          {at && <div className="text-[12px] muted">{w("updated")} {at.toLocaleTimeString(lang === "bn" ? "bn-BD" : "en-GB", { hour: "2-digit", minute: "2-digit" })}</div>}
        </div>
        {data.warehouses && (
          <label className="text-sm flex items-center gap-2">{w("myWh")}
            <select className="inp" style={{ width: 240 }} value={data.warehouseId ?? ""} onChange={(e) => chooseWarehouse(e.target.value)}>
              <option value="">{w("allWh")}</option>
              {data.warehouses.map((x) => <option key={x.id} value={x.id}>{x.name}</option>)}
            </select>
          </label>
        )}
      </div>

      <div className="grid gap-4" style={{ gridTemplateColumns: "repeat(auto-fill, minmax(220px, 1fr))" }}>
        {data.cards.map((c, i) => {
          const text = c.money ? `৳ ${fmtMoney(c.value, "0")}` : num(c.value);
          return (
            <button key={c.key} type="button" onClick={() => { setPick(i); setDrill(null); showPanel(); }}
              className="card text-left p-4 transition-shadow hover:shadow-md"
              style={{ borderLeft: `7px solid ${TONE[c.tone]}`, outline: i === pick ? "3px solid var(--action)" : undefined, outlineOffset: 0 }}>
              <FitNumber text={String(text)} color={TONE[c.tone]} />
              <div className="font-semibold mt-1.5" style={{ fontSize: 16 }}>{w(c.key)}</div>
              <div className="text-[13px] muted mt-0.5">{hint(c)}</div>
            </button>
          );
        })}
      </div>

      <div ref={panelRef} className="card table-wrap mt-4" style={{ scrollMarginTop: 70 }}>
        <div className="flex items-center justify-between px-4 py-3 border-b border-line">
          <div className="font-semibold" style={{ color: "var(--brand)", fontSize: 17 }}>
            {card !== picked && <button type="button" className="text-brand mr-2" onClick={() => setDrill(null)}>← {w(picked.key)} /</button>}
            {card !== picked ? w(drill!) : w(card.key)}
            {card === picked && picked.drill && Object.keys(picked.drill).length > 0 &&
              <span className="text-[12px] muted font-normal ml-3">{w("rowHint")}</span>}
          </div>
          {card.href && <Link href={card.href} className="text-sm text-brand">{w("open")}</Link>}
        </div>
        <table className="tbl">
          <thead><tr>{card.cols.map((h, i) => {
            const k = h.replace(/^[$#~]/, "");
            return <th key={i} className={/^[$#]/.test(h) ? "num" : ""}>{k ? w(k) : ""}</th>;
          })}</tr></thead>
          <tbody>
            {card.rows.length === 0 && <tr><td colSpan={card.cols.length} className="muted">{w("nothing")}</td></tr>}
            {card.rows.map((r, i) => {
              const opens = card === picked && picked.drill?.[String(r[0])] ? String(r[0]) : null;
              return (
              <tr key={i} onClick={opens ? () => { setDrill(opens); showPanel(); } : undefined} title={opens ? w("showList") : undefined}
                style={opens ? { cursor: "pointer" } : undefined}>{r.map((v, j) => {
                const col = card.cols[j] ?? "";
                const shown = v == null ? "—" : col.startsWith("~") ? ago(Number(v)) : col.startsWith("$") ? `৳ ${fmtMoney(v, "0")}` : col.startsWith("#") ? num(Number(v))
                  : typeof v === "string" && /^\d{4}-\d{2}-\d{2}$/.test(v) ? new Date(v).toLocaleDateString("en-GB") : w(String(v));
                return <td key={j} className={/^[$#]/.test(col) ? "num" : ""}>
                  {opens && j === 0 ? <span className="text-brand underline">{shown}</span> : shown}
                  {opens && j === r.length - 1 && <span className="text-brand ml-2">›</span>}</td>;
              })}</tr>
              );
            })}
          </tbody>
        </table>
        {card === picked && card.rows.length >= 8 && <div className="px-4 py-2 text-[12px] muted">{w("more")}</div>}
      </div>

      {(data.chart || data.top) && (
        <div className="grid gap-4 mt-4" style={{ gridTemplateColumns: "repeat(auto-fit, minmax(380px, 1fr))" }}>
          {data.chart && (
            <div className="card p-4">
              <div className="font-semibold mb-3" style={{ color: "var(--brand)" }}>{w("chart")}</div>
              <div className="flex items-end gap-3" style={{ height: 160 }}>
                {data.chart.map(([d, v], i) => (
                  <div key={d} className="flex-1 flex flex-col items-center justify-end h-full text-[11px] muted">
                    <span className="mb-1 whitespace-nowrap" style={{ color: "var(--text)" }}>{fmtMoney(v, "0").replace(/\.00$/, "")}</span>
                    <div style={{ width: "100%", height: `${(Number(v) / chartMax) * 100}%`, minHeight: 2, borderRadius: "5px 5px 0 0",
                      background: i === data.chart!.length - 1 ? "var(--brand)" : "var(--action)" }} />
                    <span className="mt-1">{new Date(d).toLocaleDateString(lang === "bn" ? "bn-BD" : "en-GB", { weekday: "short" })}</span>
                  </div>
                ))}
              </div>
            </div>
          )}
          {data.top && (
            <div className="card table-wrap">
              <div className="font-semibold px-4 pt-4 pb-2" style={{ color: "var(--brand)" }}>{w("top")}</div>
              <table className="tbl"><tbody>
                {data.top.length === 0 && <tr><td className="muted">{w("nothing")}</td></tr>}
                {data.top.map(([name, v]) => <tr key={name}><td>{name}</td><td className="num">৳ {fmtMoney(v)}</td></tr>)}
              </tbody></table>
            </div>
          )}
        </div>
      )}

    </div>
  );
}

/** A box's big number: starts at 38px and shrinks until it fits the box (Bangla fonts are wider, boxes narrower on small screens). */
function FitNumber({ text, color }: { text: string; color: string }) {
  const ref = useRef<HTMLDivElement>(null);
  const [size, setSize] = useState(38);
  useLayoutEffect(() => {
    const el = ref.current;
    if (!el) return;
    const fit = () => {
      let s = 38;
      el.style.fontSize = `${s}px`;
      while (s > 14 && el.scrollWidth > el.clientWidth) { s -= 1; el.style.fontSize = `${s}px`; }
      setSize(s);
    };
    fit();
    const ro = new ResizeObserver(fit);
    ro.observe(el);
    document.fonts?.ready.then(fit);
    return () => ro.disconnect();
  }, [text]);
  return (
    <div ref={ref} className="font-bold tabular-nums whitespace-nowrap overflow-hidden"
      style={{ color, lineHeight: 1.15, fontSize: size, height: 44, display: "flex", alignItems: "center" }}>{text}</div>
  );
}
