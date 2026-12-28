"use client";
import { endpoints, type ColorCode } from "@/lib/api";
import PickOrAddField from "@/components/PickOrAddField";
import { useI18n } from "@/lib/i18n";

/** Colour code of a board: choose from the list, or add a missing code with "+ New code". */
export default function ColorCodeField({ codes, value, onChange, onCreated }: {
  codes: ColorCode[]; value: string;
  onChange: (name: string) => void; onCreated: (x: ColorCode) => void;
}) {
  const { t } = useI18n();
  return <PickOrAddField label={t("Color Code")} noneLabel={t("No code")} newLabel={t("New code")} nameLabel={t("Color Code")} maxLength={40}
    items={codes} value={value} create={endpoints.createColorCode} onChange={onChange} onCreated={onCreated} />;
}
