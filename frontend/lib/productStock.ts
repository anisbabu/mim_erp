import { useCallback, useEffect, useState } from "react";
import type { Option } from "@/components/SearchSelect";
import { endpoints, type Product, type StockStatusRow } from "@/lib/api";
import { useI18n } from "@/lib/i18n";

/**
 * Stock colour and text of a product in the sales product lists: green = free to sell, amber = on hand but all sold
 * (awaiting pickup), red = none. Red ones are searchOnly: hidden until searched, then below the ones in stock.
 * `qty` is for salesListOrder: free to sell first (most on top), then sold-out-awaiting-pickup, none.
 * Until the stock figures are in (or if they fail to load) every product is listed without a colour.
 */
export function useProductStock() {
  const { t } = useI18n();
  const [status, setStatus] = useState<Map<string, StockStatusRow> | null>(null);
  useEffect(() => {
    endpoints.stockStatus().then((r) => { if (r.length) setStatus(new Map(r.map((x) => [x.productId, x]))); }).catch(() => {});
  }, []);

  return useCallback((p: Product): { text: string; qty: number; option: Pick<Option, "tone" | "searchOnly"> } => {
    // a Service item (e.g. Pasting) never carries stock: always sellable, nothing to warn about
    if (p.service) return { text: t("Service"), qty: 0, option: { tone: "ok" } };
    if (!status) return { text: "", qty: 0, option: {} };
    const st = status.get(p.id);
    const onHand = Number(st?.onHand ?? 0), avail = Number(st?.available ?? 0);
    if (avail > 0) return { text: `${t("In stock")} ${avail}`, qty: avail, option: { tone: "ok" } };
    if (onHand > 0) return { text: `${t("All sold, awaiting pickup")} ${onHand}`, qty: -1, option: { tone: "warn" } };
    return { text: t("Out of stock"), qty: -2, option: { tone: "bad", searchOnly: true } };
  }, [status, t]);
}

// Edging and loose veneer are BOARD products counted in feet: their big numbers would push every sheet down the list
const section = (p: Product) =>
  p.service ? -1 : p.type !== "BOARD" ? 2 : p.category === "EDGING" || p.category === "LOOSE VENEER" ? 1 : 0;

/**
 * Order of the sales product lists: services (Pasting) on top, as they have no stock to rank by; then boards, then edging and loose veneer, then hardware.
 * Inside each part the most free stock is on top; equal stock keeps the order it had.
 */
export function salesListOrder(products: Product[], stockOf: ReturnType<typeof useProductStock>): Product[] {
  return products.map((p) => ({ p, part: section(p), qty: stockOf(p).qty }))
    .sort((a, b) => a.part - b.part || b.qty - a.qty).map((x) => x.p);
}
