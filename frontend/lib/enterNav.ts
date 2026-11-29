"use client";
import { useEffect } from "react";

/**
 * App-wide "Enter = next field, Enter on the last field = Save" for every form in the app
 * (Drawer forms and page `.card` forms alike). Bubble-phase (not capture) so it only acts
 * after a field's own onKeyDown has had a chance to call preventDefault() — the fast
 * product-entry line-item tables (sales/new, purchase/orders/new, sales/challan) and
 * SearchSelect's own Enter-to-pick rely on that to keep their existing behavior untouched.
 */
export function useEnterNav() {
  useEffect(() => {
    document.addEventListener("keydown", onKeyDown);
    return () => document.removeEventListener("keydown", onKeyDown);
  }, []);
}

const FIELD_SELECTOR =
  "input:not([type=hidden]):not([disabled]), select:not([disabled]), " +
  "textarea:not([disabled]), button.inp:not([disabled])";

function isVisible(el: HTMLElement): boolean {
  return el.tabIndex !== -1 && el.offsetParent !== null;
}

function isEligibleSaveButton(el: Element): el is HTMLButtonElement {
  if (!(el instanceof HTMLButtonElement) || el.disabled) return false;
  const c = el.classList;
  return c.contains("btn") && !c.contains("btn-ghost") && !c.contains("btn-danger")
      && !c.contains("btn-print") && !c.contains("btn-share");
}

// how far up the DOM a scope search may climb before giving up: a Drawer dialog, Shell's <main>, or <body>
function findCeiling(el: Element): Element {
  for (let n: Element | null = el; n; n = n.parentElement) {
    if (n.getAttribute("role") === "dialog") return n;
    if (n.tagName === "MAIN") return n;
    if (n === document.body) return n;
  }
  return document.body;
}

// nearest ancestor that actually contains the form's Save/Post button
function findScope(el: Element): Element {
  const ceiling = findCeiling(el);
  for (let n: Element | null = el; n; n = n.parentElement) {
    if (Array.from(n.querySelectorAll("button")).some(isEligibleSaveButton)) return n;
    if (n === ceiling) break;
  }
  return ceiling;
}

function onKeyDown(e: KeyboardEvent) {
  if (e.key !== "Enter" || e.repeat) return;
  if (e.isComposing || e.keyCode === 229) return;   // Bangla/any IME composition commit
  if (e.ctrlKey || e.metaKey || e.altKey) return;
  if (e.defaultPrevented) return;                    // a field already handled it
  const target = e.target as HTMLElement;
  if (target.tagName === "TEXTAREA") return;         // Enter stays a newline
  if (!target.matches(FIELD_SELECTOR) || !isVisible(target)) return;

  const scope = findScope(target);
  const fields = Array.from(scope.querySelectorAll<HTMLElement>(FIELD_SELECTOR)).filter(isVisible);
  const i = fields.indexOf(target);
  if (i === -1) return;

  e.preventDefault();
  if (i < fields.length - 1) { fields[i + 1].focus(); return; }
  Array.from(scope.querySelectorAll("button")).find(isEligibleSaveButton)?.click();
}
