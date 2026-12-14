"use client";
import { useEffect, useMemo, useState } from "react";
import Select from "@/components/Select";
import { useI18n } from "@/lib/i18n";
import { endpoints, type Product, type Supplier, type Warehouse } from "@/lib/api";
import SearchSelect from "@/components/SearchSelect";
import TopMessage from "@/components/TopMessage";
import { useStepCheck, type Problem } from "@/lib/useStepCheck";

export default function AdjustPage() {
  const { t, lang, dn } = useI18n();
  const [type, setType] = useState<"DAMAGE" | "COUNT" | "TRANSFER">("DAMAGE");
  const [products, setProducts] = useState<Product[]>([]);
  const [warehouses, setWarehouses] = useState<Warehouse[]>([]);
  const [suppliers, setSuppliers] = useState<Supplier[]>([]);
  const [supplierId, setSupplierId] = useState("");
  const [productId, setProductId] = useState("");
  const [fromWarehouseId, setFromWarehouseId] = useState("");
  const [toWarehouseId, setToWarehouseId] = useState("");
  const [qty, setQty] = useState("");
  const [reason, setReason] = useState("");
  const [msg, setMsg] = useState<{ kind: "ok" | "err"; text: string } | null>(null);
  const [busy, setBusy] = useState(false);
  const [availability, setAvailability] = useState<Record<string, number>>({});

  useEffect(() => {
    endpoints.products().then(setProducts).catch(() => {});
    endpoints.warehouses().then(setWarehouses).catch(() => {});
    endpoints.suppliers().then(setSuppliers).catch(() => {});
  }, []);

  const productOptions = useMemo(() => products
    .filter((p) => !supplierId || p.supplierId === supplierId)
    .map((p) => {
      const en = p.fullName ?? p.name;
      const main = lang === "bn" && p.nameBn ? p.nameBn : en;
      const other = main === en ? p.nameBn : en;
      return {
        value: String(p.id),
        label: `${main}${p.thicknessMm ? ` (${p.thicknessMm}mm)` : ""}`,
        sublabel: other && other !== main ? other : undefined,
      };
    }), [products, supplierId, lang]);

  function refreshAvailability(pid = productId) {
    if (!pid) { setAvailability({}); return; }
    endpoints.availability(pid)
      .then((rows) => {
        const map: Record<string, number> = {};
        rows.forEach((r) => { map[r.warehouseId] = r.qty; });
        setAvailability(map);
      })
      .catch(() => {});
  }

  useEffect(() => {
    setAvailability({});
    refreshAvailability();
  }, [productId]);

  useEffect(() => {
    if (productId && !productOptions.some((o) => o.value === productId)) setProductId("");
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [supplierId]);

  const isTransfer = type === "TRANSFER";

  // first thing missing, in form order: product, warehouse, destination (transfer), qty
  const problem: Problem =
    !productId ? { key: "product", text: t("Select a product.") }
    : !fromWarehouseId ? { key: "from", text: t("Select the warehouse.") }
    : isTransfer && !toWarehouseId ? { key: "to", text: t("Choose a destination warehouse.") }
    : !(Number(qty) > 0) ? { key: "qty", text: t("Enter the quantity.") }
    : null;
  const check = useStepCheck(problem);

  async function submit() {
    setMsg(null);
    if (check.stop()) return;
    setBusy(true);
    try {
      const a: any = await endpoints.adjust({
        type, productId, fromWarehouseId,
        toWarehouseId: isTransfer ? toWarehouseId : null,
        qty: Number(qty), reason,
      });
      setMsg({ kind: "ok", text: `${t("Adjustment")} ${a.adjNo} ${t("posted.")}` });
      setQty(""); setReason("");
      refreshAvailability();
    } catch (e: any) { setMsg({ kind: "err", text: e.message }); } finally { setBusy(false); }
  }

  return (
    <div className="max-w-lg">
      <h1 className="page-title mb-1">{t("Stock adjustment")}</h1>
      <p className="text-sm text-[#6b6960] mb-6">
        {t("Write off damaged stock, correct a count, or transfer stock between warehouses. Damage and count post a loss at FIFO cost; transfer just moves cost layers (no profit impact).")}
      </p>
      <div className="flex gap-1 mb-5 text-sm">
        {(["DAMAGE", "COUNT", "TRANSFER"] as const).map((k) => (
          <button key={k} onClick={() => setType(k)} className="px-3 py-1.5 rounded-lg"
            style={{ background: type === k ? "#1d5e4f" : "#fff", color: type === k ? "#fff" : "#1c1b19", border: "1px solid #d8d4ca" }}>
            {t(k[0] + k.slice(1).toLowerCase())}
          </button>
        ))}
      </div>
      <div className="space-y-4">
        <div>
          <label className="text-xs text-[#6b6960]">{t("Supplier")}</label>
          <div className="mt-1">
            <SearchSelect autoFocus
              value={supplierId}
              onChange={setSupplierId}
              placeholder={t("All suppliers")}
              options={suppliers.map((s) => ({
                value: String(s.id),
                label: lang === "bn" && s.nameBn ? s.nameBn : s.name,
                sublabel: [s.code, s.mobile].filter(Boolean).join(" · ") || undefined,
              }))}
            />
          </div>
          <div className="h-4 leading-4 mt-0.5 text-xs text-[#6b6960]">
            {supplierId ? t("Showing this supplier's products only.") : ""}
          </div>
        </div>
        <div>
          <label className="text-xs text-[#6b6960]">{t("Product")}</label>
          <div className={`mt-1 ${check.bad("product")}`}>
            <SearchSelect required
              value={productId}
              onChange={setProductId}
              placeholder={t("Select…")}
              options={productOptions}
            />
          </div>
          {productId && (
            <div className="mt-1.5 flex flex-wrap gap-1.5">
              {warehouses.filter((w) => (availability[w.id] ?? 0) > 0).length === 0
                ? <span className="text-xs text-[#6b6960]">{t("Not in stock at any warehouse.")}</span>
                : warehouses.filter((w) => (availability[w.id] ?? 0) > 0).map((w) => (
                    <span key={w.id} className="chip" style={{ background: "var(--input-bg)", border: "1px solid var(--border)", color: "var(--text)" }}>
                      {dn(w)}: {availability[w.id]}
                    </span>
                  ))}
            </div>
          )}
        </div>
        <div className="grid grid-cols-2 gap-3">
          <div>
            <label className="text-xs text-[#6b6960]">{isTransfer ? t("From warehouse") : t("Warehouse")}</label>
            <Select className={`inp mt-1 ${check.bad("from")}`} value={fromWarehouseId} onChange={(e) => { setFromWarehouseId(e.target.value); setToWarehouseId(""); }}>
              <option value="">{t("Select…")}</option>
              {warehouses.map((w) => <option key={w.id} value={w.id}>{dn(w)}</option>)}
            </Select>
            <div className="h-4 leading-4 mt-0.5 text-xs text-[#6b6960]">
              {productId && fromWarehouseId
                ? `${t("On hand:")} ${availability[fromWarehouseId] ?? 0}`
                : ""}
            </div>
          </div>
          {isTransfer && (
            <div>
              <label className="text-xs text-[#6b6960]">{t("To warehouse")}</label>
              <Select className={`inp mt-1 ${check.bad("to")}`} value={toWarehouseId} onChange={(e) => setToWarehouseId(e.target.value)}>
                <option value="">{t("Select…")}</option>
                {warehouses.filter((w) => w.id !== fromWarehouseId).map((w) => <option key={w.id} value={w.id}>{dn(w)}</option>)}
              </Select>
              <div className="h-4 leading-4 mt-0.5 text-xs text-[#6b6960]">
                {productId && toWarehouseId
                  ? `${t("On hand:")} ${availability[toWarehouseId] ?? 0}`
                  : ""}
              </div>
            </div>
          )}
        </div>
        <div>
          <label className="text-xs text-[#6b6960]">{t("Quantity")}</label>
          <input className={`inp mt-1 text-right tabular-nums ${check.bad("qty")}`} type="number" min={0} value={qty} onChange={(e) => setQty(e.target.value)} />
        </div>
        <div>
          <label className="text-xs text-[#6b6960]">{t("Reason")}</label>
          <input className="inp mt-1" value={reason} onChange={(e) => setReason(e.target.value)} />
        </div>
        <button className="btn" onClick={submit} disabled={busy}>{busy ? t("Posting…") : t("Post adjustment")}</button>
      </div>
      <TopMessage msg={check.msg ?? msg} />
    </div>
  );
}
