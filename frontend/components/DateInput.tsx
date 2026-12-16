"use client";
import { useEffect, useRef, useState } from "react";
import { Calendar } from "lucide-react";

/**
 * Date field that always shows dd/mm/yyyy, whatever the browser locale
 * (a native <input type="date"> follows the browser language, e.g. mm/dd/yyyy).
 * Drop-in for the native input: `value` and `onChange(e.target.value)` stay ISO yyyy-mm-dd.
 * Type the date or pick it from the calendar button. Digits alone are enough: 151226 or 15122026 → 15/12/2026.
 */
type Props = {
  value?: string | null;
  onChange: (e: { target: { value: string } }) => void;
  className?: string;
  min?: string;
  max?: string;
  disabled?: boolean;
  required?: boolean;
  autoFocus?: boolean;
  id?: string;
  title?: string;
};

const toText = (iso?: string | null) => {
  const m = /^(\d{4})-(\d{2})-(\d{2})/.exec(iso ?? "");
  return m ? `${m[3]}/${m[2]}/${m[1]}` : "";
};

/** "dd/mm/yyyy" (also d/m/yyyy, dd-mm-yyyy, dd.mm.yyyy) → ISO, or null if not a real date. */
function toIso(text: string): string | null {
  const m = /^(\d{1,2})[/.\-](\d{1,2})[/.\-](\d{4})$/.exec(text.trim());
  if (!m) return null;
  const d = Number(m[1]), mo = Number(m[2]), y = Number(m[3]);
  const dt = new Date(Date.UTC(y, mo - 1, d));
  if (dt.getUTCFullYear() !== y || dt.getUTCMonth() !== mo - 1 || dt.getUTCDate() !== d) return null;
  return `${m[3]}-${String(mo).padStart(2, "0")}-${String(d).padStart(2, "0")}`;
}

/** Digits typed past the day or month move on to the next part: 151 → 15/1, 15/122 → 15/12/2. */
function addSlashes(v: string): string {
  const parts = v.split(/[/.\-]/).slice(0, 3);
  for (let i = 0; i < 2; i++) {
    const p = parts[i];
    if (p !== undefined && p.length > 2) { parts[i] = p.slice(0, 2); parts[i + 1] = p.slice(2) + (parts[i + 1] ?? ""); }
  }
  if (parts[2]) parts[2] = parts[2].slice(0, 4);
  return parts.join("/");
}

/** "dd/mm/yy" → "dd/mm/yyyy". 20yy, or 19yy when that is over 20 years ahead or past `max` (birth dates). */
function fullYear(v: string, max?: string): string {
  const m = /^(\d{1,2}\/\d{1,2}\/)(\d{2})$/.exec(v);
  if (!m) return v;
  const y = 2000 + Number(m[2]);
  const old = y > new Date().getFullYear() + 20 || (!!max && y > Number(max.slice(0, 4)));
  return m[1] + (old ? y - 100 : y);
}

export default function DateInput({ value, onChange, className = "inp", min, max, disabled, ...rest }: Props) {
  const [text, setText] = useState(toText(value));
  const picker = useRef<HTMLInputElement>(null);

  // Follow the value when the parent changes it (reset, load, picker).
  useEffect(() => {
    setText((cur) => (toIso(cur) === (value || null) ? cur : toText(value)));
  }, [value]);

  const inRange = (iso: string) => (!min || iso >= min) && (!max || iso <= max);

  function typed(el: HTMLInputElement, deleting: boolean) {
    let v = el.value.replace(/[^\d/.\-]/g, "");
    // Only while adding at the end, so deleting or correcting a digit in the middle is left alone.
    if (!deleting && el.selectionStart === el.value.length) {
      v = addSlashes(v);
      // 19 and 20 may be the start of a four-digit year: those wait for more digits, or for the field to be left.
      if (!/\/(19|20)$/.test(v)) v = fullYear(v, max);
    }
    v = v.slice(0, 10);
    setText(v);
    if (v === "") { if (value) onChange({ target: { value: "" } }); return; }
    const iso = toIso(v);
    if (iso && inRange(iso) && iso !== value) onChange({ target: { value: iso } });
  }

  /** Leaving the field: finish a two-digit year, otherwise go back to the last good date. */
  function left() {
    const iso = toIso(fullYear(addSlashes(text), max));
    if (iso && inRange(iso)) {
      setText(toText(iso));
      if (iso !== value) onChange({ target: { value: iso } });
    } else setText(toText(value));
  }

  function openPicker() {
    const el = picker.current;
    if (!el) return;
    try { el.showPicker(); } catch { el.focus(); }
  }

  return (
    <span className="relative block w-full">
      <input
        {...rest}
        className={className}
        style={{ paddingRight: 26 }}
        type="text"
        inputMode="numeric"
        placeholder="dd/mm/yyyy"
        autoComplete="off"
        disabled={disabled}
        value={text}
        onChange={(e) => typed(e.target, ((e.nativeEvent as InputEvent).inputType ?? "").startsWith("delete"))}
        onBlur={left}
      />
      <button type="button" tabIndex={-1} disabled={disabled} aria-label="Calendar" onClick={openPicker}
        className="absolute right-1 bottom-0 flex h-full max-h-8 items-center disabled:opacity-40"
        style={{ color: "var(--muted)" }}>
        <Calendar size={14} />
      </button>
      {/* Hidden native input: only used for its calendar popup. */}
      <input ref={picker} type="date" tabIndex={-1} aria-hidden="true" min={min} max={max}
        value={value ?? ""} onChange={(e) => onChange({ target: { value: e.target.value } })}
        className="pointer-events-none absolute bottom-0 right-0 h-0 w-0 opacity-0" />
    </span>
  );
}
