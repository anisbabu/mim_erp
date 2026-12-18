"use client";
import { useEffect, useMemo, useState } from "react";
import SearchSelect, { type Option } from "@/components/SearchSelect";
import { endpoints, type BankAccountRec } from "@/lib/api";
import { fmtMoney } from "@/lib/fmt";
import { useI18n } from "@/lib/i18n";

// one fetch shared by every picker on the page, refreshed after a minute
let cache: { at: number; p: Promise<BankAccountRec[]> } | null = null;
function loadBanks(): Promise<BankAccountRec[]> {
  if (!cache || Date.now() - cache.at > 60_000) {
    cache = { at: Date.now(), p: endpoints.bankAccountList(true) };
    cache.p.catch(() => { cache = null; });
  }
  return cache.p;
}

/** How a bank account reads everywhere: "BRAC Bank PLC · 2065775270001", overdrafts marked (OD). */
export function bankLabel(b: Pick<BankAccountRec, "bank_name" | "account_no" | "kind">): string {
  return `${b.bank_name}${b.account_no ? ` · ${b.account_no}` : ""}${b.kind === "OD" ? " (OD)" : ""}`;
}

/** The bank accounts list (active only), shared by every picker; null while loading. */
export function useBanks(): BankAccountRec[] | null {
  const [rows, setRows] = useState<BankAccountRec[] | null>(null);
  useEffect(() => { loadBanks().then(setRows).catch(() => setRows([])); }, []);
  return rows;
}

/**
 * The one bank picker every module uses. Value is the bank's ledger code (what the vouchers post to). Lists the
 * active accounts from Accounting > Bank accounts, default bank first, overdrafts marked (OD) with what is owed.
 * With pickDefault, an empty value is filled with the default bank as soon as the list arrives.
 */
export default function BankSelect({ value, onChange, pickDefault = true, withOd = true, placeholder, autoFocus, required, className }: {
  value: string; onChange: (ledgerCode: string, bank: BankAccountRec | null) => void;
  pickDefault?: boolean; withOd?: boolean; placeholder?: string; autoFocus?: boolean; required?: boolean; className?: string;
}) {
  const { t } = useI18n();
  const banks = useBanks();
  const list = useMemo(() => (banks ?? []).filter((b) => withOd || b.kind !== "OD"), [banks, withOd]);

  useEffect(() => {
    if (!pickDefault || value || list.length === 0) return;
    const d = list.find((b) => b.default_deposit) ?? list[0];
    onChange(d.code, d);
  }, [list]);   // eslint-disable-line react-hooks/exhaustive-deps

  const opts: Option[] = useMemo(() => list.map((b) => ({
    value: b.code,
    label: bankLabel(b),
    sublabel: [b.branch, b.kind === "OD" ? `${t("owed")} ${fmtMoney(b.balance)}` : fmtMoney(b.balance), b.default_deposit ? t("Default") : null]
      .filter(Boolean).join(" · "),
    keywords: [b.bank_name, b.account_no, b.branch, b.account_name, b.code, b.kind].filter(Boolean).join(" "),
    tone: b.kind === "OD" ? "warn" : "ok",
  })), [list, t]);

  return (
    <SearchSelect options={opts} value={value} className={className} autoFocus={autoFocus} required={required}
      placeholder={placeholder ?? (banks === null ? "…" : t("Pick a bank account"))}
      onChange={(v) => onChange(v, list.find((b) => b.code === v) ?? null)} />
  );
}
