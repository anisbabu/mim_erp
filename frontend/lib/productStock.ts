import { useCallback, useEffect, useState } from "react";
import type { Option } from "@/components/SearchSelect";
import { endpoints, type Product, type StockStatusRow } from "@/lib/api";
import { useI18n } from "@/lib/i18n";

/**
 * Stock colour and text of a product in the sales product lists: green = free to sell, amber = on hand but all sold
 * (awaiting pickup), red = none. Red ones are searchOnly: hidden until searched, then below the ones in stock.
 * Until the stock figures are in (or if they fail to load) every product is listed without a colour.
 */
export function useProductStock() {
  const { t } = useI18n();
  const [status, setStatus] = useState<Map<string, StockStatusRow> | null>(null);
  useEffect(() => {
    endpoints.stockStatus().then((r) => { if (r.length) setStatus(new Map(r.map((x) => [x.productId, x]))); }).catch(() => {});
  }, []);

  return useCallback((p: Product): { text: string; option: Pick<Option, "tone" | "searchOnly"> } => {
    // a Service item (e.g. Pasting) never carries stock: always sellable, nothing to warn about
    if (p.service) return { text: t("Service"), option: { tone: "ok" } };
    if (!status) return { text: "", option: {} };
    const st = status.get(p.id);
    const onHand = Number(st?.onHand ?? 0), avail = Number(st?.available ?? 0);
    if (avail > 0) return { text: `${t("In stock")} ${avail}`, option: { tone: "ok" } };
    if (onHand > 0) return { text: `${t("All sold, awaiting pickup")} ${onHand}`, option: { tone: "warn" } };
    return { text: t("Out of stock"), option: { tone: "bad", searchOnly: true } };
  }, [status, t]);
}
