// Number and date formatting shared by every accounting screen.

const money = new Intl.NumberFormat("en-IN", { minimumFractionDigits: 2, maximumFractionDigits: 2 });

/**
 * Accounting format: lakh/crore grouping, two decimals, negatives in brackets, zero as an en dash.
 * @param zero what to show for exactly zero ("–" by default; pass "0.00" where a zero must be visible)
 */
export function fmtMoney(n: number | string | null | undefined, zero = "–"): string {
  if (n === null || n === undefined || n === "") return "";
  const v = Number(n);
  if (!Number.isFinite(v)) return "";
  if (Math.abs(v) < 0.005) return zero;
  const s = money.format(Math.abs(v));
  return v < 0 ? `(${s})` : s;
}

/** Signed balance with Dr / Cr suffix (debit-positive input), e.g. "1,250.00 Dr". */
export function fmtDrCr(n: number | string | null | undefined): string {
  const v = Number(n ?? 0);
  if (!Number.isFinite(v) || Math.abs(v) < 0.005) return "–";
  return `${money.format(Math.abs(v))} ${v > 0 ? "Dr" : "Cr"}`;
}

/** Search text of a sales number: as saved, plus as printed (SO-2026-000023 prints as SI#000023, DC- as CN#, SC# as TN#). */
export function docNoSearch(no: string): string {
  const m = /^(SO|DC|SC)[-#](?:\d{4}-)?(\d+)$/.exec(no);
  return (m ? `${no} ${{ SO: "SI", DC: "CN", SC: "TN" }[m[1] as "SO" | "DC" | "SC"]}#${m[2]}` : no).toLowerCase();
}

/** Download a CSV (opens correctly in Excel, including Bangla text). */
export function downloadCsv(filename: string, rows: (string | number | null | undefined)[][]) {
  const esc = (c: string | number | null | undefined) => {
    const s = c === null || c === undefined ? "" : String(c);
    return /[",\n]/.test(s) ? `"${s.replace(/"/g, '""')}"` : s;
  };
  const csv = "﻿" + rows.map((r) => r.map(esc).join(",")).join("\r\n");
  const url = URL.createObjectURL(new Blob([csv], { type: "text/csv;charset=utf-8" }));
  const a = document.createElement("a");
  a.href = url; a.download = filename;
  document.body.appendChild(a); a.click(); a.remove();
  URL.revokeObjectURL(url);
}

/** Today's date (yyyy-mm-dd) in the user's local time zone - not UTC, which is a day behind in Bangladesh before 6 am. */
export const today = () => { const d = new Date(); return new Date(d.getTime() - d.getTimezoneOffset() * 60000).toISOString().slice(0, 10); };
