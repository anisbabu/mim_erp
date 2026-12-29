"use client";
import { useEffect, useMemo, useState } from "react";
import Link from "next/link";
import PageHeader from "@/components/PageHeader";
import SearchSelect, { type Option } from "@/components/SearchSelect";
import TopMessage, { type Msg } from "@/components/TopMessage";
import { endpoints, type Product, type Supplier } from "@/lib/api";
import { useI18n } from "@/lib/i18n";
import { fmtMoney } from "@/lib/fmt";

const NONE = "-";   // "no category" / "no thickness" as a choice of its own
/** For sorting a list: "None" goes last. */
const noneLast = (a: string, b: string) => Number(a === NONE) - Number(b === NONE);
const catOf = (p: Product) => p.category || NONE;
const thickOf = (p: Product) => p.edgingSize || p.thicknessLabel || (p.thicknessMm != null ? String(Number(p.thicknessMm)) : NONE);
const noPrice = (p: Product) => p.priceLower == null && p.priceUpper == null;
const isAt = (p: Product, price: number) => !noPrice(p) && Number(p.priceLower) === price && Number(p.priceUpper) === price;

/**
 * One selling price and/or list price for many products (same board in every colour). Category and thickness are required.
 * With a supplier chosen, the same board of other suppliers is taken too when its price is the same or similar.
 */
export default function BulkPricePage() {
  const { t, dn, dnBoth, lang } = useI18n();
  const [products, setProducts] = useState<Product[]>([]);
  const [suppliers, setSuppliers] = useState<Supplier[]>([]);
  const [supplierId, setSupplierId] = useState("");
  const [category, setCategory] = useState("");
  const [thickness, setThickness] = useState("");
  const [price, setPrice] = useState("");
  const [listPrice, setListPrice] = useState("");
  const [oldPrice, setOldPrice] = useState("");
  const [near, setNear] = useState("5");   // "similar" = within this many percent
  const [hand, setHand] = useState<Map<string, boolean>>(new Map());   // ticks set by hand; they win over the rule
  const [confirming, setConfirming] = useState(false);
  const [busy, setBusy] = useState(false);
  const [msg, setMsg] = useState<Msg>(null);

  const load = () => endpoints.products().then((r) => setProducts(r.filter((p) => p.active !== false)))
    .catch((e) => setMsg({ kind: "err", text: t(e.message) }));
  useEffect(() => { load(); endpoints.suppliers().then(setSuppliers).catch((e) => setMsg({ kind: "err", text: t(e.message) })); }, []); // eslint-disable-line react-hooks/exhaustive-deps

  // each list offers only what exists for the choices before it
  const ofSupplier = useMemo(() => products.filter((p) => !supplierId || p.supplierId === supplierId), [products, supplierId]);
  const ofCategory = useMemo(() => ofSupplier.filter((p) => category && catOf(p) === category), [ofSupplier, category]);
  // the same board of every supplier: similar prices are looked for in the other suppliers too
  const ofThickness = useMemo(() => products.filter((p) => category && thickness && catOf(p) === category && thickOf(p) === thickness), [products, category, thickness]);

  const supplierOpts: Option[] = useMemo(() => {
    const used = new Set(products.map((p) => p.supplierId));
    return [{ value: "", label: t("All suppliers") }, ...suppliers.filter((s) => used.has(s.id)).map((s) => ({ value: s.id, label: dn(s), sublabel: s.code, keywords: dnBoth(s) }))
      .sort((a, b) => a.label.localeCompare(b.label))];
  }, [products, suppliers, t, dn, dnBoth]);
  const count = (list: Product[], key: (p: Product) => string) => {
    const m = new Map<string, number>();
    list.forEach((p) => m.set(key(p), (m.get(key(p)) ?? 0) + 1));
    return Array.from(m);
  };
  const categoryOpts: Option[] = useMemo(() => count(ofSupplier, catOf).sort((a, b) => noneLast(a[0], b[0]) || a[0].localeCompare(b[0]))
    .map(([c, n]) => ({ value: c, label: c === NONE ? t("None") : t(c), sublabel: `${n} ${t("products")}`, keywords: c })), [ofSupplier, t]);
  const thicknessOpts: Option[] = useMemo(() => count(ofCategory, thickOf)
    .sort((a, b) => noneLast(a[0], b[0]) || a[0].localeCompare(b[0], undefined, { numeric: true }))
    .map(([v, n]) => ({ value: v, label: v === NONE ? t("None") : v, sublabel: `${n} ${t("products")}` })), [ofCategory, t]);

  // "same or similar" is measured against the old price, or against the new one while no old price is typed
  const base = Number(oldPrice === "" ? price : oldPrice);
  const spread = Math.max(0, Number(near) || 0) / 100;
  const similar = (p: Product) => !noPrice(p) && base > 0
    && [p.priceLower, p.priceUpper].every((v) => v != null && Math.abs(Number(v) - base) <= base * spread + 0.001);
  const other = (p: Product) => supplierId !== "" && p.supplierId !== supplierId;
  // without a real category and thickness, products of other suppliers are not the same board
  const comparable = category !== NONE && thickness !== NONE;
  // only a list price typed: with no old price to compare, the supplier's products without a list price are taken
  const listOnly = price === "" && listPrice !== "";
  /** Ticked by the rule. Damaged goods sell lower, so they are only ever ticked by hand. */
  const auto = (p: Product) => {
    if (p.damage) return false;
    if (supplierId === "" || other(p)) return comparable && similar(p);
    return oldPrice === "" && (listOnly ? p.listPrice == null : noPrice(p)) ? true : similar(p);
  };
  // of other suppliers: the matching ones, and those without a price (not ticked, there is no price to compare)
  const rows = ofThickness.filter((p) => !other(p) || auto(p) || hand.has(p.id) || (comparable && noPrice(p) && !p.damage));
  // products without a price at the bottom; above and below that line: ticked ones first, the chosen supplier before others.
  // The order follows the rule, so a row does not jump when ticked by hand
  const place = (p: Product) => (noPrice(p) ? 4 : 0) + (auto(p) ? 0 : 2) + (other(p) ? 1 : 0);
  const shown = [...rows].sort((a, b) => place(a) - place(b));
  useEffect(() => { setHand(new Map()); }, [supplierId, category, thickness, oldPrice]);
  useEffect(() => { setConfirming(false); }, [hand, supplierId, category, thickness, price, listPrice, oldPrice, near]);

  const isTicked = (p: Product) => hand.get(p.id) ?? auto(p);
  const chosen = rows.filter(isTicked);
  const newPrice = price === "" ? null : Number(price);   // null = leave as it is
  const newList = listPrice === "" ? null : Number(listPrice);
  const differs = (p: Product) => (newPrice != null && !noPrice(p) && !isAt(p, newPrice))
    || (newList != null && p.listPrice != null && Number(p.listPrice) !== newList);
  const replaced = chosen.filter(differs).length;
  const fromOthers = chosen.filter(other).length;
  const supplierById = useMemo(() => new Map(suppliers.map((s) => [s.id, s])), [suppliers]);

  /** Category and thickness stay when the new supplier has them too. */
  function pickSupplier(v: string) {
    const has = (f: (p: Product) => boolean) => products.some((p) => (!v || p.supplierId === v) && f(p));
    setSupplierId(v);
    if (!has((p) => catOf(p) === category)) { setCategory(""); setThickness(""); }
    else if (!has((p) => catOf(p) === category && thickOf(p) === thickness)) setThickness("");
  }
  function toggle(p: Product) {
    setHand((old) => new Map(old).set(p.id, !isTicked(p)));
  }
  function ask() {
    setMsg(null);
    if (newPrice == null && newList == null) { setMsg({ kind: "err", text: t("Enter a new selling price or list price.") }); return; }
    if ([newPrice, newList].some((v) => v != null && !(v > 0))) { setMsg({ kind: "err", text: t("Price must be above 0") }); return; }
    if (!chosen.length) { setMsg({ kind: "err", text: t("Tick at least one product.") }); return; }
    setConfirming(true);
  }
  async function save() {
    setBusy(true); setMsg(null);
    try {
      const r = await endpoints.bulkPrice(newPrice, newList, chosen.map((p) => ({ id: p.id, oldLower: p.priceLower ?? null, oldUpper: p.priceUpper ?? null, oldList: p.listPrice ?? null })));
      setMsg({ kind: "ok", text: `${r.updated} ${t("products updated.")}` });
      setPrice(""); setListPrice(""); setOldPrice(""); setHand(new Map());
    } catch (e: any) { setMsg({ kind: "err", text: t(e.message) }); }
    setConfirming(false);
    await load();   // after a refusal too: shows the prices as they are now
    setBusy(false);
  }

  const priceText = (p: Product) => noPrice(p) ? t("No price")
    : Number(p.priceLower) === Number(p.priceUpper) ? fmtMoney(p.priceLower) : `${fmtMoney(p.priceLower)} – ${fmtMoney(p.priceUpper)}`;
  const hint = "h-4 leading-4 mt-1 text-[11px] muted";

  return (
    <div>
      <PageHeader crumbs={["Products"]} title={t("Set price for many")}
        subtitle={t("Choose category and thickness, then type one price for all colours.")}
        actions={<Link className="btn-ghost" href="/master/products">{t("← Back")}</Link>} />
      <TopMessage msg={msg} />

      <div className="card p-5 mb-4">
        <div className="form-grid cols-3">
          <div className="field"><label>{t("Supplier")}</label>
            <SearchSelect under autoFocus options={supplierOpts} value={supplierId} placeholder={t("All suppliers")}
              onChange={pickSupplier} /></div>
          <div className="field"><label>{t("Category")} <span className="req">*</span></label>
            <SearchSelect under required options={categoryOpts} value={category} placeholder={t("Select…")}
              onChange={(v) => { setCategory(v); setThickness(""); }} /></div>
          <div className="field"><label>{t("Thickness")} <span className="req">*</span></label>
            <SearchSelect under required options={thicknessOpts} value={thickness} disabled={!category} placeholder={t("Select…")}
              onChange={setThickness} /></div>
          <div className="field"><label htmlFor="new-price">{t("New selling price")}</label>
            <input id="new-price" className="inp num" type="number" min={0} step="0.01" value={price} onChange={(e) => setPrice(e.target.value)} />
            <div className={hint}>{t("Low and high price both become this")}</div></div>
          <div className="field"><label htmlFor="new-list-price">{t("New list price")}</label>
            <input id="new-list-price" className="inp num" type="number" min={0} step="0.01" value={listPrice} onChange={(e) => setListPrice(e.target.value)} />
            <div className={hint}>{t("A price left empty is not changed")}</div></div>
          <div className="field"><label htmlFor="old-price">{t("Old selling price")}</label>
            <input id="old-price" className="inp num" type="number" min={0} step="0.01" value={oldPrice} onChange={(e) => setOldPrice(e.target.value)} />
            <div className={hint}>{oldPrice !== "" ? t("Products at this price or similar are ticked")
              : listOnly ? (supplierId ? t("Empty: this supplier's products with no list price are ticked") : t("Empty: tick the products by hand"))
              : supplierId ? t("Empty: this supplier's products with no price are ticked") : t("Empty: the new price is compared")}</div></div>
          <div className="field"><label htmlFor="near">{t("Similar price within %")}</label>
            <input id="near" className="inp num" type="number" min={0} max={100} step="1" value={near} onChange={(e) => setNear(e.target.value)} />
            <div className={hint}>{t("0 = same price only")}</div></div>
        </div>
      </div>

      {!thickness ? <div className="note">{t("Choose category and thickness to see the products.")}</div> : (<>
        <div className="mb-3 flex items-center gap-3 flex-wrap">
          {confirming ? (<>
            <div className="note font-semibold">
              {t("New price for ticked products:")} {newPrice != null && <>{t("Selling price")} {fmtMoney(newPrice)} · </>}
              {newList != null && <>{t("List price")} {fmtMoney(newList)} · </>}{chosen.length} {t("products")}
              {fromOthers > 0 && <> · {fromOthers} {t("from other suppliers")}</>}
              {replaced > 0 && <> · {replaced} {t("already priced differently, will be replaced")}</>}
            </div>
            <button className="btn" disabled={busy} autoFocus onClick={save}>{t("Yes, update")}</button>
            <button className="btn-ghost" disabled={busy} onClick={() => setConfirming(false)}>{t("Cancel")}</button>
          </>) : (<>
            <button className="btn" disabled={busy} onClick={ask}>{t("Update")} {chosen.length} {t("products")}</button>
            <span className="chip">{chosen.length} / {rows.length} {t("ticked")}</span>
            {fromOthers > 0 && <span className="chip">{fromOthers} {t("from other suppliers")}</span>}
          </>)}
        </div>

        <div className="card table-wrap">
          <table className="tbl">
            <thead><tr>
              <th style={{ width: 44 }}><input type="checkbox" aria-label={t("Tick all")} title={t("Tick all")}
                checked={rows.length > 0 && chosen.length === rows.length}
                onChange={(e) => setHand(new Map(rows.map((p) => [p.id, e.target.checked])))} /></th>
              <th>{t("Name")}</th><th>{t("Supplier")}</th><th>{t("Color")}</th><th>{t("Side")}</th><th className="num">{t("Selling price now")}</th><th className="num">{t("List price now")}</th>
            </tr></thead>
            <tbody>
              {shown.map((p) => (
                <tr key={p.id} className="cursor-pointer" onClick={() => toggle(p)}>
                  <td><input type="checkbox" checked={isTicked(p)} aria-label={p.fullName || p.name}
                    onClick={(e) => e.stopPropagation()} onChange={() => toggle(p)} /></td>
                  <td>{lang === "bn" && p.nameBn ? p.nameBn : p.fullName || p.name}
                    {p.damage && <span className="chip chip-overdue ml-2">{t("Damage (product)")}</span>}
                    <div className="text-[11px] muted">{p.sku}</div></td>
                  <td>{p.supplierId && supplierById.has(p.supplierId) ? dn(supplierById.get(p.supplierId)!) : "—"}
                    {other(p) && <span className="chip ml-2">{t("Other supplier")}</span>}</td>
                  <td>{[p.color, p.colorCode].filter(Boolean).join(" ") || "—"}</td><td>{p.side || "—"}</td>
                  <td className="num">{noPrice(p) ? <span className="muted">{priceText(p)}</span>
                    : auto(p) ? priceText(p) : <span className="chip chip-today">{priceText(p)}</span>}</td>
                  <td className="num">{p.listPrice == null ? <span className="muted">—</span> : fmtMoney(p.listPrice)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </>)}
    </div>
  );
}
