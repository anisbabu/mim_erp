// Thin typed client for the MIM ERP backend.
// In dev, /api is proxied to Spring Boot (see next.config.js).
// For Flutter, point at the same /api endpoints with a base URL.

const BASE = process.env.NEXT_PUBLIC_API_BASE ?? "";

/**
 * Format an ISO date "yyyy-mm-dd" → "dd/mm/yyyy" for display.
 * A timestamp ("yyyy-mm-dd hh:mm:ss" or "yyyy-mm-ddThh:mm:ss…") keeps its time: "dd/mm/yyyy hh:mm:ss".
 */
export function fmtDate(d: string | null | undefined): string {
  if (!d) return "—";
  const m = /^(\d{4})-(\d{2})-(\d{2})(?:[T ](\d{2}:\d{2}(?::\d{2})?))?/.exec(String(d));
  if (!m) return String(d);
  return `${m[3]}/${m[2]}/${m[1]}${m[4] ? ` ${m[4]}` : ""}`;
}

let authToken: string | null = null;
export function setToken(t: string | null) {
  authToken = t;
  if (typeof window !== "undefined") {
    if (t) localStorage.setItem("mim_token", t);
    else localStorage.removeItem("mim_token");
  }
}
export function loadToken(): string | null {
  if (authToken) return authToken;
  if (typeof window !== "undefined") authToken = localStorage.getItem("mim_token");
  return authToken;
}

async function req<T>(path: string, init?: RequestInit): Promise<T> {
  const token = loadToken();
  const res = await fetch(`${BASE}${path}`, {
    headers: {
      "Content-Type": "application/json",
      ...(token ? { Authorization: `Bearer ${token}` } : {}),
    },
    ...init,
  });
  if (res.status === 401) {
    if (typeof window !== "undefined" && !path.endsWith("/auth/login")) {
      setToken(null);
      if (location.pathname !== "/login") location.href = "/login";
    }
    throw new Error("Not authorised");
  }
  if (res.status === 403) {
    throw new Error("You don't have permission for this.");
  }
  if (!res.ok) {
    let msg = `Request failed (${res.status})`;
    try {
      const body = await res.json();
      if (body?.message) msg = body.message;   // business-rule message from backend
    } catch { /* ignore */ }
    throw new Error(msg);
  }
  if (res.status === 204) return undefined as T;
  // DELETE handlers return 200 with an empty body; avoid res.json() throwing on it
  const text = await res.text();
  return (text ? JSON.parse(text) : undefined) as T;
}

export const api = {
  get:  <T>(p: string) => req<T>(p),
  post: <T>(p: string, body: unknown) =>
    req<T>(p, { method: "POST", body: JSON.stringify(body) }),
  put:  <T>(p: string, body: unknown) =>
    req<T>(p, { method: "PUT", body: JSON.stringify(body) }),
  del:  (p: string) => req<void>(p, { method: "DELETE" }),
};

// ---- shared types (mirror backend DTOs) ----
export type Product = {
  id: string; sku: string; name: string; nameBn?: string; type: "BOARD" | "HARDWARE";
  thicknessMm?: number; thicknessLabel?: string; unit?: string; priceLower?: number; priceUpper?: number; listPrice?: number; taxRate?: number | null;
  supplierId?: string; category?: string; productGroup?: string; productGroupId?: string; supplierTag?: string; edgingSize?: string; color?: string; colorCode?: string; side?: string; fullName?: string; comments?: string; active?: boolean;
  manufacturer?: string;   // hardware only
  createdAt?: string;  // set by the database
  damage?: boolean;    // damaged goods; the backend always sets it when the name says DAMAGE
  service?: boolean;   // labor/service item: no stock, no FIFO (maps to the backend's isService()/"service" JSON field, like active)
};
export type Warehouse = { id: string; code: string; name: string; nameBn?: string; branch?: string; address?: string };
export type Supplier  = { id: string; code: string; name: string; nameBn?: string; mobile?: string; mobile2?: string; mobile3?: string; address?: string; groupId?: string; creditDays?: number; creditAmount?: number | null };
export type ProductGroup = { id: string; name: string };
export type Brand = { id: string; name: string };
export type ColorCode = { id: string; name: string };
export type SupplierGroup = { id: string; code: string; name: string; nameBn?: string };
export type Shop      = {
  id: string; code: string; name: string; nameBn?: string; primaryLine: string;
  mobile?: string; location?: string; email?: string; website?: string; monthlyTarget?: number; pettyCashFloat?: number;
};
export type Customer  = {
  id: string; code: string; name: string; nameBn?: string; type: "INDIVIDUAL" | "PARTY";
  mobile?: string; address?: string; addressBn?: string; creditLimit?: number; creditDays?: number; salespersonId?: string;
  otherPhones?: string; fax?: string; email?: string; contactPerson?: string;
  // Group / Sister Concern / Site: null/undefined = this customer is a root (a Group, or standalone).
  // Credit limit/days/salesperson live only on the root; a customer with a parentId inherits them.
  parentId?: string;
  deliveryAddress?: string; deliveryLandmark?: string; deliveryContactName?: string;
  deliveryContactPhone?: string; deliveryNote?: string; deliveryMapLink?: string;
  papers?: CustomerPapers;   // sent on save only; read them with endpoints.customerPapers
};
export type CustomerPapers = {
  nid?: string; dob?: string; tradeLicense?: string; tin?: string; bin?: string;
  securityChequeNo?: string; securityChequeBank?: string; securityChequeDate?: string; securityChequeAmount?: number;
  // data URL = new picture, "" = remove, undefined = unchanged
  customerPicture?: string; chequePicture?: string;
  hasCustomerPicture?: boolean; hasChequePicture?: boolean;
};
export type Account = { id: string; code: string; name: string; nameBn?: string; type: string; groupId?: string; active?: boolean };

export type AccountGroup = {
  id: string; code: string; name: string; nameBn?: string;
  nature: "ASSET" | "LIABILITY" | "EQUITY" | "INCOME" | "EXPENSE";
  parentId?: string; system?: boolean; description?: string; active?: boolean;
};
export type LedgerRow = {
  id: string; code: string; name: string; name_bn?: string; type: string;
  group_id?: string; party_type?: string; is_system?: boolean; default_deposit?: boolean;
  description?: string; active?: boolean;
  opening_debit: number; opening_credit: number;
  period_debit: number; period_credit: number; closing: number;
};
/** WhatsApp notice of a receipt to one person. */
export type ReceiptNotice = { role: "CUSTOMER" | "SALESPERSON"; name: string | null; mobile?: string | null; text: string; waUrl?: string | null; status: "SENT" | "READY" | "FAILED" | "NO_NUMBER" | "NO_PERSON"; error?: string | null };
export type PaymentRow = {
  id: string; payment_no: string; direction: "IN" | "OUT"; party_type: string; party_id: string;
  amount: number; method: string; note?: string; payment_date: string;
  voucher_no?: string; discount?: number; ait?: number; vds?: number; reference?: string;
  bank_account_no?: string; bank_branch?: string;
  party_code?: string; party_name?: string; party_name_bn?: string;
  shop_name?: string | null; shop_name_bn?: string | null;   // receipt: the shop that took the money
};
export type PartyItem = {
  id: string; sourceType: string; docNo?: string; docDate: string; dueDate: string;
  held?: boolean;
  amount: number; open: number; status: "OPEN" | "PART";
};
export type PartyOpenItems = { bills: PartyItem[]; advances: PartyItem[]; billTotal: number; advanceTotal: number; balance: number;
  matched?: { id: string; sourceType: string; docNo?: string; docDate: string; amount: number }[] };
/** A customer whose opening due can have bills of the old software under it. */
export type OldBillParty = { party_id: string; code: string; name: string; name_bn?: string; opening: number; bills: number; entered: number; rest: number };
export type OldBillReceipt = { no?: string | null; date?: string | null; amount: number };
export type OldBill = { id: string; billNo: string; refNo?: string | null; billDate: string; dueDate: string; amount: number;
  receivedBefore: number; receivedNow: number; open: number; receipts: OldBillReceipt[] };
export type OldBillForm = { billNo: string; refNo?: string; billDate: string; dueDate?: string; amount: number; receipts: OldBillReceipt[] };
export type PendingVoucher = { pending: true; id: string; requestNo: string; amount: number };
export type VoucherRequestRow = {
  id: string; request_no: string; kind: "PAYMENT" | "CONTRA"; party_type?: string; party_id?: string; amount: number;
  voucher_date: string; summary?: string; payload: string; status: "PENDING" | "APPROVED" | "REJECTED";
  requested_by: string; requested_at: string; decided_by?: string; decided_at?: string; decision_note?: string;
  posted_id?: string; posted_no?: string; party_code?: string; party_name?: string; party_name_bn?: string;
};
export type ContraRow = {
  id: string; voucher_no: string; voucher_date: string; from_account: string; to_account: string; amount: number;
  reference?: string; note?: string; requested_by?: string; approved_by?: string; created_by?: string;
  from_name?: string; from_name_bn?: string; to_name?: string; to_name_bn?: string;
};
export type MoneyLedger = { code: string; name: string; name_bn?: string };
export type DiscountBySalesperson = {
  from: string; to: string; total: number;
  rows: { user_id?: string; username?: string; full_name?: string; full_name_bn?: string; discount: number; documents: number }[];
};
export type FinancialYear = {
  id: string; name: string; startDate: string; endDate: string;
  status: "OPEN" | "CLOSED"; current?: boolean; closedAt?: string | null;
};
export type OpeningBalance = { id?: string; financialYearId?: string; accountId: string; debit: number; credit: number; };

export type Employee = {
  id: string; code: string; name: string; nameBn?: string;
  designation?: string; designationBn?: string; shopId?: string;
  mobile?: string; joiningDate?: string;
  nid?: string; dob?: string; bloodGroup?: string; emergencyContact?: string;
  presentAddress?: string; permanentAddress?: string; exitDate?: string;
  fatherName?: string; motherName?: string; religion?: string; nationality?: string;
  height?: string; educationalQualification?: string; jobExperience?: string;
  basicSalary: number; dailyConveyance: number; transport: number;
  active: boolean;
  salesperson?: boolean;   // may be picked as a customer's salesperson
  photo?: string;          // sent on save only: data URL = new, "" = remove, undefined = unchanged
  grossSalary?: number;
};

export type PoLineView = {
  poLineId: string; productId: string; productName: string;
  qtyOrdered: number; qtyBalance: number; unitPrice: number; freeProduct: boolean;
  qtyReceived: number; qtyClosed: number;   // arrived so far; closed short (will never come)
};
export type PoView = { poId: string; poNo: string; supplierId: string; status: string; lines: PoLineView[]; pricePending?: boolean };
export type PoDetails = {
  poId: string; poNo: string;
  supplierId?: string; supplierName: string;
  orderDate: string; status: string; note?: string;
  lines: PoLineView[];
  totalQty: number; totalValue: number;
  revision: number; changeReason?: string; supplierCode?: string;   // times edited; why last edited / cancelled / closed
  pricePending?: boolean;   // the supplier has not given prices: line prices are estimates until the bill
  progress?: PoProgress;
  receipts?: PoReceiptBill[];
};
/** Document numbers of one saved direct purchase. */
/** Goods received on the supplier's challan: the PI made for it (price not given) and its receipt. */
export type ChallanReceiptResult = { poId: string; poNo: string; grnNo: string; challanNo: string; value: number };
export type DirectPurchaseResult = {
  poId: string; poNo: string; grnNo: string; billNo: string; total: number; dueDate: string;
};
/** One PO line of the supplier-wise PO report (quantities: ordered, received so far, still to come). */
export type SupplierPoLine = {
  supplier_id: string; supplier_code: string; supplier_name: string; supplier_name_bn?: string | null;
  po_id: string; po_no: string; order_date: string; status: string;
  product_id: string; product_name: string; product_name_bn?: string | null; unit: string;
  ordered: number; received: number; closed: number; balance: number;
  product_type: "BOARD" | "HARDWARE"; grns: string;   // grns: receipts (challans) as "GRN no|date|qty" joined by ";"
};

/** Receipt / bill / payment progress of a PO. A PO is CLOSED once received, billed and paid. */
export type PoProgress = {
  poId: string; status: string;
  receiptStatus: "PENDING" | "PARTIAL" | "DONE";
  billStatus: "NONE" | "PARTIAL" | "BILLED";
  payStatus: "UNPAID" | "PARTIAL" | "PAID";
  unbilled: number; billed: number; paid: number; remaining: number;
  priceStatus?: "NOT_GIVEN" | "GIVEN"; pricePendingLines?: number; challans?: string | null;
};
export type PoReceiptBill = {
  grn_id: string; grn_no: string; receipt_date: string; to_bill: number;
  bill_id?: string; bill_no?: string; supplier_invoice_no?: string; due_date?: string; total?: number; open_amount: number;
};
export type SupplierBillRow = {
  id: string; bill_no: string; supplier_invoice_no?: string; bill_date: string; due_date: string;
  grn_value: number; total: number; variance: number; status: "POSTED" | "CANCELLED"; legacy: boolean;
  note?: string; created_by?: string; cancel_reason?: string; po_id: string; po_no: string;
  supplier_id: string; supplier_code: string; supplier_name: string; supplier_name_bn?: string;
  amount: number; open_amount: number; paid: number; grn_nos?: string; item_id?: string;
  pay_status: "UNPAID" | "PARTIAL" | "PAID" | "CANCELLED";
};
/** Delivery / payment progress of a sales order. An order is CLOSED once delivered and fully paid. */
export type SoProgress = {
  soId: string; status: string;
  deliveryStatus: "PENDING" | "PARTIAL" | "DONE";
  payStatus: "UNPAID" | "PARTIAL" | "PAID";
  invoiced: number; paid: number; remaining: number;
};
/** One customer invoice (a delivery, a day-end invoice or an opening balance) with what is still owed. */
export type CustomerInvoiceRow = {
  item_id: string; customer_id: string; source_type: string; source_id?: string; doc_no: string; doc_date: string;
  due_date?: string; amount: number; open_amount: number; paid: number; so_id?: string; so_no?: string; dc_no?: string;
  customer_code: string; customer_name: string; customer_name_bn?: string; customer_mobile?: string;
  pay_status: "UNPAID" | "PARTIAL" | "PAID";
  bill_no?: string; challan_no?: string;   // the sales invoice it belongs to, and the challan(s) it was delivered on
  paid_by: { kind: string; no: string; amount: number }[];   // kind: CASH | BANK (paid with the sale), RECEIPT, SALES_RETURN, ...
};
/** One customer node in the Group/Sister Concern/Site tree — own figures plus the combined
 *  (subtree) figures for it and everything nested under it. */
export type GroupNode = {
  id: string; name: string; nameBn?: string; parentId?: string; type: "INDIVIDUAL" | "PARTY"; code?: string;
  salespersonId?: string; salespersonName?: string; salespersonNameBn?: string;  // set on top customers only
  ownSales: number; ownPaid: number; ownDue: number; ownQtyPending: number;
  subtreeDue: number; subtreeQtyPending: number;
};
export type UnbilledGrn = {
  grn_id: string; grn_no: string; receipt_date: string; bill_no?: string; bill_date?: string; due_date?: string;
  to_bill: number; po_id: string; po_no: string;
  supplier_id: string; supplier_code: string; supplier_name: string; supplier_name_bn?: string;
  supplier_challan_no?: string | null; vat?: number; freight?: number; freight_on_bill?: boolean; price_pending?: boolean;
};
/** One line of an unbilled receipt, for entering its bill price. */
export type UnbilledGrnLine = {
  grn_line_id: string; grn_id: string; product_name: string; product_name_bn?: string | null; sku?: string; unit?: string;
  qty_received: number; unit_price: number; price_pending: boolean; free: boolean; qty_returned: number;
};
export type PurchaseOrder = { id: string; poNo: string; supplierId: string; status: string; orderDate: string; note?: string; createdAt?: string; pricePending?: boolean };
/** A sale as the edit screen sees it: each line with what has been delivered and what is still to go. */
export type SoEditView = {
  soId: string; soNo: string; customerId: string; customerName: string; workflow: string; paymentMode: string; status: string;
  orderDate: string; transportAndLifting?: number; lifting?: number | null; revision: number; changeReason?: string;
  editable: boolean; anyDelivered: boolean;
  lines: { id: string; productId: string; productName: string; service: boolean; qty: number; qtyPending: number; delivered: number;
           unitPrice: number; discountAmt: number; groupName?: string }[];
};
export type SalesOrder = { id: string; soNo: string; customerId: string; shopId: string; workflow: string; status: string; orderDate: string };
export type DeliveryChallan = { id: string; dcNo: string; tokenNo: string; customerId: string; warehouseId: string; status: string; challanDate: string; collectedAt?: string | null; discountSale?: boolean };
export type ChallanLineView = { dcLineId: string; dcNo: string; tokenNo?: string | null; productId: string; productName: string; warehouseId?: string; qty: number; unitPrice: number; unitCost: number; discountAmt: number; priceLower?: number; priceUpper?: number };
export type SoLineView = { id: string; productId: string; productName: string; qty: number; qtyPending: number; unitPrice: number; service?: boolean };
export type SalesReturnRow = {
  id: string; return_no: string; credit_note_no?: string; return_date: string; reason: string;
  settlement: "CREDIT_NOTE" | "CASH_REFUND"; goods_value: number; created_by?: string; so_no: string;
  customer_code: string; customer_name: string; customer_name_bn?: string;
};
export type ReturnableLine = {
  dc_line_id: string; dc_no: string; warehouse_name?: string; product_id: string; product_name: string;
  product_name_bn?: string; unit?: string; qty_delivered: number; qty_returned: number; qty_available: number;
  net_unit_price: number; unit_cost: number;
};
export type Returnable = {
  order: { id: string; so_no: string; payment_mode: "CASH" | "CREDIT"; status: string; order_date: string;
           customer_code: string; customer_name: string; customer_name_bn?: string };
  lines: ReturnableLine[];
};
export type GrnRow = {
  id: string; grn_no: string; receipt_date: string; bill_no?: string; bill_date?: string; due_date?: string;
  goods_value: number; freight: number; freight_on_bill: boolean; price_approved_by?: string; po_no: string;
  supplier_id: string; supplier_code: string; supplier_name: string; supplier_name_bn?: string; returned_value: number;
};
export type PurchaseReturnRow = {
  id: string; return_no: string; debit_note_no?: string; return_date: string; reason: string;
  settlement: "DEBIT_NOTE" | "CASH_REFUND"; goods_value: number; cost_value: number; created_by?: string;
  grn_no: string; bill_no?: string; supplier_code: string; supplier_name: string; supplier_name_bn?: string;
};
export type PurchaseReturnable = {
  receipt: { id: string; grn_no: string; receipt_date: string; bill_no?: string; po_no: string; supplier_id: string;
             supplier_code: string; supplier_name: string; supplier_name_bn?: string };
  lines: { grn_line_id: string; product_id: string; product_name: string; product_name_bn?: string; qty_received: number;
           qty_returned: number; qty_in_stock: number; qty_available: number; unit_price: number; unit_cost: number }[];
};
export type PickupLine = { productId: string; productName: string; qty: number };
export type PickupView = { dcId: string; dcNo: string; date: string; warehouseName: string; lines: PickupLine[]; tokenNo: string | null };

export type WarehouseStock = { warehouseId: string; qty: number; unitCost?: number | null };
export type StockRow = { productId: string; warehouseId: string; qty: number; value: number };
/** Quantity per product and warehouse at the end of a day (multi-location reports). */
export type LocationQty = { productId: string; warehouseId: string; qty: number };
/** One movement on the store ledger; qty is signed (+ in, - out), at FIFO cost. */
export type LedgerLine = { productId: string; date: string; type: string; refNo?: string; party?: string; partyBn?: string;
  warehouse: string; warehouseBn?: string; otherWarehouse?: string; otherWarehouseBn?: string; reason?: string; qty: number; unitCost: number };
export type StoreLedger = { openings: { productId: string; qty: number; value: number }[]; lines: LedgerLine[] };
export type SupplierStockRow = { supplierId: string | null; productId: string; qty: number; value: number };
/** Stock per supplier + product + warehouse (supplier = PO supplier for received stock, else the product's). */
export type DetailStockRow = { supplierId: string | null; productId: string; warehouseId: string; qty: number; value: number };
/** A table exactly as shown, sent to the server to print as PDF. align: L | R | C. */
export type PdfTable = { title: string; subtitle?: string; columns: { label: string; align: "L" | "R" | "C"; weight?: number }[];
  rows: string[][]; total?: string[]; boldRows?: number[]; fontSize?: number;
  spanRows?: number[]; fixedWidths?: boolean; noAsOf?: boolean };   // noAsOf: no "As of <today>" before the subtitle   // spanRows: one cell across the table; fixedWidths: weights are points, no stretching   // boldRows: 0-based rows printed bold; fontSize: table text pt (default 9)
export type StockStatusRow = { productId: string; onHand: number; committed: number; available: number; onOrder: number; value: number };
export type CommittedRow = { soId: string; soNo: string; orderDate: string; customerId: string; customerName: string; qtyPending: number };
export type StockSummaryRow = {
  productId: string; productGroup: string | null;
  openingQty: number; openingValue: number; inwardQty: number; inwardValue: number;
  outwardQty: number; outwardValue: number; closingQty: number; closingValue: number;
};
export type VarianceRow = {
  productId: string; warehouseId: string | null;
  minCost: number; maxCost: number; avgCost: number; qtyOnHand: number;
};

export type StmtRow = {
  kind: "heading" | "line" | "subtotal" | "total" | "gap";
  label: string; labelBn?: string; amount: number | null; prior: number | null; note: number | null;
};
export type StmtNote = {
  no: number; title: string; titleBn?: string;
  accounts: { code: string; name: string; nameBn?: string; amount: number; prior: number }[];
};
export type Statement = {
  title: string; yearName: string; yearStatus: "OPEN" | "CLOSED"; from: string; to: string;
  priorYearName: string | null; priorTo: string | null;
  rows: StmtRow[]; notes: StmtNote[];
  balanced?: boolean; difference?: number; reconciles?: boolean; netProfit?: number; bookCashClosing?: number;
};
export type EquityStatement = {
  title: string; yearName: string; yearStatus: string; from: string; to: string;
  columns: string[]; columnsBn: string[];
  rows: { kind: "line" | "total"; label: string; labelBn?: string; values: number[] }[];
};
export type TbRow = {
  code: string; name: string; name_bn?: string; type: string; group_name?: string;
  opening_debit: number; opening_credit: number; period_debit: number; period_credit: number;
  closing_debit: number; closing_credit: number;
};
export type TrialBalanceReport = {
  yearId: string; yearName: string; yearStatus: string; from: string; to: string; rows: TbRow[];
  openingDebit: number; openingCredit: number; periodDebit: number; periodCredit: number;
  closingDebit: number; closingCredit: number; balanced: boolean;
};
export type GlRow = { date: string; entryNo: string; narration?: string; sourceType?: string; refNo?: string; debit: number; credit: number; balance: number };
export type GeneralLedger = {
  account: { id: string; code: string; name: string; name_bn?: string; type: string };
  from: string; to: string; openingBalance: number; rows: GlRow[];
  totalDebit: number; totalCredit: number; closingBalance: number;
};
/** Cash Book (Detail); balances and detail amounts are debit-positive. */
export type CashBookRow = { date: string; entryNo: string; kind: string; reversal: boolean; voucher: string; narration?: string | null;
  shop?: string | null; shopBn?: string | null;   // whose sale, expense or purchase it is
  debit: number; credit: number; balance: number; details: { name: string; nameBn?: string | null; amount: number }[] };
export type CashBook = { from: string; to: string; opening: number; rows: CashBookRow[]; totalDebit: number; totalCredit: number; closing: number; grandTotal: number };
/** Shop cash: each shop's own cash ledger (account = its code). */
export type ShopCashShop = { id: string; name: string; nameBn?: string | null; account: string; balance: number };
export type ShopExpenseLedger = { id: string; code: string; name: string; nameBn?: string | null; group?: string | null };
export type ShopCashRow = CashBookRow & { expenseId?: string | null; cancelled?: boolean };
export type ShopCashPurchase = { id: string; poNo: string; date: string; supplier: string; supplierBn?: string | null; total: number; due: number; goods: string };
export type ShopCashBook = Omit<CashBook, "rows"> & { rows: ShopCashRow[]; balance: number; purchases: ShopCashPurchase[] };
/** Debtor Wise Profitability Statement. */
export type DebtorSums = { opening: number; qty: number; bill: number; adjDr: number; total: number; collection: number; adjCr: number;
  totalCollection: number; returns: number; cost: number; profit: number; closing: number };
export type DebtorRow = DebtorSums & { id: string; code: string; name: string; nameBn?: string | null };
export type DebtorProfit = { from: string; to: string; customers: number; totals: DebtorSums;
  groups: { name: string; nameBn?: string | null; rows: DebtorRow[]; totals: DebtorSums }[] };
/** One line per customer / supplier; balances are debit-positive. */
export type RegisterSums = { count: number; qty: number; subTotal: number; transport: number; discount: number; net: number };
export type RegisterBill = {
  id: string; refNo: string; date: string; customerCode: string; customer: string; customerBn?: string;
  mode: "CREDIT" | "CASH" | "BANK"; pending: boolean; discountBy?: string;
  lines: { name: string; nameBn?: string; unit: string; qty: number; rate: number; amount: number; discount: number }[];
  qty: number; subTotal: number; transport: number; discount: number; net: number;
  lifting: number | null;   // part of transport; null = the two were typed as one amount
  lineDiscount: number;     // part of discount: given as a % on the lines; the rest is off the whole bill
};
export type RegisterPart = RegisterSums & { bills: RegisterBill[] };
export type SalesRegister = { from: string; to: string; credit: RegisterPart; cash: RegisterPart; total: RegisterSums };
/** One line per bill of the register, with a running total. */
export type SalesLedger = {
  from: string; to: string; total: number; sums: Record<"CASH" | "BANK" | "CREDIT", number>;
  rows: { id: string; date: string; refNo: string; customer: string; customerBn?: string; salesperson?: string; salespersonBn?: string;
    mode: "CREDIT" | "CASH" | "BANK"; amount: number; running: number }[];
};
export type DailyDueAmounts = {
  opening: number; newDue: number; collection: number; moreDue: number; moreCollection: number; closing: number; sales: number;
};
export type DailyDue = {
  date: string; hardwareSales: number; totals: DailyDueAmounts;
  rows: (DailyDueAmounts & { salespersonId?: string | null; code?: string; name?: string; nameBn?: string; customers: number })[];
};
export type PartySummaryRow = {
  partyId: string; code: string; name: string; nameBn?: string; mobile?: string; under?: string; underBn?: string;   // under = customer group
  opening: number; debit: number; credit: number; closing: number;
};
export type PartySummary = {
  partyType: "CUSTOMER" | "SUPPLIER"; from: string; to: string;
  rows: PartySummaryRow[];
  /** Customers by salesperson (salespersonId "" = none); empty for suppliers. */
  groups: { salespersonId: string; code?: string; name?: string; nameBn?: string; rows: PartySummaryRow[];
    opening: number; debit: number; credit: number; closing: number }[];
  totals: { opening: number; debit: number; credit: number; closing: number };
};
export type AgingRow = {
  accountId: string; code: string; name: string; nameBn?: string;
  current: number; d31_60: number; d61_90: number; over90: number; unapplied: number; total: number;
};
export type AgingReport = {
  partyType: "CUSTOMER" | "SUPPLIER"; asOf: string; rows: AgingRow[];
  totals: { current: number; d31_60: number; d61_90: number; over90: number; unapplied: number; total: number };
};
export type CreditCustomer = { id: string; code: string; name: string; nameBn?: string; mobile?: string;
  groupId?: string; group?: string; groupBn?: string; balance: number; lastSale?: string };   // balance > 0 = owes us
export type SupplierSalesCustomer = { id: string; code: string; name: string; nameBn?: string; bills: number; qty: number;
  goods: number; transport: number; returns: number; net: number; suppliers: { name: string; bills: number; qty: number; amount: number }[] };
export type BillWiseSums = { billed: number; paid: number; balance: number };   // balance > 0 = owed (supplier Cr, customer Dr)
export type BillWiseLine = { docNo: string; ref?: string | null; date: string; amount: number };
export type BillWiseBill = BillWiseLine & { dueDate: string; overdueDays: number; payments: BillWiseLine[]; paid: number; balance: number };
export type BillWiseParty = BillWiseSums & { partyId: string; code: string; name: string; nameBn?: string;
  bills: BillWiseBill[]; advances: BillWiseLine[]; settled: number };
export type BillWiseReport = BillWiseSums & { partyType: "CUSTOMER" | "SUPPLIER"; asOf: string; parties: number;
  groups: (BillWiseSums & { name?: string | null; nameBn?: string | null; parties: BillWiseParty[] })[] };
export type CheckItem = { code: string; title: string; status: "OK" | "FAIL" | "INFO"; detail: string; figures: Record<string, number> };
export type ChecksReport = { ok: boolean; asOf: string; checks: CheckItem[] };
export type TaxSummary = {
  from: string; to: string; outputVat: number; inputVat: number; netVatPayable: number; aitWithheld: number; aitPaid: number;
  vdsCredit: number; vdsWithheld: number;
};
export type BankAccountRow = { id: string; code: string; name: string; name_bn?: string; last_reconciled?: string | null; uncleared: number };
export type BankOpenLine = { id: string; entry_date: string; entry_no: string; narration?: string; debit: number; credit: number };
export type BankOpen = { asOf: string; bookBalance: number; lines: BankOpenLine[] };
export type BankHistoryRow = { id: string; statement_date: string; statement_balance: number; book_balance: number; note?: string; created_by?: string; lines: number };
export type FixedAsset = {
  id: string; code: string; name: string; category?: string; purchase_date: string; cost: number; residual_value: number;
  useful_life_months: number; status: "ACTIVE" | "DISPOSED"; disposal_date?: string; disposal_proceeds?: number;
  accumulated: number; net_book_value: number; months_charged: number;
};

export type ChequeStatus = "PENDING" | "HOLD" | "CASHED" | "POSTED" | "BOUNCED" | "CANCELLED";
export type Cheque = {
  id: string; paymentId?: string; chequeNo: string; bankName?: string; branchName?: string; customerId: string;
  amount: number; receiveDate: string; maturityDate: string;
  status: ChequeStatus; note?: string; depositAccount?: string;
  reminderForDate?: string; reminderSentAt?: string; reminderStatus?: "SENT" | "FAILED" | "SKIPPED"; reminderError?: string;
};
export type ChequeReminderSettings = { enabled: boolean; lang: "en" | "bn"; configured: boolean };
export type BounceReason = "INSUFFICIENT_FUNDS" | "SIGNATURE_MISMATCH" | "OTHER";

export type ChequeEventType = "RECEIVED" | "DATE_CHANGED" | "HOLD" | "RESUMED" | "CASHED" | "POSTED" | "BOUNCED" | "EDITED" | "CANCELLED" | "RESUBMITTED";
export type ChequeEvent = {
  id: string; chequeId: string; eventType: ChequeEventType; eventDate: string;
  oldMaturityDate?: string; newMaturityDate?: string; requestedBy?: string; note?: string; changes?: string; reason?: BounceReason;
  userName?: string; createdAt: string;
};

/** A delivery token as the warehouse gate phone sees it after scanning its QR. */
export interface GatePass {
  dcNo: string; tokenNo: string | null; soNo: string | null; salesperson: string | null; salespersonMobile: string | null;
  challanDate: string; status: string;
  customer: string | null; customerBn: string | null; warehouse: string | null; warehouseBn: string | null;
  items: { productId: string; product: string; productBn: string | null; unit: string | null; qty: number; unitPrice: number; discountAmt: number }[];
  collectedAt: string | null; collectedBy: string | null;
  dcId: string; warehouseId: string; canChange: boolean;   // canChange: this user sold or entered the sale (or is an accounts officer of the shop, manager or admin) and the goods are not taken
}

/** A bank account or overdraft with its ledger and current-year balance (on an OD, the amount owed). */
export type BankAccountRec = {
  id: string; account_id: string; code: string; ledger_name: string; bank_name: string; branch: string | null;
  account_name: string | null; account_no: string | null; kind: "CURRENT" | "SAVINGS" | "OD" | "FDR";
  routing_no: string | null; od_limit: number | null; note: string | null; active: boolean; default_deposit: boolean;
  opening_balance: number; balance: number;
};
export type BankAccountSave = {
  bankName: string; branch?: string; accountName?: string; accountNo?: string; kind: string; routingNo?: string;
  odLimit?: number | null; note?: string; active?: boolean; defaultDeposit?: boolean; openingBalance?: number | null;
};

export type Role = "SALESPERSON" | "MANAGER" | "ACCOUNTANT" | "ADMIN" | "INVENTORY" | "ACCOUNTS_OFFICER";
/** Sales profit (GET /api/sales/reports/profit): sold less cost, grouped one way. */
export type ProfitBy = "product" | "customer" | "shop" | "salesperson" | "supplier";
export type ProfitKind = "all" | "cash" | "credit";
export type ProfitRow = { id: string; name: string; nameBn?: string | null; code?: string | null; qty: number; tokens: number;
  amount: number; cost: number; profit: number; profitPct: number | null };
export type ProfitReport = { from: string; to: string; by: ProfitBy; rows: ProfitRow[]; amount: number; cost: number; profit: number; profitPct: number | null };
/** Order line sold with too little stock (GET /api/sales/reports/short-stock); `short` = no stock left for it. */
export type ShortStockRow = { soId: string; soNo: string; orderDate: string; customer: string; customerBn?: string | null; mobile?: string | null;
  salesperson?: string | null; productId: string; sku: string; product: string; productBn?: string | null; unit: string; days: number;
  ordered: number; delivered: number; pending: number; onHand: number; short: number; value: number };
/** The same per product, for ordering: `onOrder` = open purchase orders, `toOrder` = short less on order; value = sale value. */
export type ShortStockProduct = { productId: string; sku: string; product: string; productBn?: string | null; unit: string; onHand: number;
  supplier?: string | null; supplierBn?: string | null; supplierMobile?: string | null; onOrder: number; toOrder: number;
  short: number; value: number; orders: number; days: number };
export type ShortStock = { productCount: number; toOrderCount: number; orderCount: number; customerCount: number; value: number;
  shortByUnit: Record<string, number>; products: ShortStockProduct[]; lines: ShortStockRow[] };
/** Sales Person Commission report (GET /api/sales/reports/commission). */
export type CommissionRow = { soId: string; date: string; invoiceNo: string; kind: "PCT" | "FLAT"; rate: number; net: number; commission: number };
export type CommissionGroup = { salespersonId: string; name: string; nameBn: string | null; label: string; labelBn: string | null;
  kind: "PCT" | "FLAT"; rate: number; rows: CommissionRow[]; net: number; commission: number };
export type CommissionReport = { from: string; to: string; groups: CommissionGroup[]; count: number; net: number; commission: number };
export type CommissionRate = { userId: string; name: string; nameBn: string | null; role: string; active: boolean; kind: "PCT" | "FLAT"; rate: number };
export type Me = { token?: string; username: string; fullName?: string; role: Role; shopIds: string[]; superAdmin?: boolean };
export type DemoInvoiceRow = { id: string; code: string; demo_date: string; customer_name?: string; customer_mobile?: string; salesperson?: string; total: number; so_id?: string | null; so_no?: string | null; created_at: string; doc_type?: "DEMO" | "QUOTATION" };
export type DemoInvoiceSaved = { id: string; code: string; demoDate: string; request: { customerId?: string; customerName?: string; customerMobile?: string; customerAddress?: string; salesperson?: string; salespersonBn?: string; note?: string; docType?: "DEMO" | "QUOTATION"; lines:{ productId?: string; name: string; unit?: string; qty: number; unitPrice: number; discount: number }[] } };
export type AuditAction = "create" | "update" | "delete" | "restore" | "role_change" | "login" | "logout" | "login_failed";
export type AuditEntry = {
  id: number; at: string; userId?: string | null; login: string; userName: string; userRole: string;
  action: AuditAction; module: string; tableName?: string | null; recordId?: string | null;
  ipAddress?: string | null; userAgent?: string | null; fields?: string | null;
  oldValues?: Record<string, unknown> | null; newValues?: Record<string, unknown> | null;
};
export type AuditDetail = AuditEntry & { oldValues: Record<string, unknown> | null; newValues: Record<string, unknown> | null };
export type AuditPage = { items: AuditEntry[]; total: number; page: number; size: number };
export type AuditFacets = { modules: string[]; actions: string[]; users: { id: string; name: string; username: string }[] };
export type AuditFilter = { user?: string; module?: string; action?: string; from?: string; to?: string; recordId?: string; q?: string };
function auditQuery(f: AuditFilter): string {
  const p = new URLSearchParams();
  Object.entries(f).forEach(([k, v]) => { if (v && v.trim()) p.set(k, v.trim()); });
  return p.toString();
}
export type UserView = { id: string; username: string; fullName?: string; fullNameBn?: string; mobile?: string; role: Role; active: boolean; shopIds: string[]; superAdmin?: boolean; employeeId?: string; discountAccountId?: string };

/** Fetch a PDF (or a picture) from the API with the login token. */
async function pdfBlob(path: string): Promise<Blob> {
  const token = loadToken();
  const res = await fetch(`${BASE}${path}`, { headers: token ? { Authorization: `Bearer ${token}` } : {} });
  if (!res.ok) throw new Error("Failed to generate the PDF");
  return res.blob();
}

// The product list is large (several MB on production): download it once and share it between pages
// for a few minutes. Any product save/update/delete drops the copy so the next read is fresh.
const PRODUCTS_TTL_MS = 5 * 60 * 1000;
let productsCache: { at: number; p: Promise<Product[]> } | null = null;
function cachedProducts(): Promise<Product[]> {
  if (productsCache && Date.now() - productsCache.at < PRODUCTS_TTL_MS) return productsCache.p;
  const p = api.get<Product[]>("/api/master/products");
  productsCache = { at: Date.now(), p };
  p.catch(() => { if (productsCache?.p === p) productsCache = null; });   // never keep a failed load
  return p;
}
function dropProducts<T>(p: Promise<T>): Promise<T> {
  productsCache = null;
  return p.finally(() => { productsCache = null; });
}

/** The PDF with the file name the server gave it, e.g. Token-000024.pdf. */
async function namedPdf(res: Response): Promise<File> {
  const name = /filename="([^"]+)"/.exec(res.headers.get("Content-Disposition") ?? "")?.[1] ?? "document.pdf";
  return new File([await res.blob()], name, { type: "application/pdf" });
}

export const endpoints = {
  // master
  products:   () => cachedProducts(),
  productGroups: () => api.get<ProductGroup[]>("/api/master/product-groups"),
  createProductGroup: (name: string) => api.post<ProductGroup>("/api/master/product-groups", { name }),
  colorCodes: () => api.get<ColorCode[]>("/api/master/color-codes"),
  createColorCode: (name: string) => api.post<ColorCode>("/api/master/color-codes", { name }),
  brands: () => api.get<Brand[]>("/api/master/brands"),
  createBrand: (name: string) => api.post<Brand>("/api/master/brands", { name }),
  warehouses: () => api.get<Warehouse[]>("/api/master/warehouses"),
  suppliers:  () => api.get<Supplier[]>("/api/master/suppliers"),
  supplierGroups: () => api.get<SupplierGroup[]>("/api/master/supplier-groups"),
  shops:      () => api.get<Shop[]>("/api/master/shops"),
  customers:  () => api.get<Customer[]>("/api/master/customers"),
  customerOverview: (id: string) => api.get<CustomerOverview>(`/api/sales/customers/${id}/overview`),
  customerRanking:  (quietDays = 30) => api.get<CustomerRanking>(`/api/sales/customers/ranking?quietDays=${quietDays}`),
  customerLink:     (id: string, lang: "en" | "bn") => api.post<{ url: string; sentTo: string | null; waUrl: string | null }>(`/api/sales/customers/${id}/link?lang=${lang}`, {}),
  saveProduct:   (b: Partial<Product>)   => dropProducts(api.post<Product>("/api/master/products", b)),
  saveSupplier:  (b: Partial<Supplier>)  => api.post<Supplier>("/api/master/suppliers", b),
  createSupplierGroup: (b: Partial<SupplierGroup>) => api.post<SupplierGroup>("/api/master/supplier-groups", b),
  saveCustomer:  (b: Partial<Customer>, groupOnly = false) => api.post<Customer>(`/api/master/customers${groupOnly ? "?groupOnly=true" : ""}`, b),
  customerPapers: (id: string) => api.get<CustomerPapers>(`/api/master/customers/${id}/papers`),
  customerPicture: (id: string, kind: "PHOTO" | "CHEQUE") => pdfBlob(`/api/master/customers/${id}/papers/picture/${kind}`),
  saveWarehouse: (b: Partial<Warehouse>) => api.post<Warehouse>("/api/master/warehouses", b),
  saveShop:      (b: Partial<Shop>)      => api.post<Shop>("/api/master/shops", b),
  updateProduct:   (id: string, b: Partial<Product>)   => dropProducts(api.put<Product>(`/api/master/products/${id}`, b)),
  updateSupplier:  (id: string, b: Partial<Supplier>)  => api.put<Supplier>(`/api/master/suppliers/${id}`, b),
  updateSupplierGroup: (id: string, b: Partial<SupplierGroup>) => api.put<SupplierGroup>(`/api/master/supplier-groups/${id}`, b),
  updateCustomer:  (id: string, b: Partial<Customer>)  => api.put<Customer>(`/api/master/customers/${id}`, b),
  updateWarehouse: (id: string, b: Partial<Warehouse>) => api.put<Warehouse>(`/api/master/warehouses/${id}`, b),
  updateShop:      (id: string, b: Partial<Shop>)      => api.put<Shop>(`/api/master/shops/${id}`, b),
  /** One selling price (low = high) and/or list price for many products, null = leave as is; old prices are what the user saw, the server refuses if they changed. */
  bulkPrice:       (price: number | null, listPrice: number | null, items: { id: string; oldLower: number | null; oldUpper: number | null; oldList: number | null }[]) =>
    dropProducts(api.post<{ updated: number }>("/api/master/products/bulk-price", { price, listPrice, items })),
  deleteProduct:   (id: string) => dropProducts(api.del(`/api/master/products/${id}`)),
  deleteSupplier:  (id: string) => api.del(`/api/master/suppliers/${id}`),
  deleteSupplierGroup: (id: string) => api.del(`/api/master/supplier-groups/${id}`),
  deleteCustomer:  (id: string) => api.del(`/api/master/customers/${id}`),
  deleteWarehouse: (id: string) => api.del(`/api/master/warehouses/${id}`),
  deleteShop:      (id: string) => api.del(`/api/master/shops/${id}`),

  // purchase
  createPo:    (b: unknown) => api.post<PurchaseOrder>("/api/purchase/orders", b),
  /** Goods in hand: order, receipt and supplier bill in one save; the bill is paid later. */
  directPurchase: (b: unknown) => api.post<DirectPurchaseResult>("/api/purchase/direct", b),
  challanReceipt: (b: { supplierId: string; challanNo: string; date?: string; warehouseId: string; note?: string;
                        lines: { productId: string; qty: number; estimate: number; freeProduct: boolean }[] }) =>
    api.post<ChallanReceiptResult>("/api/purchase/challan-receipts", b),
  allPos:      () => api.get<PurchaseOrder[]>("/api/purchase/orders"),
  openPos:     () => api.get<PurchaseOrder[]>("/api/purchase/orders/open"),
  poProgress:  () => api.get<PoProgress[]>("/api/purchase/orders/progress"),
  supplierPoReport: (from: string, to: string, supplierId?: string) =>
    api.get<SupplierPoLine[]>(`/api/purchase/reports/supplier-po?from=${from}&to=${to}${supplierId ? `&supplierId=${supplierId}` : ""}`),
  poLastPrices: () => api.get<Record<string, number>>("/api/purchase/orders/last-prices"),
  poDetails:   (poId: string) => api.get<PoDetails>(`/api/purchase/orders/${poId}`),
  editPo:      (poId: string, b: unknown) => api.put<{ id: string; poNo: string; revision: number }>(`/api/purchase/orders/${poId}`, b),
  cancelPo:    (poId: string, reason: string) => api.post<{ status: string }>(`/api/purchase/orders/${poId}/cancel`, { reason }),
  closePo:     (poId: string, reason: string) => api.post<{ status: string }>(`/api/purchase/orders/${poId}/close`, { reason }),
  receiveView: (poId: string) => api.get<PoView>(`/api/purchase/orders/${poId}/receive-view`),
  receive:     (poId: string, b: unknown) => api.post<{ grnNo: string }>(`/api/purchase/orders/${poId}/receive`, b),
  grnList:     (supplierId?: string) => api.get<GrnRow[]>(`/api/purchase/receipts${supplierId ? `?supplierId=${supplierId}` : ""}`),
  updateGrnBill: (grnId: string, b: { billNo: string; billDate?: string | null; dueDate?: string | null }) =>
    api.put(`/api/purchase/receipts/${grnId}/bill`, b),
  supplierBills: (supplierId?: string) =>
    api.get<SupplierBillRow[]>(`/api/accounting/supplier-bills${supplierId ? `?supplierId=${supplierId}` : ""}`),
  findGatePass: (no: string) => api.get<{ token: string }>(`/api/gate/find?no=${encodeURIComponent(no)}`),
  bankAccountList: (activeOnly = false) => api.get<BankAccountRec[]>(`/api/accounting/banks?activeOnly=${activeOnly}`),
  createBankAccount: (b: BankAccountSave) => api.post<BankAccountRec>("/api/accounting/banks", b),
  updateBankAccount: (id: string, b: BankAccountSave) => api.put<BankAccountRec>(`/api/accounting/banks/${id}`, b),
  gatePass:     (token: string) => api.get<GatePass>(`/api/gate/${token}`),
  changeTokenProducts: (token: string, b: { reason: string; lines: { productId: string; qty: number; unitPrice: number; discountAmt: number }[] }) =>
    api.post<{ dcId: string; tokenNo: string | null; gateToken: string }>(`/api/gate/${token}/change`, b),
  confirmPickup: (token: string) => api.post<GatePass>(`/api/gate/${token}/collect`, {}),
  unbilledGrnLines: (supplierId: string) =>
    api.get<UnbilledGrnLine[]>(`/api/accounting/supplier-bills/unbilled-lines?supplierId=${supplierId}`),
  unbilledGrns: (supplierId?: string) =>
    api.get<UnbilledGrn[]>(`/api/accounting/supplier-bills/unbilled${supplierId ? `?supplierId=${supplierId}` : ""}`),
  createSupplierBill: (b: { supplierInvoiceNo: string; billDate?: string | null; dueDate?: string | null; note?: string | null;
                            lines: { grnId: string; amount?: number | null; prices?: { grnLineId: string; price: number }[] }[] }) =>
    api.post<{ id: string; billNo: string; total: number; variance: number; dueDate: string }>("/api/accounting/supplier-bills", b),
  cancelSupplierBill: (id: string, reason: string) => api.post(`/api/accounting/supplier-bills/${id}/cancel`, { reason }),
  purchaseReturns: () => api.get<PurchaseReturnRow[]>("/api/purchase/returns"),
  purchaseReturnable: (grnId: string) => api.get<PurchaseReturnable>(`/api/purchase/returns/returnable/${grnId}`),
  createPurchaseReturn: (b: unknown) => api.post<{ id: string; returnNo: string; debitNoteNo?: string; settlement: string; goodsValue: number }>("/api/purchase/returns", b),

  // inventory
  availability: (productId: string) =>
    api.get<WarehouseStock[]>(`/api/inventory/availability?productId=${productId}`),
  stockOverview:    () => api.get<StockRow[]>("/api/inventory/overview"),
  stockBySupplier:  () => api.get<SupplierStockRow[]>("/api/inventory/overview/by-supplier"),
  stockStatus:      () => api.get<StockStatusRow[]>("/api/inventory/status"),
  committed:        (productId: string) => api.get<CommittedRow[]>(`/api/inventory/committed?productId=${productId}`),
  stockSummary:     (from: string, to: string, warehouseId?: string) =>
    api.get<StockSummaryRow[]>(`/api/inventory/stock-summary?from=${from}&to=${to}${warehouseId ? `&warehouseId=${warehouseId}` : ""}`),
  stockDetail:      () => api.get<DetailStockRow[]>("/api/inventory/overview/detail"),
  multiLocation: (asOf: string) => api.get<LocationQty[]>(`/api/inventory/reports/multi-location?asOf=${asOf}`),
  /** One item (productId) or every item of a type (BOARD / HARDWARE). */
  storeLedger: (item: { productId: string } | { type: "BOARD" | "HARDWARE" }, from: string, to: string, warehouseId?: string) =>
    api.get<StoreLedger>(`/api/inventory/reports/store-ledger?${"productId" in item ? `productId=${item.productId}` : `type=${item.type}`}&from=${from}&to=${to}${warehouseId ? `&warehouseId=${warehouseId}` : ""}`),
  stockTablePdf: async (table: PdfTable, lang: "en" | "bn" = "en"): Promise<Blob> => {
    const token = loadToken();
    const res = await fetch(`${BASE}/api/inventory/stock-report/table?lang=${lang}`, {
      method: "POST",
      headers: { "Content-Type": "application/json", ...(token ? { Authorization: `Bearer ${token}` } : {}) },
      body: JSON.stringify(table),
    });
    if (!res.ok) throw new Error("Failed to generate stock report");
    return res.blob();
  },
  stockReportPdf: async (lang: "en" | "bn" = "en"): Promise<Blob> => {
    const token = loadToken();
    const res = await fetch(`${BASE}/api/inventory/stock-report?lang=${lang}`, {
      headers: token ? { Authorization: `Bearer ${token}` } : {},
    });
    if (!res.ok) throw new Error("Failed to generate stock report");
    return res.blob();
  },
  priceVariance: (scope: "warehouse" | "company") =>
    api.get<VarianceRow[]>(`/api/inventory/price-variance?scope=${scope}`),
  adjust: (b: unknown) => api.post("/api/inventory/adjustments", b),
  lastCost: (productId: string, warehouseId: string) =>
    api.get<{ unitCost: number | null }>(`/api/inventory/adjustments/last-cost?productId=${productId}&warehouseId=${warehouseId}`),

  // sales
  createOrder:  (b: unknown) => api.post("/api/sales/orders", b),
  issueChallan: (b: unknown) => api.post("/api/sales/challans", b),
  consolidate:      (b: unknown) => api.post("/api/sales/consolidate", b),
  openChallanLines: (customerId: string) => api.get<ChallanLineView[]>(`/api/sales/challans/open/lines?customerId=${customerId}`),
  salesOrders:  () => api.get<SalesOrder[]>("/api/sales/orders"),
  soProgress:   () => api.get<SoProgress[]>("/api/sales/orders/progress"),
  soEditView:   (soId: string) => api.get<SoEditView>(`/api/sales/orders/${soId}/edit-view`),
  editSo:       (soId: string, b: unknown) => api.put<{ id: string; soNo: string; status: string; revision: number }>(`/api/sales/orders/${soId}`, b),
  cancelSo:     (soId: string, reason: string) => api.post<{ status: string }>(`/api/sales/orders/${soId}/cancel`, { reason }),
  closeSo:      (soId: string, reason: string) => api.post<{ status: string }>(`/api/sales/orders/${soId}/close`, { reason }),
  customerInvoices: (customerId?: string) =>
    api.get<CustomerInvoiceRow[]>(`/api/accounting/customer-invoices${customerId ? `?customerId=${customerId}` : ""}`),
  customerGroupOutstanding: () => api.get<GroupNode[]>("/api/accounting/customer-invoices/group-outstanding"),
  salesReturns:  () => api.get<SalesReturnRow[]>("/api/sales/returns"),
  returnable:    (soId: string) => api.get<Returnable>(`/api/sales/returns/returnable/${soId}`),
  createSalesReturn: (b: unknown) => api.post<{ id: string; returnNo: string; creditNoteNo?: string; settlement: string; goodsValue: number }>("/api/sales/returns", b),
  demoInvoices: () => api.get<DemoInvoiceRow[]>("/api/sales/demo-invoice"),
  demoInvoice: (id: string) => api.get<DemoInvoiceSaved>(`/api/sales/demo-invoice/${id}`),
  linkDemoInvoice: (id: string, soId: string) => api.post<{ soNo: string }>(`/api/sales/demo-invoice/${id}/link`, { soId }),
  saveDemoInvoice: (b: unknown) => api.post<{ id: string; code: string; total: number }>("/api/sales/demo-invoice", b),
  demoInvoicePdf: async (id: string, lang: "en" | "bn" = "en"): Promise<Blob> => {
    const token = loadToken();
    const res = await fetch(`${BASE}/api/sales/demo-invoice/${id}/pdf?lang=${lang}`, { headers: token ? { Authorization: `Bearer ${token}` } : {} });
    if (!res.ok) { let m = "Failed to generate the PDF"; try { m = (await res.json()).message ?? m; } catch {} throw new Error(m); }
    return res.blob();
  },
  creditNotePdf: async (id: string, lang: "en" | "bn" = "en"): Promise<Blob> => {
    const token = loadToken();
    const res = await fetch(`${BASE}/api/sales/returns/${id}/pdf?lang=${lang}`, { headers: token ? { Authorization: `Bearer ${token}` } : {} });
    if (!res.ok) throw new Error("Failed to generate the PDF");
    return res.blob();
  },
  orderLines:   (soId: string) => api.get<SoLineView[]>(`/api/sales/orders/${soId}/lines`),
  fulfillOrder: (soId: string, b: unknown) => api.post<SalesOrder>(`/api/sales/orders/${soId}/fulfill`, b),
  orderPickups:  (soId: string) => api.get<PickupView[]>(`/api/sales/orders/${soId}/pickups`),
  openChallans: () => api.get<DeliveryChallan[]>("/api/sales/challans/open"),
  allChallans:  () => api.get<DeliveryChallan[]>("/api/sales/challans"),
  invoiceBlob:  async (soId: string, lang: "en" | "bn" = "en"): Promise<File> => {
    const token = loadToken();
    const res = await fetch(`${BASE}/api/sales/orders/${soId}/invoice?lang=${lang}`, {
      headers: token ? { Authorization: `Bearer ${token}` } : {},
    });
    if (!res.ok) throw new Error("Failed to generate invoice");
    return namedPdf(res);
  },
  warehouseTokenBlob: async (soId: string, lang: "en" | "bn" = "en", dcIds?: string[]): Promise<File> => {
    const token = loadToken();
    const res = await fetch(`${BASE}/api/sales/orders/${soId}/warehouse-token?lang=${lang}${dcIds?.length ? "&dc=" + dcIds.join(",") : ""}`, {
      headers: token ? { Authorization: `Bearer ${token}` } : {},
    });
    if (!res.ok) {
      let msg = `Request failed (${res.status})`;
      try { const b = await res.json(); if (b?.message) msg = b.message; } catch { /* ignore */ }
      throw new Error(msg);
    }
    return namedPdf(res);
  },
  orderChallanBlob: async (soId: string, lang: "en" | "bn" = "en", dcIds?: string[]): Promise<File> => {
    const token = loadToken();
    const res = await fetch(`${BASE}/api/sales/orders/${soId}/challan?lang=${lang}${dcIds?.length ? "&dc=" + dcIds.join(",") : ""}`, {
      headers: token ? { Authorization: `Bearer ${token}` } : {},
    });
    if (!res.ok) {
      let msg = `Request failed (${res.status})`;
      try { const b = await res.json(); if (b?.message) msg = b.message; } catch { /* ignore */ }
      throw new Error(msg);
    }
    return namedPdf(res);
  },
  challanTokenBlob: async (dcId: string, lang: "en" | "bn" = "en"): Promise<File> => {
    const token = loadToken();
    const res = await fetch(`${BASE}/api/sales/challans/${dcId}/token?lang=${lang}`, {
      headers: token ? { Authorization: `Bearer ${token}` } : {},
    });
    if (!res.ok) {
      let msg = `Request failed (${res.status})`;
      try { const b = await res.json(); if (b?.message) msg = b.message; } catch { /* ignore */ }
      throw new Error(msg);
    }
    return namedPdf(res);
  },
  challanBlob: async (dcId: string, lang: "en" | "bn" = "en"): Promise<File> => {
    const token = loadToken();
    const res = await fetch(`${BASE}/api/sales/challans/${dcId}/pdf?lang=${lang}`, {
      headers: token ? { Authorization: `Bearer ${token}` } : {},
    });
    if (!res.ok) {
      let msg = `Request failed (${res.status})`;
      try { const b = await res.json(); if (b?.message) msg = b.message; } catch { /* ignore */ }
      throw new Error(msg);
    }
    return namedPdf(res);
  },
  // "Share" on challan/token/invoice — sends the PDF straight to the customer's WhatsApp (Meta Cloud API), no OS share sheet.
  shareOrderTokenWhatsApp: (soId: string, lang: "en" | "bn", dcIds?: string[]) =>
    api.post<{ sentTo: string; waUrl?: string | null }>(`/api/sales/orders/${soId}/whatsapp/token?lang=${lang}${dcIds?.length ? "&dc=" + dcIds.join(",") : ""}`, {}),
  shareOrderChallanWhatsApp: (soId: string, lang: "en" | "bn", dcIds?: string[]) =>
    api.post<{ sentTo: string; waUrl?: string | null }>(`/api/sales/orders/${soId}/whatsapp/challan?lang=${lang}${dcIds?.length ? "&dc=" + dcIds.join(",") : ""}`, {}),
  shareOrderInvoiceWhatsApp: (soId: string, lang: "en" | "bn") =>
    api.post<{ sentTo: string; waUrl?: string | null }>(`/api/sales/orders/${soId}/whatsapp/invoice?lang=${lang}`, {}),
  shareChallanWhatsApp: (dcId: string, lang: "en" | "bn") =>
    api.post<{ sentTo: string; waUrl?: string | null }>(`/api/sales/challans/${dcId}/whatsapp?lang=${lang}`, {}),

  // accounting
  accounts:     () => api.get<Account[]>("/api/accounting/accounts"),
  trialBalance: (yearId?: string) => api.get<TrialBalanceReport>(`/api/accounting/trial-balance${yearId ? "?yearId=" + yearId : ""}`),
  statement:    (kind: "financial-position" | "profit-or-loss" | "cash-flows", yearId?: string) =>
                  api.get<Statement>(`/api/accounting/statements/${kind}${yearId ? "?yearId=" + yearId : ""}`),
  equityStatement: (yearId?: string) =>
                  api.get<EquityStatement>(`/api/accounting/statements/changes-in-equity${yearId ? "?yearId=" + yearId : ""}`),
  generalLedger: (accountId: string, from: string, to: string) =>
                  api.get<GeneralLedger>(`/api/accounting/reports/ledger?accountId=${accountId}&from=${from}&to=${to}`),
  partySummary: (type: "CUSTOMER" | "SUPPLIER", from: string, to: string) =>
                  api.get<PartySummary>(`/api/accounting/reports/parties?type=${type}&from=${from}&to=${to}`),
  shortStock: () => api.get<ShortStock>("/api/sales/reports/short-stock"),
  shortStockPdf: (lang: "en" | "bn") => pdfBlob(`/api/sales/reports/short-stock/pdf?lang=${lang}`),
  profitReport: (from: string, to: string, by: ProfitBy, kind: ProfitKind = "all") =>
    api.get<ProfitReport>(`/api/sales/reports/profit?from=${from}&to=${to}&by=${by}&kind=${kind}`),
  commissionReport: (from: string, to: string, salespersonId = "") =>
    api.get<CommissionReport>(`/api/sales/reports/commission?from=${from}&to=${to}${salespersonId ? "&salespersonId=" + salespersonId : ""}`),
  commissionPdf: (from: string, to: string, salespersonId: string, lang: "en" | "bn") =>
    pdfBlob(`/api/sales/reports/commission/pdf?from=${from}&to=${to}${salespersonId ? "&salespersonId=" + salespersonId : ""}&lang=${lang}`),
  commissionRates: () => api.get<CommissionRate[]>("/api/sales/reports/commission/rates"),
  saveCommissionRates: (b: { userId: string; kind: "PCT" | "FLAT"; rate: number }[]) =>
    api.put<CommissionRate[]>("/api/sales/reports/commission/rates", b),
  salesRegister: (from: string, to: string) => api.get<SalesRegister>(`/api/accounting/reports/sales-register?from=${from}&to=${to}`),
  salesLedger: (from: string, to: string, mode: string) => api.get<SalesLedger>(`/api/accounting/reports/sales-ledger?from=${from}&to=${to}&mode=${mode}`),
  cashBook: (account: string, from: string, to: string) => api.get<CashBook>(`/api/accounting/reports/cash-book?account=${account}&from=${from}&to=${to}`),
  debtorProfit: (from: string, to: string, order: "name" | "group") => api.get<DebtorProfit>(`/api/accounting/reports/debtor-profit?from=${from}&to=${to}&order=${order}`),
  dailyDue:     (date: string) => api.get<DailyDue>(`/api/accounting/reports/daily-due?date=${date}`),
  aging:        (type: "CUSTOMER" | "SUPPLIER", asOf: string) =>
                  api.get<AgingReport>(`/api/accounting/reports/aging?type=${type}&asOf=${asOf}`),
  creditCustomers: (asOf: string) => api.get<CreditCustomer[]>(`/api/accounting/reports/credit-customers?asOf=${asOf}`),
  customerLettersPdf: async (b: { customerIds: string[]; letterDate: string; paidUpTo: string; letterhead: boolean; due: boolean }): Promise<Blob> => {
    const token = loadToken();
    const res = await fetch(`${BASE}/api/accounting/reports/credit-customers/letters`, {
      method: "POST",
      headers: { "Content-Type": "application/json", ...(token ? { Authorization: `Bearer ${token}` } : {}) },
      body: JSON.stringify(b),
    });
    if (!res.ok) throw new Error((await res.json().catch(() => null))?.message ?? "Failed to generate the PDF");
    return res.blob();
  },
  supplierSales: (from: string, to: string, credit: boolean) =>
                  api.get<SupplierSalesCustomer[]>(`/api/accounting/reports/supplier-sales?from=${from}&to=${to}&credit=${credit}`),
  /** One PDF, or (separate) a zip with a PDF for each customer. */
  supplierSalesPrint: async (b: { customerIds: string[]; from: string; to: string; details: boolean; separate: boolean }, lang: string): Promise<Blob> => {
    const token = loadToken();
    const res = await fetch(`${BASE}/api/accounting/reports/supplier-sales/print?lang=${lang}`, {
      method: "POST",
      headers: { "Content-Type": "application/json", ...(token ? { Authorization: `Bearer ${token}` } : {}) },
      body: JSON.stringify(b),
    });
    if (!res.ok) throw new Error((await res.json().catch(() => null))?.message ?? "Failed to generate the PDF");
    return res.blob();
  },
  billWise:     (query: string) => api.get<BillWiseReport>(`/api/accounting/reports/bill-wise?${query}`),
  checks:       () => api.get<ChecksReport>("/api/accounting/reports/checks"),
  taxSummary:   (from: string, to: string) => api.get<TaxSummary>(`/api/accounting/reports/tax?from=${from}&to=${to}`),
  taxSettings:  () => api.get<{ enabled: boolean; defaultRate: number }>("/api/accounting/tax-settings"),
  saveTaxSettings: (b: { enabled: boolean; defaultRate: number }) => api.put<{ enabled: boolean; defaultRate: number }>("/api/accounting/tax-settings", b),
  bankAccounts: () => api.get<BankAccountRow[]>("/api/accounting/bank-recon/accounts"),
  bankOpen:     (id: string, upTo: string) => api.get<BankOpen>(`/api/accounting/bank-recon/${id}/open?upTo=${upTo}`),
  bankHistory:  (id: string) => api.get<BankHistoryRow[]>(`/api/accounting/bank-recon/${id}/history`),
  bankReconcile: (id: string, b: { statementDate: string; statementBalance: number; lineIds: string[]; note?: string }) =>
                  api.post<{ id: string; cleared: number }>(`/api/accounting/bank-recon/${id}`, b),
  fixedAssets:  () => api.get<FixedAsset[]>("/api/accounting/fixed-assets"),
  createAsset:  (b: Record<string, unknown>) => api.post<{ id: string; code: string }>("/api/accounting/fixed-assets", b),
  depreciate:   (period: string) =>
                  api.post<{ period: string; assets: number; total: number; entryNo?: string }>("/api/accounting/fixed-assets/depreciate", { period }),
  disposeAsset: (id: string, b: Record<string, unknown>) =>
                  api.post<{ entryNo: string; gainLoss: number }>(`/api/accounting/fixed-assets/${id}/dispose`, b),
  closeYear:    (id: string) => api.post<FinancialYear>(`/api/accounting/financial-year/${id}/close`, {}),
  reopenYear:   (id: string) => api.post<FinancialYear>(`/api/accounting/financial-year/${id}/reopen`, {}),
  reverseJournal: (id: string, b: { reason: string; date?: string }) =>
                  api.post<{ entryNo: string; id: string }>(`/api/accounting/journal/${id}/reverse`, b),
  payment:      (b: unknown) => api.post("/api/accounting/payments", b),
  receiptNotices: (id: string, lang: string) =>
                  api.post<ReceiptNotice[]>(`/api/accounting/payments/${id}/whatsapp?lang=${lang}`, {}),
  paymentList:  (direction: "IN" | "OUT", limit = 200) =>
                  api.get<PaymentRow[]>(`/api/accounting/payments?direction=${direction}&limit=${limit}`),
  shopCashShops:  () => api.get<ShopCashShop[]>("/api/shop-cash/shops"),
  shopCashBook:   (shopId: string, from: string, to: string) => api.get<ShopCashBook>(`/api/shop-cash?shopId=${shopId}&from=${from}&to=${to}`),
  shopExpenseLedgers: () => api.get<ShopExpenseLedger[]>("/api/shop-cash/expense-ledgers"),
  shopExpense:    (b: { shopId: string; date: string; expenseAccountId: string; amount: number; note?: string }) =>
    api.post<{ id: string; voucherNo: string; balance: number }>("/api/shop-cash/expense", b),
  /** Printable slip of a shop expense, or of a purchase from an outside shop. */
  shopCashPdf:    (what: "expense" | "purchase", id: string, lang: "en" | "bn") => pdfBlob(`/api/shop-cash/${what}/${id}/pdf?lang=${lang}`),
  cancelShopExpense: (id: string, reason: string) => api.post<{ voucherNo: string; balance: number }>(`/api/shop-cash/expense/${id}/cancel`, { reason }),
  /** Products bought from an outside shop: stock and supplier bill, and the payment from shop cash when paid now. */
  shopPurchase:   (b: { shopId: string; date: string; supplierId: string; warehouseId: string; billNo?: string; paidNow: boolean;
                        lines: { productId: string; qty: number; unitPrice: number }[] }) =>
    api.post<DirectPurchaseResult & { paid: boolean; balance: number }>("/api/shop-cash/purchase", b),
  contraLedgers: () => api.get<MoneyLedger[]>("/api/accounting/contra/ledgers"),
  contraList:   (limit = 200) => api.get<ContraRow[]>(`/api/accounting/contra?limit=${limit}`),
  contra:       (b: { date: string; fromAccount: string; toAccount: string; amount: number; reference?: string; note?: string }) =>
                  api.post<{ id: string; voucherNo: string } | PendingVoucher>("/api/accounting/contra", b),
  approvals:    (status: "PENDING" | "APPROVED" | "REJECTED" | "ALL" = "PENDING") =>
                  api.get<VoucherRequestRow[]>(`/api/accounting/approvals?status=${status}`),
  approvalCount: () => api.get<{ pending: number }>("/api/accounting/approvals/count"),
  approve:      (id: string, note?: string) => api.post<{ postedNo: string }>(`/api/accounting/approvals/${id}/approve`, { note }),
  reject:       (id: string, note: string) => api.post(`/api/accounting/approvals/${id}/reject`, { note }),
  approvalSettings: () => api.get<{ enabled: boolean; limit: number | null }>("/api/accounting/approval-settings"),
  saveApprovalSettings: (limit: number | null) => api.put<{ enabled: boolean; limit: number | null }>("/api/accounting/approval-settings", { limit }),
  oldBillParties: () => api.get<OldBillParty[]>("/api/accounting/opening-bills"),
  oldBills:     (customerId: string) =>
                  api.get<{ start: string; opening: number; entered: number; rest: number; bills: OldBill[] }>(`/api/accounting/opening-bills/${customerId}`),
  addOldBill:   (customerId: string, b: OldBillForm) => api.post<{ id: string }>(`/api/accounting/opening-bills/${customerId}`, b),
  changeOldBill: (id: string, b: OldBillForm) => api.put<void>(`/api/accounting/opening-bills/bill/${id}`, b),
  deleteOldBill: (id: string) => api.del(`/api/accounting/opening-bills/bill/${id}`),
  matchBills:   (creditId: string, allocations: { billId: string; amount: number }[]) =>
                  api.post("/api/accounting/bills/match", { creditId, allocations }),
  unmatchItem:  (itemId: string) => api.post(`/api/accounting/bills/${itemId}/unmatch`, {}),
  partyOpenItems: (type: "CUSTOMER" | "SUPPLIER", id: string) =>
                  api.get<PartyOpenItems>(`/api/accounting/parties/${type}/${id}/open-items`),
  partyLedger:  (type: "CUSTOMER" | "SUPPLIER", id: string) =>
                  api.get<{ accountId?: string; code?: string }>(`/api/accounting/parties/${type}/${id}/ledger`),
  contraPdf:    (id: string, lang: "en" | "bn" = "en") => pdfBlob(`/api/accounting/contra/${id}/pdf?lang=${lang}`),
  debitNotePdf: (id: string, lang: "en" | "bn" = "en") => pdfBlob(`/api/purchase/returns/${id}/pdf?lang=${lang}`),
  discountBySalesperson: (from: string, to: string) =>
                  api.get<DiscountBySalesperson>(`/api/accounting/reports/discount-by-salesperson?from=${from}&to=${to}`),
  reclassifySales: () => api.post<{ transport: number; discount: number; documents: unknown[] }>("/api/accounting/reclassify-sales", {}),
  voucherImage: async (id: string, lang: string): Promise<Blob> => {
    const token = loadToken();
    const res = await fetch(`${BASE}/api/accounting/payments/${id}/image?lang=${lang}`, { headers: token ? { Authorization: `Bearer ${token}` } : {} });
    if (!res.ok) throw new Error("Failed to make the receipt picture");
    return res.blob();
  },
  voucherPdf:   async (id: string, lang: "en" | "bn" = "en"): Promise<Blob> => {
    const token = loadToken();
    const res = await fetch(`${BASE}/api/accounting/payments/${id}/pdf?lang=${lang}&anis=true`, {
      headers: token ? { Authorization: `Bearer ${token}` } : {},
    });
    if (!res.ok) throw new Error("Failed to generate the voucher");
    return res.blob();
  },
  cheques:      () => api.get<Cheque[]>("/api/accounting/cheques"),
  recordCheque: (b: unknown) => api.post<Cheque>("/api/accounting/cheques", b),
  editCheque:   (id: string, b: unknown) => api.put<Cheque>(`/api/accounting/cheques/${id}`, b),
  chequeDate:   (id: string, b: unknown) => api.post<Cheque>(`/api/accounting/cheques/${id}/date`, b),
  chequeStep:   (id: string, step: "hold" | "resume" | "cash" | "post" | "bounce" | "cancel", b: unknown) =>
    api.post<Cheque>(`/api/accounting/cheques/${id}/${step}`, b),
  chequeReminderSettings: () => api.get<ChequeReminderSettings>("/api/accounting/cheques/reminder-settings"),
  saveChequeReminderSettings: (b: { enabled: boolean; lang: "en" | "bn" }) =>
    api.put<ChequeReminderSettings>("/api/accounting/cheques/reminder-settings", b),
  remindCheque: (id: string) => api.post<Cheque>(`/api/accounting/cheques/${id}/remind`, {}),
  chequeHistory: (id: string) => api.get<ChequeEvent[]>(`/api/accounting/cheques/${id}/history`),
  chequeResubmit: (id: string, b: unknown) => api.post<Cheque>(`/api/accounting/cheques/${id}/resubmit`, b),
  chequeBankAccounts: () => api.get<Account[]>("/api/accounting/cheques/bank-accounts"),
  customerBalance: (customerId: string) =>
    api.get<{ balance: number }>(`/api/accounting/cheques/customer-balance/${customerId}`),
  reportPdf: async (path: "statements/financial-position" | "statements/profit-or-loss" | "statements/cash-flows"
                    | "statements/changes-in-equity" | "trial-balance", yearId: string, lang: "en" | "bn"): Promise<Blob> => {
    const token = loadToken();
    const res = await fetch(`${BASE}/api/accounting/${path}/pdf?yearId=${yearId}&lang=${lang}`, {
      headers: token ? { Authorization: `Bearer ${token}` } : {},
    });
    if (!res.ok) throw new Error("Failed to generate the PDF");
    return res.blob();
  },
  /** PDF of a non-year report; `query` is the already-encoded query string without lang. */
  reportPdfQuery: async (path: "reports/ledger" | "reports/cash-book" | "reports/debtor-profit" | "reports/sales-register" | "reports/sales-ledger" | "reports/daily-due" | "reports/parties" | "reports/aging" | "reports/bill-wise" | "reports/tax" | "reports/checks", query: string, lang: "en" | "bn"): Promise<Blob> => {
    const token = loadToken();
    const res = await fetch(`${BASE}/api/accounting/${path}/pdf?${query}${query ? "&" : ""}lang=${lang}`, {
      headers: token ? { Authorization: `Bearer ${token}` } : {},
    });
    if (!res.ok) throw new Error("Failed to generate the PDF");
    return res.blob();
  },
  chequeReceiptBlob: async (id: string, lang: "en" | "bn" = "en"): Promise<Blob> => {
    const token = loadToken();
    const res = await fetch(`${BASE}/api/accounting/cheques/${id}/receipt?lang=${lang}`, {
      headers: token ? { Authorization: `Bearer ${token}` } : {},
    });
    if (!res.ok) throw new Error("Failed to generate cheque receipt");
    return res.blob();
  },

  // auth + users
  login: (username: string, password: string) =>
    api.post<Me>("/api/auth/login", { username, password }),
  me:    () => api.get<Me>("/api/auth/me"),
  users: () => api.get<UserView[]>("/api/users"),
  /** Customers who have bought with cash or bank before. */
  cashCustomerIds: () => api.get<string[]>("/api/sales/cash-customers"),
  logout: () => api.post<void>("/api/auth/logout", {}),

  // activity log (admin only, read only)
  auditLog:    (f: AuditFilter, page: number, size: number) =>
    api.get<AuditPage>(`/api/audit-log?${auditQuery(f)}&page=${page}&size=${size}`),
  auditEntry:  (id: number) => api.get<AuditDetail>(`/api/audit-log/${id}`),
  auditFacets: () => api.get<AuditFacets>("/api/audit-log/facets"),
  auditExport: async (f: AuditFilter): Promise<Blob> => {
    const token = loadToken();
    const res = await fetch(`${BASE}/api/audit-log/export?${auditQuery(f)}`, {
      headers: token ? { Authorization: `Bearer ${token}` } : {},
    });
    if (res.status === 403) throw new Error("You don't have permission for this.");
    if (!res.ok) throw new Error("Failed to export the activity log");
    return res.blob();
  },
  createUser: (b: unknown) => api.post<UserView>("/api/users", b),
  updateUser: (id: string, b: { username?: string; password?: string; fullName?: string; fullNameBn?: string; mobile?: string; role: string; shopIds: string[]; active?: boolean; employeeId?: string; discountAccountId?: string }) =>
    api.put<UserView>(`/api/users/${id}`, b),

  // employees / payroll master
  employees:      () => api.get<Employee[]>("/api/hr/employees"),
  saveEmployee:   (b: Partial<Employee>) => api.post<Employee>("/api/hr/employees", b),
  updateEmployee: (id: string, b: Partial<Employee>) => api.put<Employee>(`/api/hr/employees/${id}`, b),
  deleteEmployee: (id: string) => api.del(`/api/hr/employees/${id}`),
  employeePhoto:  (id: string) => pdfBlob(`/api/hr/employees/${id}/photo`),
  employeePdf:    (id: string, lang: "en" | "bn" = "en") => pdfBlob(`/api/hr/employees/${id}/pdf?lang=${lang}`),

  // chart of accounts
  coaGroups:    () => api.get<AccountGroup[]>("/api/accounting/coa/groups"),
  coaLedgers:   () => api.get<LedgerRow[]>("/api/accounting/coa/ledgers"),
  createGroup:  (b: Partial<AccountGroup>) => api.post<AccountGroup>("/api/accounting/coa/groups", b),
  updateGroup:  (id: string, b: Partial<AccountGroup>) => api.put<AccountGroup>(`/api/accounting/coa/groups/${id}`, b),
  deleteGroup:  (id: string) => api.del(`/api/accounting/coa/groups/${id}`),
  nextLedgerCode: (groupId: string) => api.get<{ code: string }>(`/api/accounting/coa/next-code?groupId=${groupId}`),
  createLedger: (b: Record<string, unknown>) => api.post("/api/accounting/coa/ledgers", b),
  updateLedger: (id: string, b: Record<string, unknown>) => api.put(`/api/accounting/coa/ledgers/${id}`, b),
  deleteLedger: (id: string) => api.del(`/api/accounting/coa/ledgers/${id}`),

  // financial year + opening balances
  financialYears: () => api.get<FinancialYear[]>("/api/accounting/financial-year"),
  currentYear:    () => api.get<FinancialYear>("/api/accounting/financial-year/current"),
  createYear:     (b: Partial<FinancialYear>) => api.post<FinancialYear>("/api/accounting/financial-year", b),
  setCurrentYear: (id: string) => api.post(`/api/accounting/financial-year/${id}/set-current`, {}),
  openings:       (id: string) => api.get<OpeningBalance[]>(`/api/accounting/financial-year/${id}/openings`),
  setOpening:     (id: string, b: { accountId: string; debit: number; credit: number }) =>
                    api.post(`/api/accounting/financial-year/${id}/openings`, b),

  // manual journal voucher + register
  postJournal:     (b: { entryDate: string; narration: string; lines: { accountId: string; debit: number; credit: number }[] }) =>
                     api.post<{ entryNo: string; id: string }>("/api/accounting/journal", b),
  journalRegister: (limit = 100, from = "", to = "") =>
                     api.get<JournalEntryView[]>(`/api/accounting/journal?limit=${limit}${from ? "&from=" + from : ""}${to ? "&to=" + to : ""}`),

  // goods-receipt history for a PO
  receipts: (poId: string) => api.get<ReceiptView[]>(`/api/purchase/orders/${poId}/receipts`),
};

export type JournalLineView = { code: string; name: string; debit: number; credit: number };
export type JournalEntryView = {
  id: string; entryNo: string; entryDate: string; narration: string; sourceType: string;
  createdBy?: string | null; createdAt?: string; reversalOfNo?: string | null; reversedByNo?: string | null;
  lines: JournalLineView[];
};
export type ReceiptView = { grnNo: string; receiptDate: string; productName: string; warehouseId?: string; qtyReceived: number; supplierChallanNo?: string | null };

/** Customer page: everything about one customer (GET /api/sales/customers/{id}/overview). */
export type CustomerOverview = {
  id: string; code: string; name: string; name_bn?: string | null; type?: string; mobile?: string | null; address?: string | null;
  credit_limit: number; credit_days?: number | null; salesperson?: string | null; salesperson_bn?: string | null; salesperson_mobile?: string | null;
  bought: { month: number; year: number; last_year_same: number; last12: number; last_bill: string | null };
  owes: number; advance: number; overdueSince: string | null;
  aging: { d0_30: number; d31_60: number; d61_90: number; over90: number };
  waiting: { so_id: string; so_no: string; order_date: string; product: string; qty: number; qty_pending: number }[];
  cheques: { cheque_no: string; bank_name: string; amount: number; maturity_date: string; status: string }[];
  usual: { product: string; sku: string; qty: number; times: number; last_date: string; last_price: number }[];
  recent: { id: string; so_no: string; order_date: string; status: string; payment_mode: string }[];
};
export type RankedCustomer = {
  id: string; code: string; name: string; name_bn?: string | null; mobile?: string | null; salesperson?: string | null;
  bought: number; bills: number; last_bill: string; last90: number; owes: number; late60: number;
  rank: number; tier: "GOLD" | "SILVER" | "REGULAR"; paysWell: boolean; daysSince: number;
};
export type CustomerRanking = { customers: RankedCustomer[]; quiet: RankedCustomer[]; quietDays: number };
