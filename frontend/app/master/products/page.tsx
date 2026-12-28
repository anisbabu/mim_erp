"use client";
import { useEffect, useMemo, useState } from "react";
import Link from "next/link";
import Select from "@/components/Select";
import { endpoints, type Brand, type ColorCode, type Product, type ProductGroup, type Supplier } from "@/lib/api";
import { useI18n } from "@/lib/i18n";
import { useAuth } from "@/lib/auth";
import { CopyIcon, EditIcon, TrashIcon } from "@/components/Icons";
import TopMessage from "@/components/TopMessage";
import GroupField from "@/components/GroupField";
import BrandField from "@/components/BrandField";
import ColorCodeField from "@/components/ColorCodeField";
import { followBanglaName } from "@/lib/banglaName";
import SearchSelect, { type Option } from "@/components/SearchSelect";
import QuickSupplier from "@/components/QuickSupplier";
import {
  CATEGORIES, EDGING_SIZES, VENEER_THICKNESSES, SIDES, HW_UNITS,
  thicknessOptionsFor, colorOptionsFor, unitForCategory, genBoardSku, genHardwareSku,
  missingProductFields, productSaveBody, isDamageName, isNewProduct, isAutoBoardName, withBoardName, formFullName,
} from "@/lib/productForm";

const R = () => <span className="text-red-500 ml-0.5">*</span>;

/** Yes/No field; red when on, or green with `good`. */
function SwitchField({ id, label, on, good, disabled, onToggle }: {
  id: string; label: string; on: boolean; good?: boolean; disabled?: boolean; onToggle: () => void;
}) {
  const { t } = useI18n();
  return (
    <div className="field"><label htmlFor={id}>{label}</label>
      <button id={id} type="button" role="switch" aria-checked={on} disabled={disabled} onClick={onToggle}
        className={`switch-box ${good ? "is-good" : ""} ${on ? "is-on" : ""}`}>
        <span className="switch-track"><span className="switch-knob" /></span>
        <span className="switch-text">{on ? t("Yes") : t("No")}</span>
      </button></div>
  );
}

export default function ProductsPage() {
  const { t, dn, dnBoth } = useI18n();
  const { user } = useAuth();
  const [rows, setRows]         = useState<Product[]>([]);
  const [suppliers, setSuppliers] = useState<Supplier[]>([]);
  const [groups, setGroups]    = useState<ProductGroup[]>([]);
  const [brands, setBrands]    = useState<Brand[]>([]);
  const [colorCodes, setColorCodes] = useState<ColorCode[]>([]);
  const [f, setF]               = useState<Partial<Product>>({ type: "BOARD", unit: "PCS" });
  const [editId, setEditId]     = useState<string | null>(null);
  const [manualSku, setManualSku] = useState(false);
  const [autoName, setAutoName] = useState(true);   // board name built from the fields; false once typed by hand
  const [copyOf, setCopyOf]     = useState<string | null>(null);   // name of the product being copied
  const [q, setQ]              = useState("");
  const [show, setShow] = useState<"all" | "new" | "damage">("all");
  const [page, setPage]         = useState(1);
  const [msg, setMsg]           = useState<{ kind: "ok" | "err"; text: string } | null>(null);
  const [newSupplier, setNewSupplier] = useState(false);

  const load = () => endpoints.products().then(setRows).catch(() => {});
  useEffect(() => { load(); endpoints.suppliers().then(setSuppliers).catch(() => {}); endpoints.productGroups().then(setGroups).catch(() => {}); endpoints.brands().then(setBrands).catch(() => {}); endpoints.colorCodes().then(setColorCodes).catch(() => {}); }, []);

  // Auto-generate SKU when creating new
  useEffect(() => {
    if (manualSku) return;
    const sku = f.type === "BOARD"
      ? genBoardSku(f, suppliers)
      : genHardwareSku(f, suppliers);
    if (sku) setF((prev) => ({ ...prev, sku }));
  }, [f.thicknessMm, f.edgingSize, f.name, f.category, f.color, f.colorCode, f.side, f.supplierId, f.type, manualSku, suppliers]);

  // Auto-generate a board's name, by the same rule as the full name
  useEffect(() => { setF((prev) => withBoardName(prev, autoName)); },
    [f.type, f.thicknessMm, f.edgingSize, f.category, f.color, f.colorCode, f.side, f.supplierTag, f.damage, autoName]);

  // Auto-generate full name
  useEffect(() => {
    setF((prev) => ({ ...prev, fullName: formFullName(prev, autoName) }));
  }, [f.type, f.thicknessMm, f.edgingSize, f.name, f.category, f.color, f.colorCode, f.side, f.supplierTag, f.damage, autoName]);

  function reset() { setF({ type: "BOARD", unit: "PCS" }); setEditId(null); setManualSku(false); setAutoName(true); setCopyOf(null); }

  function handleType(type: "BOARD" | "HARDWARE") {
    setAutoName(true);
    setF({ type, unit: type === "BOARD" ? "PCS" : undefined, thicknessMm: undefined, edgingSize: undefined });
  }

  function handleCategory(category: string) {
    setF((prev) => ({
      ...prev, category: category || undefined, thicknessMm: undefined, edgingSize: undefined,
      color: undefined, colorCode: undefined, side: undefined,
      unit: prev.type === "BOARD" ? unitForCategory(category) : prev.unit,
    }));
  }

  // the Bangla name follows the typed name until the user writes their own;
  // DAMAGE in the name ticks the flag; taking the word out again unticks it
  function handleName(name: string) {
    setAutoName(false);
    setF((prev) => ({ ...prev, name, nameBn: followBanglaName(prev, name), damage: isDamageName(name) || (isDamageName(prev.name) ? false : prev.damage) }));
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
    } catch (e: any) { setMsg({ kind: "err", text: t(e.message) }); }
  }

  async function remove(id: string) {
    if (!confirm(t("Confirm delete?"))) return;
    setMsg(null);
    try { await endpoints.deleteProduct(id); setMsg({ kind: "ok", text: t("Deleted.") }); load(); }
    catch (e: any) { setMsg({ kind: "err", text: t(e.message) }); }
  }

  function edit(p: Product) { setF(p); setAutoName(isAutoBoardName(p)); setEditId(p.id); setManualSku(false); setCopyOf(null); setMsg(null); window.scrollTo({ top: 0, behavior: "smooth" }); }

  // start a NEW product prefilled from an existing one; Code and Full Name re-generate as fields change
  function copy(p: Product) {
    const { id: _id, active: _a, productGroup: _g, ...rest } = p;
    setF(rest); setAutoName(isAutoBoardName(rest)); setEditId(null); setManualSku(false); setCopyOf(p.fullName || p.name); setMsg(null);
    window.scrollTo({ top: 0, behavior: "smooth" });
  }

  const supplierName = useMemo(() => new Map(suppliers.map((s) => [s.id, { label: dn(s), search: dnBoth(s) }])), [suppliers, dn, dnBoth]);
  const supplierOpts: Option[] = useMemo(
    () => suppliers.map((s) => ({ value: s.id, label: dn(s), sublabel: s.code, keywords: dnBoth(s) })), [suppliers, dn, dnBoth]);

  const filtered = useMemo(() => {
    const s = q.trim().toLowerCase();
    const base = show === "damage" ? rows.filter((p) => p.damage) : show === "new" ? rows.filter(isNewProduct) : rows;
    if (!s) return base;
    return base.filter((p) =>
      [p.sku, p.name, p.nameBn, p.colorCode, p.category, p.productGroup, p.supplierTag, p.manufacturer, p.category && t(p.category), supplierName.get(p.supplierId ?? "")?.search]
        .filter(Boolean).some((v) => v!.toLowerCase().includes(s)));
  }, [q, rows, supplierName, show]);
  // names already used, offered while typing so the same maker is not spelled two ways
  const manufacturers = useMemo(
    () => Array.from(new Set(rows.map((p) => p.manufacturer).filter((m): m is string => !!m))).sort((a, b) => a.localeCompare(b)), [rows]);
  const damageCount = useMemo(() => rows.filter((p) => p.damage).length, [rows]);
  const newCount = useMemo(() => rows.filter(isNewProduct).length, [rows]);

  useEffect(() => { setPage(1); }, [q, show]);

  const PAGE_SIZE = 7;
  const totalPages = Math.max(1, Math.ceil(filtered.length / PAGE_SIZE));
  const pageItems = filtered.slice((page - 1) * PAGE_SIZE, page * PAGE_SIZE);

  const isBoard = f.type === "BOARD";

  const damageByName = !(isBoard && autoName) && isDamageName(f.name);   // an automatic name only follows the switch
  const isDamage = damageByName || !!f.damage;
  const damageField = <SwitchField id="product-damage" label={t("Damage (product)")} on={isDamage} disabled={damageByName}
    onToggle={() => setF((prev) => ({ ...prev, damage: !prev.damage }))} />;
  const serviceField = <SwitchField id="product-service" label={t("Service item (no stock tracking)")} on={!!f.service} good
    onToggle={() => setF((prev) => ({ ...prev, service: !prev.service }))} />;

  return (
    <div>
      <div className="mb-5 flex items-center justify-between gap-3 flex-wrap">
        <h1 className="page-title">{t("Products")}</h1>
        {user?.role === "ADMIN" && <Link className="btn-ghost" href="/master/products/bulk-price">{t("Set price for many")}</Link>}
      </div>

      <div className="card p-5 mb-6">
        {copyOf && (
          <div className="note mb-4">{t("Copy of")} <b>{copyOf}</b> - {t("change what differs, then Add")}</div>
        )}
        <div className="form-grid cols-3">
          <div className="field"><label>{t("Type")} <R /></label>
            <Select autoFocus className="inp" value={f.type} onChange={(e) => handleType(e.target.value as "BOARD" | "HARDWARE")}>
              <option value="BOARD">{t("Board")}</option>
              <option value="HARDWARE">{t("Hardware")}</option>
            </Select></div>
          {isBoard && (
            <div className="field"><label>{t("Category")} <R /></label>
              <Select className="inp" value={f.category ?? ""} onChange={(e) => handleCategory(e.target.value)}>
                <option value="">— {t("Select")} —</option>
                {CATEGORIES.map((c) => <option key={c} value={c} data-keywords={c}>{t(c)}</option>)}
              </Select></div>
          )}
          {isBoard && (f.category === "EDGING" ? (
            <div className="field"><label>{t("Thickness")} <R /></label>
              <Select className="inp" value={f.edgingSize ?? ""} onChange={(e) => setF({ ...f, edgingSize: e.target.value || undefined })}>
                <option value="">— {t("Select")} —</option>
                {EDGING_SIZES.map((v) => <option key={v} value={v}>{v}</option>)}
              </Select></div>
          ) : f.category === "LOOSE VENEER" ? (
            <div className="field"><label>{t("Thickness")} ({t("INCH")}) <R /></label>
                <Select className="inp" value={f.thicknessMm ?? ""} onChange={(e) => setF({ ...f, thicknessMm: e.target.value ? Number(e.target.value) : undefined, thicknessLabel: undefined })}>
                  <option value="">— {t("Select")} —</option>
                  {(f.thicknessMm != null && !VENEER_THICKNESSES.includes(Number(f.thicknessMm))
                    ? [...VENEER_THICKNESSES, Number(f.thicknessMm)].sort((a, b) => a - b)
                    : VENEER_THICKNESSES).map((v) => (
                    <option key={v} value={v}>{f.thicknessLabel && v === Number(f.thicknessMm) ? f.thicknessLabel : v}</option>))}
                </Select>
              </div>
          ) : (
            <div className="field"><label>{t("Thickness")} ({t("MM")}) <R /></label>
                <Select className="inp" value={f.thicknessMm ?? ""} onChange={(e) => setF({ ...f, thicknessMm: e.target.value ? Number(e.target.value) : undefined, thicknessLabel: undefined })}>
                  <option value="">— {t("Select")} —</option>
                  {thicknessOptionsFor(f.category, f.thicknessMm).map((v) => (
                    <option key={v} value={v}>{f.thicknessLabel && v === Number(f.thicknessMm) ? f.thicknessLabel : v}</option>))}
                </Select>
              </div>
          ))}
          <div className="field"><label>{t("Name")} {isBoard && <>({t("auto")}) </>}<R /></label>
            <input className="inp inp-upper" value={f.name ?? ""} onChange={(e) => handleName(e.target.value)}
              onBlur={() => { if (!f.name?.trim()) setAutoName(true); }} /></div>
          <div className="field"><label>{t("Name (Bangla)")} ({t("auto")})</label>
            <input className="inp" value={f.nameBn ?? ""} onChange={(e) => setF({ ...f, nameBn: e.target.value })} /></div>
          {isBoard && (
            <div className="field"><label>{t("Color")}</label>
              <Select className="inp" value={f.color ?? ""} onChange={(e) => setF({ ...f, color: e.target.value || undefined })}>
                <option value="">— {t("Select")} —</option>
                {colorOptionsFor(f.category).map((c) => <option key={c} value={c}>{c}</option>)}
              </Select></div>
          )}
          {isBoard && (
            <ColorCodeField codes={colorCodes} value={f.colorCode ?? ""}
              onChange={(name) => setF((prev) => ({ ...prev, colorCode: name || undefined }))}
              onCreated={(x) => setColorCodes((cs) => [...cs.filter((y) => y.id !== x.id), x].sort((a, b) => a.name.localeCompare(b.name)))} />
          )}
          {isBoard && (
            <div className="field"><label>{t("One Side/Both Side")}</label>
              <Select className="inp" value={f.side ?? ""} onChange={(e) => setF({ ...f, side: e.target.value || undefined })}>
                <option value="">— {t("Select")} —</option>
                {SIDES.map((s) => <option key={s.value} value={s.value} data-keywords={s.label}>{s.value} ({t(s.label)})</option>)}
              </Select></div>
          )}
          <div className="field"><label className="flex items-center justify-between"><span>{t("Supplier")} {isBoard && <R />}</span>
              <button type="button" className="ml-2 text-[12px] font-medium" style={{ color: "var(--brand)" }} onClick={() => setNewSupplier(true)}>+ {t("New supplier")}</button></label>
            <SearchSelect options={supplierOpts} value={f.supplierId ?? ""}
              onChange={(v) => setF({ ...f, supplierId: v || undefined })} placeholder={t("Search…")} /></div>
          {isBoard && (
            <div className="field"><label>{t("Unit")}</label>
              <input className="inp" value={t(f.unit ?? unitForCategory(f.category))} disabled /></div>
          )}
          {!isBoard && (
            <div className="field"><label>{t("Unit")} <R /></label>
              <Select className="inp" value={f.unit ?? ""} onChange={(e) => setF({ ...f, unit: e.target.value || undefined })}>
                <option value="">— {t("Select")} —</option>
                {HW_UNITS.map((u) => <option key={u} value={u} data-keywords={u}>{t(u)}</option>)}
              </Select></div>
          )}
          <div className="field"><label>{t("Price")} ({t("low")})</label>
            <input className="inp num" type="number" value={f.priceLower ?? ""}
              onChange={(e) => setF({ ...f, priceLower: e.target.value ? Number(e.target.value) : undefined })} /></div>
          <div className="field"><label>{t("Price")} ({t("high")})</label>
            <input className="inp num" type="number" value={f.priceUpper ?? ""}
              onChange={(e) => setF({ ...f, priceUpper: e.target.value ? Number(e.target.value) : undefined })} /></div>
          <div className="field"><label>{t("List price")}</label>
            <input className="inp num" type="number" min={0} value={f.listPrice ?? ""}
              onChange={(e) => setF({ ...f, listPrice: e.target.value ? Number(e.target.value) : undefined })} /></div>
          {!isBoard && (
            <div className="field"><label htmlFor="product-manufacturer">{t("Manufacturer")}</label>
              <input id="product-manufacturer" className="inp inp-upper" list="manufacturers" maxLength={100} autoComplete="off" value={f.manufacturer ?? ""}
                onChange={(e) => setF((prev) => ({ ...prev, manufacturer: e.target.value || undefined }))} />
              <datalist id="manufacturers">{manufacturers.map((m) => <option key={m} value={m} />)}</datalist></div>
          )}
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
          {!isBoard && serviceField}
          {/* last: built from everything above; Full Name fills the rest of the row */}
          <div className="field"><label>{t("Code")} ({t("auto")})</label>
            <input className="inp font-mono" value={f.sku ?? ""}
              onChange={(e) => { setManualSku(true); setF((prev) => ({ ...prev, sku: e.target.value })); }} /></div>
          <div className={`field ${isBoard ? "sm:col-span-2 lg:col-span-3" : "lg:col-span-3"}`}><label>{t("Full Name")} ({t("auto")})</label>
            <input className="inp inp-upper" value={f.fullName ?? ""}
              onChange={(e) => setF((prev) => ({ ...prev, fullName: e.target.value || undefined }))} /></div>
        </div>

        <div className="flex items-center gap-3 mt-4">
          <button className="btn" onClick={save}>{editId ? t("Update") : t("Add")}</button>
          {(editId || copyOf) && <button className="btn-ghost" onClick={reset}>{t("Cancel")}</button>}
          <TopMessage msg={msg} />
        </div>
      </div>

      <div className="mb-3 flex items-center gap-4 flex-wrap">
        <input className="inp" style={{ maxWidth: 320 }} placeholder={t("Search…")} value={q} onChange={(e) => setQ(e.target.value)} />
        <div className="flex gap-2">
          {([{ key: "all", label: t("All"), n: rows.length }, { key: "new", label: t("New"), n: newCount }, { key: "damage", label: t("Damage (product)"), n: damageCount }] as const).map((c) => (
            <button key={c.key} type="button" aria-pressed={show === c.key} onClick={() => setShow(c.key)}
              className={show === c.key ? "btn" : "btn-ghost"}>{c.label} ({c.n})</button>
          ))}
        </div>
      </div>

      <div className="card table-wrap">
        <table className="tbl tbl-tight">
          <thead><tr>
            <th>{t("Name")}</th><th>{t("Supplier")}</th><th>{t("Full Name")}</th><th>{t("Type")}</th>
            <th>{t("Category")}</th><th>{t("Product Group")}</th><th>{t("Color")}</th><th>{t("Side")}</th>
            <th className="text-right">{t("Thickness")}</th>
            <th>{t("Unit")}</th>
            <th className="text-right">{t("Price band")}</th>
            <th className="text-right">{t("List price")}</th>
            <th>{t("Comments")}</th>
            <th className="text-right">{t("Actions")}</th>
          </tr></thead>
          <tbody>
            {pageItems.map((p) => (
              <tr key={p.id}>
                <td><div className="font-medium">{dn(p)}{isNewProduct(p) && <span className="chip chip-cashed ml-2">{t("New")}</span>}{p.damage && <span className="chip chip-bounced ml-2">{t("Damage (product)")}</span>}</div>
                  {p.sku && <div className="font-mono text-[11px] muted">{p.sku}</div>}</td>
                <td className="text-sm">{supplierName.get(p.supplierId ?? "")?.label ?? "—"}
                  {p.supplierTag && <div className="text-[11px] muted">{p.supplierTag}</div>}
                  {p.manufacturer && <div className="text-[11px] muted">{t("Manufacturer")}: {p.manufacturer}</div>}</td>
                <td className="text-sm">{p.fullName ?? "—"}</td>
                <td className="text-xs">{p.type === "BOARD" ? t("Board") : t("Hardware")}</td>
                <td className="muted text-sm">{p.category ? t(p.category) : "—"}</td>
                <td className="muted text-sm">{p.productGroup ?? "—"}</td>
                <td className="muted text-sm">{[p.color, p.colorCode].filter(Boolean).join(" ") || "—"}</td>
                <td className="muted text-sm">{p.side ?? "—"}</td>
                <td className="num">{p.edgingSize ?? p.thicknessLabel ?? p.thicknessMm ?? "—"}</td>
                <td className="text-sm muted">{p.unit ? t(p.unit) : "—"}</td>
                <td className="num">{p.priceLower ?? "—"}–{p.priceUpper ?? "—"}</td>
                <td className="num">{p.listPrice ?? "—"}</td>
                <td className="text-sm muted">{p.comments ?? "—"}</td>
                <td className="text-right whitespace-nowrap">
                  <button className="btn-icon btn-icon-edit mr-1" title={t("Edit")} aria-label={t("Edit")} onClick={() => edit(p)}><EditIcon /></button>
                  <button className="btn-icon btn-icon-edit mr-1" title={t("Copy as new product")} aria-label={t("Copy as new product")}
                    onClick={() => copy(p)}><CopyIcon /></button>
                  <button className="btn-icon btn-icon-del" title={t("Delete")} aria-label={t("Delete")} onClick={() => remove(p.id)}><TrashIcon /></button>
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>

      {totalPages > 1 && (
        <div className="flex items-center justify-between mt-4 text-sm text-[#6b6960]">
          <span>{filtered.length} {t("products")} · {t("page")} {page} {t("of")} {totalPages}</span>
          <div className="flex gap-2">
            <button className="btn-ghost px-3 py-1"
                    onClick={() => setPage((p) => Math.max(1, p - 1))}
                    disabled={page === 1}>← {t("Prev")}</button>
            <button className="btn-ghost px-3 py-1"
                    onClick={() => setPage((p) => Math.min(totalPages, p + 1))}
                    disabled={page === totalPages}>{t("Next")} →</button>
          </div>
        </div>
      )}

      <QuickSupplier open={newSupplier} onClose={() => setNewSupplier(false)}
        onCreated={(s) => { setSuppliers((ss) => [...ss, s]); setF((prev) => ({ ...prev, supplierId: s.id })); }} />
    </div>
  );
}
