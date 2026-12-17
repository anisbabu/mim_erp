"use client";
import { useEffect, useMemo, useRef, useState, type ReactNode } from "react";
import { createPortal } from "react-dom";
import { AlertCircle, CheckCircle2, X } from "lucide-react";
import { useI18n } from "@/lib/i18n";

/** step = from useStepCheck (a field is missing). */
export type Msg = { kind: "ok" | "err"; text: string; step?: boolean } | null | undefined;

/** Sent by useStepCheck when nothing is missing any more on Save: an old "missing field" message has done its job. */
export const STEP_OK = "mim:step-ok";

/**
 * The message of a form (saved / not saved and why), shown as a coloured bar fixed at the top of the
 * screen, just under the navbar, so it is seen whatever the scroll position.
 * Every message stays until the user closes it (cross or Esc) or a newer one replaces it; there is no timer.
 * The page clearing its state does not hide a success or "missing field" message; it does clear an error,
 * because the page does that when it tries again.
 * Pass `msg` ({kind, text}, from state), `err` (error text) or `ok` (success text).
 * A new `msg` object always shows again, even with the same text as before (Save clicked twice).
 * `children` = extra actions (Print, Download…).
 */
export default function TopMessage({ msg, err, ok: okText, children }:
  { msg?: Msg; err?: string | null; ok?: string | null; children?: ReactNode }) {
  const { t } = useI18n();
  const live: Msg = useMemo(() => msg ?? (err ? { kind: "err", text: err } : okText ? { kind: "ok", text: okText } : null),
    [msg, err, okText]);
  const [m, setShown] = useState<Msg>(null);
  const closed = useRef(new WeakSet<object>());   // closed by the user: never comes back
  const actions = useRef<ReactNode>(null);
  if (live && live === m) actions.current = children;   // the buttons stay with their own message
  const [mounted, setMounted] = useState(false);
  useEffect(() => setMounted(true), []);

  useEffect(() => {
    if (live) { if (!closed.current.has(live)) { actions.current = children; setShown(live); } }
    else setShown((old) => (old && (old.kind === "ok" || old.step) ? old : null));
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [live]);

  useEffect(() => {
    const onStepOk = () => setShown((old) => (old?.step ? null : old));
    window.addEventListener(STEP_OK, onStepOk);
    return () => window.removeEventListener(STEP_OK, onStepOk);
  }, []);

  const close = () => { if (m) closed.current.add(m); setShown(null); };

  // Esc closes the message first; the drawer or list under it needs another Esc, so typed data is not lost
  useEffect(() => {
    if (!m || !m.text) return;
    const onKey = (e: KeyboardEvent) => {
      if (e.key !== "Escape") return;
      e.stopPropagation();
      closed.current.add(m); setShown(null);
    };
    window.addEventListener("keydown", onKey, true);
    return () => window.removeEventListener("keydown", onKey, true);
  }, [m]);

  if (!m || !m.text || !mounted) return null;
  const ok = m.kind === "ok";
  return createPortal(
    <div className={`top-msg ${ok ? "is-ok" : "is-err"}`} role={ok ? "status" : "alert"} aria-live={ok ? "polite" : "assertive"}>
      {ok ? <CheckCircle2 size={20} className="shrink-0" /> : <AlertCircle size={20} className="shrink-0" />}
      <span className="flex-1 min-w-0">
        {m.text}
      </span>
      {actions.current}
      <button type="button" className="top-msg-close" onClick={close} aria-label={t("Close")} title={t("Close")}>
        <X size={18} />
      </button>
    </div>,
    document.body,
  );
}
