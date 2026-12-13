"use client";

import { useCallback } from "react";
import DateInput from "@/components/DateInput";
import PictureField from "@/components/PictureField";
import { endpoints, type CustomerPapers } from "@/lib/api";
import { useI18n } from "@/lib/i18n";

const REQUIRED: [keyof CustomerPapers, string][] = [
  ["nid", "NID"], ["dob", "Date of birth"], ["tradeLicense", "Trade licence no"], ["tin", "TIN"], ["bin", "BIN"],
  ["securityChequeNo", "Security cheque no"], ["securityChequeBank", "Security cheque bank"],
];
/** Labels of the papers a credit customer still lacks. */
export const missingPapers = (p: CustomerPapers) => REQUIRED.filter(([k]) => !String(p[k] ?? "").trim()).map(([, label]) => label);

/** NID, licence, tax numbers, security cheque and the two pictures. `customerId` = an existing customer (loads its pictures). */
export default function CustomerPapersFields({ value, onChange, required, customerId, cols = "cols-3" }: {
  value: CustomerPapers; onChange: (patch: Partial<CustomerPapers>) => void; required: boolean; customerId?: string | null; cols?: string;
}) {
  const { t } = useI18n();
  const loadPhoto = useCallback(() => endpoints.customerPicture(customerId!, "PHOTO"), [customerId]);
  const loadCheque = useCallback(() => endpoints.customerPicture(customerId!, "CHEQUE"), [customerId]);
  const star = required ? <span className="req">*</span> : null;
  const text = (k: "nid" | "tradeLicense" | "tin" | "bin" | "securityChequeNo" | "securityChequeBank", label: string, max: number) => (
    <div className="field"><label>{t(label)} {star}</label>
      <input className="inp" maxLength={max} value={value[k] ?? ""} onChange={(e) => onChange({ [k]: e.target.value })} /></div>);
  return (
    <div className={`form-grid ${cols}`}>
      {text("nid", "NID", 40)}
      <div className="field"><label>{t("Date of birth")} {star}</label>
        <DateInput className="inp" value={value.dob ?? ""} onChange={(e) => onChange({ dob: e.target.value || undefined })} /></div>
      {text("tradeLicense", "Trade licence no", 60)}
      {text("tin", "TIN", 40)}
      {text("bin", "BIN", 40)}
      {text("securityChequeNo", "Security cheque no", 60)}
      {text("securityChequeBank", "Security cheque bank", 160)}
      <div className="field"><label>{t("Security cheque date")}</label>
        <DateInput className="inp" value={value.securityChequeDate ?? ""} onChange={(e) => onChange({ securityChequeDate: e.target.value || undefined })} /></div>
      <div className="field"><label>{t("Security cheque amount")}</label>
        <input className="inp num" type="number" min={0} step="0.01" value={value.securityChequeAmount ?? ""}
          onChange={(e) => onChange({ securityChequeAmount: e.target.value === "" ? undefined : Number(e.target.value) })} /></div>
      <PictureField label={t("Customer picture")} value={value.customerPicture} onChange={(v) => onChange({ customerPicture: v })}
        load={customerId && value.hasCustomerPicture ? loadPhoto : undefined} />
      <PictureField label={t("Cheque picture")} wide maxSide={1400} value={value.chequePicture} onChange={(v) => onChange({ chequePicture: v })}
        load={customerId && value.hasChequePicture ? loadCheque : undefined} />
    </div>
  );
}
