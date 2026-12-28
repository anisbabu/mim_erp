"use client";

import { useEffect, useState } from "react";
import Select from "@/components/Select";
import Drawer from "@/components/Drawer";
import { endpoints, type Brand, type ColorCode, type Product, type Supplier } from "@/lib/api";
import { followBanglaName } from "@/lib/banglaName";
import { useI18n } from "@/lib/i18n";
import TopMessage from "@/components/TopMessage";
import BrandField from "@/components/BrandField";
import ColorCodeField from "@/components/ColorCodeField";
import {
  CATEGORIES, EDGING_SIZES, VENEER_THICKNESSES, HW_UNITS,
  thicknessOptionsFor, colorOptionsFor, unitForCategory, genBoardSku, genHardwareSku, SIDES,
  missingProductFields, productSaveBody, withBoardName, formFullName,
} from "@/lib/productForm";

/**
 * Right-hand drawer to add a product without leaving the purchase screen —
 * for when the supplier picked on the order has no product in the system yet.
 * Covers the same required fields as the full editor (app/master/products);
 * plus the brand, which goes into the full name; extras like product group are left to that page.
 */
export default function QuickProduct({ open, onClose, suppliers, initialSupplierId, onCreated }: {
  open: boolean; onClose: () => void; suppliers: Supplier[]; initialSupplierId?: string;
  onCreated: (p: Product) => void;
}) {
  const { t } = useI18n();
  const blank: Partial<Product> = { type: "BOARD", unit: "PCS" };
  const [f, setF] = useState<Partial<Product>>(blank);
  const [brands, setBrands] = useState<Brand[]>([]);
  const [colorCodes, setColorCodes] = useState<ColorCode[]>([]);
  const [autoName, setAutoName] = useState(true);   // board name built from the fields; false once typed by hand
  const [manualSku, setManualSku] = useState(false);
  const [err, setErr] = useState("");
  const [busy, setBusy] = useState(false);

  useEffect(() => { if (open) { endpoints.brands().then(setBrands).catch(() => {}); endpoints.colorCodes().then(setColorCodes).catch(() => {}); } }, [open]);

  useEffect(() => {
    if (open) setF({ ...blank, supplierId: initialSupplierId });
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open, initialSupplierId]);

  useEffect(() => {
    if (manualSku) return;
    const sku = f.type === "BOARD" ? genBoardSku(f, suppliers) : genHardwareSku(f, suppliers);
    if (sku) setF((prev) => ({ ...prev, sku }));
  }, [f.thicknessMm, f.edgingSize, f.name, f.category, f.color, f.colorCode, f.side, f.supplierId, f.type, manualSku, suppliers]); // eslint-disable-line react-hooks/exhaustive-deps

  useEffect(() => {
    setF((prev) => withBoardName(prev, autoName));
  }, [f.type, f.thicknessMm, f.edgingSize, f.category, f.color, f.colorCode, f.side, f.supplierTag, autoName]);

  useEffect(() => {
    setF((prev) => ({ ...prev, fullName: formFullName(prev, autoName) }));
  }, [f.type, f.thicknessMm, f.edgingSize, f.name, f.category, f.color, f.colorCode, f.side, f.supplierTag, autoName]);

  function close() { setF(blank); setAutoName(true); setManualSku(false); setErr(""); onClose(); }

  function handleType(type: "BOARD" | "HARDWARE") {
    setAutoName(true);
    setF((prev) => ({ supplierId: prev.supplierId, type, unit: type === "BOARD" ? "PCS" : undefined }));
  }
  function handleCategory(category: string) {
    setF((prev) => ({
      ...prev, category: category || undefined, thicknessMm: undefined, edgingSize: undefined, color: undefined, colorCode: undefined, side: undefined,
      unit: unitForCategory(category),
    }));
  }

  const isBoard = f.type === "BOARD";
  const lockedSupplier = !!initialSupplierId;

  async function save() {
    setErr("");
    const missing = missingProductFields(f, t);
    if (missing.length) { setErr(`${t("Required")}: ${missing.join(", ")}`); return; }
    if (f.priceLower != null && f.priceUpper != null && Number(f.priceLower) > Number(f.priceUpper)) { setErr(t("Price (low) cannot be above Price (high)")); return; }
    setBusy(true);
    try {
      const p = await endpoints.saveProduct(productSaveBody(f));
      onCreated(p);
      close();
    } catch (e: any) { setErr(e.message); } finally { setBusy(false); }
  }

  return (
    <Drawer open={open} title={t("New product")} subtitle={t("Added to the product list and selected for this order.")} onClose={close}
      footer={<>
        <button className="btn-ghost" onClick={close}>{t("Cancel")}</button>
        <button className="btn" onClick={save} disabled={busy}>{busy ? t("Saving…") : t("Save")}</button>
      </>}>
      <div>
        <div className="field"><label>{t("Type")} <span className="req">*</span></label>
          <Select className="inp" value={f.type} onChange={(e) => handleType(e.target.value as "BOARD" | "HARDWARE")}>
            <option value="BOARD">{t("Board")}</option>
            <option value="HARDWARE">{t("Hardware")}</option>
          </Select></div>

        {isBoard && (
          <div className="form-grid cols-2 mt-3">
            <div className="field"><label>{t("Category")} <span className="req">*</span></label>
              <Select className="inp" value={f.category ?? ""} onChange={(e) => handleCategory(e.target.value)}>
                <option value="">— {t("Select")} —</option>
                {CATEGORIES.map((c) => <option key={c} value={c}>{c}</option>)}
              </Select></div>
            {f.category === "EDGING" ? (
              <div className="field"><label>{t("Thickness")} <span className="req">*</span></label>
                <Select className="inp" value={f.edgingSize ?? ""} onChange={(e) => setF({ ...f, edgingSize: e.target.value || undefined })}>
                  <option value="">— {t("Select")} —</option>
                  {EDGING_SIZES.map((v) => <option key={v} value={v}>{v}</option>)}
                </Select></div>
            ) : f.category === "LOOSE VENEER" ? (
              <div className="field"><label>{t("Thickness")} (INCH) <span className="req">*</span></label>
                <Select className="inp" value={f.thicknessMm ?? ""} onChange={(e) => setF({ ...f, thicknessMm: e.target.value ? Number(e.target.value) : undefined })}>
                  <option value="">— {t("Select")} —</option>
                  {VENEER_THICKNESSES.map((v) => <option key={v} value={v}>{v}</option>)}
                </Select></div>
            ) : (
              <div className="field"><label>{t("Thickness")} (MM) <span className="req">*</span></label>
                <Select className="inp" value={f.thicknessMm ?? ""} onChange={(e) => setF({ ...f, thicknessMm: e.target.value ? Number(e.target.value) : undefined })}>
                  <option value="">— {t("Select")} —</option>
                  {thicknessOptionsFor(f.category, f.thicknessMm).map((v) => <option key={v} value={v}>{v}</option>)}
                </Select></div>
            )}
          </div>
        )}

        <div className="field mt-3"><label>{t("Name")} {isBoard && <>({t("auto")}) </>}<span className="req">*</span></label>
          <input className="inp inp-upper" autoFocus value={f.name ?? ""} onChange={(e) => { setAutoName(false); setF((prev) => ({ ...prev, name: e.target.value, nameBn: followBanglaName(prev, e.target.value) })); }}
                  onBlur={() => { if (!f.name?.trim()) setAutoName(true); }} /></div>
        <div className="field mt-3"><label>{t("Name (Bangla)")} ({t("auto")})</label>
          <input className="inp" value={f.nameBn ?? ""} onChange={(e) => setF({ ...f, nameBn: e.target.value })} /></div>

        {isBoard && (
          <>
          <div className="field mt-3"><label>{t("Color")}</label>
            <Select className="inp" value={f.color ?? ""} onChange={(e) => setF({ ...f, color: e.target.value || undefined })}>
              <option value="">— {t("Select")} —</option>
              {colorOptionsFor(f.category).map((c) => <option key={c} value={c}>{c}</option>)}
            </Select></div>
          <div className="mt-3">
            <ColorCodeField codes={colorCodes} value={f.colorCode ?? ""}
              onChange={(name) => setF((prev) => ({ ...prev, colorCode: name || undefined }))}
              onCreated={(x) => setColorCodes((cs) => [...cs.filter((y) => y.id !== x.id), x].sort((a, b) => a.name.localeCompare(b.name)))} />
          </div>
          <div className="field mt-3"><label>{t("One Side/Both Side")}</label>
            <Select className="inp" value={f.side ?? ""} onChange={(e) => setF({ ...f, side: e.target.value || undefined })}>
              <option value="">— {t("Select")} —</option>
              {SIDES.map((x) => <option key={x.value} value={x.value} data-keywords={x.label}>{x.value} ({t(x.label)})</option>)}
            </Select></div>
          </>
        )}

        <div className="form-grid cols-2 mt-3">
          <div className="field"><label>{t("Supplier")} {isBoard && <span className="req">*</span>}</label>
            {lockedSupplier
              ? <input className="inp" disabled value={suppliers.find((s) => s.id === f.supplierId)?.name ?? ""} />
              : <Select className="inp" value={f.supplierId ?? ""} onChange={(e) => setF({ ...f, supplierId: e.target.value || undefined })}>
                  <option value="">— {isBoard ? t("Select") : t("None")} —</option>
                  {suppliers.map((s) => <option key={s.id} value={s.id}>{s.name}</option>)}
                </Select>}
          </div>
          <div className="field"><label>{t("Unit")} <span className="req">*</span></label>
            {isBoard
              ? <input className="inp" value={f.unit ?? unitForCategory(f.category)} disabled />
              : <Select className="inp" value={f.unit ?? ""} onChange={(e) => setF({ ...f, unit: e.target.value || undefined })}>
                  <option value="">— {t("Select")} —</option>
                  {HW_UNITS.map((u) => <option key={u} value={u}>{u}</option>)}
                </Select>}
          </div>
        </div>

        <div className="form-grid cols-2 mt-3">
          <div className="field"><label>{t("Price")} ({t("low")})</label>
            <input className="inp num" type="number" value={f.priceLower ?? ""}
              onChange={(e) => setF({ ...f, priceLower: e.target.value ? Number(e.target.value) : undefined })} /></div>
          <div className="field"><label>{t("Price")} ({t("high")})</label>
            <input className="inp num" type="number" value={f.priceUpper ?? ""}
              onChange={(e) => setF({ ...f, priceUpper: e.target.value ? Number(e.target.value) : undefined })} /></div>
          <div className="field"><label>{t("List price")}</label>
            <input className="inp num" type="number" min={0} value={f.listPrice ?? ""}
              onChange={(e) => setF({ ...f, listPrice: e.target.value ? Number(e.target.value) : undefined })} /></div>
        </div>

        <div className="mt-3">
          <BrandField brands={brands} value={f.supplierTag ?? ""}
            onChange={(name) => setF((prev) => ({ ...prev, supplierTag: name || undefined }))}
            onCreated={(b) => setBrands((bs) => bs.some((x) => x.id === b.id) ? bs : [...bs, b].sort((a, c) => a.name.localeCompare(c.name)))} />
        </div>

        <div className="field mt-3"><label>{t("Code")} (auto)</label>
          <input className="inp font-mono" value={f.sku ?? ""}
            onChange={(e) => { setManualSku(true); setF((prev) => ({ ...prev, sku: e.target.value })); }} /></div>

        <TopMessage err={err} />
      </div>
    </Drawer>
  );
}
