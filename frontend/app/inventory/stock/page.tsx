"use client";
import { today } from "@/lib/fmt";
import DateInput from "@/components/DateInput";
import PageHeader from "@/components/PageHeader";
import SearchSelect, { type Option } from "@/components/SearchSelect";
import { productKeywords } from "@/lib/productSearch";
import { Fragment, useEffect, useState, useMemo } from "react";
import { useI18n } from "@/lib/i18n";
import { banglaName } from "@/lib/banglaName";
import { endpoints, type DetailStockRow, type StockStatusRow, type StockSummaryRow, type PdfTable,
  type Product, type Warehouse, type Supplier, fmtDate } from "@/lib/api";

const PAGE_SIZE = 20;
type View = "all" | "product" | "warehouse" | "supplier" | "custom" | "summary";
type Kind = "BOARD" | "HARDWARE";
/** Product details (boards only) the report can be filtered by. */
type Attr = "category" | "thickness" | "color";
const ATTRS: { key: Attr; label: string }[] = [
  { key: "category", label: "Category" }, { key: "thickness", label: "Thickness" }, { key: "color", label: "Color" }];
/** Custom report: any mix of these. One row per mix of the chosen text fields, with the chosen figures. */
type GroupField = "product" | Attr | "supplier" | "warehouse";
type Figure = "products" | "qty" | "value";
type Field = GroupField | Figure;
const GROUP_FIELDS: { key: GroupField; label: string; boardOnly?: boolean }[] = [
  { key: "product", label: "Product" }, ...ATTRS.map((a) => ({ ...a, boardOnly: true })),
  { key: "supplier", label: "Supplier" }, { key: "warehouse", label: "Warehouse" }];
const FIGURES: { key: Figure; label: string }[] = [
  { key: "products", label: "Products" }, { key: "qty", label: "Qty" }, { key: "value", label: "Value (cost)" }];
/** The fields a ready-made tab shows: a click on a field starts from these. */
const TAB_FIELDS: Partial<Record<View, Field[]>> = {
  all: ["product", "supplier", "warehouse", "qty", "value"], product: ["product", "qty", "value"],
  warehouse: ["warehouse", "qty", "value"], supplier: ["product", "supplier", "qty", "value"] };
const NONE = "-";   // value of the "Not set" choice
const NO_ATTRS: Record<Attr, string> = { category: "", thickness: "", color: "" };
/** Same thickness the product list shows: edging size, else its label, else the number. */
function attrOf(p: Product | undefined, a: Attr): string {
  const v = a === "category" ? p?.category : a === "color" ? p?.color : p?.edgingSize ?? p?.thicknessLabel ?? p?.thicknessMm;
  return String(v ?? "").trim().toUpperCase() || NONE;
}
const cmp = (a: string, b: string) => a.localeCompare(b, undefined, { numeric: true });
/** Lists end with the closed products, then the damaged ones. The word CLOSE only: a DOOR CLOSER is a normal product. */
const lastRank = (p?: Product) => p?.damage ? 2 : /\bCLOSED?\b/i.test(p?.name ?? "") ? 1 : 0;

const monthStart = () => today().slice(0, 8) + "01";
const qtyText = (n: number) => String(Number(n.toFixed(3)));
const money = (n: number) => n.toLocaleString("en-US", { minimumFractionDigits: 2, maximumFractionDigits: 2 });
const rateText = (value: number, qty: number) => (qty ? money(value / qty) : "");

type StageTotals = {
  openingQty: number; openingValue: number; inwardQty: number; inwardValue: number;
  outwardQty: number; outwardValue: number; closingQty: number; closingValue: number;
};
function sumStage(rows: StockSummaryRow[]): StageTotals {
  const s: StageTotals = { openingQty: 0, openingValue: 0, inwardQty: 0, inwardValue: 0,
    outwardQty: 0, outwardValue: 0, closingQty: 0, closingValue: 0 };
  for (const r of rows) {
    s.openingQty += Number(r.openingQty); s.openingValue += Number(r.openingValue);
    s.inwardQty  += Number(r.inwardQty);  s.inwardValue  += Number(r.inwardValue);
    s.outwardQty += Number(r.outwardQty); s.outwardValue += Number(r.outwardValue);
    s.closingQty += Number(r.closingQty); s.closingValue += Number(r.closingValue);
  }
  return s;
}

type ProductRow   = { productId: string; onHand: number; committed: number | null; available: number | null; onOrder: number | null; value: number };
type WarehouseRow = { warehouseId: string; qty: number; value: number };
type SupplierRow  = { supplierId: string | null; productId: string; qty: number; value: number };
type CustomRow    = { labels: string[]; last: number; products: number; qty: number; value: number };

/**
 * Print size and column widths for an A4 table: the largest text (9 to 18 pt) at which the columns still fit, so fewer
 * fields print larger. Figures never wrap; a text longer than most of its column may. More than 6 columns
 * print landscape at 9 pt.
 */
function fitTable(tb: PdfTable): PdfTable {
  const ctx = document.createElement("canvas").getContext("2d");
  if (!ctx) return tb;
  const landscape = tb.columns.length > 6;   // same rule as the server
  const PAGE = landscape ? 785 : 538, PAD = 11;   // printable width and side padding of a cell, pt
  ctx.font = "bold 100px Helvetica, Arial, 'Noto Sans Bengali', sans-serif";
  const em = (x: string) => ctx.measureText(x).width / 100;
  const need = tb.columns.map((c, i) => {
    const w = tb.rows.map((r) => em(r[i] ?? "")).sort((a, b) => a - b);
    const body = w.length ? w[c.align === "L" ? Math.floor((w.length - 1) * 0.95) : w.length - 1] : 0;
    return Math.max(body, em(c.label), em(tb.total?.[i] ?? ""));
  });
  const fit = (PAGE - PAD * need.length) / need.reduce((a, b) => a + b, 0);
  const fontSize = landscape ? 9 : Math.max(9, Math.min(18, Math.floor(fit * 2) / 2));
  // when the text columns must share less than they need, each keeps room for its longest word
  const full = need.map((w) => w * fontSize + PAD);
  const least = tb.columns.map((c, i) => c.align !== "L" ? full[i] : Math.min(full[i], PAD + fontSize *
    [c.label, ...tb.rows.map((r) => r[i] ?? "")].reduce((m, x) => x.split(/\s+/).reduce((a, word) => Math.max(a, em(word)), m), 0)));
  const sum = (xs: number[]) => xs.reduce((a, b) => a + b, 0);
  const spare = PAGE - sum(least), wish = sum(full) - sum(least);
  const texts = sum(full.filter((_, i) => tb.columns[i].align === "L"));
  const weight = (i: number) => sum(full) <= PAGE   // all fits: the text columns take what is left over
    ? full[i] + (tb.columns[i].align === "L" ? (PAGE - sum(full)) * full[i] / texts : 0)
    : spare > 0 ? least[i] + spare * (full[i] - least[i]) / wish : least[i];
  return { ...tb, fontSize, columns: tb.columns.map((c, i) => ({ ...c, weight: weight(i) })) };
}

export default function StockPage() {
  const { t, lang, dn, dnBoth } = useI18n();
  const [detail, setDetail]         = useState<DetailStockRow[]>([]);
  const [statusRows, setStatusRows] = useState<StockStatusRow[]>([]);
  const [summaryRows, setSummaryRows] = useState<StockSummaryRow[]>([]);
  const [sumFrom, setSumFrom]     = useState(monthStart());
  const [sumTo, setSumTo]         = useState(today());
  const [sumErr, setSumErr]       = useState<string | null>(null);
  const [products, setProducts]   = useState<Record<string, Product>>({});
  const [warehouses, setWarehouses] = useState<Record<string, Warehouse>>({});
  const [suppliers, setSuppliers] = useState<Record<string, Supplier>>({});
  const [view, setView]           = useState<View>("all");
  const [kind, setKind]           = useState<Kind>("BOARD");
  // filters: pick any one or several; they combine (AND)
  const [fProduct, setFProduct]   = useState("");
  const [fSupplier, setFSupplier] = useState("");
  const [fWarehouse, setFWarehouse] = useState("");
  const [fAttr, setFAttr]         = useState(NO_ATTRS);
  const [fields, setFields]       = useState<Field[]>(["category", "thickness", "color", "products", "qty", "value"]);   // Custom report
  const reportBy = useMemo(() => GROUP_FIELDS.map((f) => f.key).filter((k) => fields.includes(k)), [fields]);
  const figures  = useMemo(() => FIGURES.map((f) => f.key).filter((k) => fields.includes(k)), [fields]);
  const [search, setSearch]       = useState("");
  const [page, setPage]           = useState(1);
  const [downloading, setDownloading] = useState(false);

  useEffect(() => {
    endpoints.stockDetail().then(setDetail).catch(() => {});
    endpoints.stockStatus().then(setStatusRows).catch(() => {});
    endpoints.products().then((p) => setProducts(Object.fromEntries(p.map((x) => [x.id, x])))).catch(() => {});
    endpoints.warehouses().then((w) => setWarehouses(Object.fromEntries(w.map((x) => [x.id, x])))).catch(() => {});
    endpoints.suppliers().then((s) => setSuppliers(Object.fromEntries(s.map((x) => [x.id, x])))).catch(() => {});
  }, []);

  useEffect(() => { setPage(1); setSearch(""); }, [view]);
  useEffect(() => { setPage(1); }, [search, fProduct, fSupplier, fWarehouse, fAttr, fields, kind]);

  useEffect(() => {
    if (view !== "summary") return;
    setSumErr(null);
    endpoints.stockSummary(sumFrom, sumTo, fWarehouse || undefined)
      .then(setSummaryRows)
      .catch((e) => setSumErr(e.message));
  }, [view, sumFrom, sumTo, fWarehouse]);

  const pName = (id: string) => {
    const p = products[id];
    if (!p) return id;
    return lang === "bn" && p.nameBn ? p.nameBn : p.fullName ?? p.name;
  };
  const rank = (productId: string) => lastRank(products[productId]);
  const wName = (id: string) => (warehouses[id] ? dn(warehouses[id]) : id);
  const sName = (id: string | null) => (id ? (suppliers[id] ? dn(suppliers[id]) : id) : t("No supplier"));

  const attrText = (a: Attr, v: string) => v === NONE ? t("Not set") : a === "category" ? t(v)
    : lang === "bn" ? banglaName(v) : v;
  const fieldText = (f: GroupField, v: string) => f === "product" ? pName(v) : f === "supplier" ? sName(v || null)
    : f === "warehouse" ? wName(v) : attrText(f, v);
  /** Product is of the chosen kind (Board / Hardware) and matches the category, thickness and color picks. */
  const attrOk = (productId: string, skip?: Attr) => products[productId]?.type === kind && ATTRS.every(({ key }) =>
    key === skip || !fAttr[key] || attrOf(products[productId], key) === fAttr[key]);

  // ---- dropdown options: only what is in stock, narrowed by the other filters ----
  const inStock = (skip: "p" | "s" | "w" | Attr) => detail.filter((r) =>
    attrOk(r.productId, skip as Attr) &&
    (skip === "p" || !fProduct || r.productId === fProduct) &&
    (skip === "s" || !fSupplier || r.supplierId === fSupplier) &&
    (skip === "w" || !fWarehouse || r.warehouseId === fWarehouse));
  const allOpt: Option = { value: "", label: t("All") };
  const productOpts: Option[] = useMemo(() => {
    const ids = Array.from(new Set(inStock("p").map((r) => r.productId)));
    return [allOpt, ...ids.map((id) => {
      const p = products[id];
      return { value: id, label: pName(id), sublabel: p?.sku,
        keywords: p ? productKeywords(p, p.supplierId ? suppliers[p.supplierId] : undefined) : undefined };
    }).sort((a, b) => rank(a.value) - rank(b.value) || a.label.localeCompare(b.label))];
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [detail, products, suppliers, fSupplier, fWarehouse, fAttr, kind, lang]);
  const supplierOpts: Option[] = useMemo(() => {
    const ids = Array.from(new Set(inStock("s").map((r) => r.supplierId).filter((x): x is string => !!x)));
    return [allOpt, ...ids.map((id) => ({ value: id, label: sName(id), sublabel: [suppliers[id]?.code, suppliers[id]?.mobile].filter(Boolean).join(" · "),
      keywords: [suppliers[id]?.name, suppliers[id]?.nameBn, suppliers[id]?.mobile].filter(Boolean).join(" ") }))
      .sort((a, b) => a.label.localeCompare(b.label))];
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [detail, suppliers, products, fProduct, fWarehouse, fAttr, kind, lang]);
  const warehouseOpts: Option[] = useMemo(() => {
    const ids = Array.from(new Set(inStock("w").map((r) => r.warehouseId).concat(fWarehouse || [])));
    return [allOpt, ...ids.map((id) => ({ value: id, label: wName(id), sublabel: warehouses[id]?.code, keywords: dnBoth(warehouses[id]) }))
      .sort((a, b) => a.label.localeCompare(b.label))];
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [detail, warehouses, products, fProduct, fSupplier, fWarehouse, fAttr, kind, lang]);
  const attrOpts = useMemo(() => Object.fromEntries(ATTRS.map(({ key }) => {
    const vals = Array.from(new Set(inStock(key).map((r) => attrOf(products[r.productId], key))));
    const none: Option[] = vals.includes(NONE) ? [{ value: NONE, label: t("Not set") }] : [];
    return [key, [allOpt, ...vals.filter((v) => v !== NONE).map((v) => ({ value: v, label: attrText(key, v), keywords: v }))
      .sort((a, b) => cmp(a.label, b.label)), ...none]];
  })) as Record<Attr, Option[]>,
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [detail, products, fProduct, fSupplier, fWarehouse, fAttr, kind, lang]);

  // ---- the stock rows that match the filters (supplier + product + warehouse level) ----
  const picked = useMemo(() => detail.filter((r) =>
    attrOk(r.productId) &&
    (!fProduct || r.productId === fProduct) &&
    (!fSupplier || r.supplierId === fSupplier) &&
    (!fWarehouse || r.warehouseId === fWarehouse)),
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [detail, products, fProduct, fSupplier, fWarehouse, fAttr, kind]);

  // committed / on order are company-wide figures: shown only when no supplier/warehouse filter splits the stock
  const companyWide = !fSupplier && !fWarehouse;

  const byProduct: ProductRow[] = useMemo(() => {
    const m = new Map<string, { qty: number; value: number }>();
    for (const r of picked) {
      const e = m.get(r.productId) ?? { qty: 0, value: 0 };
      m.set(r.productId, { qty: e.qty + Number(r.qty), value: e.value + Number(r.value) });
    }
    if (companyWide) {
      // stock status also lists products with nothing on hand but committed / on order
      return statusRows.filter((s) => (!fProduct || s.productId === fProduct) && attrOk(s.productId)).map((s) => ({
        productId: s.productId, onHand: Number(s.onHand), committed: Number(s.committed),
        available: Number(s.available), onOrder: Number(s.onOrder), value: Number(s.value) }));
    }
    return Array.from(m.entries()).map(([productId, v]) => ({
      productId, onHand: v.qty, committed: null, available: null, onOrder: null, value: v.value }));
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [picked, statusRows, companyWide, fProduct, fAttr, kind, products]);

  const byWarehouse: WarehouseRow[] = useMemo(() => {
    const m = new Map<string, { qty: number; value: number }>();
    for (const r of picked) {
      const e = m.get(r.warehouseId) ?? { qty: 0, value: 0 };
      m.set(r.warehouseId, { qty: e.qty + Number(r.qty), value: e.value + Number(r.value) });
    }
    return Array.from(m.entries()).map(([warehouseId, v]) => ({ warehouseId, ...v }));
  }, [picked]);

  const bySupplier: SupplierRow[] = useMemo(() => {
    const m = new Map<string, SupplierRow>();
    for (const r of picked) {
      const k = (r.supplierId ?? "") + "|" + r.productId;
      const e = m.get(k) ?? { supplierId: r.supplierId, productId: r.productId, qty: 0, value: 0 };
      e.qty += Number(r.qty); e.value += Number(r.value);
      m.set(k, e);
    }
    return Array.from(m.values());
  }, [picked]);

  const byCustom: CustomRow[] = useMemo(() => {
    const m = new Map<string, CustomRow & { ids: Set<string> }>();
    for (const r of picked) {
      const vals = reportBy.map((f) => f === "product" ? r.productId : f === "supplier" ? r.supplierId ?? ""
        : f === "warehouse" ? r.warehouseId : attrOf(products[r.productId], f));
      const k = vals.join("|");
      const e = m.get(k) ?? { labels: vals.map((v, i) => fieldText(reportBy[i], v)), last: reportBy.includes("product") ? rank(r.productId) : 0,
        products: 0, qty: 0, value: 0, ids: new Set<string>() };
      e.qty += Number(r.qty); e.value += Number(r.value); e.ids.add(r.productId); e.products = e.ids.size;
      m.set(k, e);
    }
    return Array.from(m.values());
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [picked, reportBy, products, suppliers, warehouses, lang]);

  const summaryPicked = useMemo(() => summaryRows.filter((r) =>
    attrOk(r.productId) &&
    (!fProduct || r.productId === fProduct) &&
    (!fSupplier || products[r.productId]?.supplierId === fSupplier)),
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [summaryRows, fProduct, fSupplier, fAttr, kind, products]);

  // summary rows grouped by product group (category), in the order they first appear —
  // already sorted by group name from the backend query — with a subtotal per group.
  const groupedSummary = useMemo(() => {
    const order: string[] = [];
    const map = new Map<string, StockSummaryRow[]>();
    for (const r of summaryPicked) {
      const g = r.productGroup ?? t("No group");
      if (!map.has(g)) { map.set(g, []); order.push(g); }
      map.get(g)!.push(r);
    }
    map.forEach((rows) => rows.sort((a, b) => rank(a.productId) - rank(b.productId)));
    return order.map((g) => ({ group: g, rows: map.get(g)!, sub: sumStage(map.get(g)!) }));
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [summaryPicked, lang]);
  const summaryGrand = useMemo(() => sumStage(summaryPicked), [summaryPicked]);

  const filtered = useMemo(() => {
    const q = search.trim().toLowerCase();
    const has = (...xs: string[]) => !q || xs.some((x) => x.toLowerCase().includes(q));
    const byName = <T,>(rows: T[], key: (r: T) => string, last: (r: T) => number = () => 0) =>
      rows.slice().sort((a, b) => last(a) - last(b) || key(a).localeCompare(key(b)));
    if (view === "all")
      return byName(picked.filter((r) => has(pName(r.productId), wName(r.warehouseId), sName(r.supplierId))),
        (r) => pName(r.productId) + wName(r.warehouseId), (r) => rank(r.productId));
    if (view === "product")   return byName(byProduct.filter((r) => has(pName(r.productId))), (r) => pName(r.productId), (r) => rank(r.productId));
    if (view === "warehouse") return byName(byWarehouse.filter((r) => has(wName(r.warehouseId))), (r) => wName(r.warehouseId));
    if (view === "custom")
      return byCustom.filter((r) => has(...r.labels))
        .sort((a, b) => a.labels.reduce((d, x, i) => d || (reportBy[i] === "product" ? a.last - b.last : 0) || cmp(x, b.labels[i]), 0));
    if (view === "summary")
      return summaryPicked.filter((r) => has(pName(r.productId), r.productGroup ?? ""));
    return bySupplier.filter((r) => has(sName(r.supplierId), pName(r.productId)))
      .sort((a, b) => sName(a.supplierId).localeCompare(sName(b.supplierId)) || rank(a.productId) - rank(b.productId)
        || pName(a.productId).localeCompare(pName(b.productId)));
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [view, search, picked, byProduct, byWarehouse, bySupplier, byCustom, summaryPicked, products, warehouses, suppliers, lang]);

  const totals = useMemo(() => {
    const s = { qty: 0, value: 0, openingValue: 0, inwardValue: 0, outwardValue: 0, closingValue: 0 };
    for (const r of filtered as any[]) {
      s.qty   += Number(r.qty ?? r.onHand ?? 0);
      s.value += Number(r.value ?? 0);
      s.openingValue += Number(r.openingValue ?? 0); s.inwardValue  += Number(r.inwardValue ?? 0);
      s.outwardValue += Number(r.outwardValue ?? 0); s.closingValue += Number(r.closingValue ?? 0);
    }
    return s;
  }, [filtered]);
  const totalPages = Math.max(1, Math.ceil(filtered.length / PAGE_SIZE));
  const pageItems  = filtered.slice((page - 1) * PAGE_SIZE, page * PAGE_SIZE);
  const anyPick    = !!(fProduct || fSupplier || fWarehouse || ATTRS.some(({ key }) => fAttr[key]));
  const anyFilter  = anyPick || !!search.trim();
  const totalLabel = anyFilter ? t("Filtered total") : t("Total");

  const kindText = t(kind === "BOARD" ? "Board" : "Hardware");
  const fieldLabel = (f: Field) => t([...GROUP_FIELDS, ...FIGURES].find((x) => x.key === f)!.label);
  const figureText = (r: CustomRow, f: Figure) => f === "products" ? String(r.products) : f === "qty" ? qtyText(r.qty) : money(r.value);
  const figureTotal = (f: Figure) => f === "products" ? "" : f === "qty" ? qtyText(totals.qty) : money(totals.value);
  /** Board / Hardware: product, supplier and board-only picks no longer apply; the warehouse stays. */
  const switchKind = (k: Kind) => {
    if (k === kind) return;
    setKind(k); setFProduct(""); setFSupplier(""); setFAttr(NO_ATTRS);
    if (k === "HARDWARE") setFields((cur) => {   // category, thickness and color are board details
      const left = cur.filter((f) => !ATTRS.some((a) => a.key === f));
      return left.some((f) => GROUP_FIELDS.some((g) => g.key === f)) ? left : ["product", "qty", "value"];
    });
  };
  /** Fields of the report on screen; a click adds or removes one and shows the result as the Custom report. */
  const shownFields = view === "custom" ? fields : TAB_FIELDS[view] ?? [];
  const toggleField = (f: Field) => {
    let next = shownFields.includes(f) ? shownFields.filter((x) => x !== f) : [...shownFields, f];
    if (next.includes("product")) next = next.filter((x) => x !== "products");   // one product per row: the count says nothing
    if (!next.some((x) => GROUP_FIELDS.some((g) => g.key === x))) {
      if (view !== "summary") return;   // at least one text field stays
      next = ["product", ...next];
    }
    setFields(next); setView("custom");
  };

  // ---- PDF: the current tab, with the filters, every row (not just this page) ----
  function buildPdf(): PdfTable {
    const tabTitle: Record<View, string> = {
      all: t("Stock on hand"), product: t("Stock by product"), warehouse: t("Stock by warehouse"),
      supplier: t("Stock by supplier"), custom: `${t("Stock")}: ${reportBy.map(fieldLabel).join(" + ")}`, summary: t("Stock summary (category wise)"),
    };
    const parts = [
      kindText,
      fProduct   && `${t("Product")}: ${pName(fProduct)}`,
      fSupplier  && `${t("Supplier")}: ${sName(fSupplier)}`,
      fWarehouse && `${t("Warehouse")}: ${wName(fWarehouse)}`,
      ...ATTRS.map(({ key, label }) => fAttr[key] && `${t(label)}: ${attrText(key, fAttr[key])}`),
      search.trim() && `${t("Search")}: "${search.trim()}"`,
      view === "summary" && `${fmtDate(sumFrom)} → ${fmtDate(sumTo)}`,
    ].filter(Boolean) as string[];
    const L = (label: string, weight?: number) => ({ label, align: "L" as const, weight });
    const R = (label: string, weight?: number) => ({ label, align: "R" as const, weight });
    const base = { title: tabTitle[view].toUpperCase(), subtitle: parts.join("  ·  ") };
    const blank = (n: number | null) => (n ? qtyText(n) : "");

    if (view === "all") return { ...base,
      columns: [L(t("Product"), 5), L(t("Supplier"), 3.2), L(t("Warehouse"), 2.4), R(t("Qty"), 1.3), R(t("Value (cost)"), 2)],
      rows: (filtered as DetailStockRow[]).map((r) => [pName(r.productId), sName(r.supplierId), wName(r.warehouseId),
        qtyText(Number(r.qty)), money(Number(r.value))]),
      total: ["", "", totalLabel, qtyText(totals.qty), money(totals.value)] };
    if (view === "product") return { ...base,
      columns: companyWide
        ? [L(t("Product"), 5), R(t("On hand")), R(t("Committed")), R(t("Available")), R(t("On order")), R(t("Value (cost)"), 2)]
        : [L(t("Product"), 6), R(t("On hand"), 1.5), R(t("Value (cost)"), 2)],
      rows: (filtered as ProductRow[]).map((r) => companyWide
        ? [pName(r.productId), qtyText(r.onHand), blank(r.committed), qtyText(r.available ?? 0), blank(r.onOrder), money(r.value)]
        : [pName(r.productId), qtyText(r.onHand), money(r.value)]),
      total: companyWide ? [totalLabel, qtyText(totals.qty), "", "", "", money(totals.value)]
                         : [totalLabel, qtyText(totals.qty), money(totals.value)] };
    if (view === "warehouse") return { ...base,
      columns: [L(t("Warehouse"), 5), R(t("Total Qty"), 2), R(t("Total Value (cost)"), 2.5)],
      rows: (filtered as WarehouseRow[]).map((r) => [wName(r.warehouseId), qtyText(r.qty), money(r.value)]),
      total: [totalLabel, qtyText(totals.qty), money(totals.value)] };
    if (view === "supplier") return { ...base,
      columns: [L(t("Supplier"), 3.5), L(t("Product"), 5), R(t("Qty"), 1.3), R(t("Value (cost)"), 2)],
      rows: (filtered as SupplierRow[]).map((r) => [sName(r.supplierId), pName(r.productId), qtyText(r.qty), money(r.value)]),
      total: ["", totalLabel, qtyText(totals.qty), money(totals.value)] };
    if (view === "custom") return { ...base,
      columns: [...reportBy.map((f) => L(fieldLabel(f))), ...figures.map((f) => R(fieldLabel(f)))],
      rows: (filtered as CustomRow[]).map((r) => [...r.labels, ...figures.map((f) => figureText(r, f))]),
      total: figures.some((f) => f !== "products") ? [totalLabel, ...reportBy.slice(1).map(() => ""), ...figures.map(figureTotal)] : undefined };
    const stageCols = (label: string) =>
      [R(`${t(label)} ${t("Qty")}`), R(`${t(label)} ${t("Rate")}`), R(`${t(label)} ${t("Value")}`, 1.6)];
    const stageCells = (qty: number, value: number) => [qtyText(qty), rateText(value, qty), money(value)];
    return { ...base,
      columns: [L(t("Product"), 4), ...stageCols("Opening"), ...stageCols("Inward"), ...stageCols("Outward"), ...stageCols("Closing")],
      rows: groupedSummary.flatMap((g) => [
        [g.group, "", "", "", "", "", "", "", "", "", "", "", ""],
        ...g.rows.map((r) => [pName(r.productId),
          ...stageCells(Number(r.openingQty), Number(r.openingValue)),
          ...stageCells(Number(r.inwardQty), Number(r.inwardValue)),
          ...stageCells(Number(r.outwardQty), Number(r.outwardValue)),
          ...stageCells(Number(r.closingQty), Number(r.closingValue))]),
        [t("Sub Total"), qtyText(g.sub.openingQty), "", money(g.sub.openingValue),
          qtyText(g.sub.inwardQty), "", money(g.sub.inwardValue),
          qtyText(g.sub.outwardQty), "", money(g.sub.outwardValue),
          qtyText(g.sub.closingQty), "", money(g.sub.closingValue)],
      ]),
      total: [t("Grand Total"), qtyText(summaryGrand.openingQty), "", money(summaryGrand.openingValue),
        qtyText(summaryGrand.inwardQty), "", money(summaryGrand.inwardValue),
        qtyText(summaryGrand.outwardQty), "", money(summaryGrand.outwardValue),
        qtyText(summaryGrand.closingQty), "", money(summaryGrand.closingValue)] };
  }

  async function downloadPdf() {
    setDownloading(true);
    try {
      const blob = await endpoints.stockTablePdf(view === "summary" ? buildPdf() : fitTable(buildPdf()), lang);
      const url = URL.createObjectURL(blob);
      const a = document.createElement("a");
      a.href = url;
      a.download = `stock-${kind.toLowerCase()}-${view === "custom" ? [...reportBy, ...figures].join("-") : view}-${today()}${lang === "bn" ? "-bn" : ""}.pdf`;
      a.click();
      URL.revokeObjectURL(url);
    } catch (e: any) { setSumErr(e.message); }
    finally { setDownloading(false); }
  }

  const tabs: { key: View; label: string }[] = [
    { key: "all",       label: t("All") },
    { key: "product",   label: t("By Product") },
    { key: "warehouse", label: t("By Warehouse") },
    { key: "supplier",  label: t("By Supplier") },
    { key: "custom",    label: t("Custom report") },
    { key: "summary",   label: t("Summary") },
  ];

  const filterBox = (label: string, opts: Option[], value: string, set: (v: string) => void) => (
    <div className="field">
      <label>{label}</label>
      <div className="flex items-center gap-1">
        <div className="flex-1 min-w-0"><SearchSelect enterNext={false} options={opts} value={value} onChange={set} placeholder={t("All")} /></div>
        {value && <button className="btn-ghost btn-sm" title={t("Clear")} onClick={() => set("")}>×</button>}
      </div>
    </div>
  );

  const empty = (cols: number) => pageItems.length === 0 && (
    <tr><td colSpan={cols} className="text-center" style={{ color: "var(--muted)" }}>
      {view === "summary" ? t("No stock movements in this period.") : anyFilter ? t("No matching stock.") : t("No stock yet.")}
    </td></tr>);

  return (
    <div>
      <PageHeader crumbs={["Inventory"]} title={t("Stock on hand")}
        subtitle={t("Live quantity and FIFO value per product and warehouse.")}
        actions={<button className="btn btn-print" onClick={downloadPdf} disabled={downloading || filtered.length === 0}>
          {downloading ? t("Generating…") : t("Download PDF")}</button>} />

      {/* filters: any one, or any combination */}
      <div className="card p-3 mb-3">
        <div className="flex flex-wrap items-center gap-1">
          {(["BOARD", "HARDWARE"] as const).map((k) => (
            <button key={k} type="button" aria-pressed={kind === k} className={kind === k ? "btn" : "btn-ghost"} onClick={() => switchKind(k)}>
              {t(k === "BOARD" ? "Board" : "Hardware")}</button>))}
          <span className="text-[13px] font-medium ml-4 mr-1">{t("Report fields")}</span>
          {[...GROUP_FIELDS.filter((f) => kind === "BOARD" || !f.boardOnly), ...FIGURES].map(({ key, label }) => {
            const on = shownFields.includes(key);
            return <button key={key} type="button" aria-pressed={on} className={on ? "btn btn-sm" : "btn-ghost btn-sm"}
              disabled={key === "products" && shownFields.includes("product")}
              onClick={() => toggleField(key)}>{on ? "✓ " : ""}{t(label)}</button>;
          })}
        </div>
        <div className="h-4 leading-4 text-[11px] muted mt-1 mb-3">{t("Pick any mix of fields. Fewer fields print in larger text.")}</div>
        <div className="form-grid cols-3">
          {filterBox(t("Product"), productOpts, fProduct, setFProduct)}
          {filterBox(t("Supplier"), supplierOpts, fSupplier, setFSupplier)}
          {filterBox(t("Warehouse"), warehouseOpts, fWarehouse, setFWarehouse)}
          {kind === "BOARD" && ATTRS.map(({ key, label }) => (
            <Fragment key={key}>{filterBox(t(label), attrOpts[key], fAttr[key], (v) => setFAttr((f) => ({ ...f, [key]: v })))}</Fragment>))}
          {view === "summary" && <>
            <div className="field"><label>{t("From")}</label>
              <DateInput className="inp" value={sumFrom} onChange={(e) => setSumFrom(e.target.value)} /></div>
            <div className="field"><label>{t("To")}</label>
              <DateInput className="inp" value={sumTo} onChange={(e) => setSumTo(e.target.value)} /></div>
          </>}
        </div>
        <div className="h-4 leading-4 text-[11px] mt-1" style={{ color: sumErr ? "var(--role-danger)" : "var(--muted)" }}>
          {sumErr ?? `${filtered.length} ${t("rows")} · ${t("Qty")} ${qtyText(totals.qty)} · ${t("Value (cost)")} ${money(view === "summary" ? totals.closingValue : totals.value)}`}
        </div>
      </div>

      {/* toolbar: tabs + quick search */}
      <div className="flex flex-wrap items-center justify-between gap-3 mb-3">
        <div className="flex flex-wrap gap-1">
          {tabs.map((tb) => (
            <button key={tb.key} onClick={() => setView(tb.key)}
              className={`filter-btn ${({ all: "tone-all", product: "tone-info", warehouse: "tone-teal", supplier: "tone-warn", custom: "tone-all", summary: "tone-ok" } as const)[tb.key]}${view === tb.key ? " on" : ""}`}>{tb.label}</button>
          ))}
        </div>
        <div className="flex items-center gap-2">
          {anyPick && <button className="btn-ghost btn-sm whitespace-nowrap"
            onClick={() => { setFProduct(""); setFSupplier(""); setFWarehouse(""); setFAttr(NO_ATTRS); }}>{t("Clear filters")}</button>}
          <input className="inp max-w-xs" placeholder={t("Search…")} value={search} onChange={(e) => setSearch(e.target.value)} />
        </div>
      </div>

      <div className="card table-wrap">
        {view === "all" && (
          <table className="tbl tbl-striped">
            <thead><tr><th>{t("Product")}</th><th>{t("Supplier")}</th><th>{t("Warehouse")}</th>
              <th className="num">{t("Qty")}</th><th className="num">{t("Value (cost)")}</th></tr></thead>
            <tbody>
              {empty(5)}
              {(pageItems as DetailStockRow[]).map((r, i) => (
                <tr key={i}>
                  <td>{pName(r.productId)}</td><td>{sName(r.supplierId)}</td><td>{wName(r.warehouseId)}</td>
                  <td className="num">{qtyText(Number(r.qty))}</td><td className="num">{money(Number(r.value))}</td>
                </tr>
              ))}
            </tbody>
            {filtered.length > 0 && <tfoot><tr>
              <td colSpan={3} className="text-right font-semibold">{totalLabel}</td>
              <td className="num font-semibold">{qtyText(totals.qty)}</td><td className="num font-semibold">{money(totals.value)}</td>
            </tr></tfoot>}
          </table>
        )}

        {view === "product" && (
          <table className="tbl tbl-striped">
            <thead><tr>
              <th>{t("Product")}</th>
              <th className="num">{t("On hand")}</th>
              {companyWide && <>
                <th className="num" title={t("Sold but not yet picked up by the customer")}>{t("Committed")}</th>
                <th className="num" title={t("On hand minus committed")}>{t("Available")}</th>
                <th className="num" title={t("Still due from suppliers on open purchase orders")}>{t("On order")}</th>
              </>}
              <th className="num">{t("Value (cost)")}</th>
            </tr></thead>
            <tbody>
              {empty(companyWide ? 6 : 3)}
              {(pageItems as ProductRow[]).map((r, i) => (
                <tr key={i}>
                  <td>{pName(r.productId)}</td>
                  <td className="num">{qtyText(r.onHand)}</td>
                  {companyWide && <>
                    <td className="num">{r.committed ? qtyText(r.committed) : ""}</td>
                    <td className="num" style={(r.available ?? 0) < 0 ? { color: "var(--role-danger)", fontWeight: 600 } : undefined}>
                      {qtyText(r.available ?? 0)}</td>
                    <td className="num">{r.onOrder ? qtyText(r.onOrder) : ""}</td>
                  </>}
                  <td className="num">{money(r.value)}</td>
                </tr>
              ))}
            </tbody>
            {filtered.length > 0 && <tfoot><tr>
              <td className="text-right font-semibold">{totalLabel}</td>
              <td className="num font-semibold">{qtyText(totals.qty)}</td>
              {companyWide && <td colSpan={3} />}
              <td className="num font-semibold">{money(totals.value)}</td>
            </tr></tfoot>}
          </table>
        )}

        {view === "warehouse" && (
          <table className="tbl tbl-striped">
            <thead><tr><th>{t("Warehouse")}</th><th className="num">{t("Total Qty")}</th><th className="num">{t("Total Value (cost)")}</th></tr></thead>
            <tbody>
              {empty(3)}
              {(pageItems as WarehouseRow[]).map((r, i) => (
                <tr key={i}>
                  <td>{wName(r.warehouseId)}</td>
                  <td className="num">{qtyText(r.qty)}</td><td className="num">{money(r.value)}</td>
                </tr>
              ))}
            </tbody>
            {filtered.length > 0 && <tfoot><tr>
              <td className="text-right font-semibold">{totalLabel}</td>
              <td className="num font-semibold">{qtyText(totals.qty)}</td><td className="num font-semibold">{money(totals.value)}</td>
            </tr></tfoot>}
          </table>
        )}

        {view === "supplier" && (
          <table className="tbl tbl-striped">
            <thead><tr><th>{t("Supplier")}</th><th>{t("Product")}</th><th className="num">{t("Qty")}</th><th className="num">{t("Value (cost)")}</th></tr></thead>
            <tbody>
              {empty(4)}
              {(pageItems as SupplierRow[]).map((r, i) => (
                <tr key={i}>
                  <td>{sName(r.supplierId)}</td><td>{pName(r.productId)}</td>
                  <td className="num">{qtyText(r.qty)}</td><td className="num">{money(r.value)}</td>
                </tr>
              ))}
            </tbody>
            {filtered.length > 0 && <tfoot><tr>
              <td colSpan={2} className="text-right font-semibold">{totalLabel}</td>
              <td className="num font-semibold">{qtyText(totals.qty)}</td><td className="num font-semibold">{money(totals.value)}</td>
            </tr></tfoot>}
          </table>
        )}

        {view === "custom" && (
          <table className="tbl tbl-striped">
            <thead><tr>{reportBy.map((f) => <th key={f}>{fieldLabel(f)}</th>)}
              {figures.map((f) => <th key={f} className="num">{fieldLabel(f)}</th>)}</tr></thead>
            <tbody>
              {empty(reportBy.length + figures.length)}
              {(pageItems as CustomRow[]).map((r, i) => (
                <tr key={i}>
                  {r.labels.map((x, j) => <td key={j}>{x}</td>)}
                  {figures.map((f) => <td key={f} className="num">{figureText(r, f)}</td>)}
                </tr>
              ))}
            </tbody>
            {filtered.length > 0 && figures.some((f) => f !== "products") && <tfoot><tr>
              <td colSpan={reportBy.length} className="text-right font-semibold">{totalLabel}</td>
              {figures.map((f) => <td key={f} className="num font-semibold">{figureTotal(f)}</td>)}
            </tr></tfoot>}
          </table>
        )}

        {view === "summary" && (
          <table className="tbl tbl-striped">
            <thead>
              <tr>
                <th rowSpan={2}>{t("Product")}</th>
                <th colSpan={3} className="text-center">{t("Opening")}</th>
                <th colSpan={3} className="text-center">{t("Inward")}</th>
                <th colSpan={3} className="text-center">{t("Outward")}</th>
                <th colSpan={3} className="text-center">{t("Closing")}</th>
              </tr>
              <tr>
                {["Qty", "Rate", "Value", "Qty", "Rate", "Value", "Qty", "Rate", "Value", "Qty", "Rate", "Value"].map((h, i) =>
                  <th key={i} className="num">{t(h)}</th>)}
              </tr>
            </thead>
            <tbody>
              {groupedSummary.length === 0 && (
                <tr><td colSpan={13} className="text-center" style={{ color: "var(--muted)" }}>
                  {t("No stock movements in this period.")}</td></tr>
              )}
              {groupedSummary.map((g) => (
                <Fragment key={g.group}>
                  <tr><td colSpan={13} className="bg-brand-soft text-brand font-semibold">{g.group}</td></tr>
                  {g.rows.map((r, i) => (
                    <tr key={i}>
                      <td>{pName(r.productId)}</td>
                      <td className="num">{qtyText(Number(r.openingQty))}</td>
                      <td className="num">{rateText(Number(r.openingValue), Number(r.openingQty))}</td>
                      <td className="num">{money(Number(r.openingValue))}</td>
                      <td className="num">{qtyText(Number(r.inwardQty))}</td>
                      <td className="num">{rateText(Number(r.inwardValue), Number(r.inwardQty))}</td>
                      <td className="num">{money(Number(r.inwardValue))}</td>
                      <td className="num">{qtyText(Number(r.outwardQty))}</td>
                      <td className="num">{rateText(Number(r.outwardValue), Number(r.outwardQty))}</td>
                      <td className="num">{money(Number(r.outwardValue))}</td>
                      <td className="num">{qtyText(Number(r.closingQty))}</td>
                      <td className="num">{rateText(Number(r.closingValue), Number(r.closingQty))}</td>
                      <td className="num">{money(Number(r.closingValue))}</td>
                    </tr>
                  ))}
                  <tr className="font-semibold">
                    <td>{t("Sub Total")}</td>
                    <td className="num">{qtyText(g.sub.openingQty)}</td><td className="num" /><td className="num">{money(g.sub.openingValue)}</td>
                    <td className="num">{qtyText(g.sub.inwardQty)}</td><td className="num" /><td className="num">{money(g.sub.inwardValue)}</td>
                    <td className="num">{qtyText(g.sub.outwardQty)}</td><td className="num" /><td className="num">{money(g.sub.outwardValue)}</td>
                    <td className="num">{qtyText(g.sub.closingQty)}</td><td className="num" /><td className="num">{money(g.sub.closingValue)}</td>
                  </tr>
                </Fragment>
              ))}
            </tbody>
            {groupedSummary.length > 0 && <tfoot><tr className="font-semibold">
              <td>{t("Grand Total")}</td>
              <td className="num">{qtyText(summaryGrand.openingQty)}</td><td className="num" /><td className="num">{money(summaryGrand.openingValue)}</td>
              <td className="num">{qtyText(summaryGrand.inwardQty)}</td><td className="num" /><td className="num">{money(summaryGrand.inwardValue)}</td>
              <td className="num">{qtyText(summaryGrand.outwardQty)}</td><td className="num" /><td className="num">{money(summaryGrand.outwardValue)}</td>
              <td className="num">{qtyText(summaryGrand.closingQty)}</td><td className="num" /><td className="num">{money(summaryGrand.closingValue)}</td>
            </tr></tfoot>}
          </table>
        )}
      </div>

      {totalPages > 1 && view !== "summary" && (
        <div className="flex items-center justify-between mt-4 text-sm" style={{ color: "var(--muted)" }}>
          <span>{filtered.length} {t("rows")} · {t("page")} {page} {t("of")} {totalPages}</span>
          <div className="flex gap-2">
            <button className="btn-ghost btn-sm" onClick={() => setPage((p) => Math.max(1, p - 1))} disabled={page === 1}>← {t("Prev")}</button>
            <button className="btn-ghost btn-sm" onClick={() => setPage((p) => Math.min(totalPages, p + 1))} disabled={page === totalPages}>{t("Next")} →</button>
          </div>
        </div>
      )}
    </div>
  );
}
