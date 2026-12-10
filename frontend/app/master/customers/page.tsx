"use client";
import { useEffect, useMemo, useState } from "react";
import { endpoints, type Customer, type Employee } from "@/lib/api";
import { useI18n } from "@/lib/i18n";
import { EditIcon, TrashIcon } from "@/components/Icons";
import TopMessage from "@/components/TopMessage";
import SearchSelect, { type Option } from "@/components/SearchSelect";
import { ChevronDown, ChevronRight, Truck } from "lucide-react";

export default function CustomersPage() {
  const { t, dn, dnBoth } = useI18n();
  const [rows, setRows] = useState<Customer[]>([]);
  const [employees, setEmployees] = useState<Employee[]>([]);
  const [f, setF] = useState<Partial<Customer>>({ type: "INDIVIDUAL" });
  const [editId, setEditId] = useState<string | null>(null);
  const [q, setQ] = useState("");
  const [msg, setMsg] = useState<{ kind: "ok" | "err"; text: string } | null>(null);

  const load = () => endpoints.customers().then(setRows).catch(() => {});
  useEffect(() => { load(); endpoints.employees().then(setEmployees).catch(() => {}); }, []);
  function reset() { setF({ type: "INDIVIDUAL" }); setEditId(null); }
  const isParty = f.type === "PARTY";
  const salespersonOpts: Option[] = useMemo(
    () => employees.filter((e) => e.active).map((e) => ({ value: e.id, label: dn(e), sublabel: e.code, keywords: dnBoth(e) })),
    [employees, dn, dnBoth]);
  const byId: Record<string, Customer> = useMemo(() => Object.fromEntries(rows.map((r) => [r.id, r])), [rows]);
  // the topmost ancestor with no parent — where credit limit/salesperson actually live
  function rootOf(c: Partial<Customer>): Customer | null {
    let curId: string | undefined = c.parentId;
    let result: Customer | null = null;
    let guard = 0;
    while (curId && guard++ < 20) {
      const next: Customer | undefined = byId[curId];
      if (!next) break;
      result = next;
      curId = next.parentId;
    }
    return result;
  }
  const parentOpts: Option[] = useMemo(
    () => rows.filter((r) => r.id !== editId).map((r) => ({ value: r.id, label: dn(r), sublabel: r.code, keywords: dnBoth(r) })),
    [rows, editId, dn, dnBoth]);
  const root = f.parentId ? rootOf(f) : null;

  // Switching to INDIVIDUAL must wipe any credit fields left over from a PARTY record,
  // otherwise the next save would re-persist them on the backend.
  function setType(t: "INDIVIDUAL" | "PARTY") {
    if (t === "INDIVIDUAL") {
      const { creditLimit: _cl, creditDays: _cd, salespersonId: _sp, ...rest } = f as Partial<Customer>;
      setF({ ...rest, type: t });
    } else {
      setF({ ...f, type: t });
    }
  }

  async function save() {
    setMsg(null);
    if (!f.code || !f.name) { setMsg({ kind: "err", text: "Code and name are required." }); return; }
    if (isParty && !f.parentId && !f.salespersonId) { setMsg({ kind: "err", text: t("Salesperson is required for party customers.") }); return; }
    // Strip credit fields for INDIVIDUAL customers, and for anyone with a parent (inherited, not stored).
    const payload: Partial<Customer> = { ...f };
    if (!isParty || f.parentId) { delete payload.creditLimit; delete payload.creditDays; delete payload.salespersonId; }
    try {
      if (editId) await endpoints.updateCustomer(editId, payload); else await endpoints.saveCustomer(payload);
      setMsg({ kind: "ok", text: t("Saved.") }); reset(); load();
    } catch (e: any) { setMsg({ kind: "err", text: e.message }); }
  }
  async function remove(id: string) {
    if (!confirm(t("Confirm delete?"))) return;
    try { await endpoints.deleteCustomer(id); setMsg({ kind: "ok", text: t("Deleted.") }); load(); }
    catch (e: any) { setMsg({ kind: "err", text: e.message }); }
  }
  function edit(c: Customer) { setF(c); setEditId(c.id); window.scrollTo({ top: 0, behavior: "smooth" }); }

  // Tree: children by parent id, ordered by code. A customer whose parent is missing shows as a root.
  const childrenOf = useMemo(() => {
    const m: Record<string, Customer[]> = {};
    for (const r of rows) if (r.parentId && byId[r.parentId]) (m[r.parentId] ??= []).push(r);
    Object.values(m).forEach((l) => l.sort((a, b) => a.code.localeCompare(b.code, undefined, { numeric: true })));
    return m;
  }, [rows, byId]);
  const roots = useMemo(
    () => rows.filter((r) => !r.parentId || !byId[r.parentId]).sort((a, b) => a.code.localeCompare(b.code, undefined, { numeric: true })),
    [rows, byId]);
  const empName = useMemo(() => Object.fromEntries(employees.map((e) => [e.id, dn(e)])), [employees, dn]);

  // Search keeps each match plus its whole parent chain (so the match is shown in place) and opens that chain.
  const [open, setOpen] = useState<Set<string>>(new Set());
  const searching = q.trim() !== "";
  const visible = useMemo(() => {
    const s = q.trim().toLowerCase();
    if (!s) return null;
    const keep = new Set<string>();
    for (const r of rows) {
      if (![r.code, r.name, r.nameBn, r.mobile].filter(Boolean).some((v) => v!.toLowerCase().includes(s))) continue;
      let cur: Customer | undefined = r; let guard = 0;
      while (cur && !keep.has(cur.id) && guard++ < 20) { keep.add(cur.id); cur = cur.parentId ? byId[cur.parentId] : undefined; }
    }
    return keep;
  }, [q, rows, byId]);
  const shownRoots = visible ? roots.filter((r) => visible.has(r.id)) : roots;
  const isOpen = (id: string) => (searching ? true : open.has(id));
  function toggle(id: string) {
    setOpen((s) => { const n = new Set(s); if (n.has(id)) n.delete(id); else n.add(id); return n; });
  }
  function countAll(id: string): number {
    return (childrenOf[id] ?? []).reduce((s, c) => s + 1 + countAll(c.id), 0);
  }

  // Paging counts top-level rows only, so a group is never split across pages.
  const PAGE_SIZE = 15;
  const [page, setPage] = useState(1);
  useEffect(() => { setPage(1); }, [q]);
  const totalPages = Math.max(1, Math.ceil(shownRoots.length / PAGE_SIZE));
  const pageClamped = Math.min(page, totalPages);
  const pagedRoots = shownRoots.slice((pageClamped - 1) * PAGE_SIZE, pageClamped * PAGE_SIZE);

  function renderRows(c: Customer, depth: number, inheritedSp?: string): JSX.Element[] {
    const kids = (childrenOf[c.id] ?? []).filter((k) => !visible || visible.has(k.id));
    const has = (childrenOf[c.id] ?? []).length > 0;
    const expanded = has && isOpen(c.id);
    const sp = c.parentId ? inheritedSp : (c.salespersonId ? empName[c.salespersonId] : undefined);
    const out: JSX.Element[] = [(
      <tr key={c.id} style={depth === 0 && has ? { background: "var(--surface)" } : undefined}>
        <td className="font-mono text-[13px]" style={{ paddingLeft: 12 + depth * 22 }}>
          {has
            ? <button className="btn-icon mr-1" onClick={() => toggle(c.id)}>
                {expanded ? <ChevronDown size={16} /> : <ChevronRight size={16} />}
              </button>
            : <span style={{ display: "inline-block", width: 24 }} />}
          {c.code}
        </td>
        <td>
          <span className={has ? "font-semibold" : undefined}>{dn(c)}</span>
          {has && <span className="chip ml-2">{countAll(c.id)}</span>}
        </td>
        <td className="text-xs">{c.type === "PARTY" ? t("Party (credit)") : t("Individual (cash)")}</td>
        <td className="text-sm">{sp ? (c.parentId ? <span className="muted">{sp}</span> : sp) : "—"}</td>
        <td className="num">{c.type === "PARTY" && !c.parentId ? (c.creditLimit ?? 0) : "—"}</td>
        <td className="text-right whitespace-nowrap">
          <button className="btn-icon btn-icon-edit mr-1" title="Edit" onClick={() => edit(c)}><EditIcon /></button>
          <button className="btn-icon btn-icon-del" title="Delete" onClick={() => remove(c.id)}><TrashIcon /></button>
        </td>
      </tr>
    )];
    if (expanded) for (const k of kids) out.push(...renderRows(k, depth + 1, sp));
    return out;
  }

  return (
    <div>
      <h1 className="page-title mb-5">{t("Customers")}</h1>
      <div className="card p-5 mb-6">
        <div className="form-grid cols-3">
          <div className="field"><label>{t("Code")}</label>
            <input className="inp" value={f.code ?? ""} onChange={(e) => setF({ ...f, code: e.target.value })} /></div>
          <div className="field"><label>{t("Name")}</label>
            <input className="inp" value={f.name ?? ""} onChange={(e) => setF({ ...f, name: e.target.value })} /></div>
          <div className="field"><label>{t("Name (Bangla)")}</label>
            <input className="inp" value={f.nameBn ?? ""} onChange={(e) => setF({ ...f, nameBn: e.target.value })} /></div>
          <div className="field"><label>{t("Type")}</label>
            <select className="inp" value={f.type} onChange={(e) => setType(e.target.value as "INDIVIDUAL" | "PARTY")}>
              <option value="INDIVIDUAL">{t("Individual (cash)")}</option><option value="PARTY">{t("Party (credit)")}</option>
            </select></div>
          <div className="field"><label>{t("Mobile")}</label>
            <input className="inp" value={f.mobile ?? ""} onChange={(e) => setF({ ...f, mobile: e.target.value })} /></div>
          <div className="field"><label>{t("Parent (Group / Sister Concern)")}</label>
            <SearchSelect options={parentOpts} value={f.parentId ?? ""}
              onChange={(v) => setF({ ...f, parentId: v || undefined })} placeholder={t("None — this is a root")} /></div>
          {isParty && !f.parentId && <div className="field"><label>{t("Salesperson")} <span className="req">*</span></label>
            <SearchSelect options={salespersonOpts} value={f.salespersonId ?? ""}
              onChange={(v) => setF({ ...f, salespersonId: v || undefined })} placeholder={t("Search…")} /></div>}
          {isParty && !f.parentId && <div className="field"><label>{t("Credit limit")} <span className="req">*</span></label>
            <input className="inp num" type="number" value={f.creditLimit ?? ""} onChange={(e) => setF({ ...f, creditLimit: Number(e.target.value) })} /></div>}
          {isParty && !f.parentId && <div className="field"><label>{t("Credit days")}</label>
            <input className="inp num" type="number" value={f.creditDays ?? ""} onChange={(e) => setF({ ...f, creditDays: Number(e.target.value) })} /></div>}
          {isParty && f.parentId && (
            <div className="field" style={{ gridColumn: "span 3" }}>
              <label>{t("Credit (inherited)")}</label>
              {root
                ? <div className="note">{t("Inherited from")} {dn(root)}: {t("limit")} {root.creditLimit ?? 0}, {t("salesperson")} {employees.find((e) => e.id === root.salespersonId) ? dn(employees.find((e) => e.id === root.salespersonId)!) : "—"}, {root.creditDays ?? 0} {t("days")}</div>
                : <div className="note" style={{ color: "#9a2b22" }}>{t("Parent not found — pick a valid Group/Sister Concern.")}</div>}
            </div>
          )}
        </div>

        <div className="section-label tone-teal mt-5 mb-3"><Truck size={16} />{t("Delivery details (for driver)")}</div>
        <div className="form-grid cols-2">
          <div className="field" style={{ gridColumn: "span 2" }}><label>{t("Delivery address")}</label>
            <input className="inp" value={f.deliveryAddress ?? ""} onChange={(e) => setF({ ...f, deliveryAddress: e.target.value })} /></div>
          <div className="field"><label>{t("Landmark")}</label>
            <input className="inp" value={f.deliveryLandmark ?? ""} onChange={(e) => setF({ ...f, deliveryLandmark: e.target.value })} /></div>
          <div className="field"><label>{t("Contact person")}</label>
            <input className="inp" value={f.deliveryContactName ?? ""} onChange={(e) => setF({ ...f, deliveryContactName: e.target.value })} /></div>
          <div className="field"><label>{t("Contact phone")}</label>
            <input className="inp" value={f.deliveryContactPhone ?? ""} onChange={(e) => setF({ ...f, deliveryContactPhone: e.target.value })} /></div>
          <div className="field"><label>{t("Map link")}</label>
            <input className="inp" placeholder="https://maps.google.com/…" value={f.deliveryMapLink ?? ""} onChange={(e) => setF({ ...f, deliveryMapLink: e.target.value })} /></div>
          <div className="field" style={{ gridColumn: "span 2" }}><label>{t("Note for driver")}</label>
            <input className="inp" value={f.deliveryNote ?? ""} onChange={(e) => setF({ ...f, deliveryNote: e.target.value })} /></div>
        </div>
        <div className="mt-4 flex items-center gap-2">
          <button className="btn" onClick={save}>{editId ? t("Update") : t("Add")}</button>
          {editId && <button className="btn-ghost" onClick={reset}>{t("Cancel")}</button>}
          <TopMessage msg={msg} />
        </div>
      </div>
      <div className="mb-3 flex items-center gap-2 flex-wrap">
        <input className="inp" style={{ maxWidth: 320 }} placeholder={t("Search…")} value={q} onChange={(e) => setQ(e.target.value)} />
        <button className="btn-ghost" disabled={searching} onClick={() => setOpen(new Set(Object.keys(childrenOf)))}>{t("Expand all")}</button>
        <button className="btn-ghost" disabled={searching} onClick={() => setOpen(new Set())}>{t("Collapse all")}</button>
      </div>
      <div className="card table-wrap">
        <table className="tbl">
          <thead><tr><th>{t("Code")}</th><th>{t("Name")}</th><th>{t("Type")}</th><th>{t("Salesperson")}</th>
            <th className="text-right">{t("Credit limit")}</th><th className="text-right">{t("Actions")}</th></tr></thead>
          <tbody>
            {pagedRoots.flatMap((c) => renderRows(c, 0))}
          </tbody>
        </table>
      </div>
      {totalPages > 1 && (
        <div className="mt-3 flex items-center gap-2">
          <button className="btn-ghost" disabled={pageClamped <= 1} onClick={() => setPage(pageClamped - 1)}>{t("Prev")}</button>
          <span className="text-sm muted">{t("Page")} {pageClamped} / {totalPages} · {shownRoots.length}</span>
          <button className="btn-ghost" disabled={pageClamped >= totalPages} onClick={() => setPage(pageClamped + 1)}>{t("Next")}</button>
        </div>
      )}
    </div>
  );
}
