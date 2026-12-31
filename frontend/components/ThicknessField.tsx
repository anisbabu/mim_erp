"use client";
import { useMemo } from "react";
import PickOrAddField from "@/components/PickOrAddField";
import type { Product } from "@/lib/api";
import { edgingSizesFor, parseEdgingSize, parseThickness, thicknessesFor } from "@/lib/productForm";
import { useI18n } from "@/lib/i18n";

type Size = Pick<Partial<Product>, "thicknessMm" | "thicknessLabel" | "edgingSize">;

/**
 * Thickness of a board, or the size of an edging. A size that is not in the list is typed under "+ New thickness";
 * it is kept on the product, and once saved it is offered for every product of that category.
 */
export default function ThicknessField({ f, products, onChange }: {
  f: Partial<Product>; products: Product[]; onChange: (size: Size) => void;
}) {
  const { t } = useI18n();
  const edging = f.category === "EDGING";
  const mm = f.thicknessMm == null ? null : Number(f.thicknessMm);
  // 2/3 and the like: the number can't say it, so the saved text is shown
  const value = edging ? f.edgingSize ?? "" : mm == null ? "" : f.thicknessLabel || String(mm);
  const names = useMemo(() => {
    if (edging) return edgingSizesFor(products, f.edgingSize);
    return thicknessesFor(f.category, products, mm ?? undefined).map((v) => (v === mm && f.thicknessLabel ? f.thicknessLabel : String(v)));
  }, [edging, products, f.category, f.edgingSize, f.thicknessLabel, mm]);

  function pick(name: string) {
    if (name === value) return;
    onChange(edging ? { edgingSize: name || undefined, thicknessMm: undefined, thicknessLabel: undefined }
      : { thicknessMm: name ? Number(name) : undefined, thicknessLabel: undefined, edgingSize: undefined });
  }
  async function create(typed: string) {
    const name = edging ? parseEdgingSize(typed) : parseThickness(typed)?.toString();
    if (!name) throw new Error(edging ? t("Write the size like 1X22.") : t("Write a number above 0 and up to 100, with at most 2 decimals."));
    return { id: name, name };
  }

  const unit = edging ? "" : ` (${t(f.category === "LOOSE VENEER" ? "INCH" : "MM")})`;
  return (
    <PickOrAddField key={f.category} label={<>{t("Thickness")}{unit} <span className="req">*</span></>} noneLabel={`— ${t("Select")} —`}
      newLabel={t("New thickness")} nameLabel={t("Thickness") + unit} maxLength={20}
      items={names.map((n) => ({ id: n, name: n }))} value={value} create={create} onChange={pick} onCreated={() => {}} />
  );
}
