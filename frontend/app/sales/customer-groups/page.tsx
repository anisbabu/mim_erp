"use client";
import { useEffect, useMemo, useState } from "react";
import { ChevronDown, ChevronRight } from "lucide-react";
import PageHeader from "@/components/PageHeader";
import TopMessage from "@/components/TopMessage";
import { endpoints, type GroupNode } from "@/lib/api";
import { fmtMoney } from "@/lib/fmt";
import { useI18n } from "@/lib/i18n";

type Tree = GroupNode & { children: Tree[] };

/** Sum of a node's own paid-to-date plus every descendant's, for a group/sister-concern row. */
function subtreePaid(n: Tree): number {
  return n.children.reduce((s, c) => s + subtreePaid(c), n.ownPaid);
}

/** Group / Sister Concern / Site rollup: who owes how much, how much they've paid, and how much
 *  product is still pending — at site level, and summed up to the whole group. */
export default function CustomerGroupsPage() {
  const { t, lang } = useI18n();
  const [rows, setRows] = useState<GroupNode[]>([]);
  const [err, setErr] = useState("");
  const [collapsed, setCollapsed] = useState<Set<string>>(new Set());

  useEffect(() => { endpoints.customerGroupOutstanding().then(setRows).catch((e) => setErr(e.message)); }, []);

  const name = (n: GroupNode) => (lang === "bn" && n.nameBn ? n.nameBn : n.name);

  const roots = useMemo(() => {
    const byId = new Map<string, Tree>(rows.map((r) => [r.id, { ...r, children: [] }]));
    const top: Tree[] = [];
    for (const r of rows) {
      const node = byId.get(r.id)!;
      if (r.parentId && byId.has(r.parentId)) byId.get(r.parentId)!.children.push(node);
      else if (!r.parentId) top.push(node);
    }
    const sortTree = (list: Tree[]) => {
      list.sort((a, b) => name(a).localeCompare(name(b)));
      list.forEach((n) => sortTree(n.children));
    };
    sortTree(top);
    // only actual groups — a root with at least one sister concern/site under it
    return top.filter((n) => n.children.length > 0);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [rows, lang]);

  function toggle(id: string) {
    setCollapsed((s) => {
      const next = new Set(s);
      if (next.has(id)) next.delete(id); else next.add(id);
      return next;
    });
  }

  function Row({ node, depth }: { node: Tree; depth: number }) {
    const hasChildren = node.children.length > 0;
    const open = !collapsed.has(node.id);
    return (
      <>
        <tr>
          <td style={{ paddingLeft: 12 + depth * 20 }}>
            {hasChildren ? (
              <button className="btn-icon mr-1" onClick={() => toggle(node.id)}>
                {open ? <ChevronDown size={14} /> : <ChevronRight size={14} />}
              </button>
            ) : <span style={{ display: "inline-block", width: 14 + 8 }} />}
            <span className={hasChildren ? "font-semibold" : undefined}>{name(node)}</span>
          </td>
          <td className="num">{fmtMoney(hasChildren ? node.subtreeDue : node.ownDue)}</td>
          <td className="num">{fmtMoney(hasChildren ? subtreePaid(node) : node.ownPaid)}</td>
          <td className="num">{hasChildren ? node.subtreeQtyPending : node.ownQtyPending}</td>
        </tr>
        {hasChildren && open && node.children.map((c) => <Row key={c.id} node={c} depth={depth + 1} />)}
      </>
    );
  }

  return (
    <div>
      <PageHeader crumbs={["Sales", "Reports"]} title={t("Customer Groups")}
        subtitle={t("Outstanding due, paid and pending quantity — rolled up by Group, Sister Concern and Site.")} />
      <TopMessage err={err} />
      <div className="card table-wrap">
        <table className="tbl">
          <thead><tr>
            <th>{t("Name")}</th>
            <th className="text-right">{t("Due")}</th>
            <th className="text-right">{t("Paid")}</th>
            <th className="text-right">{t("Qty pending")}</th>
          </tr></thead>
          <tbody>
            {roots.map((n) => <Row key={n.id} node={n} depth={0} />)}
            {roots.length === 0 && (
              <tr><td colSpan={4} className="muted text-sm" style={{ padding: 20 }}>{t("No customer groups set up yet.")}</td></tr>
            )}
          </tbody>
        </table>
      </div>
    </div>
  );
}
