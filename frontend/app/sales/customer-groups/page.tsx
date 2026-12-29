"use client";
import { useEffect, useMemo, useState } from "react";
import { ChevronDown, ChevronRight } from "lucide-react";
import PageHeader from "@/components/PageHeader";
import TopMessage from "@/components/TopMessage";
import SearchSelect, { type Option } from "@/components/SearchSelect";
import { endpoints, type GroupNode } from "@/lib/api";
import { downloadCsv, fmtMoney, today } from "@/lib/fmt";
import { savePdf } from "@/components/reports/ReportKit";
import { useI18n } from "@/lib/i18n";
import IconButton from "@/components/IconButton";

/** One row of the tree: a salesperson (top) or a customer under them, with its sub-groups/customers below. */
type Tree = {
  key: string; name: string; code?: string; salesperson?: boolean;
  due: number; paid: number; qty: number; children: Tree[];
};

const NO_SP = "none";

/** Salesperson -> customer -> sub-group (any depth) -> customer, with due, paid and pending quantity
 *  rolled up at every level. Pick a salesperson to see only their customers, or one customer to see
 *  its salesperson, the groups above it and everything under it. */
export default function CustomerGroupsPage() {
  const { t, lang } = useI18n();
  const [rows, setRows] = useState<GroupNode[]>([]);
  const [err, setErr] = useState("");
  const [pick, setPick] = useState("");              // "" = all, "sp:<id>" or "c:<id>"
  const [collapsed, setCollapsed] = useState<Set<string>>(new Set());

  useEffect(() => { endpoints.customerGroupOutstanding().then(setRows).catch((e) => setErr(e.message)); }, []);
  useEffect(() => { setCollapsed(new Set()); }, [pick]);

  const byId = useMemo(() => new Map(rows.map((r) => [r.id, r])), [rows]);
  const kids = useMemo(() => {
    const m = new Map<string, GroupNode[]>();
    rows.forEach((r) => { if (r.parentId && byId.has(r.parentId)) m.set(r.parentId, [...(m.get(r.parentId) ?? []), r]); });
    return m;
  }, [rows, byId]);
  const rootOf = (r: GroupNode) => { let n = r; while (n.parentId && byId.has(n.parentId)) n = byId.get(n.parentId)!; return n; };
  const disp = (en?: string, bn?: string) => (lang === "bn" && bn ? bn : en ?? "");

  // salespersons, from the top customers they look after
  const salespersons = useMemo(() => {
    const m = new Map<string, { name: string; nameBn?: string }>();
    rows.forEach((r) => { if (!r.parentId && r.salespersonId) m.set(r.salespersonId, { name: r.salespersonName ?? "", nameBn: r.salespersonNameBn }); });
    return m;
  }, [rows]);

  const options: Option[] = useMemo(() => [
    { value: "", label: t("All customers") },
    ...[...salespersons].map(([id, s]) => ({ value: `sp:${id}`, label: disp(s.name, s.nameBn), sublabel: t("Salesperson"), keywords: `${s.name} ${s.nameBn ?? ""}` }))
      .sort((a, b) => a.label.localeCompare(b.label)),
    ...rows.map((r) => {
      const parent = r.parentId ? byId.get(r.parentId) : undefined;
      return { value: `c:${r.id}`, label: disp(r.name, r.nameBn),
        sublabel: [r.code, parent && disp(parent.name, parent.nameBn)].filter(Boolean).join(" · "),
        keywords: `${r.name} ${r.nameBn ?? ""} ${r.code ?? ""}` };
    }).sort((a, b) => a.label.localeCompare(b.label)),
  // eslint-disable-next-line react-hooks/exhaustive-deps
  ], [rows, salespersons, byId, lang, t]);

  const tree = useMemo(() => {
    // a picked customer shows the groups above it, itself and everything below it
    let keep: Set<string> | null = null;
    if (pick.startsWith("c:")) {
      const sel = byId.get(pick.slice(2));
      if (sel) {
        keep = new Set();
        for (let n: GroupNode | undefined = sel; n; n = n.parentId ? byId.get(n.parentId) : undefined) keep.add(n.id);
        const down = (id: string) => (kids.get(id) ?? []).forEach((c) => { keep!.add(c.id); down(c.id); });
        down(sel.id);
      }
    }
    const sort = (l: Tree[]) => l.sort((a, b) => a.name.localeCompare(b.name));
    const build = (r: GroupNode): Tree => {
      const children = sort((kids.get(r.id) ?? []).filter((c) => !keep || keep.has(c.id)).map(build));
      const paid = children.reduce((s, c) => s + c.paid, r.ownPaid);
      return { key: r.id, name: disp(r.name, r.nameBn), code: r.code,
        due: r.subtreeDue, paid, qty: r.subtreeQtyPending, children };
    };
    const groups = new Map<string, Tree[]>();
    rows.filter((r) => !r.parentId || !byId.has(r.parentId)).forEach((r) => {
      if (keep && !keep.has(r.id)) return;
      const sp = r.salespersonId ?? NO_SP;
      if (pick.startsWith("sp:") && pick.slice(3) !== sp) return;
      groups.set(sp, [...(groups.get(sp) ?? []), build(r)]);
    });
    const top: Tree[] = [...groups].map(([sp, list]) => {
      const s = salespersons.get(sp);
      return { key: `sp:${sp}`, salesperson: true,
        name: s ? disp(s.name, s.nameBn) : t("No salesperson"),
        due: list.reduce((a, c) => a + c.due, 0), paid: list.reduce((a, c) => a + c.paid, 0), qty: list.reduce((a, c) => a + c.qty, 0),
        children: sort(list) };
    });
    // salespersons by name, "No salesperson" last
    return top.sort((a, b) => Number(a.key === `sp:${NO_SP}`) - Number(b.key === `sp:${NO_SP}`) || a.name.localeCompare(b.name));
  // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [rows, byId, kids, salespersons, pick, lang, t]);

  const enName = (n: Tree) => n.salesperson ? (salespersons.get(n.key.slice(3))?.name ?? "No salesperson") : byId.get(n.key)?.name ?? "";
  const customerCount = (n: Tree): number => n.children.reduce((s, c) => s + 1 + customerCount(c), 0);

  // Report for the picked salesperson: master (salesperson, customer count, totals) + every customer under
  // them in tree order, collapsed rows included. One language only: the screen's language.
  const spNode = pick.startsWith("sp:") ? tree[0] : undefined;
  const bn = lang === "bn";
  const num = (v: string) => (bn ? v.replace(/[0-9]/g, (d) => "০১২৩৪৫৬৭৮৯"[Number(d)]) : v);
  function exportRows() {
    const out: { sl: number; level: number; name: string; under: string; code: string; due: number; paid: number; qty: number }[] = [];
    const walk = (n: Tree, parent: Tree, level: number) => {
      out.push({ sl: out.length + 1, level, name: n.name, under: parent.name, code: n.code ?? "", due: n.due, paid: n.paid, qty: n.qty });
      n.children.forEach((c) => walk(c, n, level + 1));
    };
    spNode?.children.forEach((c) => walk(c, spNode, 0));
    return out;
  }
  const fileBase = () => `customers-${(spNode ? enName(spNode) : "all").replace(/[^A-Za-z0-9]+/g, "-")}-${today()}${bn ? "-bn" : ""}`;
  const headers = () => [t("SL"), t("Customer"), t("Under"), t("Code"), t("Due"), t("Paid"), t("Qty pending")];
  function downloadPdf() {
    if (!spNode) return;
    const rs = exportRows();
    savePdf(() => endpoints.stockTablePdf({
      title: t("Customer Groups"),
      subtitle: `${t("Salesperson")}: ${spNode.name}  ·  ${t("Customers")}: ${num(String(rs.length))}`,
      columns: headers().map((label, i) => ({ label, align: i === 0 ? "C" : i >= 4 ? "R" : "L", weight: [0.7, 5, 3.6, 1.6, 1.8, 1.8, 1.4][i] })),
      // a dot per level shows parent and child; "Under" names the parent
      rows: rs.map((x) => [num(String(x.sl)), "· ".repeat(x.level) + x.name, x.under, x.code,
        num(fmtMoney(x.due)), num(fmtMoney(x.paid)), num(String(x.qty))]),
      total: ["", t("Total"), "", "", num(fmtMoney(spNode.due)), num(fmtMoney(spNode.paid)), num(String(spNode.qty))],
    }, lang), `${fileBase()}.pdf`, setErr);
  }
  function downloadExcel() {
    if (!spNode) return;
    const rs = exportRows();
    downloadCsv(`${fileBase()}.csv`, [
      [t("Customer Groups")],
      [t("Salesperson"), spNode.name],
      [t("Customers"), rs.length],
      [t("Due"), spNode.due], [t("Paid"), spNode.paid], [t("Qty pending"), spNode.qty],
      [],
      headers(),
      ...rs.map((x) => [x.sl, "    ".repeat(x.level) + x.name, x.under, x.code, x.due, x.paid, x.qty]),
      ["", t("Total"), "", "", spNode.due, spNode.paid, spNode.qty],
    ]);
  }

  function toggle(key: string) {
    setCollapsed((s) => { const next = new Set(s); if (next.has(key)) next.delete(key); else next.add(key); return next; });
  }
  function collapseAll() {
    const all = new Set<string>();
    const walk = (l: Tree[]) => l.forEach((n) => { if (n.children.length) { all.add(n.key); walk(n.children); } });
    walk(tree); setCollapsed(all);
  }

  const picked = pick.startsWith("c:") ? pick.slice(2) : "";

  function Row({ node, depth }: { node: Tree; depth: number }) {
    const hasChildren = node.children.length > 0;
    const open = !collapsed.has(node.key);
    const bold = node.salesperson || hasChildren;
    return (
      <>
        <tr style={node.key === picked ? { background: "var(--brand-soft)" } : node.salesperson ? { background: "var(--inp-fill)" } : undefined}>
          <td style={{ paddingLeft: 12 + depth * 22 }}>
            {hasChildren ? (
              <button className="btn-icon mr-1" onClick={() => toggle(node.key)} aria-label={open ? t("Collapse all") : t("Expand all")}>
                {open ? <ChevronDown size={14} /> : <ChevronRight size={14} />}
              </button>
            ) : <span style={{ display: "inline-block", width: 22 }} />}
            <span className={bold ? "font-semibold" : undefined}>{node.name}</span>
            {node.salesperson
              ? <span className="chip ml-2">{t("Salesperson")} · {customerCount(node)}</span>
              : node.code && <span className="muted text-[12px] ml-2">{node.code}</span>}
          </td>
          <td className="num">{fmtMoney(node.due)}</td>
          <td className="num">{fmtMoney(node.paid)}</td>
          <td className="num">{node.qty}</td>
        </tr>
        {hasChildren && open && node.children.map((c) => <Row key={c.key} node={c} depth={depth + 1} />)}
      </>
    );
  }

  return (
    <div>
      <PageHeader crumbs={["Sales", "Reports"]} title={t("Customer Groups")}
        subtitle={t("Salesperson, then sub-groups, then customers — due, paid and pending quantity at every level.")} />
      <TopMessage err={err} />
      <div className="mb-3 flex items-center gap-3 flex-wrap">
        <div style={{ width: 380, maxWidth: "100%" }}>
          <SearchSelect options={options} value={pick} onChange={setPick} placeholder={t("Salesperson or customer…")} />
        </div>
        <button type="button" className="btn-ghost" onClick={() => setCollapsed(new Set())}>{t("Expand all")}</button>
        <button type="button" className="btn-ghost" onClick={collapseAll}>{t("Collapse all")}</button>
        {spNode && (
          <div className="flex gap-2 ml-auto">
            <IconButton kind="pdf" title={t("Download PDF")} onClick={downloadPdf} />
            <IconButton kind="excel" title={t("Download Excel")} onClick={downloadExcel} />
          </div>
        )}
      </div>
      <div className="card table-wrap">
        <table className="tbl">
          <thead><tr>
            <th>{t("Name")}</th>
            <th className="text-right">{t("Due")}</th>
            <th className="text-right">{t("Paid")}</th>
            <th className="text-right">{t("Qty pending")}</th>
          </tr></thead>
          <tbody>
            {tree.map((n) => <Row key={n.key} node={n} depth={0} />)}
            {tree.length === 0 && (
              <tr><td colSpan={4} className="muted text-sm" style={{ padding: 20 }}>{t("No customers found.")}</td></tr>
            )}
          </tbody>
        </table>
      </div>
    </div>
  );
}
