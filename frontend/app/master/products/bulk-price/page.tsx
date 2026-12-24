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
const catOf = (p: Product) => p.category || NONE;
const thickOf = (p: Product) => p.edgingSize || p.thicknessLabel || (p.thicknessMm != null ? String(Number(p.thicknessMm)) : NONE);
const noPrice = (p: Product) => p.priceLower == null && p.priceUpper == null;
const isAt = (p: Product, price: number) => !noPrice(p) && Number(p.priceLower) === price && Number(p.priceUpper) === price;

/** One selling price for many products (same board in every colour). Products at another price are left unticked. */
export default function BulkPricePage() {
  const { t, dn, dnBoth, lang } = useI18n();
  const [products, setProducts] = useState<Product[]>([]);
  const [suppliers, setSuppliers] = useState<Supplier[]>([]);
  const [supplierId, setSupplierId] = useState("");
  const [category, setCategory] = useState("");
  const [thickness, setThickness] = useState("");
  const [price, setPrice] = useState("");
  const [oldPrice, setOldPrice] = useState("");
  const [ticked, setTicked] = useState<Set<string>>(new Set());
  const [confirming, setConfirming] = useState(false);
  const [busy, setBusy] = useState(false);
  const [msg, setMsg] = useState<Msg>(null);

  const load = () => endpoints.products().then((r) => setProducts(r.filter((p) => p.active !== false)))
    .catch((e) => setMsg({ kind: "err", text: t(e.message) }));
  useEffect(() => { load(); endpoints.suppliers().then(setSuppliers).catch((e) => setMsg({ kind: "err", text: t(e.message) })); }, []); // eslint-disable-line react-hooks/exhaustive-deps

  // each list offers only what exists for the choices before it
  const ofSupplier = useMemo(() => products.filter((p) => supplierId && p.supplierId === supplierId), [products, supplierId]);
  const ofCategory = useMemo(() => ofSupplier.filter((p) => category && catOf(p) === category), [ofSupplier, category]);
  const rows = useMemo(() => ofCategory.filter((p) => thickness && thickOf(p) === thickness), [ofCategory, thickness]);

  const supplierOpts: Option[] = useMemo(() => {
    const used = new Set(products.map((p) => p.supplierId));
    return suppliers.filter((s) => used.has(s.id)).map((s) => ({ value: s.id, label: dn(s), sublabel: s.code, keywords: dnBoth(s) }));
  }, [products, suppliers, dn, dnBoth]);
  const count = (list: Product[], key: (p: Product) => string) => {
    const m = new Map<string, number>();
    list.forEach((p) => m.set(key(p), (m.get(key(p)) ?? 0) + 1));
    return Array.from(m);
  };
  const categoryOpts: Option[] = useMemo(() => count(ofSupplier, catOf).sort((a, b) => a[0].localeCompare(b[0]))
    .map(([c, n]) => ({ value: c, label: c === NONE ? t("None") : t(c), sublabel: `${n} ${t("products")}`, keywords: c })), [ofSupplier, t]);
  const thicknessOpts: Option[] = useMemo(() => count(ofCategory, thickOf)
    .sort((a, b) => a[0].localeCompare(b[0], undefined, { numeric: true }))
    .map(([v, n]) => ({ value: v, label: v === NONE ? t("None") : v, sublabel: `${n} ${t("products")}` })), [ofCategory, t]);

  /** Damaged goods sell lower, so they are only ever ticked by hand. */
  const auto = (p: Product) => !p.damage && (oldPrice === "" ? noPrice(p) : isAt(p, Number(oldPrice)));
  // ticked ones on top; the order follows the rule, so a row does not jump when ticked by hand
  const shown = useMemo(() => [...rows.filter(auto), ...rows.filter((p) => !auto(p))], [rows, oldPrice]); // eslint-disable-line react-hooks/exhaustive-deps
  useEffect(() => { setTicked(new Set(rows.filter(auto).map((p) => p.id))); }, [rows, oldPrice]); // eslint-disable-line react-hooks/exhaustive-deps
  useEffect(() => { setConfirming(false); }, [ticked, price]);

  const chosen = rows.filter((p) => ticked.has(p.id));
  const newPrice = Number(price);
  const differs = (p: Product) => !noPrice(p) && !isAt(p, newPrice);
  const replaced = chosen.filter(differs).length;

  function toggle(id: string) {
    setTicked((old) => { const s = new Set(old); if (!s.delete(id)) s.add(id); return s; });
  }
  function ask() {
    setMsg(null);
    if (!(newPrice > 0)) { setMsg({ kind: "err", text: t("Enter the new price.") }); return; }
    if (!chosen.length) { setMsg({ kind: "err", text: t("Tick at least one product.") }); return; }
    setConfirming(true);
  }
  async function save() {
    setBusy(true); setMsg(null);
    try {
      const r = await endpoints.bulkPrice(newPrice, chosen.map((p) => ({ id: p.id, oldLower: p.priceLower ?? null, oldUpper: p.priceUpper ?? null })));
      setMsg({ kind: "ok", text: `${r.updated} ${t("products updated.")}` });
      setPrice(""); setOldPrice("");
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
        subtitle={t("Choose supplier, category and thickness, then type one price for all colours.")}
        actions={<Link className="btn-ghost" href="/master/products">{t("← Back")}</Link>} />
      <TopMessage msg={msg} />

      <div className="card p-5 mb-4">
        <div className="form-grid cols-3">
          <div className="field"><label>{t("Supplier")} <span className="req">*</span></label>
            <SearchSelect required autoFocus options={supplierOpts} value={supplierId} placeholder={t("Select…")}
              onChange={(v) => { setSupplierId(v); setCategory(""); setThickness(""); }} /></div>
          <div className="field"><label>{t("Category")} <span className="req">*</span></label>
            <SearchSelect required options={categoryOpts} value={category} disabled={!supplierId} placeholder={t("Select…")}
              onChange={(v) => { setCategory(v); setThickness(""); }} /></div>
          <div className="field"><label>{t("Thickness")} <span className="req">*</span></label>
            <SearchSelect required options={thicknessOpts} value={thickness} disabled={!category} placeholder={t("Select…")}
              onChange={setThickness} /></div>
          <div className="field"><label htmlFor="new-price">{t("New price")} <span className="req">*</span></label>
            <input id="new-price" className="inp num" type="number" min={0} step="0.01" value={price} onChange={(e) => setPrice(e.target.value)} />
            <div className={hint}>{t("Low and high price both become this")}</div></div>
          <div className="field"><label htmlFor="old-price">{t("Old price")}</label>
            <input id="old-price" className="inp num" type="number" min={0} step="0.01" value={oldPrice} onChange={(e) => setOldPrice(e.target.value)} />
            <div className={hint}>{oldPrice === "" ? t("Empty: products with no price are ticked") : t("Only products at this price are ticked")}</div></div>
        </div>
      </div>

      {!thickness ? <div className="note">{t("Choose supplier, category and thickness to see the products.")}</div> : (<>
        <div className="mb-3 flex items-center gap-3 flex-wrap">
          {confirming ? (<>
            <div className="note font-semibold">
              {t("New price for ticked products:")} {fmtMoney(newPrice)} · {chosen.length} {t("products")}
              {replaced > 0 && <> · {replaced} {t("already priced differently, will be replaced")}</>}
            </div>
            <button className="btn" disabled={busy} autoFocus onClick={save}>{t("Yes, update")}</button>
            <button className="btn-ghost" disabled={busy} onClick={() => setConfirming(false)}>{t("Cancel")}</button>
          </>) : (<>
            <button className="btn" disabled={busy} onClick={ask}>{t("Update")} {chosen.length} {t("products")}</button>
            <span className="chip">{chosen.length} / {rows.length} {t("ticked")}</span>
          </>)}
        </div>

        <div className="card table-wrap">
          <table className="tbl">
            <thead><tr>
              <th style={{ width: 44 }}><input type="checkbox" aria-label={t("Tick all")} title={t("Tick all")}
                checked={rows.length > 0 && chosen.length === rows.length}
                onChange={(e) => setTicked(new Set(e.target.checked ? rows.map((p) => p.id) : []))} /></th>
              <th>{t("Name")}</th><th>{t("Color")}</th><th>{t("Side")}</th><th className="num">{t("Price now")}</th>
            </tr></thead>
            <tbody>
              {shown.map((p) => (
                <tr key={p.id} className="cursor-pointer" onClick={() => toggle(p.id)}>
                  <td><input type="checkbox" checked={ticked.has(p.id)} aria-label={p.fullName || p.name}
                    onClick={(e) => e.stopPropagation()} onChange={() => toggle(p.id)} /></td>
                  <td>{lang === "bn" && p.nameBn ? p.nameBn : p.fullName || p.name}
                    {p.damage && <span className="chip chip-overdue ml-2">{t("Damage (product)")}</span>}
                    <div className="text-[11px] muted">{p.sku}</div></td>
                  <td>{p.color || "—"}</td><td>{p.side || "—"}</td>
                  <td className="num">{noPrice(p) ? <span className="muted">{priceText(p)}</span>
                    : auto(p) ? priceText(p) : <span className="chip chip-today">{priceText(p)}</span>}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </>)}
    </div>
  );
}
