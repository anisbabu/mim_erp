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
  const [countDir, setCountDir] = useState<"OUT" | "IN">("OUT");   // COUNT: less found / more found
  const [unitCost, setUnitCost] = useState("");
  const [costKnown, setCostKnown] = useState<boolean | null>(null);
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
  const isIncrease = type === "COUNT" && countDir === "IN";

  // a higher count adds stock: suggest the latest cost of this product
  useEffect(() => {
    setUnitCost(""); setCostKnown(null);
    if (!isIncrease || !productId || !fromWarehouseId) return;
    let live = true;
    endpoints.lastCost(productId, fromWarehouseId)
      .then((r) => { if (live) { setUnitCost(r.unitCost != null ? String(r.unitCost) : ""); setCostKnown(r.unitCost != null); } })
      .catch(() => {});
    return () => { live = false; };
  }, [isIncrease, productId, fromWarehouseId]);

  const onHand = availability[fromWarehouseId] ?? 0;
  const after = isIncrease ? onHand + Number(qty) : onHand - Number(qty);

  // first thing missing, in form order: product, warehouse, destination (transfer), qty
  const problem: Problem =
    !productId ? { key: "product", text: t("Select a product.") }
    : !fromWarehouseId ? { key: "from", text: t("Select the warehouse.") }
    : isTransfer && !toWarehouseId ? { key: "to", text: t("Choose a destination warehouse.") }
    : !(Number(qty) > 0) ? { key: "qty", text: t("Enter the quantity.") }
    : isIncrease && !(Number(unitCost) > 0) ? { key: "cost", text: t("Enter the cost per unit.") }
    : null;
  const check = useStepCheck(problem);

  async function submit() {
    setMsg(null);
    if (check.stop()) return;
    setBusy(true);
    try {
      const a: any = await endpoints.adjust({
        type, productId,
        // stock goes out of `from` and into `to`: a higher count only has a `to`
        fromWarehouseId: isIncrease ? null : fromWarehouseId,
        toWarehouseId: isTransfer ? toWarehouseId : isIncrease ? fromWarehouseId : null,
        qty: Number(qty), reason,
        unitCost: isIncrease ? Number(unitCost) : null,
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
        {t("Write off damaged stock, correct a count (add or reduce), or transfer stock between warehouses. Damage and a lower count post a loss at FIFO cost; a higher count adds stock at its cost; transfer has no profit impact.")}
      </p>
      <div className="flex gap-1 mb-5 text-sm">
        {(["DAMAGE", "COUNT", "TRANSFER"] as const).map((k) => (
          <button key={k} onClick={() => setType(k)} className="px-3 py-1.5 rounded-lg"
            style={{ background: type === k ? "#1d5e4f" : "#fff", color: type === k ? "#fff" : "#1c1b19", border: "1px solid #d8d4ca" }}>
            {t(k[0] + k.slice(1).toLowerCase())}
          </button>
        ))}
      </div>
      {type === "COUNT" && (
        <div role="radiogroup" aria-label={t("Count")} className="flex gap-2 mb-5">
          {([["OUT", "−", "Reduce (found less)", "#b3261e"], ["IN", "+", "Add (found more)", "#15803d"]] as const).map(([d, sign, label, color]) => (
            <button key={d} type="button" role="radio" aria-checked={countDir === d} onClick={() => setCountDir(d)}
              className="flex-1 px-3 py-2 rounded-lg text-sm font-medium"
              style={countDir === d
                ? { background: color, color: "#fff", border: `1px solid ${color}` }
                : { background: "var(--surface)", color: "var(--text)", border: "1px solid var(--border)" }}>
              <span className="text-lg leading-none mr-1.5">{sign}</span>{t(label)}
            </button>
          ))}
        </div>
      )}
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
          <div className="h-4 leading-4 mt-0.5 text-xs font-medium text-right tabular-nums" style={{ color: after < 0 ? "#b3261e" : "var(--text)" }}>
            {!isTransfer && productId && fromWarehouseId && Number(qty) > 0
              ? `${t("On hand:")} ${onHand} ${isIncrease ? "+" : "−"} ${Number(qty)} = ${after}` : ""}
          </div>
        </div>
        {isIncrease && (
          <div>
            <label className="text-xs text-[#6b6960]">{t("Cost per unit")} <span className="req">*</span></label>
            <input className={`inp mt-1 text-right tabular-nums ${check.bad("cost")}`} type="number" min={0} step="any" value={unitCost} onChange={(e) => setUnitCost(e.target.value)} />
            <div className="h-4 leading-4 mt-0.5 text-xs text-[#6b6960]">
              {costKnown === null ? "" : costKnown ? t("Last known cost; change it if needed") : t("No past cost found; enter it")}
            </div>
          </div>
        )}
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
