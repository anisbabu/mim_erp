"use client";
import { useEffect, useMemo, useRef, useState } from "react";
import Select from "@/components/Select";
import { endpoints, type Customer, type CustomerPapers, type Employee } from "@/lib/api";
import { useI18n } from "@/lib/i18n";
import { EditIcon, TrashIcon } from "@/components/Icons";
import TopMessage from "@/components/TopMessage";
import CustomerPapersFields, { missingPapers } from "@/components/CustomerPapersFields";
import SearchSelect, { type Option } from "@/components/SearchSelect";
import { ChevronDown, ChevronRight, IdCard, Truck } from "lucide-react";
import { banglaName, followBanglaName } from "@/lib/banglaName";
import { banglaAddress, followBanglaAddress } from "@/lib/banglaAddress";
import { today, fmtMoney } from "@/lib/fmt";
import { downloadXlsx } from "@/lib/xlsx";
import { savePdf } from "@/components/reports/ReportKit";
import IconButton from "@/components/IconButton";

export default function CustomersPage() {
  const { t, dn, dnBoth, lang } = useI18n();
  const [rows, setRows] = useState<Customer[]>([]);
  const [employees, setEmployees] = useState<Employee[]>([]);
  const [f, setF] = useState<Partial<Customer>>({ type: "INDIVIDUAL" });
  const [editId, setEditId] = useState<string | null>(null);
  const [q, setQ] = useState("");
  const [msg, setMsg] = useState<{ kind: "ok" | "err"; text: string } | null>(null);

  const [papers, setPapers] = useState<CustomerPapers | null>({});   // null = not loaded, so a save leaves them alone
  const [groupOnly, setGroupOnly] = useState(false);
  const editing = useRef<string | null>(null);   // ignores papers that arrive after another customer was opened

  const load = () => endpoints.customers().then(setRows).catch(() => {});
  useEffect(() => { load(); endpoints.employees().then(setEmployees).catch(() => {}); }, []);
  function reset() { setF({ type: "INDIVIDUAL" }); setEditId(null); editing.current = null; setPapers({}); setGroupOnly(false); }
  const isParty = f.type === "PARTY";
  const salespersonOpts: Option[] = useMemo(
    () => employees.filter((e) => (e.active && e.salesperson) || e.id === f.salespersonId).map((e) => ({ value: e.id, label: dn(e), sublabel: e.code, keywords: dnBoth(e) })),
    [employees, f.salespersonId, dn, dnBoth]);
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
      setGroupOnly(false);
      const { creditLimit: _cl, creditDays: _cd, salespersonId: _sp, ...rest } = f as Partial<Customer>;
      setF({ ...rest, type: t });
    } else {
      setF({ ...f, type: t });
    }
  }

  async function save() {
    setMsg(null);
    if (!f.code || !f.name) { setMsg({ kind: "err", text: t("Code and name are required.") }); return; }
    if (!editId && !groupOnly) {   // older customers can still be edited; the form shows what is missing
      if (!f.mobile?.trim()) { setMsg({ kind: "err", text: t("Mobile is required.") }); return; }
      const lack = isParty ? missingPapers(papers ?? {}) : [];
      if (lack.length) { setMsg({ kind: "err", text: `${t("Required for a credit customer:")} ${lack.map((x) => t(x)).join(", ")}` }); return; }
    }
    if (isParty && !f.parentId && !f.salespersonId) { setMsg({ kind: "err", text: t("Salesperson is required for party customers.") }); return; }
    // Strip credit fields for INDIVIDUAL customers, and for anyone with a parent (inherited, not stored).
    const payload: Partial<Customer> = { ...f, papers: groupOnly ? undefined : papers ?? undefined };
    if (!isParty || f.parentId) { delete payload.creditLimit; delete payload.creditDays; delete payload.salespersonId; }
    try {
      if (editId) await endpoints.updateCustomer(editId, payload); else await endpoints.saveCustomer(payload, groupOnly);
      setMsg({ kind: "ok", text: t("Saved.") }); reset(); load();
    } catch (e: any) { setMsg({ kind: "err", text: e.message }); }
  }
  async function remove(id: string) {
    if (!confirm(t("Confirm delete?"))) return;
    try { await endpoints.deleteCustomer(id); setMsg({ kind: "ok", text: t("Deleted.") }); load(); }
    catch (e: any) { setMsg({ kind: "err", text: e.message }); }
  }
  function edit(c: Customer) {
    // an older customer gets a Bangla address on the first edit
    setF({ ...c, addressBn: c.addressBn || banglaAddress(c.address) }); setEditId(c.id); editing.current = c.id; setGroupOnly(false); setPapers(null);
    endpoints.customerPapers(c.id).then((p) => { if (editing.current === c.id) setPapers(p); })
      .catch((e) => setMsg({ kind: "err", text: e.message }));
    window.scrollTo({ top: 0, behavior: "smooth" });
  }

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
      if (![r.code, r.name, r.nameBn, r.mobile, r.otherPhones, r.contactPerson, r.email].filter(Boolean).some((v) => v!.toLowerCase().includes(s))) continue;
      let cur: Customer | undefined = r; let guard = 0;
      while (cur && !keep.has(cur.id) && guard++ < 20) { keep.add(cur.id); cur = cur.parentId ? byId[cur.parentId] : undefined; }
    }
    return keep;
  }, [q, rows, byId]);
  // salesperson picked above the list: only their customers, and the PDF / Excel report of them
  const [spPick, setSpPick] = useState("");
  // each customer's opening (start of this financial year) and balance now, for the report's money columns;
  // only staff who may read the party summary get them — for the rest those columns stay blank
  const [bal, setBal] = useState<Record<string, { opening: number; closing: number }>>({});
  useEffect(() => {
    endpoints.currentYear()
      .then((fy) => endpoints.partySummary("CUSTOMER", fy.startDate, today()))
      .then((ps) => setBal(Object.fromEntries(ps.rows.map((r) => [r.partyId, { opening: r.opening, closing: r.closing }]))))
      .catch(() => {});
  }, []);
  const spPickOpts: Option[] = useMemo(() => {
    const used = new Set(rows.filter((r) => !r.parentId && r.salespersonId).map((r) => r.salespersonId!));
    const list = employees.filter((e) => used.has(e.id)).map((e) => ({ value: e.id, label: dn(e), sublabel: e.code, keywords: dnBoth(e) }))
      .sort((a, b) => a.label.localeCompare(b.label));
    return [{ value: "", label: t("All salespersons") }, ...list];
  }, [rows, employees, dn, dnBoth, t]);
  const spRoots = spPick ? roots.filter((r) => r.salespersonId === spPick) : roots;
  const shownRoots = visible ? spRoots.filter((r) => visible.has(r.id)) : spRoots;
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
  useEffect(() => { setPage(1); }, [q, spPick]);
  const totalPages = Math.max(1, Math.ceil(shownRoots.length / PAGE_SIZE));
  const pageClamped = Math.min(page, totalPages);
  const pagedRoots = shownRoots.slice((pageClamped - 1) * PAGE_SIZE, pageClamped * PAGE_SIZE);

  // Report of the picked salesperson's customers, every level, all in one language:
  // Bangla turns names, addresses and digits into Bangla and leaves out email (English only).
  const bn = lang === "bn";
  const tx = (v?: string | null) => (v ? (bn ? banglaName(v) : v) : "");
  const nm = (c?: Customer) => (c ? (bn ? c.nameBn || banglaName(c.name) : c.name) : "");
  const n = (v: string | number | null | undefined) => (v == null ? "" : bn ? String(v).replace(/[0-9]/g, (d) => "০১২৩৪৫৬৭৮৯"[Number(d)]) : String(v));
  const isGroup = (c: Customer) => (childrenOf[c.id]?.length ?? 0) > 0;
  // a group's figure is the sum of every customer under it
  const sumBal = (c: Customer, k: "opening" | "closing"): number =>
    (bal[c.id]?.[k] ?? 0) + (childrenOf[c.id] ?? []).reduce((x, ch) => x + sumBal(ch, k), 0);
  const money = (v: number) => (Math.abs(v) < 0.005 ? "" : n(fmtMoney(Math.abs(v))) + (v < 0 ? " " + t("Cr") : ""));
  const rc = (code?: string) => (code ?? "").replace(/^CUS-/i, "C-");   // report shows CUS-0259 as C-0259 (saved code unchanged)
  // "Without zero balance": leave out customers (and whole groups) whose money columns are all zero;
  // with no money column picked, the balance now decides
  const [hideZero, setHideZero] = useState(false);
  useEffect(() => { setHideZero(localStorage.getItem("mim_cust_report_nozero") === "1"); }, []);
  function toggleHideZero() {
    setHideZero((v) => { localStorage.setItem("mim_cust_report_nozero", v ? "0" : "1"); return !v; });
  }
  // zero = this customer and everyone under it are zero (a group whose pluses and minuses cancel still shows)
  const isZero = (c: Customer): boolean => {
    const ks = (["opening", "balance"] as const).filter((k) => repKeys.includes(k));
    const own = (ks.length ? ks : (["balance"] as const)).every((k) => Math.abs(bal[c.id]?.[k === "balance" ? "closing" : "opening"] ?? 0) < 0.005);
    return own && (childrenOf[c.id] ?? []).every(isZero);
  };
  // Report layout: "tree" = groups with their customers under them; "groups" = group rows only (each with
  // its total); "flat" = customers only, no group rows. A group can be picked to report just that group.
  type RepMode = "tree" | "groups" | "flat";
  const [repMode, setRepMode] = useState<RepMode>("tree");
  const [repGroup, setRepGroup] = useState("");
  useEffect(() => {
    const v = localStorage.getItem("mim_cust_report_mode");
    if (v === "tree" || v === "groups" || v === "flat") setRepMode(v);
  }, []);
  useEffect(() => { setRepGroup(""); }, [spPick]);
  function pickRepMode(m: RepMode) { setRepMode(m); localStorage.setItem("mim_cust_report_mode", m); }
  // every group (and sub-group) of the picked salesperson, in tree order
  const repGroupOpts: Option[] = useMemo(() => {
    const out: Option[] = [{ value: "", label: t("All groups") }];
    const walk = (c: Customer, level: number) => {
      if (!(childrenOf[c.id]?.length)) return;
      out.push({ value: c.id, label: "· ".repeat(level) + dn(c), sublabel: c.code, keywords: [c.name, c.nameBn ?? "", c.code].join(" ") });
      for (const k of childrenOf[c.id]) walk(k, level + 1);
    };
    if (spPick) for (const r of roots.filter((r) => r.salespersonId === spPick)) walk(r, 0);
    return out;
  }, [spPick, roots, childrenOf, dn, t]);
  function reportRows() {
    const out: { c: Customer; level: number; root: Customer }[] = [];
    const walk = (c: Customer, level: number, root: Customer) => {
      if (hideZero && isZero(c)) return;   // a group adds up its customers, so a zero group has nothing to show
      const g = isGroup(c);
      if (c.type !== "INDIVIDUAL") {   // cash customers have no salesperson
        if (repMode === "tree" || (repMode === "groups" && g)) out.push({ c, level, root });
        else if (repMode === "flat" && !g) out.push({ c, level: 0, root });
      }
      if (repMode === "groups" && !g) return;
      for (const k of childrenOf[c.id] ?? []) walk(k, level + 1, root);
    };
    const start = repGroup && byId[repGroup] ? [byId[repGroup]] : spRoots;
    for (const r of start) walk(r, 0, r);
    return out;
  }
  const spEmp = employees.find((e) => e.id === spPick);
  const spName = spEmp ? (bn ? spEmp.nameBn || banglaName(spEmp.name) : spEmp.name) : "";
  const repGroupC = repGroup ? byId[repGroup] : undefined;
  const reportFile = () => `${t("Customers")}-${spName}${repGroupC ? "-" + nm(repGroupC) : ""}`.replace(/[\\/:*?"<>|\s]+/g, "-")
    + `-${today()}${bn ? "-bn" : ""}`;
  // Report fields: SL and Name always; the rest are picked (saved in this browser). Default: Code, Mobile, Address.
  // "fit" columns are as wide as their longest value; "flex" columns share what is left (Name gets the biggest share).
  type RepRow = { c: Customer; level: number; i: number };
  type RepField = { key: string; label: string; align: "L" | "R" | "C"; fit?: boolean; share?: number; en?: boolean; digits?: number;
    val: (r: RepRow) => string | number; xl?: (r: RepRow) => string | number };
  const REPORT_FIELDS: RepField[] = [
    { key: "sl", digits: 0.9, label: "#", align: "C", fit: true, val: (r) => n(r.i + 1), xl: (r) => (bn ? n(r.i + 1) : r.i + 1) },
    { key: "code", label: "Code", align: "L", fit: true, val: (r) => tx(rc(r.c.code)) },
    { key: "name", label: "Name", align: "L", share: 3, val: (r) => "· ".repeat(r.level) + nm(r.c), xl: (r) => "    ".repeat(r.level) + nm(r.c) },
    { key: "under", label: "Under", align: "L", share: 2, val: (r) => nm(r.c.parentId ? byId[r.c.parentId] : undefined) },
    { key: "type", label: "Type", align: "L", fit: true, val: (r) => (r.c.type === "PARTY" ? t("Party (credit)") : t("Individual (cash)")) },
    { key: "mobile", digits: 1.05, label: "Mobile", align: "L", fit: true, val: (r) => tx(r.c.mobile) },
    { key: "otherPhones", label: "Other phones", align: "L", share: 1.2, val: (r) => tx(r.c.otherPhones) },
    { key: "contact", label: "Contact person", align: "L", share: 1.5, val: (r) => tx(r.c.contactPerson) },
    { key: "email", label: "Email", align: "L", share: 1.5, en: true, val: (r) => r.c.email ?? "" },   // English only: left out in Bangla
    { key: "address", label: "Address", align: "L", share: 2.5, val: (r) => (bn ? r.c.addressBn || banglaAddress(r.c.address) : r.c.address ?? "") },
    { key: "creditLimit", digits: 0.9, label: "Credit limit", align: "R", fit: true, val: (r) => (r.c.parentId ? "" : n(r.c.creditLimit ?? 0)),
      xl: (r) => (r.c.parentId ? "" : bn ? n(r.c.creditLimit ?? 0) : Number(r.c.creditLimit ?? 0)) },
    { key: "creditDays", digits: 0.9, label: "Credit days", align: "R", fit: true, val: (r) => (r.c.parentId ? "" : n(r.c.creditDays ?? 0)),
      xl: (r) => (r.c.parentId ? "" : bn ? n(r.c.creditDays ?? 0) : Number(r.c.creditDays ?? 0)) },
    { key: "delivery", label: "Delivery address", align: "L", share: 2, val: (r) => (bn ? banglaAddress(r.c.deliveryAddress) : r.c.deliveryAddress ?? "") },
    { key: "opening", digits: 0.81, label: "Opening balance", align: "R", fit: true, val: (r) => money(sumBal(r.c, "opening")),
      xl: (r) => (bn ? money(sumBal(r.c, "opening")) : Number(sumBal(r.c, "opening").toFixed(2))) },
    { key: "balance", digits: 0.81, label: "Balance", align: "R", fit: true, val: (r) => money(sumBal(r.c, "closing")),
      xl: (r) => (bn ? money(sumBal(r.c, "closing")) : Number(sumBal(r.c, "closing").toFixed(2))) },
  ];
  const ALWAYS = ["sl", "name"];
  const [repKeys, setRepKeys] = useState<string[]>(["sl", "code", "name", "mobile", "address"]);
  useEffect(() => {
    try { const v = JSON.parse(localStorage.getItem("mim_cust_report_fields") ?? "null"); if (Array.isArray(v)) setRepKeys([...new Set([...ALWAYS, ...v])]); } catch { /* keep default */ }
  // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);
  function toggleRepKey(k: string) {
    setRepKeys((ks) => {
      const next = ks.includes(k) ? ks.filter((x) => x !== k) : [...ks, k];
      localStorage.setItem("mim_cust_report_fields", JSON.stringify(next));
      return next;
    });
  }
  const repFields = () => REPORT_FIELDS.filter((f) => repKeys.includes(f.key) && !(bn && f.en));

  // PDF on A4 (portrait 539pt wide; over 6 fields the server prints landscape, 785pt): the biggest text size (9-20pt)
  // at which the fit columns hold their longest value and each flex column still gets about 18 characters.
  // Fewer fields = bigger text.
  function pdfLayout(fs: RepField[], rows: string[][]): { size: number; widths: number[] } {
    const longest = fs.map((f, ci) => Math.max(t(f.label).length, ...rows.map((r) => String(r[ci]).length)));
    const cw = (size: number) => size * (bn ? 0.62 : 0.58);   // average character width
    // the text size is picked with roomy columns; then number columns (mobile, money: digits are narrower than
    // letters) are drawn tighter and the room they free goes to Name and the other text columns
    const roomy = (ci: number, size: number) => Math.min(16, longest[ci]) * cw(size) + 10;
    // never narrower than the digits really need (English bold digits are wider than the Bangla average)
    const fitW = (ci: number, size: number) => (fs[ci].digits
      ? Math.max(Math.min(16, longest[ci]) * cw(size) * fs[ci].digits! + 8, Math.min(16, longest[ci]) * size * 0.56 + 12)
      : roomy(ci, size));
    const W = fs.length > 6 ? 785 : 539;
    let size = 20;
    for (; size > 9; size -= 0.5) {
      const fixed = fs.reduce((x, f, ci) => x + (f.fit ? roomy(ci, size) : 0), 0);
      const flexMin = fs.filter((f) => !f.fit).length * (18 * cw(size) + 10);
      if (fixed + flexMin <= W) break;
    }
    const fixed = fs.reduce((x, f, ci) => x + (f.fit ? fitW(ci, size) : 0), 0);
    const shares = fs.reduce((x, f) => x + (f.fit ? 0 : f.share ?? 1), 0) || 1;
    return { size, widths: fs.map((f, ci) => (f.fit ? fitW(ci, size) : ((W - fixed) * (f.share ?? 1)) / shares)) };
  }
  function downloadPdf() {
    if (!spEmp) return;
    const fs = repFields();
    const rs = reportRows();
    const rows = rs.map(({ c, level }, i) => fs.map((f) => String(f.val({ c, level, i }))));
    const { size, widths } = pdfLayout(fs, rows);
    savePdf(() => endpoints.stockTablePdf({
      title: t("Customer list"),
      subtitle: `${t("Salesperson")}: ${spName}${repGroupC ? `  ·  ${t("Group")}: ${nm(repGroupC)}` : ""}  ·  `
        + `${repMode === "groups" ? t("Groups") : t("Customers")}: ${n(rs.length)}`,
      columns: fs.map((f, i) => ({ label: t(f.label), align: f.align, weight: widths[i] })),
      rows,
      fontSize: size,
      boldRows: rs.flatMap(({ c, level }, i) => (isGroup(c) && (repMode !== "groups" || level === 0) ? [i] : [])),   // groups and sub-groups
    }, bn ? "bn" : "en"), `${reportFile()}.pdf`, (m) => setMsg({ kind: "err", text: m }));
  }
  function downloadExcel() {
    if (!spEmp) return;
    const fs = repFields();
    const rs = reportRows();
    downloadXlsx(`${reportFile()}.xlsx`, [
      { cells: [t("Customer list")], bold: true },
      { cells: fs.map((f) => t(f.label)), bold: true },
      // English keeps numbers as numbers; mobile stays text so its leading 0 is kept
      ...rs.map(({ c, level }, i) => ({ bold: isGroup(c) && (repMode !== "groups" || level === 0), cells: fs.map((f) => (f.xl ?? f.val)({ c, level, i })) })),
    ], t("Customers"));
  }

  function renderRows(c: Customer, depth: number, inheritedSp?: string): JSX.Element[] {
    const kids = (childrenOf[c.id] ?? []).filter((k) => !visible || visible.has(k.id));
    const has = (childrenOf[c.id] ?? []).length > 0;
    const expanded = has && isOpen(c.id);
    const sp = c.parentId ? inheritedSp : (c.salespersonId ? empName[c.salespersonId] : undefined);
    const cash = c.type === "INDIVIDUAL";   // a cash customer has no salesperson, not even its group's
    const out: JSX.Element[] = cash && spPick ? [] : [(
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
        <td className="text-sm">{sp && !cash ? (c.parentId ? <span className="muted">{sp}</span> : sp) : "—"}</td>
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
          <div className="field"><label>{t("Code")} <span className="req">*</span></label>
            <input autoFocus className="inp" value={f.code ?? ""} onChange={(e) => setF({ ...f, code: e.target.value })} /></div>
          <div className="field"><label>{t("Name")} <span className="req">*</span></label>
            <input className="inp inp-upper" value={f.name ?? ""} onChange={(e) => setF((prev) => ({ ...prev, name: e.target.value, nameBn: followBanglaName(prev, e.target.value) }))} /></div>
          <div className="field"><label>{t("Name (Bangla)")} ({t("auto")})</label>
            <input className="inp" value={f.nameBn ?? ""} onChange={(e) => setF({ ...f, nameBn: e.target.value })} /></div>
          <div className="field"><label>{t("Type")}</label>
            <Select className="inp" value={f.type} onChange={(e) => setType(e.target.value as "INDIVIDUAL" | "PARTY")}>
              <option value="INDIVIDUAL">{t("Individual (cash)")}</option><option value="PARTY">{t("Party (credit)")}</option>
            </Select></div>
          <div className="field"><label>{t("Mobile")} {!groupOnly && <span className="req">*</span>}</label>
            <input className="inp" value={f.mobile ?? ""} onChange={(e) => setF({ ...f, mobile: e.target.value })} /></div>
          <div className="field"><label>{t("Other phones")}</label>
            <input className="inp" maxLength={160} value={f.otherPhones ?? ""} onChange={(e) => setF({ ...f, otherPhones: e.target.value })} /></div>
          <div className="field"><label>{t("Contact person")}</label>
            <input className="inp" maxLength={160} value={f.contactPerson ?? ""} onChange={(e) => setF({ ...f, contactPerson: e.target.value })} /></div>
          <div className="field"><label>{t("Email")}</label>
            <input className="inp" type="email" maxLength={160} value={f.email ?? ""} onChange={(e) => setF({ ...f, email: e.target.value })} /></div>
          <div className="field"><label>{t("Fax")}</label>
            <input className="inp" maxLength={60} value={f.fax ?? ""} onChange={(e) => setF({ ...f, fax: e.target.value })} /></div>
          <div className="field" style={{ gridColumn: "span 2" }}><label>{t("Address")}</label>
            <input className="inp" maxLength={255} value={f.address ?? ""} onChange={(e) => setF((prev) => ({ ...prev, address: e.target.value, addressBn: followBanglaAddress(prev, e.target.value) }))} /></div>
          <div className="field" style={{ gridColumn: "span 2" }}><label>{t("Address (Bangla)")} ({t("auto")})</label>
            <input className="inp" maxLength={400} value={f.addressBn ?? ""} onChange={(e) => setF({ ...f, addressBn: e.target.value })} /></div>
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

        {!editId && isParty && (
          <label className="inline-flex items-center gap-2 mt-4 text-[14px]" style={{ cursor: "pointer" }}>
            <input type="checkbox" style={{ width: 18, height: 18 }} checked={groupOnly} onChange={(e) => setGroupOnly(e.target.checked)} />
            {t("This is only a group name (no mobile or papers needed)")}</label>)}

        {!groupOnly && <>
          <div className="section-label tone-info mt-5 mb-3"><IdCard size={16} />{t("Papers and security cheque")}</div>
          {papers === null ? <p className="muted text-sm">{t("Loading…")}</p> : <>
            {editId && isParty && !childrenOf[editId] && missingPapers(papers).length > 0 &&
              <div className="note mb-3">{t("Still missing:")} {missingPapers(papers).map((x) => t(x)).join(", ")}</div>}
            <CustomerPapersFields key={editId ?? "new"} value={papers} onChange={(p) => setPapers((x) => ({ ...x, ...p }))}
              required={isParty} customerId={editId} />
          </>}
        </>}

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
        <div style={{ width: 260 }}>
          <SearchSelect options={spPickOpts} value={spPick} onChange={(v) => setSpPick(v)} placeholder={t("All salespersons")} /></div>
        {spPick && <>
          <IconButton kind="pdf" title={t("Download PDF")} onClick={downloadPdf} />
          <IconButton kind="excel" title={t("Download Excel")} onClick={downloadExcel} />
        </>}
        <button className="btn-ghost" disabled={searching} onClick={() => setOpen(new Set(Object.keys(childrenOf)))}>{t("Expand all")}</button>
        <button className="btn-ghost" disabled={searching} onClick={() => setOpen(new Set())}>{t("Collapse all")}</button>
      </div>
      {spPick && (
        <div className="mb-3 flex items-center gap-2 flex-wrap">
          <span className="text-sm muted">{t("Report")}:</span>
          {([["tree", "Group-wise"], ["groups", "Group totals only"], ["flat", "Customers only (no groups)"]] as const).map(([m, label]) => (
            <button key={m} type="button" aria-pressed={repMode === m} onClick={() => pickRepMode(m)}
              className={`${repMode === m ? "btn" : "btn-ghost"} btn-sm`}>{repMode === m ? "✓ " : ""}{t(label)}</button>))}
          <div style={{ width: 300 }}>
            <SearchSelect options={repGroupOpts} value={repGroup} onChange={(v) => setRepGroup(v)} placeholder={t("All groups")} /></div>
        </div>
      )}
      {spPick && (
        <div className="mb-3 flex items-center gap-2 flex-wrap">
          <span className="text-sm muted">{t("Report fields")}:</span>
          {REPORT_FIELDS.filter((f) => !(bn && f.en)).map((f) => {
            const on = repKeys.includes(f.key), fixed = ALWAYS.includes(f.key);
            return <button key={f.key} type="button" aria-pressed={on} disabled={fixed} onClick={() => toggleRepKey(f.key)}
              className={`${on ? "btn" : "btn-ghost"} btn-sm`}>{on ? "✓ " : ""}{t(f.label)}</button>;
          })}
          <button type="button" aria-pressed={hideZero} onClick={toggleHideZero}
            className={`${hideZero ? "btn" : "btn-ghost"} btn-sm`}>{hideZero ? "✓ " : ""}{t("Without zero balance")}</button>
          <span className="text-xs muted">{t("Fewer fields print bigger text.")}</span>
        </div>
      )}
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
