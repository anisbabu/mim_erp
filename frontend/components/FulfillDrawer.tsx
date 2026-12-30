"use client";

import { useEffect, useState } from "react";
import Select from "@/components/Select";
import Drawer from "@/components/Drawer";
import TopMessage from "@/components/TopMessage";
import { useStepCheck, type Problem } from "@/lib/useStepCheck";
import { beep } from "@/lib/beep";
import { endpoints, type SoLineView, type WarehouseStock, type Warehouse } from "@/lib/api";
import { useI18n } from "@/lib/i18n";
import { ArrowDownNarrowWide } from "lucide-react";

type Draft = { warehouseId: string; qty: string };

/** The one stocked warehouse for a product, picked automatically; null when the user must choose. */
function onlyStocked(stock: WarehouseStock[] | undefined): WarehouseStock | null {
  const stocked = (stock ?? []).filter((s) => s.qty > 0);
  return stocked.length === 1 ? stocked[0] : null;
}

/**
 * Take Now defaults to the full ordered balance. With exactly one stocked warehouse it's picked
 * automatically and the qty is capped by what's actually on hand there; with more than one the
 * warehouse is left for the user to choose, but the qty field still starts at the ordered balance.
 * Nothing in stock = 0 (not ticked), so that product never holds up the others.
 */
function maxDraft(l: SoLineView, stock: WarehouseStock[] | undefined): Draft {
  // a Service line (e.g. Pasting) has no stock to cap against — full balance, warehouse picked by hand
  if (l.service) return { warehouseId: "", qty: String(l.qtyPending) };
  if (!(stock ?? []).some((s) => s.qty > 0)) return { warehouseId: "", qty: "0" };
  const only = onlyStocked(stock);
  return only
    ? { warehouseId: only.warehouseId, qty: String(Math.min(l.qtyPending, only.qty)) }
    : { warehouseId: "", qty: String(l.qtyPending) };
}

/**
 * Right-hand drawer to deliver part or all of a sales order's open balance. Take Now defaults to the
 * full deliverable amount (capped by stock), not zero — the rest of each line stays as Balance.
 * Each product has a tick box (ticked = Take Now above 0): only the ticked ones go on the token and challan.
 */
export default function FulfillDrawer({ open, soId, soNo, customerName, warehouseById, onClose, onDelivered }: {
  open: boolean; soId: string | null; soNo: string; customerName: string;
  warehouseById: Record<string, Warehouse>;
  onClose: () => void;
  onDelivered: (soId: string, newDcIds: string[]) => void;
}) {
  const { t, dn } = useI18n();
  const [lines, setLines] = useState<SoLineView[] | null>(null);
  const [stockByProduct, setStockByProduct] = useState<Record<string, WarehouseStock[]>>({});
  const [drafts, setDrafts] = useState<Record<string, Draft>>({});
  const [loadErr, setLoadErr] = useState<string | null>(null);
  const [err, setErr] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    if (!open || !soId) { setLines(null); setStockByProduct({}); setDrafts({}); setLoadErr(null); setErr(null); return; }
    let cancelled = false;
    (async () => {
      try {
        const ls = await endpoints.orderLines(soId);
        const pending = ls.filter((l) => l.qtyPending > 0);
        const pids = Array.from(new Set(pending.map((l) => l.productId)));
        const stocks = await Promise.all(pids.map((pid) => endpoints.availability(pid)));
        if (cancelled) return;
        const stockMap = Object.fromEntries(pids.map((pid, i) => [pid, stocks[i]]));
        setStockByProduct(stockMap);
        setDrafts(Object.fromEntries(pending.map((l) => [l.id, maxDraft(l, stockMap[l.productId])])));
        setLines(ls);
      } catch (e: any) {
        if (!cancelled) setLoadErr(e.message);
      }
    })();
    return () => { cancelled = true; };
  }, [open, soId]);

  const pending = (lines ?? []).filter((l) => l.qtyPending > 0);
  const set = (lineId: string, patch: Partial<Draft>) =>
    setDrafts((m) => ({ ...m, [lineId]: { ...(m[lineId] ?? { warehouseId: "", qty: "0" }), ...patch } }));

  function fillAll() {
    setDrafts((m) => {
      const next = { ...m };
      for (const l of pending) {
        const stock = stockByProduct[l.productId] ?? [];
        const cur = next[l.id] ?? { warehouseId: "", qty: "0" };
        if (l.service) {
          // no stock to cap against; auto-pick only when there's exactly one warehouse to choose from
          const only = Object.keys(warehouseById).length === 1 ? Object.keys(warehouseById)[0] : "";
          const warehouseId = cur.warehouseId || only;
          if (!warehouseId) continue;
          next[l.id] = { warehouseId, qty: String(l.qtyPending) };
          continue;
        }
        const warehouseId = cur.warehouseId || onlyStocked(stock)?.warehouseId || "";
        if (!warehouseId) continue; // ambiguous — leave for manual pick
        const onHand = stock.find((s) => s.warehouseId === warehouseId)?.qty ?? 0;
        next[l.id] = { warehouseId, qty: String(Math.min(l.qtyPending, onHand)) };
      }
      return next;
    });
  }

  // first thing missing, in line order: warehouse, then qty vs balance, then qty vs stock on hand
  // (a Service line has no stock to check — only warehouse-picked and qty-vs-balance apply)
  let problem: Problem = null;
  let anyTake = false;
  for (const l of pending) {
    const d = drafts[l.id] ?? { warehouseId: "", qty: "0" };
    const take = Number(d.qty) || 0;
    if (take <= 0) continue;
    anyTake = true;
    if (!d.warehouseId) { problem = { key: `wh-${l.id}`, text: `${l.productName}: ${t("Select the warehouse.")}` }; break; }
    if (take > l.qtyPending) { problem = { key: `qty-${l.id}`, text: `${l.productName}: ${t("Take Now is more than the balance")}` }; break; }
    if (l.service) continue;
    const onHand = (stockByProduct[l.productId] ?? []).find((s) => s.warehouseId === d.warehouseId)?.qty ?? 0;
    if (take > onHand) { problem = { key: `qty-${l.id}`, text: `${l.productName}: ${t("More than the stock on hand.")}` }; break; }
  }
  if (!problem && lines && !anyTake) problem = { key: "any", text: t("Tick at least one product.") };
  const check = useStepCheck(problem);

  async function submit() {
    if (!soId || check.stop()) return;
    const reqLines = pending
      .map((l) => {
        const d = drafts[l.id];
        const take = Number(d?.qty) || 0;
        return d?.warehouseId && take > 0 ? { soLineId: l.id, warehouseId: d.warehouseId, qty: take } : null;
      })
      .filter((x): x is { soLineId: string; warehouseId: string; qty: number } => x !== null);
    setBusy(true);
    setErr(null);
    try {
      // challans that existed before, so the ones this delivery creates can be told apart for print
      const before = new Set((await endpoints.orderPickups(soId)).map((p) => p.dcId));
      await endpoints.fulfillOrder(soId, { lines: reqLines });
      beep();
      const after = await endpoints.orderPickups(soId);
      onDelivered(soId, after.filter((p) => !before.has(p.dcId)).map((p) => p.dcId));
      onClose();
    } catch (e: any) {
      setErr(e.message);
    } finally {
      setBusy(false);
    }
  }

  return (
    <Drawer open={open} title={`${t("New pickup")} — ${soNo}`} subtitle={customerName} onClose={onClose}
      footer={<>
        <button className="btn-ghost" onClick={onClose}>{t("Cancel")}</button>
        <button className="btn" onClick={submit} disabled={busy || !lines}>{busy ? t("Saving…") : t("Confirm pickup")}</button>
      </>}>
      <div>
        {loadErr && <div className="text-[13px]" style={{ color: "#9a2b22" }}>{loadErr}</div>}
        {!lines && !loadErr && <div className="text-[13px] muted">{t("Loading pending lines…")}</div>}
        {lines && pending.length === 0 && <div className="text-[13px] muted">{t("Nothing pending on this order.")}</div>}

        {pending.length > 0 && (
          <div className="mb-3">
            <div className="flex gap-2">
              <button className="btn-ghost btn-sm" onClick={fillAll}>
                <ArrowDownNarrowWide size={13} className="mr-1" />{t("Fill all")}
              </button>
              {pending.length > 1 && (
                <button className="btn-ghost btn-sm" onClick={() => pending.forEach((l) => set(l.id, { qty: "0" }))}>{t("Clear all")}</button>
              )}
            </div>
            <div className="text-[12px] muted mt-2">{t("Tick what the customer takes now. The token and challan are made only for the ticked products.")}</div>
          </div>
        )}

        {pending.map((l) => {
          const stock = stockByProduct[l.productId] ?? [];
          const stocked = stock.filter((s) => s.qty > 0);
          const draft = drafts[l.id] ?? { warehouseId: "", qty: "0" };
          const take = Number(draft.qty) || 0;
          const bal = l.qtyPending - take;
          const canTake = l.service || stocked.length > 0;
          // the most this line can give from the warehouse chosen for it (or from the only one with stock)
          const most = () => {
            if (l.service || !draft.warehouseId) return maxDraft(l, stock).qty;
            return String(Math.min(l.qtyPending, stock.find((s) => s.warehouseId === draft.warehouseId)?.qty ?? 0));
          };
          return (
            <div key={l.id} className="field mb-4">
              <label className={`flex items-start gap-2 text-[13px] font-medium ${canTake ? "cursor-pointer" : "muted"}`}>
                <input type="checkbox" className="mt-0.5 shrink-0" checked={take > 0} disabled={!canTake}
                       onChange={(e) => set(l.id, { qty: e.target.checked ? most() : "0" })} />
                <span>{l.productName}</span>
              </label>
              <div className="text-[11px] muted mt-0.5">
                {t("Ordered")} {l.qty} · {t("Delivered")} {l.qty - l.qtyPending} · {t("Balance")} {l.qtyPending}
              </div>
              <div className="flex items-end gap-2 mt-2">
                {l.service ? (
                  <Select className={`inp text-[12px] ${check.bad(`wh-${l.id}`)}`} value={draft.warehouseId}
                          onChange={(e) => set(l.id, { warehouseId: e.target.value })}>
                    <option value="">{t("Select warehouse…")}</option>
                    {Object.entries(warehouseById).map(([id, w]) => (
                      <option key={id} value={id}>{dn(w)}</option>
                    ))}
                  </Select>
                ) : stocked.length > 1 ? (
                  <Select className={`inp text-[12px] ${check.bad(`wh-${l.id}`)}`} value={draft.warehouseId}
                          onChange={(e) => set(l.id, { warehouseId: e.target.value })}>
                    <option value="">{t("Select warehouse…")}</option>
                    {stocked.map((s) => (
                      <option key={s.warehouseId} value={s.warehouseId}>
                        {warehouseById[s.warehouseId] ? dn(warehouseById[s.warehouseId]) : s.warehouseId} ({s.qty})
                      </option>
                    ))}
                  </Select>
                ) : stocked.length === 1 ? (
                  <span className="text-[12px] muted">{warehouseById[stocked[0].warehouseId] ? dn(warehouseById[stocked[0].warehouseId]) : stocked[0].warehouseId} ({stocked[0].qty})</span>
                ) : (
                  <span className="text-[12px]" style={{ color: "#9a2b22" }}>{t("still no stock")}</span>
                )}
                <input className={`inp text-right tabular-nums ${check.bad(`qty-${l.id}`)}`} style={{ width: 70, marginLeft: "auto" }}
                       type="number" min={0} disabled={!canTake}
                       value={draft.qty} onFocus={(e) => e.target.select()}
                       onChange={(e) => set(l.id, { qty: e.target.value })} />
              </div>
              <div className="text-[11px] mt-1 text-right tabular-nums"
                   style={bal > 0 ? { color: "#b4690e" } : bal < 0 ? { color: "#c0392b" } : undefined}>
                {t("Balance")}: {bal}
              </div>
            </div>
          );
        })}

        <TopMessage msg={check.msg} err={err} />
      </div>
    </Drawer>
  );
}
