"use client";
import { useEffect, useMemo, useState } from "react";
import { X } from "lucide-react";
import DateInput from "@/components/DateInput";
import PageHeader from "@/components/PageHeader";
import TopMessage from "@/components/TopMessage";
import Select from "@/components/Select";
import SearchSelect, { type Option } from "@/components/SearchSelect";
import { savePdf } from "@/components/reports/ReportKit";
import { endpoints, fmtDate, type LocationQty, type Product, type ProductGroup, type Warehouse } from "@/lib/api";
import { today } from "@/lib/fmt";
import { downloadXlsx } from "@/lib/xlsx";
import { useI18n } from "@/lib/i18n";
import { CATEGORIES } from "@/lib/productForm";
import IconButton from "@/components/IconButton";

export type MultiLocationMode = "item" | "group" | "category";

const TITLES: Record<MultiLocationMode, string> = {
  item: "Item wise stock (multi-location)",
  group: "Group wise stock (multi-location)",
  category: "Category wise stock (multi-location)",
};

type Line = { key: string; name: string; level: 0 | 1 | 2; qty: Record<string, number>; total: number };

/** Stock per warehouse as columns, rows as Total -> group (or category) -> item, at the end of a day.
 *  Item wise: the items you pick. Group wise: one product group or all. Category wise: one category or all. */
export default function MultiLocation({ mode }: { mode: MultiLocationMode }) {
  const { t, lang, dn } = useI18n();
  const bn = lang === "bn";
  const [asOf, setAsOf] = useState(today());
  const [rows, setRows] = useState<LocationQty[] | null>(null);
  const [products, setProducts] = useState<Product[]>([]);
  const [warehouses, setWarehouses] = useState<Warehouse[]>([]);
  const [groups, setGroups] = useState<ProductGroup[]>([]);
  const [picked, setPicked] = useState<string[]>([]);      // item wise: chosen products
  const [groupId, setGroupId] = useState("");                // group wise: "" = all groups
  const [category, setCategory] = useState("");              // category wise: "" = all categories
  const [kind, setKind] = useState<"BOARD" | "HARDWARE">("BOARD");   // Board / Hardware filter
  const [warehouseId, setWarehouseId] = useState("");       // "" = All warehouses
  const [usedOnly, setUsedOnly] = useState(true);            // only warehouses that hold some of these items
  const [err, setErr] = useState("");

  useEffect(() => {
    Promise.all([endpoints.products(), endpoints.warehouses(), endpoints.productGroups()])
      .then(([p, w, g]) => { setProducts(p); setWarehouses(w); setGroups(g); })
      .catch((e) => setErr(e.message));
  }, []);
  useEffect(() => {
    if (!asOf) return;
    let stop = false;
    setRows(null);
    endpoints.multiLocation(asOf).then((r) => { if (!stop) setRows(r); }).catch((e) => { if (!stop) setErr(e.message); });
    return () => { stop = true; };
  }, [asOf]);

  const digits = (s: string) => (bn ? s.replace(/[0-9]/g, (d) => "০১২৩৪৫৬৭৮৯"[Number(d)]) : s);
  const qtyText = (n: number) => digits(Number(n).toLocaleString("en-IN", { maximumFractionDigits: 2 }));
  const pName = (p: Product) => dn({ name: p.fullName || p.name, nameBn: p.nameBn });
  const whName = (w: Warehouse) => dn(w);

  const productOpts: Option[] = useMemo(() => products
    .filter((p) => p.type === kind && !picked.includes(p.id))
    .map((p) => ({ value: p.id, label: pName(p), sublabel: p.sku, keywords: `${p.fullName ?? ""} ${p.name} ${p.nameBn ?? ""} ${p.sku}` })),
  // eslint-disable-next-line react-hooks/exhaustive-deps
  [products, picked, kind, lang]);

  const report = useMemo(() => {
    if (!rows) return null;
    const stock = new Map<string, Record<string, number>>();
    rows.forEach((r) => {
      const m = stock.get(r.productId) ?? {};
      m[r.warehouseId] = (m[r.warehouseId] ?? 0) + Number(r.qty);
      stock.set(r.productId, m);
    });
    const inScope = (id: string) => (warehouseId ? !!stock.get(id)?.[warehouseId] : stock.has(id));
    // item wise with nothing picked = all items in stock
    const list = products.filter((p) => p.type === kind && (
      mode === "item" ? (picked.length ? picked.includes(p.id) : inScope(p.id))
        : inScope(p.id) && (mode === "group" ? !groupId || p.productGroupId === groupId : !category || p.category === category)));
    const headOf = (p: Product) => mode === "category"
      ? (p.category ? t(p.category) : t("No category"))
      : (groups.find((g) => g.id === p.productGroupId)?.name ?? t("No group"));
    const byHead = new Map<string, Product[]>();
    list.forEach((p) => { const h = headOf(p); byHead.set(h, [...(byHead.get(h) ?? []), p]); });

    const used = warehouses.filter((w) => (warehouseId ? w.id === warehouseId : !usedOnly || list.some((p) => stock.get(p.id)?.[w.id])))
      .sort((a, b) => whName(a).localeCompare(whName(b)));
    const line = (key: string, name: string, level: Line["level"], qty: Record<string, number>): Line =>
      ({ key, name, level, qty, total: used.reduce((s, w) => s + (qty[w.id] ?? 0), 0) });
    const sum = (ps: Product[]) => {
      const q: Record<string, number> = {};
      ps.forEach((p) => Object.entries(stock.get(p.id) ?? {}).forEach(([w, n]) => { q[w] = (q[w] ?? 0) + n; }));
      return q;
    };
    const lines: Line[] = [line("total", t("Total"), 0, sum(list))];
    [...byHead.entries()].sort(([a], [b]) => a.localeCompare(b)).forEach(([h, ps]) => {
      lines.push(line(`h:${h}`, h, 1, sum(ps)));
      ps.sort((a, b) => pName(a).localeCompare(pName(b)))
        .forEach((p) => lines.push(line(p.id, pName(p), 2, stock.get(p.id) ?? {})));
    });
    return { lines, used, items: list.length };
  // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [rows, products, warehouses, groups, mode, picked, groupId, category, usedOnly, warehouseId, kind, lang]);

  const title = t(TITLES[mode]);
  const whText = `${t("Warehouse")}: ${warehouseId ? dn(warehouses.find((w) => w.id === warehouseId)) : t("All warehouses")}`;
  const kindText = `${whText}  ·  ${kind === "BOARD" ? t("Board") : t("Hardware")}`;
  const filterText = mode === "item" ? `${kindText}: ${picked.length ? `${picked.length} ${t("Items")}` : t("All items")}` : mode === "group" ? `${kindText}  ·  ${t("Product Group")}: ${groupId ? groups.find((g) => g.id === groupId)?.name ?? "" : t("All")}`
    : `${kindText}  ·  ${t("Category")}: ${category ? t(category) : t("All")}`;
  const file = () => `${TITLES[mode].split(" (")[0].replace(/\s+/g, "-").toLowerCase()}-${asOf}${bn ? "-bn" : ""}`;
  const ready = !!report && report.items > 0;

  function downloadPdf() {
    if (!report) return;
    savePdf(() => endpoints.stockTablePdf({
      title,
      subtitle: [`${t("As of")} ${digits(fmtDate(asOf))}`, filterText].filter(Boolean).join("  ·  "),
      columns: [{ label: t("Item"), align: "L", weight: 6 },
        ...report.used.map((w) => ({ label: whName(w), align: "C" as const, weight: 1.6 })),
        { label: t("Total"), align: "R", weight: 1.6 }],
      // indent shows Total -> group -> item
      rows: report.lines.map((l) => ["   ".repeat(l.level) + l.name, ...report.used.map((w) => qtyText(l.qty[w.id] ?? 0)), qtyText(l.total)]),
      boldRows: report.lines.flatMap((l, i) => (l.level < 2 ? [i] : [])),
      fontSize: report.used.length > 6 ? 7.5 : 8.5,
    }, bn ? "bn" : "en"), `${file()}.pdf`, setErr);
  }
  function downloadExcel() {
    if (!report) return;
    downloadXlsx(`${file()}.xlsx`, [
      { cells: [title], bold: true },
      [`${t("As of")} ${digits(fmtDate(asOf))}`],
      ...(filterText ? [[filterText]] : []),
      [],
      { cells: [t("Item"), ...report.used.map(whName), t("Total")], bold: true },
      ...report.lines.map((l) => ({ bold: l.level < 2,
        cells: ["    ".repeat(l.level) + l.name, ...report.used.map((w) => (bn ? qtyText(l.qty[w.id] ?? 0) : l.qty[w.id] ?? 0)), bn ? qtyText(l.total) : l.total] })),
    ], t("Stock"));
  }

  return (
    <div>
      <PageHeader crumbs={["Inventory", "Reports"]} title={title}
        subtitle={t("Quantity in each warehouse at the end of the day, item by item.")}
        actions={<>
          <IconButton kind="pdf" title={t("Download PDF")} disabled={!ready} onClick={downloadPdf} />
          <IconButton kind="excel" title={t("Download Excel")} disabled={!ready} onClick={downloadExcel} />
        </>} />
      <div className="flex flex-wrap items-end gap-3 mb-3">
        <div className="flex gap-1 pb-0.5" role="group" aria-label={t("Board / Hardware")}>
          {(["BOARD", "HARDWARE"] as const).map((k) => (
            <button key={k} type="button" aria-pressed={kind === k} className={kind === k ? "btn" : "btn-ghost"}
              onClick={() => { setKind(k); setPicked([]); }}>{k === "BOARD" ? t("Board") : t("Hardware")}</button>
          ))}
        </div>
        <div className="field" style={{ width: 170 }}><label>{t("As of")}</label>
          <DateInput className="inp" value={asOf} onChange={(e) => setAsOf(e.target.value)} /></div>
        {mode === "item" && (
          <div className="field" style={{ width: 380 }}><label>{t("Items")} ({picked.length ? picked.length : t("All items")})</label>
            <SearchSelect options={productOpts} value="" onChange={(v) => v && setPicked((ps) => [...ps, v])} placeholder={t("Search…")} /></div>
        )}
        {mode === "group" && (
          <div className="field" style={{ width: 260 }}><label>{t("Product Group")}</label>
            <Select className="inp" value={groupId} onChange={(e) => setGroupId(e.target.value)}>
              <option value="">{t("All")}</option>
              {[...groups].sort((a, b) => a.name.localeCompare(b.name)).map((g) => <option key={g.id} value={g.id}>{g.name}</option>)}
            </Select></div>
        )}
        {mode === "category" && (
          <div className="field" style={{ width: 220 }}><label>{t("Category")}</label>
            <Select className="inp" value={category} onChange={(e) => setCategory(e.target.value)}>
              <option value="">{t("All")}</option>
              {CATEGORIES.map((c) => <option key={c} value={c}>{t(c)}</option>)}
            </Select></div>
        )}
        <div className="field" style={{ width: 230 }}><label>{t("Warehouse")}</label>
          <Select className="inp" value={warehouseId} onChange={(e) => setWarehouseId(e.target.value)}>
            <option value="">{t("All warehouses")}</option>
            {[...warehouses].sort((a, b) => whName(a).localeCompare(whName(b))).map((w) => <option key={w.id} value={w.id}>{whName(w)}</option>)}
          </Select></div>
        {!warehouseId && <label className="flex items-center gap-2 text-[13px] pb-1.5">
          <input type="checkbox" checked={usedOnly} onChange={(e) => setUsedOnly(e.target.checked)} />
          {t("Only warehouses with stock")}
        </label>}
      </div>
      {mode === "item" && picked.length > 0 && (
        <div className="flex flex-wrap gap-2 mb-3">
          {picked.map((id) => {
            const p = products.find((x) => x.id === id);
            return (
              <span key={id} className="chip inline-flex items-center gap-1">{p ? pName(p) : id}
                <button type="button" aria-label={t("Remove")} onClick={() => setPicked((ps) => ps.filter((x) => x !== id))}><X size={12} /></button>
              </span>
            );
          })}
          <button type="button" className="btn-ghost btn-sm" onClick={() => setPicked([])}>{t("Clear")}</button>
        </div>
      )}
      <TopMessage err={err} />
      {!report && !err && <p className="muted">{t("Loading…")}</p>}
      {report && report.items === 0 && (
        <p className="muted">{t("No stock for this choice.")}</p>
      )}
      {ready && (
        <div className="card table-wrap">
          <table className="tbl">
            <thead><tr>
              <th>{t("Item")}</th>
              {report.used.map((w) => <th key={w.id} className="text-center" style={{ whiteSpace: "normal", minWidth: 90 }}>{whName(w)}</th>)}
              <th className="text-right">{t("Total")}</th>
            </tr></thead>
            <tbody>
              {report.lines.map((l) => (
                <tr key={l.key} style={l.level === 0 ? { background: "var(--inp-fill)" } : undefined}>
                  <td style={{ paddingLeft: 12 + l.level * 20 }} className={l.level < 2 ? "font-semibold" : undefined}>{l.name}</td>
                  {report.used.map((w) => {
                    const n = l.qty[w.id] ?? 0;
                    return <td key={w.id} className={`num ${l.level < 2 ? "font-semibold" : ""}`} style={{ textAlign: "center", ...(n < 0 ? { color: "var(--role-danger)" } : {}) }}>{qtyText(n)}</td>;
                  })}
                  <td className="num font-semibold" style={l.total < 0 ? { color: "var(--role-danger)" } : undefined}>{qtyText(l.total)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </div>
  );
}
