package com.mim.erp.purchase;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/** Request/response payloads for the purchase module. */
public class PurchaseDtos {

    public record CreatePoLine(UUID productId, BigDecimal qty, BigDecimal unitPrice, boolean freeProduct) {}
    /** Optional manual poNo — when blank/omitted the server auto-generates one.
     *  orderDate: the purchase date; blank = today, never in the future. */
    /** pricePending: the supplier has not given prices; the line prices are estimates until the bill. */
    public record CreatePoRequest(UUID supplierId, String note, String manualPoNo, List<CreatePoLine> lines,
                                  java.time.LocalDate orderDate, Boolean pricePending) {
        @com.fasterxml.jackson.annotation.JsonCreator
        public CreatePoRequest {}
        public CreatePoRequest(UUID supplierId, String note, String manualPoNo, List<CreatePoLine> lines) {
            this(supplierId, note, manualPoNo, lines, null, null);
        }
        public CreatePoRequest(UUID supplierId, String note, String manualPoNo, List<CreatePoLine> lines,
                               java.time.LocalDate orderDate) {
            this(supplierId, note, manualPoNo, lines, orderDate, null);
        }
    }

    /** One line on the receive screen: receive qty editable, defaults to balance.
     *  receivedProductId is optional — defaults to the ordered product, but can be a
     *  different SKU (same product different colour, or a different product) at the PO price. */
    public record ReceiveLine(UUID poLineId, BigDecimal qtyReceived, UUID receivedProductId,
                              BigDecimal billPrice) {}   // supplier's billed unit price; blank = PO price
    /**
     * billNo/billDate/dueDate: the supplier's invoice (may be keyed later). dueDate blank = bill date (else
     * receipt date) + supplier credit days. freight: carriage on this delivery, added to the stock cost;
     * freightOnBill = the supplier charged it on the bill, else it was paid to a carrier in cash.
     * priceApprovedBy: required when a billed price differs from the PO price.
     */
    public record ReceiveRequest(UUID warehouseId, List<ReceiveLine> lines,
                                 String billNo, java.time.LocalDate billDate, java.time.LocalDate dueDate,
                                 BigDecimal freight, Boolean freightOnBill, String priceApprovedBy,
                                 BigDecimal vat,      // input VAT on the supplier VAT invoice (Mushak 6.3), inside the billed prices
                                 java.time.LocalDate receiptDate,      // goods arrived on (back-dating); null = today
                                 Boolean createBill,                    // post the supplier bill now; null = when billNo given
                                 String supplierChallanNo) {            // the supplier's delivery challan no.
        public ReceiveRequest(UUID warehouseId, List<ReceiveLine> lines, String billNo, java.time.LocalDate billDate,
                              java.time.LocalDate dueDate, BigDecimal freight, Boolean freightOnBill, String priceApprovedBy,
                              BigDecimal vat, java.time.LocalDate receiptDate, Boolean createBill) {
            this(warehouseId, lines, billNo, billDate, dueDate, freight, freightOnBill, priceApprovedBy, vat, receiptDate, createBill, null);
        }
        public ReceiveRequest(UUID warehouseId, List<ReceiveLine> lines, String billNo, java.time.LocalDate billDate,
                              java.time.LocalDate dueDate, BigDecimal freight, Boolean freightOnBill, String priceApprovedBy,
                              BigDecimal vat, java.time.LocalDate receiptDate) {
            this(warehouseId, lines, billNo, billDate, dueDate, freight, freightOnBill, priceApprovedBy, vat, receiptDate, null, null);
        }
    }
    /** Supplier invoice details keyed after the goods were received. */
    public record BillDetails(String billNo, java.time.LocalDate billDate, java.time.LocalDate dueDate) {}

    /** View model for the side-by-side receive screen. */
    public record PoLineView(UUID poLineId, UUID productId, String productName,
                             BigDecimal qtyOrdered, BigDecimal qtyBalance, BigDecimal unitPrice,
                             boolean freeProduct, BigDecimal qtyReceived, BigDecimal qtyClosed) {
        static PoLineView of(PoLine l, String name) {
            return new PoLineView(l.getId(), l.getProductId(), name, l.getQtyOrdered(), l.getQtyBalance(),
                l.getUnitPrice(), l.isFreeProduct(), l.received(), l.getQtyClosed());
        }
    }
    /** Edit an open PO. A line with id changes that line (blank id = new line); lines left out are removed. */
    public record EditPoLine(UUID id, UUID productId, BigDecimal qty, BigDecimal unitPrice, boolean freeProduct) {}
    public record EditPoRequest(UUID supplierId, String poNo, java.time.LocalDate orderDate, String note,
                                List<EditPoLine> lines, String reason, Boolean pricePending) {
        @com.fasterxml.jackson.annotation.JsonCreator
        public EditPoRequest {}
        public EditPoRequest(UUID supplierId, String poNo, java.time.LocalDate orderDate, String note,
                             List<EditPoLine> lines, String reason) {
            this(supplierId, poNo, orderDate, note, lines, reason, null);
        }
    }
    /** Cancel, or close what is still to come. */
    public record ReasonRequest(String reason) {}

    /** One historical receipt line against a PO. */
    public record ReceiptView(String grnNo, java.time.LocalDate receiptDate,
                              String productName, java.util.UUID warehouseId, BigDecimal qtyReceived,
                              String supplierChallanNo) {}
    public record PoView(UUID poId, String poNo, UUID supplierId, String supplierName,
                         String status, List<PoLineView> lines, boolean pricePending) {}

    /** Full details for the PO details view (header + line items + totals). */
    public record PoDetails(UUID poId, String poNo, UUID supplierId, String supplierName,
                            java.time.LocalDate orderDate, String status, String note,
                            List<PoLineView> lines, BigDecimal totalQty, BigDecimal totalValue,
                            java.util.Map<String, Object> progress,                  // receipt / bill / payment status
                            List<java.util.Map<String, Object>> receipts,            // GRNs with their bill and open amount
                            int revision, String changeReason, String supplierCode, boolean pricePending) {}          // GRNs with their bill and open amount
}
