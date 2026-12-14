"use client";
import { useEffect, useMemo, useState } from "react";
import Select from "@/components/Select";
import { endpoints, type Brand, type Product, type ProductGroup, type Supplier } from "@/lib/api";
import { useI18n } from "@/lib/i18n";
import { CopyIcon, EditIcon, TrashIcon } from "@/components/Icons";
import TopMessage from "@/components/TopMessage";
import GroupField from "@/components/GroupField";
import BrandField from "@/components/BrandField";
import SearchSelect, { type Option } from "@/components/SearchSelect";
import QuickSupplier from "@/components/QuickSupplier";
import {
  CATEGORIES, EDGING_SIZES, VENEER_THICKNESSES, SIDES, SIDE_APPLICABLE_THICKNESSES, HW_UNITS,
  thicknessOptionsFor, colorOptionsFor, unitForCategory, genBoardSku, genHardwareSku, genFullName,
  missingProductFields, productSaveBody, isDamageName,
} from "@/lib/productForm";

const R = () => <span className="text-red-500 ml-0.5">*</span>;

export default function ProductsPage() {
  const { t, dn, dnBoth } = useI18n();
  const [rows, setRows]         = useState<Product[]>([]);
  const [suppliers, setSuppliers] = useState<Supplier[]>([]);
  const [groups, setGroups]    = useState<ProductGroup[]>([]);
  const [brands, setBrands]    = useState<Brand[]>([]);
  const [f, setF]               = useState<Partial<Product>>({ type: "BOARD", unit: "PCS" });
  const [editId, setEditId]     = useState<string | null>(null);
  const [manualSku, setManualSku] = useState(false);
  const [copyOf, setCopyOf]     = useState<string | null>(null);   // name of the product being copied
  const [q, setQ]              = useState("");
  const [damageOnly, setDamageOnly] = useState(false);
  const [page, setPage]         = useState(1);
  const [msg, setMsg]           = useState<{ kind: "ok" | "err"; text: string } | null>(null);
  const [newSupplier, setNewSupplier] = useState(false);

  const load = () => endpoints.products().then(setRows).catch(() => {});
  useEffect(() => { load(); endpoints.suppliers().then(setSuppliers).catch(() => {}); endpoints.productGroups().then(setGroups).catch(() => {}); endpoints.brands().then(setBrands).catch(() => {}); }, []);

  // Auto-generate SKU when creating new
  useEffect(() => {
    if (manualSku) return;
    const sku = f.type === "BOARD"
      ? genBoardSku(f, suppliers)
      : genHardwareSku(f, suppliers);
    if (sku) setF((prev) => ({ ...prev, sku }));
  }, [f.thicknessMm, f.edgingSize, f.name, f.category, f.color, f.supplierId, f.type, manualSku, suppliers]);

  // Auto-generate full name
  useEffect(() => {
    const fn = genFullName(f);
    setF((prev) => ({ ...prev, fullName: fn || undefined }));
  // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [f.type, f.thicknessMm, f.edgingSize, f.name, f.category, f.color, f.supplierTag]);

  function reset() { setF({ type: "BOARD", unit: "PCS" }); setEditId(null); setManualSku(false); setCopyOf(null); }

  function handleType(type: "BOARD" | "HARDWARE") {
    setF({ type, unit: type === "BOARD" ? "PCS" : undefined, thicknessMm: undefined, edgingSize: undefined });
  }

  function handleCategory(category: string) {
    setF((prev) => ({
      ...prev, category: category || undefined, thicknessMm: undefined, edgingSize: undefined,
      color: undefined,
      unit: prev.type === "BOARD" ? unitForCategory(category) : prev.unit,
    }));
  }

  // DAMAGE in the name ticks the flag; taking the word out again unticks it
  function handleName(name: string) {
    setF((prev) => ({ ...prev, name, damage: isDamageName(name) || (isDamageName(prev.name) ? false : prev.damage) }));
  }

  async function save() {
    setMsg(null);
    const missing = missingProductFields(f, t);
    if (missing.length) { setMsg({ kind: "err", text: `${t("Required")}: ${missing.join(", ")}` }); return; }
    if (f.priceLower != null && f.priceUpper != null && Number(f.priceLower) > Number(f.priceUpper)) {
      setMsg({ kind: "err", text: t("Price (low) cannot be above Price (high)") }); return;
    }
    // Code (SKU) is unique; an unchanged copy keeps the original's code
    const sku = f.sku?.trim().toLowerCase();
    const clash = sku ? rows.find((r) => r.id !== editId && r.sku?.trim().toLowerCase() === sku) : undefined;
    if (clash) {
      setMsg({ kind: "err", text: `${t("Code")} ${f.sku} ${t("already used by")} ${clash.fullName || clash.name} - ${t("change a field or edit the Code")}` });
      return;
    }
    const body = productSaveBody(f);
    try {
      if (editId) await endpoints.updateProduct(editId, body);
      else        await endpoints.saveProduct(body);
      setMsg({ kind: "ok", text: t("Saved.") }); reset(); load();
    } catch (e: any) { setMsg({ kind: "err", text: e.message }); }
  }

  async function remove(id: string) {
    if (!confirm(t("Confirm delete?"))) return;
    setMsg(null);
    try { await endpoints.deleteProduct(id); setMsg({ kind: "ok", text: t("Deleted.") }); load(); }
    catch (e: any) { setMsg({ kind: "err", text: e.message }); }
  }

  function edit(p: Product) { setF(p); setEditId(p.id); setManualSku(false); setCopyOf(null); setMsg(null); window.scrollTo({ top: 0, behavior: "smooth" }); }

  // start a NEW product prefilled from an existing one; Code and Full Name re-generate as fields change
  function copy(p: Product) {
    const { id: _id, active: _a, productGroup: _g, ...rest } = p;
    setF(rest); setEditId(null); setManualSku(false); setCopyOf(p.fullName || p.name); setMsg(null);
    window.scrollTo({ top: 0, behavior: "smooth" });
  }

  const supplierName = useMemo(() => new Map(suppliers.map((s) => [s.id, s.name])), [suppliers]);
  const supplierOpts: Option[] = useMemo(
    () => suppliers.map((s) => ({ value: s.id, label: dn(s), sublabel: s.code, keywords: dnBoth(s) })), [suppliers, dn, dnBoth]);

  const filtered = useMemo(() => {
    const s = q.trim().toLowerCase();
    const base = damageOnly ? rows.filter((p) => p.damage) : rows;
    if (!s) return base;
    return base.filter((p) =>
      [p.sku, p.name, p.nameBn, p.category, p.productGroup, p.supplierTag, supplierName.get(p.supplierId ?? "")]
        .filter(Boolean).some((v) => v!.toLowerCase().includes(s)));
  }, [q, rows, supplierName, damageOnly]);
  const damageCount = useMemo(() => rows.filter((p) => p.damage).length, [rows]);

  useEffect(() => { setPage(1); }, [q, damageOnly]);

  const PAGE_SIZE = 7;
  const totalPages = Math.max(1, Math.ceil(filtered.length / PAGE_SIZE));
  const pageItems = filtered.slice((page - 1) * PAGE_SIZE, page * PAGE_SIZE);

  const isBoard = f.type === "BOARD";
  const sideApplicable = !!(f.category && SIDE_APPLICABLE_THICKNESSES[f.category]?.includes(f.thicknessMm as number));

  useEffect(() => {
    if (!sideApplicable && f.side) setF((prev) => ({ ...prev, side: undefined }));
  // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [sideApplicable]);

  const damageByName = isDamageName(f.name);
  const isDamage = damageByName || !!f.damage;
  const damageField = (
    <div className="field"><label htmlFor="product-damage">{t("Damage (product)")}</label>
      <button id="product-damage" type="button" role="switch" aria-checked={isDamage} disabled={damageByName}
        className={`switch-box ${isDamage ? "is-on" : ""}`}
        onClick={() => setF((prev) => ({ ...prev, damage: !prev.damage }))}>
        <span className="switch-track"><span className="switch-knob" /></span>
        <span className="switch-text">{isDamage ? t("Yes") : t("No")}</span>
      </button></div>
  );

  return (
    <div>
      <h1 className="page-title mb-5">{t("Products")}</h1>

      <div className="card p-5 mb-6">
        {copyOf && (
          <div className="note mb-4">{t("Copy of")} <b>{copyOf}</b> - {t("change what differs, then Add")}</div>
        )}
        {isBoard ? (
          <div className="form-grid cols-3">
            {/* row 1 */}
            <div className="field"><label>{t("Type")} <R /></label>
              <Select autoFocus className="inp" value={f.type} onChange={(e) => handleType(e.target.value as "BOARD" | "HARDWARE")}>
                <option value="BOARD">{t("Board")}</option>
                <option value="HARDWARE">{t("Hardware")}</option>
              </Select></div>
            <div className="field"><label>{t("Category")} <R /></label>
              <Select className="inp" value={f.category ?? ""} onChange={(e) => handleCategory(e.target.value)}>
                <option value="">— {t("Select")} —</option>
                {CATEGORIES.map((c) => <option key={c} value={c}>{c}</option>)}
              </Select></div>
            {f.category === "EDGING" ? (
              <div className="field"><label>{t("Thickness")} <R /></label>
                <Select className="inp" value={f.edgingSize ?? ""} onChange={(e) => setF({ ...f, edgingSize: e.target.value || undefined })}>
                  <option value="">— {t("Select")} —</option>
                  {EDGING_SIZES.map((v) => <option key={v} value={v}>{v}</option>)}
                </Select></div>
            ) : f.category === "LOOSE VENEER" ? (
              <div className="field"><label>{t("Thickness")} <R /></label>
                <div className="flex items-center gap-2">
                  <Select className="inp flex-1" value={f.thicknessMm ?? ""} onChange={(e) => setF({ ...f, thicknessMm: e.target.value ? Number(e.target.value) : undefined, thicknessLabel: undefined })}>
                    <option value="">— {t("Select")} —</option>
                    {(f.thicknessMm != null && !VENEER_THICKNESSES.includes(Number(f.thicknessMm))
                      ? [...VENEER_THICKNESSES, Number(f.thicknessMm)].sort((a, b) => a - b)
                      : VENEER_THICKNESSES).map((v) => (
                      <option key={v} value={v}>{f.thicknessLabel && v === Number(f.thicknessMm) ? f.thicknessLabel : v}</option>))}
                  </Select>
                  <span className="text-sm font-semibold muted">INCH</span>
                </div></div>
            ) : (
              <div className="field"><label>{t("Thickness")} <R /></label>
                <div className="flex items-center gap-2">
                  <Select className="inp flex-1" value={f.thicknessMm ?? ""} onChange={(e) => setF({ ...f, thicknessMm: e.target.value ? Number(e.target.value) : undefined, thicknessLabel: undefined })}>
                    <option value="">— {t("Select")} —</option>
                    {thicknessOptionsFor(f.category, f.thicknessMm).map((v) => (
                      <option key={v} value={v}>{f.thicknessLabel && v === Number(f.thicknessMm) ? f.thicknessLabel : v}</option>))}
                  </Select>
                  <span className="text-sm font-semibold muted">MM</span>
                </div></div>
            )}
            {/* row 2 */}
            <div className="field"><label>{t("Name")} <R /></label>
              <input className="inp" value={f.name ?? ""} onChange={(e) => handleName(e.target.value)} /></div>
            <div className="field"><label>{t("Name (Bangla)")} <R /></label>
              <input className="inp" value={f.nameBn ?? ""} onChange={(e) => setF({ ...f, nameBn: e.target.value })} /></div>
            <div className="field"><label>{t("Color")}</label>
              <Select className="inp" value={f.color ?? ""} onChange={(e) => setF({ ...f, color: e.target.value || undefined })}>
                <option value="">— {t("Select")} —</option>
                {colorOptionsFor(f.category).map((c) => <option key={c} value={c}>{c}</option>)}
              </Select></div>
            {sideApplicable && (
              <div className="field"><label>{t("One Side/Both Side")}</label>
                <Select className="inp" value={f.side ?? ""} onChange={(e) => setF({ ...f, side: e.target.value || undefined })}>
                  <option value="">— {t("Select")} —</option>
                  {SIDES.map((s) => <option key={s.value} value={s.value}>{s.value} ({s.label})</option>)}
                </Select></div>
            )}
            {/* row 3 */}
            <div className="field"><label>{t("Unit")}</label>
              <input className="inp" value={f.unit ?? unitForCategory(f.category)} disabled /></div>
            <div className="field"><label className="flex items-center justify-between"><span>{t("Supplier")} <R /></span>
                <button type="button" className="text-[12px] font-medium" style={{ color: "var(--brand)" }} onClick={() => setNewSupplier(true)}>+ {t("New supplier")}</button></label>
              <SearchSelect options={supplierOpts} value={f.supplierId ?? ""}
                onChange={(v) => setF({ ...f, supplierId: v || undefined })} placeholder={t("Search…")} /></div>
            <div className="field"><label>{t("Price")} ({t("low")})</label>
              <input className="inp num" type="number" value={f.priceLower ?? ""}
                onChange={(e) => setF({ ...f, priceLower: e.target.value ? Number(e.target.value) : undefined })} /></div>
            {/* row 4 */}
            <div className="field"><label>{t("Price")} ({t("high")})</label>
              <input className="inp num" type="number" value={f.priceUpper ?? ""}
                onChange={(e) => setF({ ...f, priceUpper: e.target.value ? Number(e.target.value) : undefined })} /></div>
            <div className="field"><label>{t("Code")} (auto)</label>
              <input className="inp font-mono" value={f.sku ?? ""}
                onChange={(e) => { setManualSku(true); setF((prev) => ({ ...prev, sku: e.target.value })); }} /></div>
            <div className="field"><label>{t("Comments")}</label>
              <input className="inp" value={f.comments ?? ""}
                onChange={(e) => setF((prev) => ({ ...prev, comments: e.target.value || undefined }))} /></div>
            <GroupField groups={groups} value={f.productGroupId ?? ""}
              onChange={(id) => setF((prev) => ({ ...prev, productGroupId: id || undefined }))}
              onCreated={(g) => setGroups((gs) => gs.some((x) => x.id === g.id) ? gs : [...gs, g].sort((a, b) => a.name.localeCompare(b.name)))} />
            <BrandField brands={brands} value={f.supplierTag ?? ""}
              onChange={(name) => setF((prev) => ({ ...prev, supplierTag: name || undefined }))}
              onCreated={(b) => setBrands((bs) => bs.some((x) => x.id === b.id) ? bs : [...bs, b].sort((a, c) => a.name.localeCompare(c.name)))} />
            {damageField}
            {/* last: built from everything above */}
            <div className="field"><label>{t("Full Name")} (auto)</label>
              <input className="inp" value={f.fullName ?? ""}
                onChange={(e) => setF((prev) => ({ ...prev, fullName: e.target.value || undefined }))} /></div>
          </div>
        ) : (
          <div className="form-grid cols-3">
            {/* row 1 */}
            <div className="field"><label>{t("Type")} <R /></label>
              <Select className="inp" value={f.type} onChange={(e) => handleType(e.target.value as "BOARD" | "HARDWARE")}>
                <option value="BOARD">{t("Board")}</option>
                <option value="HARDWARE">{t("Hardware")}</option>
              </Select></div>
            {/* hardware has no category */}
            <div className="field"><label>{t("Name")} <R /></label>
              <input className="inp" value={f.name ?? ""} onChange={(e) => handleName(e.target.value)} /></div>
            <div className="field"><label>{t("Name (Bangla)")} <R /></label>
              <input className="inp" value={f.nameBn ?? ""} onChange={(e) => setF({ ...f, nameBn: e.target.value })} /></div>
            <div className="field"><label className="flex items-center justify-between"><span>{t("Supplier")}</span>
                <button type="button" className="text-[12px] font-medium" style={{ color: "var(--brand)" }} onClick={() => setNewSupplier(true)}>+ {t("New supplier")}</button></label>
              <SearchSelect options={supplierOpts} value={f.supplierId ?? ""}
                onChange={(v) => setF({ ...f, supplierId: v || undefined })} placeholder={t("Search…")} /></div>
            <div className="field"><label>{t("Unit")} <R /></label>
              <Select className="inp" value={f.unit ?? ""} onChange={(e) => setF({ ...f, unit: e.target.value || undefined })}>
                <option value="">— {t("Select")} —</option>
                {HW_UNITS.map((u) => <option key={u} value={u}>{u}</option>)}
              </Select></div>
            <div className="field"><label>{t("Price")} ({t("low")})</label>
              <input className="inp num" type="number" value={f.priceLower ?? ""}
                onChange={(e) => setF({ ...f, priceLower: e.target.value ? Number(e.target.value) : undefined })} /></div>
            {/* row 3 */}
            <div className="field"><label>{t("Price")} ({t("high")})</label>
              <input className="inp num" type="number" value={f.priceUpper ?? ""}
                onChange={(e) => setF({ ...f, priceUpper: e.target.value ? Number(e.target.value) : undefined })} /></div>
            <div className="field"><label>{t("Code")} (auto)</label>
              <input className="inp font-mono" value={f.sku ?? ""}
                onChange={(e) => { setManualSku(true); setF((prev) => ({ ...prev, sku: e.target.value })); }} /></div>
            <div className="field"><label>{t("Comments")}</label>
              <input className="inp" value={f.comments ?? ""}
                onChange={(e) => setF((prev) => ({ ...prev, comments: e.target.value || undefined }))} /></div>
            <GroupField groups={groups} value={f.productGroupId ?? ""}
              onChange={(id) => setF((prev) => ({ ...prev, productGroupId: id || undefined }))}
              onCreated={(g) => setGroups((gs) => gs.some((x) => x.id === g.id) ? gs : [...gs, g].sort((a, b) => a.name.localeCompare(b.name)))} />
            <BrandField brands={brands} value={f.supplierTag ?? ""}
              onChange={(name) => setF((prev) => ({ ...prev, supplierTag: name || undefined }))}
              onCreated={(b) => setBrands((bs) => bs.some((x) => x.id === b.id) ? bs : [...bs, b].sort((a, c) => a.name.localeCompare(c.name)))} />
            {damageField}
            <div className="field"><label>&nbsp;</label>
              <label className="flex items-center gap-2 text-sm"><input type="checkbox" checked={f.service ?? false}
                onChange={(e) => setF((prev) => ({ ...prev, service: e.target.checked }))} /> {t("Service item (no stock tracking)")}</label></div>
            {/* last: built from everything above */}
            <div className="field"><label>{t("Full Name")} (auto)</label>
              <input className="inp" value={f.fullName ?? ""}
                onChange={(e) => setF((prev) => ({ ...prev, fullName: e.target.value || undefined }))} /></div>
          </div>
        )}

        <div className="mt-4 flex items-center gap-2">
          <button className="btn" onClick={save}>{editId ? t("Update") : t("Add")}</button>
          {(editId || copyOf) && <button className="btn-ghost" onClick={reset}>{t("Cancel")}</button>}
          <TopMessage msg={msg} />
        </div>
      </div>

      <div className="mb-3 flex items-center gap-4 flex-wrap">
        <input className="inp" style={{ maxWidth: 320 }} placeholder={t("Search…")} value={q} onChange={(e) => setQ(e.target.value)} />
        <div className="flex gap-2">
          {[{ on: false, label: t("All"), n: rows.length }, { on: true, label: t("Damage (product)"), n: damageCount }].map((c) => (
            <button key={String(c.on)} type="button" aria-pressed={damageOnly === c.on} onClick={() => setDamageOnly(c.on)}
              className={damageOnly === c.on ? "btn" : "btn-ghost"}>{c.label} ({c.n})</button>
          ))}
        </div>
      </div>

      <div className="card table-wrap">
        <table className="tbl">
          <thead><tr>
            <th>{t("Name")}</th><th>{t("Supplier")}</th><th>{t("Full Name")}</th><th>{t("Type")}</th>
            <th>{t("Category")}</th><th>{t("Product Group")}</th><th>{t("Color")}</th><th>{t("Side")}</th>
            <th className="text-right">{t("Thickness")}</th>
            <th>{t("Unit")}</th>
            <th className="text-right">{t("Price band")}</th>
            <th>{t("Comments")}</th>
            <th className="text-right">{t("Actions")}</th>
          </tr></thead>
          <tbody>
            {pageItems.map((p) => (
              <tr key={p.id}>
                <td><div className="font-medium">{dn(p)}{p.damage && <span className="chip chip-bounced ml-2">{t("Damage (product)")}</span>}</div>
                  {p.sku && <div className="font-mono text-[11px] muted">{p.sku}</div>}</td>
                <td className="text-sm">{supplierName.get(p.supplierId ?? "") ?? "—"}
                  {p.supplierTag && <div className="text-[11px] muted">{p.supplierTag}</div>}</td>
                <td className="text-sm">{p.fullName ?? "—"}</td>
                <td className="text-xs">{p.type === "BOARD" ? t("Board") : t("Hardware")}</td>
                <td className="muted text-sm">{p.category ?? "—"}</td>
                <td className="muted text-sm">{p.productGroup ?? "—"}</td>
                <td className="muted text-sm">{p.color ?? "—"}</td>
                <td className="muted text-sm">{p.side ?? "—"}</td>
                <td className="num">{p.edgingSize ?? p.thicknessLabel ?? p.thicknessMm ?? "—"}</td>
                <td className="text-sm muted">{p.unit ?? "—"}</td>
                <td className="num">{p.priceLower ?? "—"}–{p.priceUpper ?? "—"}</td>
                <td className="text-sm muted">{p.comments ?? "—"}</td>
                <td className="text-right whitespace-nowrap">
                  <button className="btn-icon btn-icon-edit mr-1" title="Edit" onClick={() => edit(p)}><EditIcon /></button>
                  <button className="btn-icon btn-icon-edit mr-1" title={t("Copy as new product")} aria-label={t("Copy as new product")}
                    onClick={() => copy(p)}><CopyIcon /></button>
                  <button className="btn-icon btn-icon-del" title="Delete" onClick={() => remove(p.id)}><TrashIcon /></button>
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>

      {totalPages > 1 && (
        <div className="flex items-center justify-between mt-4 text-sm text-[#6b6960]">
          <span>{filtered.length} products · page {page} of {totalPages}</span>
          <div className="flex gap-2">
            <button className="btn-ghost px-3 py-1"
                    onClick={() => setPage((p) => Math.max(1, p - 1))}
                    disabled={page === 1}>← Prev</button>
            <button className="btn-ghost px-3 py-1"
                    onClick={() => setPage((p) => Math.min(totalPages, p + 1))}
                    disabled={page === totalPages}>Next →</button>
          </div>
        </div>
      )}

      <QuickSupplier open={newSupplier} onClose={() => setNewSupplier(false)}
        onCreated={(s) => { setSuppliers((ss) => [...ss, s]); setF((prev) => ({ ...prev, supplierId: s.id })); }} />
    </div>
  );
}
