"use client";

import { Fragment, useEffect, useMemo, useRef, useState, type KeyboardEvent } from "react";
import Select from "@/components/Select";
import {
  endpoints, type Product, type Warehouse, type Shop, type Customer, type Supplier, type WarehouseStock, type UserView, type StockStatusRow, type Account,
} from "@/lib/api";
import { useAuth } from "@/lib/auth";
import { TrashIcon } from "@/components/Icons";
import { Store } from "lucide-react";
import QuickCustomer from "@/components/QuickCustomer";
import SearchSelect, { type Option } from "@/components/SearchSelect";
import BankSelect from "@/components/BankSelect";
import { productKeywords } from "@/lib/productSearch";
import { useI18n } from "@/lib/i18n";
import TransportRows, { transportSum } from "@/components/TransportRows";
import { shareOnWhatsApp, whatsappAuto } from "@/lib/whatsapp";
import { enterField } from "@/lib/enterNav";
import { isMarketBill, salesCustomers } from "@/lib/salesCustomers";
import TopMessage from "@/components/TopMessage";
import { useStepCheck, type Problem } from "@/lib/useStepCheck";
import { banglaName } from "@/lib/banglaName";

/** serviceCost/serviceSupplierId only apply when the chosen product is a Service (e.g. Pasting): what
 *  we pay the outside vendor who actually does the work, and which vendor — there's no stock/FIFO cost
 *  to fall back on, so both are typed in on the line itself, every time (the rate isn't fixed). */
type DetailLine = { productId: string; qty: string; unitPrice: string; discount: string; serviceCost: string; serviceSupplierId: string;
  qtyTouched?: boolean };   // the user typed this Detail's own qty: the set's Qty no longer overwrites it
/**
 * One product line on the order. Most lines are plain (`custom: false`) — a single Detail, shown and
 * behaving exactly like the form always has. Checking "Custom" on a line expands it into a Set: more
 * Detail rows (e.g. Board + HPL + Pasting) plus its own Qty/Name fields. Standard and Custom lines sit
 * in the same list, submit together, and land on the same Sales Order / Invoice / Challan / Token — a
 * line only becomes a named bundle on those documents once it actually holds 2+ real Details.
 */
type MasterLine = { key: string; custom: boolean; qty: string; name: string; nameBn: string; nameTouched: boolean; nameBnTouched?: boolean; details: DetailLine[] };

function blankDetail(qty = ""): DetailLine { return { productId: "", qty, unitPrice: "", discount: "", serviceCost: "", serviceSupplierId: "" }; }
function blankMaster(): MasterLine {
  return { key: Math.random().toString(36).slice(2), custom: false, qty: "1", name: "", nameBn: "", nameTouched: false, details: [blankDetail()] };
}

/** Share a Taka discount on the whole bill over its lines by their net value, to the paisa; the last line takes the rest. */
function spreadDiscount(lines: DetailLine[], off: number): Map<DetailLine, number> {
  const out = new Map<DetailLine, number>();
  const net = lines.map((l) => Math.max(0, Math.round((Number(l.qty) * Number(l.unitPrice) - lineDiscountAmt(l)) * 100)));
  let left = Math.round(off * 100), base = net.reduce((s, n) => s + n, 0);
  lines.forEach((l, i) => {
    const share = base > 0 ? Math.min(net[i], Math.round((left * net[i]) / base)) : 0;
    out.set(l, share / 100);
    left -= share; base -= net[i];
  });
  return out;
}

/** discount is a % of the line's gross (qty × unit price) — the flat amount the backend expects. */
function lineDiscountAmt(l: DetailLine): number {
  const gross = Number(l.qty) * Number(l.unitPrice) || 0;
  const pct = Number(l.discount) || 0;
  return gross * pct / 100;
}

// Category -> short, meaningful token used to auto-build a Set's name (e.g. "Board + HPL"). Service
// items (Pasting/labor) never appear in the auto-name — they're priced but not a "facing material".
const BOARD_CATEGORIES = new Set(["PLY", "MDF", "MELAMINE", "PLAIN BOARD", "VENEER", "LOOSE VENEER", "ELEGANT", "WPC"]);
const TOKEN_BN: Record<string, string> = { "Board": "বোর্ড", "HPL/Acrylic": "এইচপিএল/অ্যাক্রিলিক", "Formica": "ফরমিকা" };
function shortToken(p?: Product): string | null {
  if (!p || p.service) return null;
  if (BOARD_CATEGORIES.has(p.category || "")) return "Board";
  if (p.category === "HPL" || p.category === "ACRYLIC SHEET") return "HPL/Acrylic";
  if (p.category === "FORMICA") return "Formica";
  return p.category || p.name || null;
}
function autoName(details: DetailLine[], products: Product[], bn: boolean): string {
  const tokens: string[] = [];
  for (const d of details) {
    const tok = shortToken(products.find((p) => p.id === d.productId));
    if (tok && !tokens.includes(tok)) tokens.push(tok);
  }
  return tokens.map((tk) => bn ? (TOKEN_BN[tk] ?? tk) : tk).join(" + ");
}

export default function NewSalePage() {
  const { user, activeShopId } = useAuth();
  const { t, lang, dn, dnBoth } = useI18n();
  const [products, setProducts]     = useState<Product[]>([]);
  const [warehouses, setWarehouses] = useState<Warehouse[]>([]);
  const [shops, setShops]           = useState<Shop[]>([]);
  const [customers, setCustomers]   = useState<Customer[]>([]);
  const [suppliers, setSuppliers]   = useState<Supplier[]>([]);
  const [salespeople, setSalespeople] = useState<UserView[]>([]);
  const [cashIds, setCashIds] = useState<Set<string>>(new Set());     // customers who bought with cash/bank before
  const [pinned, setPinned] = useState<string | null>(null);          // customer just created or from a demo: always listed

  const [customerId, setCustomerId]     = useState("");
  const [clientName, setClientName] = useState("");   // Market Bill sale: who actually bought
  const [deliveryAddress, setDeliveryAddress] = useState("");
  const [deliveryMobile, setDeliveryMobile]   = useState("");
  const [salespersonId, setSalespersonId] = useState("");
  const [localShopId, setLocalShopId]   = useState("");
  const [mode, setMode] = useState<"normal" | "discount">("normal");
  const [paymentMode, setPaymentMode]   = useState<"CASH" | "BANK" | "CREDIT">("CASH");
  const [bankLedger, setBankLedger]     = useState("");
  const [masters, setMasters] = useState<MasterLine[]>([blankMaster()]);
  const [focusTarget, setFocusTarget] = useState<{ mi: number; di: number } | null>(null);
  const [billDiscount, setBillDiscount] = useState("");   // Taka off the whole bill, on top of any line discount
  const [transport, setTransport]   = useState<string[]>([""]);   // one row by default
  const [lifting, setLifting]       = useState("");
  const [waSo, setWaSo] = useState<{ id: string; no: string } | null>(null);   // sale whose invoice waits for a WhatsApp click
  const [msg, setMsg]   = useState<{ kind: "ok" | "err"; text: string } | null>(null);
  const [busy, setBusy] = useState(false);
  const [demo, setDemo] = useState<{ id: string; code: string; skipped: string[] } | null>(null);
  const [newCust, setNewCust] = useState(false);
  const [demoLoaded, setDemoLoaded] = useState(false);
  const customerRef  = useRef<HTMLDivElement>(null);
  const shopRef      = useRef<HTMLSelectElement>(null);
  const chargesRef = useRef<HTMLInputElement>(null);   // first box under the lines: Discount
  const saveRef      = useRef<HTMLButtonElement>(null);

  // keyboard-only entry: the cursor starts on the shop when one must be chosen, else on the customer;
  // the list stays closed until Enter or typing opens it
  useEffect(() => {
    if (new URLSearchParams(window.location.search).get("demo")) return;   // arrives already filled
    const el = shopRef.current ?? customerRef.current?.querySelector<HTMLElement>("button.inp");
    el?.focus();
  }, []);

  // stock-by-warehouse reference panel for whichever line's product was picked last — informational only;
  // delivery (which warehouse, how much now vs pending) is decided later on Sales orders → Fulfill.
  const [stockPanel, setStockPanel]         = useState<WarehouseStock[]>([]);
  const [panelProductId, setPanelProductId] = useState("");

  useEffect(() => {
    endpoints.products().then(setProducts).catch(() => {});
    loadStock();
    endpoints.warehouses().then(setWarehouses).catch(() => {});
    endpoints.shops().then(setShops).catch(() => {});
    endpoints.customers().then(setCustomers).catch(() => {});
    endpoints.cashCustomerIds().then((ids) => setCashIds(new Set(ids))).catch(() => {});
    endpoints.suppliers().then(setSuppliers).catch(() => {});
    endpoints.users()
      .then((u) => {
        // admins and managers sell too; only accountants are left out
        setSalespeople(u.filter((x) => x.active && x.role !== "ACCOUNTANT" && x.role !== "INVENTORY" && x.role !== "ACCOUNTS_OFFICER")
          .sort((p, q) => (p.fullName || p.username).localeCompare(q.fullName || q.username)));
      })
      .catch(() => {});
  }, []);

  // a manager/admin is usually the seller: preselect themselves (still changeable)
  useEffect(() => {
    if (!user || user.role === "SALESPERSON" || salespersonId) return;
    const me = salespeople.find((x) => x.username === user.username);
    if (me) setSalespersonId(me.id);
  }, [salespeople, user, salespersonId]);

  // arriving from a demo invoice (?demo=id): prefill customer, salesperson and lines once master data is
  // in. Each demo line lands as its own plain (non-Custom) line — a demo slip has no bundling concept.
  useEffect(() => {
    if (demoLoaded || !products.length || !customers.length || !salespeople.length) return;
    const id = new URLSearchParams(window.location.search).get("demo");
    setDemoLoaded(true);
    if (!id) return;
    endpoints.demoInvoice(id).then((d) => {
      const r = d.request;
      const buyers = salesCustomers(customers);
      const cust = (r.customerId && buyers.find((c) => c.id === r.customerId))
        || buyers.find((c) => c.mobile && r.customerMobile && c.mobile === r.customerMobile)
        || buyers.find((c) => c.name.toUpperCase() === (r.customerName ?? "").trim().toUpperCase());
      if (cust) { setCustomerId(cust.id); setPinned(cust.id); }
      // the slip carries the (possibly corrected) name/mobile/address: use them as delivery details
      setDeliveryAddress(r.customerAddress || (cust ? (cust.deliveryAddress || cust.address || "") : ""));
      setDeliveryMobile(r.customerMobile || (cust ? (cust.deliveryContactPhone || cust.mobile || "") : ""));
      const sp = salespeople.find((x) => (x.fullName || x.username) === r.salesperson);
      if (sp) setSalespersonId(sp.id);
      const skipped: string[] = [];
      const next: MasterLine[] = [];
      let anyLineDiscount = false;
      for (const l of r.lines) {
        const p = (l.productId && products.find((x) => x.id === l.productId)) || products.find((x) => [x.name, x.fullName, x.nameBn].some((n) => n && n.toUpperCase() === l.name.trim().toUpperCase()));
        if (!p) { skipped.push(l.name); continue; }
        const lineGross = Number(l.qty) * Number(l.unitPrice) || 0;
        const lineDisc = Number(l.discount) || 0;
        const pct = lineGross > 0 && lineDisc > 0 ? (lineDisc / lineGross) * 100 : 0;
        if (pct > 0) anyLineDiscount = true;
        const detail: DetailLine = { productId: p.id, qty: String(l.qty), unitPrice: String(l.unitPrice), discount: pct > 0 ? String(pct) : "", serviceCost: "", serviceSupplierId: "" };
        next.push({ key: Math.random().toString(36).slice(2), custom: false, qty: String(l.qty), name: "", nameBn: "", nameTouched: false, details: [detail] });
      }
      if (next.length) setMasters(next);
      if (anyLineDiscount) setMode("discount");
      setDemo({ id: d.id, code: d.code, skipped: [...skipped, ...(cust ? [] : [t("Customer not found - pick one")])] });
    }).catch((e: any) => setMsg({ kind: "err", text: e.message }));
  }, [products, customers, salespeople, demoLoaded]);

  const supplierById  = useMemo(() => Object.fromEntries(suppliers.map((s) => [s.id, s])), [suppliers]);
  // who does a Service line's actual work (e.g. a pasting shop) — same Supplier list as Purchase uses
  const supplierOpts: Option[] = useMemo(
    () => suppliers.map((s) => ({ value: s.id, label: dn(s), keywords: dnBoth(s) })),
    [suppliers, lang]);   // eslint-disable-line react-hooks/exhaustive-deps
  const warehouseById = useMemo(() => Object.fromEntries(warehouses.map((w) => [w.id, w])), [warehouses]);
  const needsSalesperson = user?.role !== "SALESPERSON";
  // whose customers: the chosen salesperson, or the signed-in salesperson themselves; linked to HR via employeeId
  const seller = needsSalesperson ? salespeople.find((x) => x.id === salespersonId) : salespeople.find((x) => x.username === user?.username);
  const sellerEmployee = seller?.employeeId;
  const isAdmin = user?.role === "ADMIN";
  /** The employee a customer belongs to: their own salesperson, else the one on their top group. */
  const ownerOf = useMemo(() => {
    const byId = new Map(customers.map((c) => [c.id, c]));
    const topOf = (c: Customer) => { let x = c; for (let i = 0; x.parentId && byId.has(x.parentId) && i < 20; i++) x = byId.get(x.parentId)!; return x; };
    return (c: Customer) => c.salespersonId || topOf(c).salespersonId;
  }, [customers]);
  /** Cash/Bank: cash (Individual) customers and anyone who paid cash/bank before, never a Market Bill ledger. Credit: the salesperson's own
   *  credit customers, sub-customers of their groups included (salesperson is set on the top group); admins also
   *  see credit customers with no salesperson. */
  const allowedCustomers = useMemo(() => {
    return salesCustomers(customers).filter((c) => {
      if (paymentMode !== "CREDIT" && isMarketBill(c)) return false;
      if (c.id === pinned) return true;
      if (paymentMode !== "CREDIT") return c.type === "INDIVIDUAL" || cashIds.has(c.id);
      if (c.type !== "PARTY") return false;
      const sp = ownerOf(c);
      return sp ? !!sellerEmployee && sp === sellerEmployee : isAdmin;
    });
  }, [customers, ownerOf, cashIds, paymentMode, sellerEmployee, isAdmin, pinned]);
  const customerOpts: Option[] = useMemo(
    () => allowedCustomers.map((c) => ({ value: c.id, label: `${dn(c)} (${t(c.type)})`, sublabel: c.mobile, keywords: dnBoth(c) })),
    [allowedCustomers, lang]);   // eslint-disable-line react-hooks/exhaustive-deps
  // payment or salesperson changed: drop a customer who no longer belongs to the list
  useEffect(() => {
    if (customerId && customers.length && !allowedCustomers.some((c) => c.id === customerId)) pickCustomer("");
  }, [allowedCustomers]);   // eslint-disable-line react-hooks/exhaustive-deps
  const salespersonOpts: Option[] = useMemo(
    () => salespeople.map((s) => ({ value: s.id, label: s.fullName || s.username })),
    [salespeople]);
  // stock colour in the product list: green = free to sell, amber = on hand but all sold (awaiting pickup), red = none
  const [stockStatus, setStockStatus] = useState<Record<string, StockStatusRow>>({});
  function loadStock() {
    endpoints.stockStatus().then((r) => setStockStatus(Object.fromEntries(r.map((x) => [x.productId, x])))).catch(() => {});
  }
  // the list opens with what is in stock; out-of-stock products come up only when searched.
  // Until the stock figures are in (or if they fail to load) every product is listed.
  const stockLoaded = Object.keys(stockStatus).length > 0;
  const productOpts: Option[] = useMemo(
    () => products.filter((p) => p.active !== false).map((p) => {
      const supplierName = p.supplierId && supplierById[p.supplierId] ? dn(supplierById[p.supplierId]) : undefined;
      const thickness = p.thicknessLabel ?? (p.thicknessMm != null ? `${p.thicknessMm}mm` : undefined);
      const st = stockStatus[p.id];
      const onHand = Number(st?.onHand ?? 0), avail = Number(st?.available ?? 0);
      // a Service item (e.g. Pasting) never carries stock — always sellable, nothing to warn about
      const tone: Option["tone"] = p.service ? "ok" : avail > 0 ? "ok" : onHand > 0 ? "warn" : "bad";
      const stockText = p.service ? t("Service")
        : tone === "ok" ? `${t("In stock")} ${avail}`
        : tone === "warn" ? `${t("All sold, awaiting pickup")} ${onHand}` : t("Out of stock");
      const sub = [stockText, p.sku, supplierName, thickness].filter(Boolean).join(" · ");
      return { value: p.id, label: lang === "bn" && p.nameBn ? p.nameBn : p.fullName || (p.name + (p.thicknessMm ? ` (${p.thicknessMm}mm)` : "")), sublabel: sub,
        tone, searchOnly: stockLoaded && tone === "bad", keywords: productKeywords(p, p.supplierId ? supplierById[p.supplierId] : undefined) };
    }),
    [products, supplierById, lang, stockStatus]);   // eslint-disable-line react-hooks/exhaustive-deps

  // choosing a customer fills the delivery address/mobile from their record (both stay editable);
  // payment is chosen first and decides which customers are listed
  function pickCustomer(id: string, fresh?: Customer) {
    setCustomerId(id);
    const c = fresh ?? customers.find((x) => x.id === id);
    setClientName("");
    // a Market Bill ledger's sales always count for the salesperson it belongs to
    const owner = c && isMarketBill(c) ? ownerOf(c) : undefined;
    const ownerUser = owner ? salespeople.find((x) => x.employeeId === owner) : undefined;
    if (ownerUser) setSalespersonId(ownerUser.id);
    setDeliveryAddress(c ? (c.deliveryAddress || c.address || "") : "");
    setDeliveryMobile(c ? (c.deliveryContactPhone || c.mobile || "") : "");
  }

  async function selectDetailProduct(mi: number, di: number, productId: string) {
    updateDetail(mi, di, { productId });
    recomputeName(mi);
    if (!productId) return;
    setPanelProductId(productId);
    try {
      const s = await endpoints.availability(productId);
      setStockPanel(s);
      // unit price defaults to the FIFO cost of whichever warehouse has it first — just a starting point
      const first = s.filter((x) => x.qty > 0)[0];
      if (first?.unitCost != null) updateDetail(mi, di, { unitPrice: String(first.unitCost) });
    } catch { setStockPanel([]); }
  }

  /** Recompute a line's auto-name from its own Details — unless the user has already hand-edited it.
   *  Queued as a functional update right after the Detail's own productId change, so it always sees
   *  that change applied first. */
  function recomputeName(mi: number) {
    setMasters((ms) => ms.map((m, idx) => idx !== mi || m.nameTouched ? m
      : { ...m, name: autoName(m.details, products, false), nameBn: autoName(m.details, products, true) }));
  }

  function updateDetail(mi: number, di: number, patch: Partial<DetailLine>) {
    setMasters((ms) => ms.map((m, i) => i !== mi ? m
      : { ...m, details: m.details.map((d, j) => j === di ? { ...d, ...patch } : d) }));
  }
  /** A Detail's qty typed by the user: kept from now on, whatever the set's Qty does. */
  function typeDetailQty(mi: number, di: number, qty: string) { updateDetail(mi, di, { qty, qtyTouched: true }); }
  /** The set's Qty flows into every Detail the user has not given its own qty. */
  function updateMasterQty(mi: number, qty: string) {
    setMasters((ms) => ms.map((m, i) => i !== mi ? m
      : { ...m, qty, details: m.details.map((d) => d.qtyTouched ? d : { ...d, qty }) }));
  }
  function updateMasterName(mi: number, patch: { name?: string; nameBn?: string }) {
    setMasters((ms) => ms.map((m, i) => {
      if (i !== mi) return m;
      // a new English name carries the Bangla one along, until the Bangla one is written by hand
      const nameBn = patch.nameBn !== undefined || patch.name === undefined ? patch.nameBn ?? m.nameBn
        : !m.nameBnTouched ? banglaName(patch.name) : m.nameBn;
      return { ...m, ...patch, nameBn, nameTouched: true, nameBnTouched: m.nameBnTouched || patch.nameBn !== undefined };
    }));
  }
  /** Checking Custom just unlocks more Detail rows under this line; unchecking it collapses back to a
   *  plain single-product line, dropping any extra Details that were added while it was checked. */
  function setCustom(mi: number, custom: boolean) {
    setMasters((ms) => ms.map((m, i) => i !== mi ? m
      : { ...m, custom, details: custom ? m.details.map((d) => d.qtyTouched || d.qty ? d : { ...d, qty: m.qty }) : m.details.slice(0, 1) }));
  }
  const addLine      = () => setMasters((ms) => [...ms, blankMaster()]);
  const removeLine   = (mi: number) => setMasters((ms) => ms.filter((_, i) => i !== mi));
  const addDetail    = (mi: number) => setMasters((ms) => ms.map((m, i) => i !== mi ? m : { ...m, details: [...m.details, blankDetail(m.qty)] }));
  const removeDetail = (mi: number, di: number) => setMasters((ms) => ms.map((m, i) => i !== mi ? m : { ...m, details: m.details.filter((_, j) => j !== di) }));

  function selectMode(m: "normal" | "discount") {
    setMode(m);
    if (m === "normal") setMasters((ms) => ms.map((mm) => ({ ...mm, details: mm.details.map((d) => ({ ...d, discount: "" })) })));
  }

  // Enter walks a Detail's own fields (qty, price, discount %, then who does the work and their pay on a
  // Service), skipping the gross total. After the last one it moves to the next Detail (same line, then the
  // next line's first Detail), adding a new Detail or line once there's nowhere left to go.
  function detailEnter(e: KeyboardEvent<HTMLElement>, mi: number, di: number) {
    const el = e.target as HTMLElement;
    if (e.key !== "Enter" || !e.currentTarget.contains(el) || (el.tagName !== "INPUT" && el.tagName !== "SELECT")) return;
    if (e.nativeEvent.isComposing) return;
    e.preventDefault();
    if (e.repeat) return;
    const next = Array.from(document.querySelectorAll<HTMLElement>(`[data-mi="${mi}"][data-di="${di}"] :is(input.inp, button.inp):not([data-total])`))
      .find((f) => f.offsetParent !== null && !!(el.compareDocumentPosition(f) & Node.DOCUMENT_POSITION_FOLLOWING));
    if (next) { enterField(next); return; }
    const m = masters[mi];
    if (di < m.details.length - 1) { setFocusTarget({ mi, di: di + 1 }); return; }
    if (mi < masters.length - 1) { setFocusTarget({ mi: mi + 1, di: 0 }); return; }
    if (!m.details[di].productId) return;   // nothing entered yet: no point stacking empty lines
    if (m.custom) { addDetail(mi); setFocusTarget({ mi, di: di + 1 }); return; }
    addLine();
    setFocusTarget({ mi: mi + 1, di: 0 });
  }

  // Enter on an empty product = nothing more to add: drop the blank row. In a Custom line carry on with a new
  // line; otherwise go to Discount, or Save when that isn't shown.
  function finishLines(mi: number, di: number) {
    const m = masters[mi];
    if (di > 0) {
      removeDetail(mi, di);
      if (mi === masters.length - 1) addLine();
      setFocusTarget({ mi: mi + 1, di: 0 });
      return;
    }
    (chargesRef.current ?? saveRef.current)?.focus();
    if (!m.custom && !m.details[0].qty && !m.details[0].unitPrice) removeLine(mi);
  }

  // focus the product field of a detail once it is on screen (desktop row or mobile card, whichever shows)
  useEffect(() => {
    if (!focusTarget) return;
    const { mi, di } = focusTarget;
    if (mi >= masters.length || di >= masters[mi].details.length) return;
    const btn = Array.from(document.querySelectorAll<HTMLElement>(`[data-mi="${mi}"][data-di="${di}"] button.inp`))
      .find((b) => b.offsetParent !== null);
    if (btn) enterField(btn);
    setFocusTarget(null);
  }, [focusTarget, masters]);

  function masterNetTotal(m: MasterLine): number {
    return m.details.reduce((s, d) => s + (Number(d.qty) * Number(d.unitPrice) || 0) - lineDiscountAmt(d), 0);
  }

  const allDetails = useMemo(() => masters.flatMap((m) => m.details), [masters]);
  const grandGross    = allDetails.reduce((s, l) => s + Number(l.qty) * Number(l.unitPrice), 0);
  const lineDiscounts = allDetails.reduce((s, l) => s + lineDiscountAmt(l), 0);
  const billOff       = Number(billDiscount) || 0;
  const totalDiscount = lineDiscounts + billOff;
  const totalLifting   = Number(lifting) || 0;
  const totalTransport = transportSum(transport) + totalLifting;   // both charges
  const netTotal      = grandGross - totalDiscount + totalTransport;
  const anyDiscount   = totalDiscount > 0;

  const shopId = activeShopId || localShopId;
  const marketBill = isMarketBill(customers.find((c) => c.id === customerId));

  /** First thing missing, in form order: shop, customer, salesperson, then line by line, detail by detail. */
  const problem = useMemo((): Problem => {
    if (!shopId) return { key: "shop", text: t("Select a shop.") };
    if (!customerId) return { key: "customer", text: t("Select a customer.") };
    if (needsSalesperson && !salespersonId) return { key: "salesperson", text: t("Select a salesperson.") };
    const used = masters.flatMap((m, mi) => m.details.map((d, di) => ({ d, mi, di })))
      .filter(({ d }) => d.productId || d.qty || d.unitPrice);
    const check = used.length ? used : [{ d: masters[0].details[0], mi: 0, di: 0 }];
    for (const { d, mi, di } of check) {
      const row = allDetails.length > 1 ? ` (${t("line")} ${mi + 1}.${di + 1})` : "";
      if (!d.productId) return { key: `product-${mi}-${di}`, text: t("Select a product.") + row };
      if (!(Number(d.qty) > 0)) return { key: `qty-${mi}-${di}`, text: t("Enter the quantity.") + row };
      if (!(Number(d.unitPrice) > 0)) return { key: `price-${mi}-${di}`, text: t("Enter the unit price.") + row };
      if (products.find((p) => p.id === d.productId)?.service) {
        if (!d.serviceSupplierId) return { key: `vendor-${mi}-${di}`, text: t("Select who does the work.") + row };
        if (!(Number(d.serviceCost) > 0)) return { key: `cost-${mi}-${di}`, text: t("Enter what we pay them.") + row };
      }
    }
    if (billOff < 0 || (billOff > 0 && billOff > grandGross - lineDiscounts + 0.004)) return { key: "billDiscount", text: t("The discount can't be more than the total.") };
    return null;
  }, [shopId, customerId, needsSalesperson, salespersonId, masters, allDetails.length, products, billOff, grandGross, lineDiscounts, t]);
  const check = useStepCheck(problem);

  async function submit() {
    setMsg(null);
    if (check.stop()) return;
    // a sales order only — nothing is delivered here; warehouse, Take now and the resulting
    // token/challan all happen later on Sales orders → Fulfill (full or partial, as the customer takes it)
    const allocations: any[] = [];
    let groupNo = 0;
    const offs = spreadDiscount(masters.flatMap((m) => m.details).filter((d) => d.productId && Number(d.qty) > 0), billOff);
    for (const m of masters) {
      const validDetails = m.details.filter((d) => d.productId && Number(d.qty) > 0);
      if (!validDetails.length) continue;
      // only a real bundle (2+ Details) becomes a named line on the invoice/challan — a lone product
      // stays a plain line, showing its own real product name exactly as it always has, Custom or not
      const isBundle = validDetails.length > 1;
      const gno = isBundle ? ++groupNo : null;
      for (const d of validDetails) {
        const isService = products.find((p) => p.id === d.productId)?.service;
        allocations.push({
          productId: d.productId, warehouseId: null, qty: Number(d.qty),
          unitPrice: Number(d.unitPrice), discountAmt: Math.round(((mode === "discount" ? lineDiscountAmt(d) : 0) + (offs.get(d) ?? 0)) * 100) / 100, deliverQty: null,
          groupNo: gno, groupName: isBundle ? (m.name || autoName(validDetails, products, false)) : null,
          groupNameBn: isBundle ? (m.nameBn || autoName(validDetails, products, true)) : null,
          groupQty: isBundle ? Number(m.qty) || validDetails.length : null,
          serviceCost: isService ? Number(d.serviceCost) : null,
          serviceSupplierId: isService ? d.serviceSupplierId : null,
        });
      }
    }
    // no price band on a new sales order: any price saves; the placeholder authoriser keeps the
    // backend's band / below-cost check from blocking and marks such lines in the audit column
    setBusy(true);
    try {
      const res: any = await endpoints.createOrder({
        shopId, customerId, salespersonId: needsSalesperson ? salespersonId : null, paymentMode, allocations,
        creditOverrideBy:    null,
        priceOverrideBy:     "(not authorised)",   // server keeps it only on lines that need it (band or below FIFO cost)
        discountBy:          anyDiscount ? "MIM Enterprise" : null,
        transportAndLifting: totalTransport || null,
        lifting:             totalTransport ? totalLifting : null,
        clientName:          marketBill ? clientName.trim() || null : null,
        deliveryAddress:     deliveryAddress.trim() || null,
        deliveryMobile:      deliveryMobile.trim() || null,
        cashAccount:         paymentMode === "BANK" ? (bankLedger || null) : null,
      });
      if (demo) { endpoints.linkDemoInvoice(demo.id, res.soId).catch(() => {}); setDemo(null); }
      const saved = { kind: "ok" as const, text: `${t("Sale")} ${res.soNo} ${t("created")} — ${t("use + New pickup on Sales orders when the customer takes goods")}` };
      setMsg(saved);
      // the invoice PDF goes to the customer's WhatsApp by itself. Not awaited: the order is already saved, so a
      // failed send never blocks the next one. The result is added to the message only while it is still this order's.
      const addToMsg = (note: string) => setMsg((m) => (m === saved ? { ...saved, text: `${saved.text} · ${note}` } : m));
      // Without the Meta Cloud API the invoice cannot leave by itself: a button in the message opens WhatsApp instead.
      setWaSo(null);
      whatsappAuto().then((auto) => {
        if (!auto) { setWaSo({ id: res.soId, no: res.soNo }); return; }
        endpoints.shareOrderInvoiceWhatsApp(res.soId, lang)
          .then((r) => addToMsg(`${t("Sent to WhatsApp")} ${r.sentTo}`))
          .catch((e: any) => addToMsg(`${t("Invoice not sent to WhatsApp")}: ${e.message}`));
      });
      setMasters([blankMaster()]);
      setBillDiscount(""); setTransport([""]); setLifting(""); setClientName(""); setDeliveryAddress(""); setDeliveryMobile("");
      setPanelProductId(""); setStockPanel([]);
      customerRef.current?.querySelector<HTMLElement>("button.inp")?.focus();   // ready for the next order
    } catch (e: any) {
      setMsg({ kind: "err", text: e.message });
    } finally { setBusy(false); }
  }

  const colCount = 3 + (mode === "discount" ? 2 : 0) + 1 + 1;   // product, qty, price, [disc%, newPrice], gross, actions

  return (
    <div>
      {/* Header + stock panel */}
      <div className="flex items-start justify-between gap-4 mb-5">
        <div className="flex items-center gap-3 flex-wrap">
          <h1 className="page-title">{t("Sales invoice")}</h1>
          <div role="tablist" aria-label="Sale mode"
            className="flex items-center rounded-md overflow-hidden text-[12px] leading-none"
            style={{ border: "1px solid var(--border)" }}>
            {([["normal", "Normal Sales"], ["discount", "Discount Sales"]] as const).map(([m, label]) => (
              <button key={m} type="button" role="tab" aria-selected={mode === m}
                onClick={() => selectMode(m)}
                className="px-2.5 py-1.5 font-medium transition-colors"
                style={mode === m
                  ? { background: "var(--brand)", color: "#fff" }
                  : { color: "var(--muted)" }}>
                {t(label)}
              </button>
            ))}
          </div>
          <a href="/sales/demo-invoice" className="btn-ghost btn-sm">{t("Demo invoice")}</a>
          {/* the shop this sale is for: first thing on the form, always visible */}
          <div className={`shop-bar ${shopId ? "is-set" : "is-missing"}${check.flagged === "shop" ? " is-error" : ""}`}>
            <Store size={18} />
            <span className="shop-bar-label">{t("Shop")} <span className="req">*</span></span>
            {activeShopId
              ? <b>{shops.find((x) => x.id === activeShopId) ? dn(shops.find((x) => x.id === activeShopId)!) : "…"}</b>
              : <select ref={shopRef} className="shop-bar-select" value={localShopId} onChange={(e) => { setLocalShopId(e.target.value); setMsg(null); }}>
                  <option value="">{t("Select shop…")}</option>
                  {shops.map((x) => <option key={x.id} value={x.id}>{dn(x)}</option>)}
                </select>}
          </div>
        </div>
        {panelProductId && (
          <div className="card overflow-hidden" style={{ minWidth: 200 }}>
            <table className="w-full text-sm">
              <thead>
                <tr style={{ background: "var(--brand)" }}>
                  <th className="text-left text-xs font-semibold px-3 py-2 text-white">{t("Warehouse")}</th>
                  <th className="text-right text-xs font-semibold px-3 py-2 text-white">{t("Qty")}</th>
                </tr>
              </thead>
              <tbody>
                {stockPanel.length === 0 && (
                  <tr><td colSpan={2} className="muted text-xs px-3 py-2">{t("No stock")}</td></tr>
                )}
                {stockPanel.map((s, idx) => (
                  <tr key={s.warehouseId} style={{ background: idx % 2 === 0 ? "var(--surface)" : "var(--bg)" }}>
                    <td className="px-3 py-1.5 text-sm">{warehouseById[s.warehouseId] ? dn(warehouseById[s.warehouseId]) : s.warehouseId}</td>
                    <td className="px-3 py-1.5 text-right tabular-nums font-medium text-sm"
                        style={{ color: s.qty === 0 ? "#b4690e" : "var(--brand)" }}>{s.qty}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </div>

      <QuickCustomer open={newCust} onClose={() => setNewCust(false)} existing={customers}
        onCreated={(c) => { setCustomers((cs) => [...cs, c]); setPinned(c.id); pickCustomer(c.id, c); }} />

      {demo && (
        <div className="note mb-4">
          {t("From demo invoice")} <b className="font-mono">{demo.code}</b> - {t("check the lines, then save the order.")}
          {demo.skipped.length > 0 && <div className="mt-1" style={{ color: "#b4690e" }}>{t("Not in the product list, add by hand")}: {demo.skipped.join(", ")}</div>}
        </div>
      )}

      {/* Header fields */}
      <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-2 mb-5">
        <div className="field">
          <label>{t("Payment")}</label>
          <Select className="inp" value={paymentMode} onChange={(e) => setPaymentMode(e.target.value as "CASH" | "BANK" | "CREDIT")}>
            <option value="CASH">{t("Cash")}</option>
            <option value="BANK">{t("Bank")}</option>
            <option value="CREDIT">{t("Credit (party)")}</option>
          </Select>
          <div className="h-4 leading-4 text-[12px] muted">{paymentMode !== "CREDIT" && t("Paid in full: booked when you save")}</div>
        </div>
        {paymentMode === "BANK" && (
          <div className="field">
            <label>{t("Bank account")}</label>
            <BankSelect value={bankLedger} onChange={(code) => setBankLedger(code)} />
            <div className="h-4 leading-4" />
          </div>
        )}
        {needsSalesperson && (
          <div className={`field ${check.bad("salesperson")}`}>
            <label>{t("Salesperson")} <span className="req">*</span></label>
            <SearchSelect required options={salespersonOpts} value={salespersonId}
              onChange={setSalespersonId} placeholder={t("Search…")} />
          </div>
        )}
        <div ref={customerRef} className={`field ${check.bad("customer")}`}>
          <label className="flex items-center justify-between"><span>{t("Customer")} <span className="req">*</span></span>
            <button type="button" className="text-[12px] font-medium" style={{ color: "var(--brand)" }} onClick={() => setNewCust(true)}>+ {t("New customer")}</button></label>
          <SearchSelect required options={customerOpts} value={customerId}
            onChange={pickCustomer} placeholder={paymentMode !== "CREDIT" ? t("Search name or mobile…")
              : !seller ? t("Choose a salesperson first") : !sellerEmployee && !isAdmin ? t("Salesperson not linked to an employee")
              : t("Search name or mobile…")} />
        </div>
        {marketBill && (
          <div className="field">
            <label>{t("Client name")}</label>
            <input className="inp" maxLength={200} value={clientName} onChange={(e) => setClientName(e.target.value)}
              placeholder={t("Client name")} />
          </div>
        )}
        <div className="field">
          <label>{t("Delivery address")}</label>
          <input className="inp" value={deliveryAddress} onChange={(e) => setDeliveryAddress(e.target.value)}
            placeholder={t("Delivery address")} />
        </div>
        <div className="field">
          <label>{t("Delivery mobile")}</label>
          <input className="inp" value={deliveryMobile} onChange={(e) => setDeliveryMobile(e.target.value)}
            placeholder={t("Delivery mobile")} />
        </div>
      </div>

      {/* Lines — most are plain; check "Custom" on a line to bundle more Details under it (e.g. Board +
          HPL + Pasting). Both kinds sit in the same list and go out on the same order/invoice/challan. */}
      <div className="card overflow-hidden mb-4">
        <div className="hidden md:block overflow-x-auto">
          <table className="tbl w-full">
            <thead>
              <tr>
                <th className="over-inp">{t("Product")}</th>
                <th className="text-right over-inp" style={{ width: 90 }}>{t("Qty")}</th>
                <th className="text-right over-inp" style={{ width: 110 }}>{t("Unit price")}</th>
                {mode === "discount" && <th className="text-right over-inp" style={{ width: 110 }}>{t("Discount")} %</th>}
                {mode === "discount" && <th className="text-right" style={{ width: 120 }}>{t("New Price")}</th>}
                <th className="text-right over-inp" style={{ width: 120 }}>{t("Gross total")}</th>
                <th style={{ width: 110 }}></th>
              </tr>
            </thead>
            <tbody>
              {masters.map((m, mi) => (
                <>
                  {m.custom && (
                    <tr key={`${m.key}-hdr`} style={{ background: "var(--surface)" }}>
                      <td colSpan={colCount} className="px-3 py-2">
                        <div className="flex flex-wrap items-center gap-2">
                          <label className="flex items-center gap-1 text-xs font-medium shrink-0">
                            <input type="checkbox" checked={m.custom} onChange={(e) => setCustom(mi, e.target.checked)} /> {t("Custom")}
                          </label>
                          <label className="text-xs muted shrink-0">{t("Qty")}</label>
                          <input className="inp text-right tabular-nums" style={{ width: 60 }} type="number" min={0}
                            value={m.qty} onChange={(e) => updateMasterQty(mi, e.target.value)} />
                          <input className="inp" style={{ maxWidth: 200, flex: "1 1 160px" }}
                            placeholder={t("Set name (auto)")} value={m.name}
                            onChange={(e) => updateMasterName(mi, { name: e.target.value })} />
                          <input className="inp" style={{ maxWidth: 200, flex: "1 1 160px" }}
                            placeholder={t("Set name (Bangla, auto)")} value={m.nameBn}
                            onChange={(e) => updateMasterName(mi, { nameBn: e.target.value })} />
                          <span className="text-xs muted ml-auto shrink-0">{t("Net total")}</span>
                          <span className="tabular-nums font-semibold shrink-0">{masterNetTotal(m).toFixed(2)}</span>
                          {masters.length > 1 && (
                            <button className="btn-icon btn-icon-del shrink-0" title={t("Remove")} onClick={() => removeLine(mi)}>
                              <TrashIcon />
                            </button>
                          )}
                        </div>
                      </td>
                    </tr>
                  )}
                  {m.details.map((l, di) => {
                    const grossTotal = (Number(l.qty) * Number(l.unitPrice)) || 0;
                    const discountAmt = lineDiscountAmt(l);
                    const newPrice = Number(l.qty) > 0 ? Math.max(0, grossTotal - discountAmt) / Number(l.qty) : Number(l.unitPrice) || 0;
                    const isService = !!products.find((p) => p.id === l.productId)?.service;
                    return (
                    <Fragment key={di}>
                      <tr data-mi={mi} data-di={di} onKeyDown={(e) => detailEnter(e, mi, di)}>
                        <td className="align-top">
                          <div className={check.bad(`product-${mi}-${di}`)}><SearchSelect required onEnterEmpty={mi + di > 0 ? () => finishLines(mi, di) : undefined}
                            options={productOpts} value={l.productId}
                            onChange={(v) => selectDetailProduct(mi, di, v)} placeholder={t("Search name, code, supplier, mm…")} /></div>
                          <div className="h-4 mt-1" />
                        </td>
                        <td className="text-right align-top">
                          <input className={`inp text-right tabular-nums ${check.bad(`qty-${mi}-${di}`)}`} style={{ width: 75, marginLeft: "auto" }}
                            type="number" min={0} value={l.qty}
                            onChange={(e) => typeDetailQty(mi, di, e.target.value)} />
                          <div className="h-4 mt-1" />
                        </td>
                        <td className="text-right align-top">
                          <input className={`inp text-right tabular-nums ${check.bad(`price-${mi}-${di}`)}`}
                            style={{ width: 96, marginLeft: "auto" }}
                            type="number" min={0} value={l.unitPrice}
                            onChange={(e) => updateDetail(mi, di, { unitPrice: e.target.value })} />
                          <div className="h-4 mt-1" />
                        </td>
                        {mode === "discount" && (
                          <td className="text-right align-top">
                            <input className="inp text-right tabular-nums" style={{ width: 90, marginLeft: "auto" }}
                              type="number" min={0} max={100} value={l.discount}
                              onChange={(e) => updateDetail(mi, di, { discount: e.target.value })} />
                            <div className="h-4 mt-1" />
                          </td>
                        )}
                        {mode === "discount" && (
                          <td className="text-right tabular-nums align-top">
                            {newPrice > 0 ? newPrice.toFixed(2) : ""}
                            <div className="h-4 mt-1" />
                          </td>
                        )}
                        <td className="text-right align-top">
                          <input className="inp text-right tabular-nums" style={{ width: 105, marginLeft: "auto" }}
                            type="number" data-total min={0} value={grossTotal ? grossTotal.toFixed(2) : ""}
                            onChange={(e) => { const tot = Number(e.target.value), q = Number(l.qty); if (q > 0) updateDetail(mi, di, { unitPrice: String(tot / q) }); }}
                            placeholder="0.00" />
                          <div className="h-4 mt-1" />
                        </td>
                        <td className="text-right align-top pt-2">
                          <div className="flex items-center justify-end gap-2">
                            {!m.custom && (
                              <label className="flex items-center gap-1 text-xs muted" title={t("Bundle this line with more product lines")}>
                                <input type="checkbox" checked={m.custom} onChange={(e) => setCustom(mi, e.target.checked)} /> {t("Custom")}
                              </label>
                            )}
                            {m.custom && m.details.length > 1 && (
                              <button className="btn-icon btn-icon-del" title={t("Remove")} onClick={() => removeDetail(mi, di)}>
                                <TrashIcon />
                              </button>
                            )}
                            {!m.custom && masters.length > 1 && (
                              <button className="btn-icon btn-icon-del" title={t("Remove")} onClick={() => removeLine(mi)}>
                                <TrashIcon />
                              </button>
                            )}
                          </div>
                          <div className="h-4 mt-1" />
                        </td>
                      </tr>
                      {isService && (
                        <tr data-mi={mi} data-di={di} onKeyDown={(e) => detailEnter(e, mi, di)} style={{ background: "var(--surface)" }}>
                          <td colSpan={colCount} className="px-3 py-2">
                            <div className="flex flex-wrap items-center gap-2">
                              <span className="text-xs muted shrink-0">{t("Pasted by")} <span className="req">*</span></span>
                              <div className={`flex-1 min-w-[160px] max-w-[260px] ${check.bad(`vendor-${mi}-${di}`)}`}>
                                <SearchSelect options={supplierOpts} value={l.serviceSupplierId}
                                  onChange={(v) => updateDetail(mi, di, { serviceSupplierId: v })} placeholder={t("Search…")} />
                              </div>
                              <span className="text-xs muted shrink-0">{t("What we pay them")} <span className="req">*</span></span>
                              <input className={`inp text-right tabular-nums ${check.bad(`cost-${mi}-${di}`)}`} style={{ width: 96 }}
                                type="number" min={0} value={l.serviceCost}
                                onChange={(e) => updateDetail(mi, di, { serviceCost: e.target.value })} />
                            </div>
                          </td>
                        </tr>
                      )}
                    </Fragment>
                    );
                  })}
                  {m.custom && (
                    <tr key={`${m.key}-add`}>
                      <td colSpan={colCount} className="px-3 py-2">
                        <button className="btn-ghost btn-sm" onClick={() => addDetail(mi)}>+ {t("Add detail")}</button>
                      </td>
                    </tr>
                  )}
                </>
              ))}
            </tbody>
          </table>
        </div>

        {/* Mobile cards */}
        <div className="md:hidden divide-y divide-[var(--border)]">
          {masters.map((m, mi) => (
            <div key={m.key} className="p-4 flex flex-col gap-3">
              <div className="flex flex-wrap items-center gap-2">
                <label className="flex items-center gap-1 text-xs font-medium shrink-0">
                  <input type="checkbox" checked={m.custom} onChange={(e) => setCustom(mi, e.target.checked)} /> {t("Custom")}
                </label>
                {m.custom && (<>
                  <label className="text-xs muted shrink-0">{t("Qty")}</label>
                  <input className="inp text-right tabular-nums" style={{ width: 60 }} type="number" min={0}
                    value={m.qty} onChange={(e) => updateMasterQty(mi, e.target.value)} />
                  <input className="inp" style={{ maxWidth: 160, flex: "1 1 120px" }}
                    placeholder={t("Set name (auto)")} value={m.name}
                    onChange={(e) => updateMasterName(mi, { name: e.target.value })} />
                </>)}
                {masters.length > 1 && (
                  <button onClick={() => removeLine(mi)} title={t("Remove")}
                    className="ml-auto text-[#9a2b22] hover:text-[#7a1c16] transition-colors">
                    <TrashIcon />
                  </button>
                )}
              </div>
              {m.details.map((l, di) => {
                const grossTotal = (Number(l.qty) * Number(l.unitPrice)) || 0;
                const discountAmt = lineDiscountAmt(l);
                const newPrice = Number(l.qty) > 0 ? Math.max(0, grossTotal - discountAmt) / Number(l.qty) : Number(l.unitPrice) || 0;
                const isService = !!products.find((p) => p.id === l.productId)?.service;
                return (
                  <div key={di} data-mi={mi} data-di={di} onKeyDown={(e) => detailEnter(e, mi, di)}
                    className={`flex flex-col gap-3 ${m.custom ? "pl-2 border-l-2 border-[var(--border)]" : ""}`}>
                    <div className="flex items-center justify-between">
                      <span className="text-xs muted font-medium">{t("Product")}</span>
                      {m.custom && m.details.length > 1 && (
                        <button onClick={() => removeDetail(mi, di)} title={t("Remove")}
                          className="text-[#9a2b22] hover:text-[#7a1c16] transition-colors">
                          <TrashIcon />
                        </button>
                      )}
                    </div>
                    <div className={check.bad(`product-${mi}-${di}`)}><SearchSelect required onEnterEmpty={mi + di > 0 ? () => finishLines(mi, di) : undefined}
                            options={productOpts} value={l.productId}
                      onChange={(v) => selectDetailProduct(mi, di, v)} placeholder={t("Search name, code, supplier, mm…")} /></div>
                    <div className="grid grid-cols-2 gap-3">
                      <div>
                        <label className="text-xs muted block mb-1">{t("Qty")}</label>
                        <input className={`inp text-right tabular-nums w-full ${check.bad(`qty-${mi}-${di}`)}`} type="number" min={0}
                          value={l.qty} onChange={(e) => typeDetailQty(mi, di, e.target.value)} />
                      </div>
                      <div>
                        <label className="text-xs muted block mb-1">{t("Unit price")}</label>
                        <input className={`inp text-right tabular-nums w-full ${check.bad(`price-${mi}-${di}`)}`}
                          type="number" min={0} value={l.unitPrice}
                          onChange={(e) => updateDetail(mi, di, { unitPrice: e.target.value })} />
                      </div>
                      <div>
                        <label className="text-xs muted block mb-1">{t("Gross total")}</label>
                        <input className="inp text-right tabular-nums w-full" type="number" data-total min={0}
                          value={grossTotal ? grossTotal.toFixed(2) : ""}
                          onChange={(e) => { const tot = Number(e.target.value), q = Number(l.qty); if (q > 0) updateDetail(mi, di, { unitPrice: String(tot / q) }); }}
                          placeholder="0.00" />
                      </div>
                    </div>
                    {mode === "discount" && (
                      <div className="grid grid-cols-2 gap-3">
                        <div>
                          <label className="text-xs muted block mb-1">{t("Discount")} %</label>
                          <input className="inp text-right tabular-nums w-full" type="number" min={0} max={100}
                            value={l.discount} onChange={(e) => updateDetail(mi, di, { discount: e.target.value })} />
                        </div>
                        <div>
                          <label className="text-xs muted block mb-1">{t("New Price")}</label>
                          <div className="inp text-right tabular-nums font-medium bg-transparent border-transparent">
                            {newPrice > 0 ? newPrice.toFixed(2) : "—"}
                          </div>
                        </div>
                      </div>
                    )}
                    {isService && (
                      <div className="grid grid-cols-2 gap-3">
                        <div className={check.bad(`vendor-${mi}-${di}`)}>
                          <label className="text-xs muted block mb-1">{t("Pasted by")} <span className="req">*</span></label>
                          <SearchSelect options={supplierOpts} value={l.serviceSupplierId}
                            onChange={(v) => updateDetail(mi, di, { serviceSupplierId: v })} placeholder={t("Search…")} />
                        </div>
                        <div>
                          <label className="text-xs muted block mb-1">{t("What we pay them")} <span className="req">*</span></label>
                          <input className={`inp text-right tabular-nums w-full ${check.bad(`cost-${mi}-${di}`)}`} type="number" min={0}
                            value={l.serviceCost} onChange={(e) => updateDetail(mi, di, { serviceCost: e.target.value })} />
                        </div>
                      </div>
                    )}
                  </div>
                );
              })}
              {m.custom && (
                <div className="flex items-center justify-between">
                  <button className="btn-ghost btn-sm" onClick={() => addDetail(mi)}>+ {t("Add detail")}</button>
                  <span className="text-xs muted">{t("Net total")} <b className="tabular-nums">{masterNetTotal(m).toFixed(2)}</b></span>
                </div>
              )}
            </div>
          ))}
        </div>

        <div className="px-4 py-3 border-t border-[var(--border)]">
          <button className="btn-ghost" onClick={addLine}>+ {t("Add line")}</button>
        </div>
      </div>

      {(grandGross > 0 || mode === "discount") && (
        <div className="mb-4 flex justify-end">
          <div style={{ display: "grid", gridTemplateColumns: "auto auto", rowGap: 6, columnGap: 24, alignItems: "center" }}>
            <span className="text-xs muted text-right">{t("Gross")}</span>
            <span className="tabular-nums text-right">{grandGross.toFixed(2)}</span>
            {mode === "discount" && lineDiscounts > 0 && (<>
              <span className="text-xs muted text-right">{t("Discount on lines")}</span>
              <span className="tabular-nums text-right" style={{ color: "#b3261e" }}>-{lineDiscounts.toFixed(2)}</span>
            </>)}
            <span className="text-xs muted text-right">{t("Discount")}</span>
            <input ref={chargesRef} className={`inp text-right tabular-nums ${check.bad("billDiscount")}`} style={{ width: 120 }}
              type="number" min={0} placeholder="0"
              value={billDiscount} onChange={(e) => setBillDiscount(e.target.value)} />
            <span className="text-xs muted text-right self-start" style={{ paddingTop: 6 }}>{t("Transport charge")}</span>
            <TransportRows rows={transport} onChange={setTransport} />
            <span className="text-xs muted text-right">{t("Lifting charge")}</span>
            <input className="inp text-right tabular-nums" style={{ width: 120 }}
              type="number" min={0} placeholder="0"
              value={lifting} onChange={(e) => setLifting(e.target.value)} />
            <span className="text-xs muted font-semibold text-right">{t("Net total")}</span>
            <span className="tabular-nums font-bold text-right text-base" style={{ color: "var(--brand)" }}>
              {netTotal.toFixed(2)}
            </span>
          </div>
        </div>
      )}

      <div className="flex flex-col sm:flex-row sm:items-center gap-3">
        <button ref={saveRef} className="btn w-full sm:w-auto shrink-0" onClick={submit} disabled={busy}>
          {busy ? t("Creating…") : t("Save order")}
        </button>
        <TopMessage msg={check.msg ?? msg}>
          {waSo && !check.msg && msg?.kind === "ok" && (
            <button type="button" className="btn btn-share btn-sm" onClick={() => {
              const so = waSo;
              shareOnWhatsApp(() => endpoints.shareOrderInvoiceWhatsApp(so.id, lang))
                .then(({ sentTo, how }) => { setWaSo(null); setMsg({ kind: "ok", text: how === "sent"
                  ? `${t("Sent to WhatsApp")} ${sentTo}` : `${so.no}: ${t("WhatsApp opened for")} ${sentTo}. ${t("Press Send there.")}` }); })
                .catch((e: any) => setMsg({ kind: "err", text: `${t("Invoice not sent to WhatsApp")}: ${e.message}` }));
            }}>{t("Send invoice on WhatsApp")}</button>
          )}
        </TopMessage>
      </div>
    </div>
  );
}
