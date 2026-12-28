"use client";
import { endpoints, type Brand } from "@/lib/api";
import PickOrAddField from "@/components/PickOrAddField";
import { useI18n } from "@/lib/i18n";

/** Brand picker: choose from the list, or add a missing brand with "+ New brand". The value is the brand's name. */
export default function BrandField({ brands, value, onChange, onCreated }: {
  brands: Brand[]; value: string;
  onChange: (name: string) => void; onCreated: (x: Brand) => void;
}) {
  const { t } = useI18n();
  return <PickOrAddField label={t("Brand")} noneLabel={t("No brand")} newLabel={t("New brand")} nameLabel={t("Brand name")} maxLength={100}
    items={brands} value={value} create={endpoints.createBrand} onChange={onChange} onCreated={onCreated} />;
}
