"use client";
import { Fragment, useEffect, useState, useMemo } from "react";
import { StatusChip } from "@/components/PoProgressChips";
import { docNoSearch, fmtMoney } from "@/lib/fmt";
import { endpoints, fmtDate, type SalesOrder, type SoProgress, type Customer, type Warehouse, type PickupView, type GatePass } from "@/lib/api";
import { beep } from "@/lib/beep";
import { useI18n } from "@/lib/i18n";
import PageHeader from "@/components/PageHeader";
import { ChevronDown, ChevronRight, Download, Loader2, Printer, Share2 } from "lucide-react";
import TopMessage, { type Msg } from "@/components/TopMessage";
import FulfillDrawer from "@/components/FulfillDrawer";
import Drawer from "@/components/Drawer";
import ChangeProducts from "@/app/gate/[token]/ChangeProducts";
import Link from "next/link";
import { useSearchParams } from "next/navigation";
import { useAuth } from "@/lib/auth";
import { shareOnWhatsApp, type WaResult } from "@/lib/whatsapp";

const PAGE_SIZE = 5;

export default function SalesOrdersPage() {
  const { t, dn, lang } = useI18n();
  const [orders, setOrders] = useState<SalesOrder[]>([]);
  const [progress, setProgress] = useState<Record<string, SoProgress>>({});
  const [customers, setCustomers] = useState<Record<string, Customer>>({});
  const [search, setSearch] = useState("");
  const [page, setPage] = useState(1);
  const [busy, setBusy] = useState<string | null>(null);
  const [topMsg, setTopMsg] = useState<Msg>(null);   // shown in the top message bar
  const { user } = useAuth();
  const canEdit = user?.role === "MANAGER" || user?.role === "ADMIN" || user?.role === "ACCOUNTS_OFFICER";
  const back = useSearchParams();
  useEffect(() => {
    if (back.get("saved")) setTopMsg({ kind: "ok", text: t("Sale saved.") });
    else if (back.get("cancelled")) setTopMsg({ kind: "ok", text: t("Sale cancelled.") });
    else if (back.get("closed")) setTopMsg({ kind: "ok", text: t("The rest of the sale is closed.") });
  }, []); // eslint-disable-line react-hooks/exhaustive-deps

  const [warehouses, setWarehouses] = useState<Warehouse[]>([]);
  /** soId → challan ids made by the last New pickup on this order: those rows are highlighted. */
  const [lastTake, setLastTake] = useState<Record<string, string[]>>({});
  /** soId → its pickups (one challan + token each), loaded for the orders on screen. */
  const [pickups, setPickups] = useState<Record<string, PickupView[]>>({});
  const [openPk, setOpenPk] = useState<Record<string, boolean>>({});
  const [fulfillSoId, setFulfillSoId] = useState<string | null>(null);
  /** The pickup whose products are being changed: its signed gate token and what is on it now. */
  const [change, setChange] = useState<{ soId: string; token: string; g: GatePass } | null>(null);

  useEffect(() => {
    endpoints.salesOrders().then(setOrders).catch(() => {});
    endpoints.soProgress().then((p) => setProgress(Object.fromEntries(p.map((x) => [x.soId, x])))).catch(() => {});
    endpoints.customers()
        .then((c) => setCustomers(Object.fromEntries(c.map((x) => [x.id, x]))))
        .catch(() => {});
    endpoints.warehouses().then(setWarehouses).catch(() => {});
  }, []);

  const warehouseById = useMemo(() => Object.fromEntries(warehouses.map((w) => [w.id, w])), [warehouses]);

  /** After the drawer delivers part/all of an order: remember its new challans for Token/Challan print, refresh the list. */
  async function handleDelivered(soId: string, newDcIds: string[]) {
    setLastTake((m) => ({ ...m, [soId]: newDcIds }));
    setOpenPk((m) => ({ ...m, [soId]: true }));
    endpoints.orderPickups(soId).then((ps) => {
      setPickups((m) => ({ ...m, [soId]: ps }));
      const made = ps.filter((p) => newDcIds.includes(p.dcId))
        .map((p) => (p.tokenNo ? `${p.dcNo} (${t("Token")} ${p.tokenNo})` : p.dcNo));
      if (made.length) setTopMsg({ kind: "ok", text: `${t("Pickup saved")}: ${made.join(", ")}. ${t("Print or share it from its row.")}` });
    }).catch(() => {});
    endpoints.salesOrders().then(setOrders).catch(() => {});
    endpoints.soProgress().then((p) => setProgress(Object.fromEntries(p.map((x) => [x.soId, x])))).catch(() => {});
  }

  /**
   * The customer is at the warehouse and wants other goods: open the change form for that token. The server lets only
   * the salesperson of the sale, the person who created it, an accounts officer of the shop, a manager or an admin do it, and only before the goods are taken; say which rule stops it.
   */
  async function changeProducts(soId: string, p: PickupView) {
    if (!p.tokenNo) return;
    setBusy(p.dcId + "chg");
    setTopMsg(null);
    try {
      const { token } = await endpoints.findGatePass(p.tokenNo);
      const g = await endpoints.gatePass(token);
      if (g.canChange) setChange({ soId, token, g });
      else setTopMsg({ kind: "err", text: g.collectedAt ? t("The goods on this token are already taken. Use Sales returns.")
        : g.status === "CANCELLED" ? t("This token is cancelled.")
        : `${t("Only the salesperson of this sale, the person who created it, an accounts officer of the shop, a manager or an admin can change it")}: ${g.salesperson ?? "—"}` });
    } catch (e: any) {
      setTopMsg({ kind: "err", text: e.message });
    } finally {
      setBusy(null);
    }
  }

  const filtered = useMemo(() => {
    const q = search.trim().toLowerCase();
    if (!q) return orders;
    return orders.filter((o) => {
      const cust = customers[o.customerId];
      return (
          docNoSearch(o.soNo).includes(q) ||
          (cust?.name ?? "").toLowerCase().includes(q) ||
          (cust?.mobile ?? "").includes(q) ||
          o.orderDate.includes(q)
      );
    });
  }, [orders, customers, search]);

  useEffect(() => { setPage(1); }, [search]);

  const totalPages = Math.max(1, Math.ceil(filtered.length / PAGE_SIZE));
  const pageItems = filtered.slice((page - 1) * PAGE_SIZE, page * PAGE_SIZE);
  const pageIds = pageItems.map((o) => o.id).join(",");
  useEffect(() => {   // each order on screen shows how many pickups it has
    for (const o of pageItems) {
      if (pickups[o.id] || o.status === "PENDING") continue;
      endpoints.orderPickups(o.id).then((ps) => setPickups((m) => ({ ...m, [o.id]: ps }))).catch(() => {});
    }
  }, [pageIds]); // eslint-disable-line react-hooks/exhaustive-deps

  type BusyKey = string; // soId + "inv" | soId + "dc" | soId + "wt"
  async function fetchBlob(fetcher: () => Promise<File>, key: BusyKey): Promise<{ blob: File; url: string } | null> {
    setBusy(key);
    setTopMsg(null);
    try {
      const blob = await fetcher();
      const url = URL.createObjectURL(blob);
      beep();
      return { blob, url };
    } catch (e: any) {
      setTopMsg({ kind: "err", text: e.message });
      return null;
    } finally {
      setBusy(null);
    }
  }

  async function openDoc(fetcher: () => Promise<File>, key: BusyKey) {
    const r = await fetchBlob(fetcher, key);
    if (!r) return;
    window.open(r.url, "_blank");
  }

  async function downloadDoc(fetcher: () => Promise<File>, key: BusyKey) {
    const r = await fetchBlob(fetcher, key);
    if (!r) return;
    const a = document.createElement("a");
    a.href = r.url; a.download = r.blob.name; a.click();
    URL.revokeObjectURL(r.url);
  }

  /** One click: sends the PDF straight to the customer's WhatsApp (Meta Cloud API) — no OS share sheet. */
  async function shareViaWhatsApp(sender: () => Promise<WaResult>, key: BusyKey) {
    setBusy(key);
    setTopMsg(null);
    try {
      const { sentTo, how } = await shareOnWhatsApp(sender);
      beep();
      setTopMsg({ kind: "ok", text: how === "sent" ? `${t("Sent to WhatsApp")} ${sentTo}` : `${t("WhatsApp opened for")} ${sentTo}. ${t("Press Send there.")}` });
    } catch (e: any) {
      setTopMsg({ kind: "err", text: e.message });
    } finally {
      setBusy(null);
    }
  }

  const statusChip = (s: string) =>
    s === "DELIVERED" || s === "CLOSED" || s === "INVOICED" ? "chip chip-posted" : s === "PARTIALLY_DELIVERED" ? "chip chip-hold"
      : s === "CANCELLED" ? "chip chip-cancelled" : "chip chip-pending";

  return (
      <div>
        <TopMessage msg={topMsg} />
        <PageHeader
            crumbs={["Sales"]}
            title={t("Sales orders")}
            subtitle={t("Track deliveries and print the dispatch token, challan and invoice for each order.")}
        />

        <div className="flex flex-wrap items-center gap-2 mb-3">
          <input
              className="inp max-w-sm"
              placeholder={t("Search SO no, customer, mobile, date…")}
              value={search}
              onChange={(e) => setSearch(e.target.value)}
          />
        </div>

        <div className="card overflow-hidden">
          <div className="table-wrap">
          <table className="tbl">
            <thead><tr>
              <th>{t("SO no")}</th><th>{t("Customer")}</th><th>{t("Workflow")}</th><th>{t("Date")}</th>
              <th>{t("Status")}</th><th>{t("Delivery")}</th><th>{t("Payment")}</th>
              <th>{t("Documents")}</th><th>{t("Actions")}</th>
            </tr></thead>
            <tbody>
            {pageItems.length === 0 && (
                <tr><td colSpan={9} className="muted">
                  {search ? t("No matching orders.") : t("No sales orders yet.")}
                </td></tr>
            )}
            {pageItems.map((o) => {
              const cust = customers[o.customerId];
              const invKey = o.id + "inv";
              const wtKey  = o.id + "wt";
              const dcKey  = o.id + "dc";
              const pks = o.status === "PENDING" ? [] : pickups[o.id];   // PENDING = nothing taken yet
              const isOpen = !!openPk[o.id] && !!pks?.length;
              const canFulfill = o.workflow === "SO_FIRST" && !["DELIVERED", "CLOSED", "CANCELLED"].includes(o.status);
              const pr = progress[o.id];
              return (
                  <Fragment key={o.id}>
                    <tr className="border-t border-line">
                      <td className="font-mono text-[13px] whitespace-nowrap">{o.soNo}</td>
                      <td>
                        <div>{cust ? dn(cust) : "—"}</div>
                        {cust?.mobile && <div className="text-[12px] muted">{cust.mobile}</div>}
                      </td>
                      <td className="text-xs">{t(o.workflow)}</td>
                      <td className="whitespace-nowrap">{fmtDate(o.orderDate)}</td>
                      <td><span className={statusChip(o.status)}>{t(o.status)}</span></td>
                      <td className="whitespace-nowrap">
                        {pr ? <StatusChip kind="delivery" value={pr.deliveryStatus} /> : "—"}
                      </td>
                      <td className="whitespace-nowrap">
                        {pr ? <>
                          <StatusChip kind="pay" value={pr.payStatus} />
                          {pr.remaining > 0 && <div className="text-[11px] muted tabular-nums mt-0.5">{t("Remaining")} {fmtMoney(pr.remaining)}</div>}
                        </> : "—"}
                      </td>
                      <td>
                        <div className="flex flex-col items-start gap-1">
                          <button type="button" className="inline-flex items-center gap-1 text-xs text-brand hover:underline disabled:no-underline disabled:cursor-default disabled:opacity-60"
                                  disabled={!pks?.length} aria-expanded={isOpen}
                                  title={pks?.length ? t("Token and challan for each pickup") : t("Nothing taken yet")}
                                  onClick={() => setOpenPk((m) => ({ ...m, [o.id]: !m[o.id] }))}>
                            {isOpen ? <ChevronDown size={14} /> : <ChevronRight size={14} />}
                            {t("Pickups")} ({pks ? pks.length : "…"})
                          </button>
                          {/* the whole order (or the pickup just made): token = one page per warehouse, challan = goods under each warehouse */}
                          <DocGroup label={t("Token")} busy={busy === wtKey} offTitle={pks?.length ? undefined : t("Nothing taken yet")}
                                    titles={[t("Print dispatch token"), t("Download dispatch token"), t("Share dispatch token")]}
                                    onOpen={() => openDoc(() => endpoints.warehouseTokenBlob(o.id, lang, lastTake[o.id]), wtKey)}
                                    onDownload={() => downloadDoc(() => endpoints.warehouseTokenBlob(o.id, lang, lastTake[o.id]), wtKey)}
                                    onShare={() => shareViaWhatsApp(() => endpoints.shareOrderTokenWhatsApp(o.id, lang, lastTake[o.id]), wtKey)} />
                          <DocGroup label={t("Challan")} busy={busy === dcKey} offTitle={pks?.length ? undefined : t("Nothing taken yet")}
                                    titles={[t("Print challan"), t("Download challan"), t("Share challan")]}
                                    onOpen={() => openDoc(() => endpoints.orderChallanBlob(o.id, lang, lastTake[o.id]), dcKey)}
                                    onDownload={() => downloadDoc(() => endpoints.orderChallanBlob(o.id, lang, lastTake[o.id]), dcKey)}
                                    onShare={() => shareViaWhatsApp(() => endpoints.shareOrderChallanWhatsApp(o.id, lang, lastTake[o.id]), dcKey)} />
                          <DocGroup label={t("Invoice")} busy={busy === invKey}
                                    titles={[t("Print invoice"), t("Download invoice"), t("Share invoice")]}
                                    onOpen={() => openDoc(() => endpoints.invoiceBlob(o.id, lang), invKey)}
                                    onDownload={() => downloadDoc(() => endpoints.invoiceBlob(o.id, lang), invKey)}
                                    onShare={() => shareViaWhatsApp(() => endpoints.shareOrderInvoiceWhatsApp(o.id, lang), invKey)} />
                        </div>
                      </td>
                      <td>
                        <div className="flex flex-col items-stretch gap-1 whitespace-nowrap">
                          {canFulfill && (
                            <button className="btn btn-sm" title={t("The customer takes some or all of what is left")} onClick={() => setFulfillSoId(o.id)}>
                              + {t("Pickup")}
                            </button>
                          )}
                          {canEdit && canFulfill && (
                            <Link className="btn-ghost btn-sm" href={`/sales/orders/edit?so=${o.id}`}>{t("Edit")}</Link>
                          )}
                          {o.workflow === "SO_FIRST" && o.status !== "CANCELLED" && !!pks?.length && (
                            // one token: change it here; more than one: open the list so the right token is chosen
                            <button className="btn btn-share btn-sm" disabled={!!busy?.endsWith("chg")}
                                    title={t("Customer wants other products: cancel the token and make a new token and challan")}
                                    onClick={() => pks.length === 1 ? changeProducts(o.id, pks[0]) : setOpenPk((m) => ({ ...m, [o.id]: true }))}>
                              {t("Change products")}
                            </button>
                          )}
                        </div>
                      </td>
                    </tr>
                    {isOpen && pks!.map((p, i) => {
                      const fresh = lastTake[o.id]?.includes(p.dcId);
                      const tk = p.dcId + "wt", ch = p.dcId + "dc";
                      return (
                        <tr key={p.dcId} style={{ background: fresh ? "var(--tbl-tr-hover)" : undefined }}>
                          <td colSpan={7} style={{ paddingLeft: 32 }}>
                            <div className="text-sm">
                              <span className="font-semibold">{t("Pickup")} {i + 1}</span>
                              <span className="font-mono text-[13px]"> · {p.dcNo}</span>
                              {p.tokenNo && <span className="font-mono text-[13px]"> · {t("Token")} {p.tokenNo}</span>}
                              <span className="muted"> · {fmtDate(p.date)}{p.warehouseName ? ` · ${p.warehouseName}` : ""}</span>
                              {fresh && <span className="chip chip-posted ml-2">{t("New")}</span>}
                            </div>
                            <div className="text-[13px] muted">
                              {p.lines.map((l) => `${Number(l.qty)} × ${l.productName}`).join("  ·  ")}
                            </div>
                            {o.workflow === "SO_FIRST" && p.tokenNo && (
                              <button className="btn btn-share btn-sm mt-1" disabled={!!busy?.endsWith("chg")}
                                      onClick={() => changeProducts(o.id, p)}>{t("Change products")}</button>
                            )}
                          </td>
                          <td colSpan={2}>
                            <div className="flex flex-col items-start gap-1">
                              <DocGroup label={t("Token")} busy={busy === tk}
                                        titles={[t("Print dispatch token"), t("Download dispatch token"), t("Share dispatch token")]}
                                        onOpen={() => openDoc(() => endpoints.warehouseTokenBlob(o.id, lang, [p.dcId]), tk)}
                                        onDownload={() => downloadDoc(() => endpoints.warehouseTokenBlob(o.id, lang, [p.dcId]), tk)}
                                        onShare={() => shareViaWhatsApp(() => endpoints.shareOrderTokenWhatsApp(o.id, lang, [p.dcId]), tk)} />
                              <DocGroup label={t("Challan")} busy={busy === ch}
                                        titles={[t("Print challan"), t("Download challan"), t("Share challan")]}
                                        onOpen={() => openDoc(() => endpoints.orderChallanBlob(o.id, lang, [p.dcId]), ch)}
                                        onDownload={() => downloadDoc(() => endpoints.orderChallanBlob(o.id, lang, [p.dcId]), ch)}
                                        onShare={() => shareViaWhatsApp(() => endpoints.shareOrderChallanWhatsApp(o.id, lang, [p.dcId]), ch)} />
                            </div>
                          </td>
                        </tr>
                      );
                    })}
                  </Fragment>
              );
            })}
            </tbody>
          </table>
          </div>
        </div>

        {totalPages > 1 && (
            <div className="flex items-center justify-between mt-4 text-sm text-[#6b6960]">
              <span>{filtered.length} {t("orders")} · {t("page")} {page} {t("of")} {totalPages}</span>
              <div className="flex gap-2">
                <button className="btn-ghost px-3 py-1"
                        onClick={() => setPage((p) => Math.max(1, p - 1))}
                        disabled={page === 1}>← {t("Prev")}</button>
                <button className="btn-ghost px-3 py-1"
                        onClick={() => setPage((p) => Math.min(totalPages, p + 1))}
                        disabled={page === totalPages}>{t("Next")} →</button>
              </div>
            </div>
        )}

        <FulfillDrawer
            open={!!fulfillSoId}
            soId={fulfillSoId}
            soNo={orders.find((o) => o.id === fulfillSoId)?.soNo ?? ""}
            customerName={(() => {
              const o = orders.find((x) => x.id === fulfillSoId);
              const cust = o ? customers[o.customerId] : undefined;
              return cust ? dn(cust) : "";
            })()}
            warehouseById={warehouseById}
            onClose={() => setFulfillSoId(null)}
            onDelivered={handleDelivered}
        />
        <Drawer open={!!change} title={`${t("Change products")} — ${change?.g.tokenNo ?? ""}`} subtitle={change?.g.customer ?? undefined}
                onClose={() => setChange(null)}>
          {change && <ChangeProducts token={change.token} g={change.g} soId={change.soId} onDone={() => setChange(null)}
                                     onMade={(dcId) => handleDelivered(change.soId, [dcId])} />}
        </Drawer>
      </div>
  );
}

/** One document's print / download / share buttons as a joined group, label above. */
function DocGroup({ label, busy, offTitle, titles, onOpen, onDownload, onShare }: {
  label: string; busy: boolean; offTitle?: string; titles: [string, string, string];
  onOpen: () => void; onDownload: () => void; onShare: () => void;
}) {
  const off = busy || !!offTitle;
  const cell = "inline-flex items-center justify-center h-7 w-8 transition-colors hover:bg-[var(--tbl-tr-hover)] disabled:opacity-40 disabled:cursor-not-allowed disabled:hover:bg-transparent";
  const sep = { borderLeft: "1px solid var(--input-border)" };
  return (
    <div className="flex items-center gap-2" title={offTitle}>
      <span className="text-[10px] uppercase tracking-wide muted leading-none whitespace-nowrap w-14">{label}</span>
      <div className="inline-flex overflow-hidden rounded" style={{ border: "1px solid var(--input-border)", background: "var(--surface)" }}>
        <button className={cell} style={{ color: "var(--role-print)" }} disabled={off} title={offTitle ?? titles[0]} onClick={onOpen}>
          {busy ? <Loader2 size={14} className="animate-spin" /> : <Printer size={14} />}
        </button>
        <button className={cell} style={{ ...sep, color: "var(--role-print)" }} disabled={off} title={offTitle ?? titles[1]} onClick={onDownload}><Download size={14} /></button>
        <button className={cell} style={{ ...sep, color: "var(--role-share)" }} disabled={off} title={offTitle ?? titles[2]} onClick={onShare}><Share2 size={14} /></button>
      </div>
    </div>
  );
}
