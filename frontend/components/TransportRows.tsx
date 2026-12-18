"use client";
import { useI18n } from "@/lib/i18n";

/** Sum of the transport rows (blank rows count as 0). */
export const transportSum = (rows: string[]) => rows.reduce((s, v) => s + (Number(v) || 0), 0);

/**
 * Transport charges as a stack of amounts: one row by default, "+ Add transport" for more, × to drop one.
 * Amounts only: the order keeps just their total, so the invoice prints one Transport line.
 */
export default function TransportRows({ rows, onChange, width = 120 }: {
  rows: string[]; onChange: (rows: string[]) => void; width?: number;
}) {
  const { t } = useI18n();
  const set = (i: number, v: string) => onChange(rows.map((r, k) => (k === i ? v : r)));
  return (
    <div className="flex flex-col items-end gap-1">
      {rows.map((v, i) => (
        <div key={i} className="relative">
          <input className="inp text-right tabular-nums" style={{ width }} type="number" min={0} placeholder="0"
            aria-label={`${t("Transport charge")} ${i + 1}`} autoFocus={i > 0 && i === rows.length - 1 && !v}
            value={v} onChange={(e) => set(i, e.target.value)} />
          {rows.length > 1 && (
            <button type="button" className="absolute text-lg leading-none" title={t("Remove")} aria-label={t("Remove")}
              style={{ left: "100%", top: "50%", transform: "translateY(-50%)", marginLeft: 6, color: "#b3261e" }}
              onClick={() => onChange(rows.filter((_, k) => k !== i))}>×</button>
          )}
        </div>
      ))}
      <button type="button" className="text-xs text-brand hover:underline" onClick={() => onChange([...rows, ""])}>
        + {t("Add transport")}
      </button>
    </div>
  );
}
