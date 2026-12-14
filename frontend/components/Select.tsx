"use client";
import { Children, Fragment, isValidElement, type CSSProperties, type ReactNode } from "react";
import SearchSelect, { type Option } from "@/components/SearchSelect";

/**
 * Drop-in for a native <select> on entry forms: same props and <option> children, but it opens as the
 * searchable list (type to find, Enter to pick and go on), so a form can be filled without the mouse.
 * data-keywords on an <option> = hidden extra search words (the English word behind a translated label).
 */
export default function Select({ value, onChange, disabled, className, style, autoFocus, children }: {
  value?: string | number | null;
  onChange: (e: { target: { value: string } }) => void;
  disabled?: boolean;
  className?: string;
  style?: CSSProperties;
  autoFocus?: boolean;
  children: ReactNode;
}) {
  const options = readOptions(children);
  const blank = options.find((o) => o.value === "");
  const box = (
    <SearchSelect options={options} value={String(value ?? "")} disabled={disabled} autoFocus={autoFocus} placeholder={blank?.label}
      className={(className ?? "").split(/\s+/).filter((c) => c !== "inp").join(" ")}
      onChange={(v) => onChange({ target: { value: v } })} />
  );
  return style ? <div style={style}>{box}</div> : box;
}

function readOptions(nodes: ReactNode): Option[] {
  return Children.toArray(nodes).flatMap((n): Option[] => {
    if (!isValidElement<{ value?: string | number; children?: ReactNode; "data-keywords"?: string }>(n)) return [];
    if (n.type === Fragment) return readOptions(n.props.children);
    const label = Children.toArray(n.props.children).join("");
    return [{ value: String(n.props.value ?? label), label, keywords: n.props["data-keywords"] }];
  });
}
