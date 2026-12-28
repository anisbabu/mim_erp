"use client";

import { useDeferredValue, useEffect, useMemo, useRef, useState } from "react";
import { useVirtualizer } from "@tanstack/react-virtual";
import { createPortal } from "react-dom";
import { useI18n } from "@/lib/i18n";
import { ENTER_FIELD, nextField } from "@/lib/enterNav";

// keywords: extra hidden text to search on (e.g. supplier, colour, thickness) - not displayed
// tone: optional colour of the row - "ok" green, "warn" amber, "bad" red (e.g. stock on hand / sold out / none)
// searchOnly: left out of the list until the user types something (e.g. out-of-stock products)
export type Option = { value: string; label: string; sublabel?: string; keywords?: string; tone?: "ok" | "warn" | "bad"; searchOnly?: boolean };

const TONE: Record<NonNullable<Option["tone"]>, { bg: string; bar: string }> = {
  ok:   { bg: "rgba(16, 185, 129, 0.12)", bar: "#10b981" },
  warn: { bg: "rgba(245, 158, 11, 0.14)", bar: "#f59e0b" },
  bad:  { bg: "rgba(239, 68, 68, 0.11)",  bar: "#ef4444" },
};

// lowercase words, split at punctuation and at letter/number boundaries: "P5126" -> p, 5126; "12mela" -> 12, mela.
// \p{M} keeps Bangla vowel signs inside their word.
// A lone "x" between two numbers is a size separator and is dropped: "4x25", "4 X 25", "4*25" -> 4, 25.
function searchTokens(s: string): string[] {
  const t = s.toLowerCase().split(/[^\p{L}\p{M}\p{N}]+/u).flatMap((x) => x.match(/\p{N}+|[\p{L}\p{M}]+/gu) ?? []);
  return t.filter((w, i) => !(w === "x" && isNum(t[i - 1]) && isNum(t[i + 1])));
}
// searchOnly rows (out of stock) go below the rest; order is otherwise kept
const stockFirst = (list: Option[]) => [...list.filter((o) => !o.searchOnly), ...list.filter((o) => o.searchOnly)];
const isNum = (w?: string) => !!w && /^\p{N}+$/u.test(w);

// true if word w is within one edit (insert/delete/replace) of the start of token tk
function nearPrefix(w: string, tk: string): boolean {
  for (const len of [w.length - 1, w.length, w.length + 1]) {
    if (len < 1 || len > tk.length) continue;
    if (editDistance(w, tk.slice(0, len)) <= 1) return true;
  }
  return false;
}
function editDistance(a: string, b: string): number {
  let prev = Array.from({ length: b.length + 1 }, (_, j) => j);
  for (let i = 1; i <= a.length; i++) {
    const cur = [i];
    for (let j = 1; j <= b.length; j++)
      cur[j] = Math.min(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + (a[i - 1] === b[j - 1] ? 0 : 1));
    prev = cur;
  }
  return prev[b.length];
}

// Searchable dropdown ("select to search"). Keyboard + click, filters as you type.
// Dropdown is portalled to document.body so it is never clipped by overflow:auto parents.
// The list is virtualized: only the rows in view are in the DOM, so thousands of products open instantly.
export default function SearchSelect({
  options, value, onChange, placeholder: placeholderProp, disabled, className, autoOpen, autoFocus, required, enterNext = true, onEnterEmpty, under,
}: {
  options: Option[];
  value: string;
  onChange: (v: string) => void;
  placeholder?: string;
  disabled?: boolean;
  className?: string;
  autoOpen?: boolean;   // open the list as soon as the field appears (page load, new line), ready to type
  autoFocus?: boolean;  // only put the cursor on the field; Enter or typing opens the list
  // Mouse-free forms: Enter on the closed field opens the list, Enter on a row picks it and goes to the next field.
  // Enter with nothing typed keeps the current value and goes on. If the field is empty: onEnterEmpty when given,
  // `required` keeps the list open, otherwise the field is skipped. enterNext={false} = stay on the field (filters).
  required?: boolean;
  enterNext?: boolean;
  onEnterEmpty?: () => void;
  under?: boolean;      // open right below the field (short lists), not as a tall panel from the top of the screen
}) {
  const { t } = useI18n();
  const placeholder = placeholderProp ?? t("Search…");
  const [open, setOpen] = useState(false);
  const [q, setQ] = useState("");
  const [hi, setHi] = useState(0);
  const [pos, setPos] = useState<{ top: number; left: number; width: number; listH: number } | null>(null);
  const boxRef = useRef<HTMLDivElement>(null);
  const dropRef = useRef<HTMLDivElement>(null);
  const btnRef = useRef<HTMLButtonElement>(null);
  const listRef = useRef<HTMLDivElement>(null);
  // false while a list that opened by itself has had no typing or arrow keys yet:
  // Enter then leaves the field as it is instead of picking the first row by accident
  const touched = useRef(true);
  // Enter has just finished this field and there was no next one: the next Enter saves the form, not reopen the list
  const passed = useRef(false);

  const selected = useMemo(() => options.find((o) => o.value === value) || null, [options, value]);

  // what the list shows before anything is typed; the current value always stays in it
  const browse = useMemo(() => options.filter((o) => !o.searchOnly || o.value === value), [options, value]);

  // split every option into search words once per options list, not on every keystroke
  const tokens = useMemo(
    () => options.map((o) => searchTokens(`${o.label} ${o.sublabel ?? ""} ${o.keywords ?? ""}`)),
    [options]);

  const labelTokens = useMemo(() => options.map((o) => searchTokens(o.label)), [options]);

  // typing updates the box at once; the (heavier) filtering follows a moment later
  const dq = useDeferredValue(q);

  function search(text: string): Option[] {
    const words = searchTokens(text);
    if (words.length === 0) return browse;
    // a full name typed: show that name only, not others that merely contain the same words
    // ("12mm garjon ply (ahmed)" hides "12MM DAMAGE GARJON PLY (AHMED)"). Names that carry on from
    // the typed text stay below it, so "Rahim" does not hide "Rahim Store".
    const full: Option[] = [], longer: Option[] = [];
    options.forEach((o, i) => {
      const name = labelTokens[i], last = words.length - 1;
      if (!words.every((w, k) => name[k] === w || (k === last && !isNum(w) && !!name[k]?.startsWith(w)))) return;
      (name.length === words.length && name[last] === words[last] ? full : longer).push(o);
    });
    if (full.length) return [...stockFirst(full), ...stockFirst(longer)];
    // every typed word must start some word of the option (label, sublabel or keywords), in any order:
    // "18 ahmed ply" / "12mela" / "12 mela" - numbers match whole-number starts, so "12" never hits SKU "P5126"
    // Ranked in tiers, list order kept within a tier:
    //   1 exact - numbers equal ("handle 12" -> 12MM before 128MM), words by start
    //   2 number prefix - "12" also finds 128 / 1200
    //   3 typo - one-letter slip in a 4+ letter word ("ahamed" finds "Ahmed"); never for numbers
    const exact: Option[] = [], numPrefix: Option[] = [], fuzzy: Option[] = [];
    options.forEach((o, i) => {
      const toks = tokens[i];
      const hit = (w: string) => toks.some((tk) => tk.startsWith(w));
      const hitExact = (w: string) => (isNum(w) ? toks.includes(w) : hit(w));
      if (words.every(hitExact)) exact.push(o);
      else if (words.every(hit)) numPrefix.push(o);
      else if (words.every((w) => hit(w) || (w.length >= 4 && !/\p{N}/u.test(w) && toks.some((tk) => nearPrefix(w, tk))))) fuzzy.push(o);
    });
    return stockFirst([...exact, ...numPrefix, ...fuzzy]);
  }
  const filtered = useMemo(() => search(dq), [dq, options, browse, tokens, labelTokens]); // eslint-disable-line react-hooks/exhaustive-deps

  const hic = Math.min(hi, Math.max(filtered.length - 1, 0));

  const virt = useVirtualizer({
    count: open ? filtered.length : 0,
    getScrollElement: () => listRef.current,
    estimateSize: (i) => (filtered[i]?.sublabel ? 44 : 36),
    overscan: 8,
  });

  // keep the highlighted row in view while arrowing through the list
  useEffect(() => {
    if (open && hic >= 0 && filtered.length) virt.scrollToIndex(hic, { align: "auto" });
  }, [hic, open]); // eslint-disable-line react-hooks/exhaustive-deps

  useEffect(() => {
    function onDoc(e: MouseEvent) {
      const inBox  = boxRef.current?.contains(e.target as Node);
      const inDrop = dropRef.current?.contains(e.target as Node);
      if (!inBox && !inDrop) { setOpen(false); setQ(""); }
    }
    document.addEventListener("mousedown", onDoc);
    return () => document.removeEventListener("mousedown", onDoc);
  }, []);

  function toggle() {
    if (open) { setOpen(false); return; }
    touched.current = true;
    setHi(0);
    openList();
  }

  function openList() {
    if (disabled) return;
    if (boxRef.current) {
      const r = boxRef.current.getBoundingClientRect();
      // at least 420px wide so long names/sublabels aren't cramped in a narrow table column,
      // but never wider than the viewport allows from the field's own left edge
      const width = Math.min(Math.max(r.width, 420), window.innerWidth - 32);
      const left = Math.min(r.left + window.scrollX, window.scrollX + window.innerWidth - width - 16);

      // pinned near the top of the current viewport, full height — not anchored under the field,
      // so it's always a big panel regardless of where the field sits on the page (the last row of
      // a long table used to open a list mostly hidden below the screen)
      const margin = 16, searchBarH = 54;
      if (under) {
        const listH = Math.min(420, Math.max(160, window.innerHeight - r.bottom - 4 - searchBarH - margin));
        // a field low on the screen: moved up just enough to stay in view
        const top = Math.max(margin, Math.min(r.bottom + 4, window.innerHeight - margin - searchBarH - listH));
        setPos({ top: window.scrollY + top, left, width, listH });
      } else {
        const top = window.scrollY + margin;
        const listH = Math.max(200, window.innerHeight - margin * 2 - searchBarH);
        setPos({ top, left, width, listH });
      }
    }
    setOpen(true);
  }

  // the current value is highlighted, or nothing: arrow down then starts at the first row
  function openUntouched() {
    touched.current = false;
    setHi(browse.findIndex((o) => o.value === value));
    openList();
  }
  // the value can be filled in while the list is already open (e.g. the only warehouse with stock): follow it
  useEffect(() => {
    if (open && !touched.current) setHi(browse.findIndex((o) => o.value === value));
  }, [value]); // eslint-disable-line react-hooks/exhaustive-deps
  const openRef = useRef(openUntouched);
  openRef.current = openUntouched;

  // offsetParent is null for the hidden copy on pages that render both a desktop row and a mobile card
  useEffect(() => { if (autoOpen && btnRef.current?.offsetParent) openUntouched(); else if (autoFocus) btnRef.current?.focus(); }, []); // eslint-disable-line react-hooks/exhaustive-deps

  // Enter in the previous field lands here: open straight away
  useEffect(() => {
    const btn = btnRef.current;
    const onEnterField = () => openRef.current();
    btn?.addEventListener(ENTER_FIELD, onEnterField);
    return () => btn?.removeEventListener(ENTER_FIELD, onEnterField);
  }, []);

  // closing hands focus back to the field, so Tab carries on to the next field of the form
  function close() { setOpen(false); setQ(""); btnRef.current?.focus(); }
  function pick(v: string) { onChange(v); close(); }

  function enterInList() {
    if (touched.current) {
      // a fast typist's Enter can come before the list has caught up with the text
      const row = (dq === q ? filtered : search(q))[Math.max(hic, 0)];
      if (!row) return;
      pick(row.value);
    } else if (!selected && onEnterEmpty) { close(); onEnterEmpty(); return; }
    else if (!selected && required) return;
    else close();
    if (!enterNext) return;
    passed.current = true;
    // wait for the page to show fields that depend on this choice (e.g. Bank -> Bank ledger)
    setTimeout(() => { if (btnRef.current && document.activeElement === btnRef.current) nextField(btnRef.current, false); });
  }

  const row = (o: Option, i: number) => (
    <button type="button" onMouseMove={(e) => { if (e.movementX || e.movementY) setHi(i); }} onClick={() => pick(o.value)}
      className={`w-full text-left px-3 py-2 text-sm transition-colors ${
        i === hic ? "bg-brand-soft" : o.value === value ? "bg-slate-50" : "bg-white"
      }`}
      // coloured rows (products): the row under the mouse / arrow keys turns solid blue with white text
      style={o.tone ? { boxShadow: `inset ${i === hic ? 6 : 3}px 0 0 ${TONE[o.tone].bar}`,
                        ...(i === hic ? { background: "var(--brand)", color: "#fff" } : { background: TONE[o.tone].bg }) } : undefined}>
      <div className={`truncate ${i === hic ? "font-semibold" : ""}`}>{o.label}</div>
      {o.sublabel && <div className={`text-[12px] truncate ${o.tone && i === hic ? "" : "muted"}`}>{o.sublabel}</div>}
    </button>
  );

  return (
    <div className={`relative ${className ?? ""}`} ref={boxRef}>
      <button type="button" ref={btnRef} disabled={disabled} onClick={toggle} onBlur={() => { passed.current = false; }}
        onKeyDown={(e) => {
          if (enterNext && !open && !passed.current && e.key === "Enter" && !e.ctrlKey && !e.metaKey && !e.altKey) {
            e.preventDefault();
            if (!e.repeat) openUntouched();
            return;
          }
          // start typing on the focused field to search straight away
          if (open || e.ctrlKey || e.metaKey || e.altKey || e.key.length !== 1 || e.key === " ") return;
          e.preventDefault();
          setQ(e.key); setHi(0);
          toggle();
        }}
        className="inp text-left flex items-center justify-between" style={{ width: "100%" }}>
        <span className={selected && value ? "" : "text-[#8b929b] font-normal"}
              style={{ overflow: "hidden", textOverflow: "ellipsis", whiteSpace: "nowrap" }}>
          {selected ? selected.label : placeholder}
        </span>
        <span className="text-[#8b929b] ml-2">▾</span>
      </button>

      {open && pos && createPortal(
        <div ref={dropRef} className="card shadow-pop"
             style={{ position: "absolute", top: pos.top, left: pos.left, width: pos.width, zIndex: 9999 }}>
          <div className="p-2 border-b border-slate-200">
            <input autoFocus className="inp" placeholder={placeholder} value={q}
              onChange={(e) => { touched.current = true; setQ(e.target.value); setHi(0); }}
              onKeyDown={(e) => {
                if (e.key === "ArrowDown") { e.preventDefault(); touched.current = true; setHi(Math.min(hic + 1, filtered.length - 1)); }
                else if (e.key === "ArrowUp") { e.preventDefault(); touched.current = true; setHi(Math.max(hic - 1, 0)); }
                else if (e.key === "Enter") {
                  e.preventDefault();
                  if (e.repeat) return;   // key still held from the previous field
                  enterInList();
                }
                else if (e.key === "Escape") { e.stopPropagation(); close(); }   // closes the list, not the drawer around it
                // the list lives at the end of <body>: go back to the field first so Tab moves on from there
                else if (e.key === "Tab") close();
              }} />
          </div>
          <div ref={listRef} style={{ maxHeight: pos.listH, overflowY: "auto" }}>
            {filtered.length === 0 && <div className="px-3 py-2 text-sm muted">{t("No matches")}</div>}
            <div style={{ height: virt.getTotalSize(), position: "relative" }}>
              {virt.getVirtualItems().map((v) => (
                <div key={filtered[v.index].value} data-index={v.index} ref={virt.measureElement}
                     style={{ position: "absolute", top: 0, left: 0, width: "100%", transform: `translateY(${v.start}px)` }}>
                  {row(filtered[v.index], v.index)}
                </div>
              ))}
            </div>
          </div>
        </div>,
        document.body
      )}
    </div>
  );
}
