package com.mim.erp.sales;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

public class SalesDtos {

    /**
     * One allocation: take `qty` of a product FROM a specific warehouse. discountAmt is a flat line discount (null = 0).
     * Sales orders: `deliverQty` is the part the customer takes at order time (like a partial goods receipt on a
     * purchase order); the rest stays pending on the line and is delivered later from the orders screen.
     * deliverQty null = the whole qty when a warehouse is set; with no warehouse everything stays pending.
     * groupNo/groupName/groupNameBn/groupQty tag this allocation as a Detail row of one customer-visible Master
     * row (e.g. "Board + HPL"); null = standalone line, today's behavior.
     * serviceCost/serviceSupplierId apply only to a Service product (e.g. Pasting): what's owed to the
     * outside vendor who actually does the work, and which vendor — there's no FIFO layer to read a cost
     * from later, so it's typed in at sale time and carried on the line until it's posted/delivered.
     * discountPct is the % typed on a Discount Sale line (null = none); it is only printed, discountAmt is what counts.
     */
    public record Allocation(UUID productId, UUID warehouseId, BigDecimal qty, BigDecimal unitPrice,
                             BigDecimal discountAmt, BigDecimal deliverQty,
                             Integer groupNo, String groupName, String groupNameBn, BigDecimal groupQty,
                             BigDecimal serviceCost, UUID serviceSupplierId, BigDecimal discountPct) {

        @com.fasterxml.jackson.annotation.JsonCreator
        public Allocation {}

        public Allocation(UUID productId, UUID warehouseId, BigDecimal qty, BigDecimal unitPrice, BigDecimal discountAmt, BigDecimal deliverQty,
                          Integer groupNo, String groupName, String groupNameBn, BigDecimal groupQty,
                          BigDecimal serviceCost, UUID serviceSupplierId) {
            this(productId, warehouseId, qty, unitPrice, discountAmt, deliverQty, groupNo, groupName, groupNameBn, groupQty,
                serviceCost, serviceSupplierId, null);
        }

        public Allocation(UUID productId, UUID warehouseId, BigDecimal qty, BigDecimal unitPrice, BigDecimal discountAmt) {
            this(productId, warehouseId, qty, unitPrice, discountAmt, null, null, null, null, null, null, null);
        }

        public Allocation(UUID productId, UUID warehouseId, BigDecimal qty, BigDecimal unitPrice, BigDecimal discountAmt, BigDecimal deliverQty) {
            this(productId, warehouseId, qty, unitPrice, discountAmt, deliverQty, null, null, null, null, null, null);
        }

        /** Same product/qty/discount as another allocation, carrying its group tag and service cost/vendor
         *  forward (e.g. a partial take-now split, or rebuilding from a persisted SoLine on Fulfill). */
        public Allocation(UUID productId, UUID warehouseId, BigDecimal qty, BigDecimal unitPrice, BigDecimal discountAmt,
                          Integer groupNo, String groupName, String groupNameBn, BigDecimal groupQty,
                          BigDecimal serviceCost, UUID serviceSupplierId) {
            this(productId, warehouseId, qty, unitPrice, discountAmt, null, groupNo, groupName, groupNameBn, groupQty,
                serviceCost, serviceSupplierId);
        }

        /** Quantity delivered at order time. */
        public BigDecimal deliverNow() {
            if (warehouseId == null) return BigDecimal.ZERO;
            return deliverQty == null ? qty : deliverQty;
        }
    }

    /** SO_FIRST: create order, then system splits into per-warehouse challans. */
    public record CreateOrderRequest(
        UUID shopId, UUID customerId, UUID salespersonId, String paymentMode,   // CASH | BANK | CREDIT
        List<Allocation> allocations,
        String creditOverrideBy,                            // set when over limit, authorised
        String priceOverrideBy,                             // set when out-of-band price, authorised
        String discountBy,                                  // set when any line has a discount, authorised
        BigDecimal transportAndLifting,
        String deliveryAddress,                             // overrides customer address for this order only
        String deliveryMobile,
        String cashAccount,                                 // bank ledger code when paymentMode = BANK; null = default deposit bank
        BigDecimal lifting,                                 // the lifting part of transportAndLifting; null = not split
        String clientName,                                  // Market Bill sale: who actually bought
        String deliveryAddressBn                            // deliveryAddress in Bangla, printed on the slips
    ) {
        /** A sale with no separate client name. */
        public CreateOrderRequest(UUID shopId, UUID customerId, UUID salespersonId, String paymentMode,
                                  List<Allocation> allocations, String creditOverrideBy, String priceOverrideBy,
                                  String discountBy, BigDecimal transportAndLifting, String deliveryAddress,
                                  String deliveryMobile, String cashAccount, BigDecimal lifting) {
            this(shopId, customerId, salespersonId, paymentMode, allocations, creditOverrideBy, priceOverrideBy,
                discountBy, transportAndLifting, deliveryAddress, deliveryMobile, cashAccount, lifting, null, null);
        }
        /** A sale with no Bangla delivery address of its own: the slips use the customer's. */
        public CreateOrderRequest(UUID shopId, UUID customerId, UUID salespersonId, String paymentMode,
                                  List<Allocation> allocations, String creditOverrideBy, String priceOverrideBy,
                                  String discountBy, BigDecimal transportAndLifting, String deliveryAddress,
                                  String deliveryMobile, String cashAccount, BigDecimal lifting, String clientName) {
            this(shopId, customerId, salespersonId, paymentMode, allocations, creditOverrideBy, priceOverrideBy,
                discountBy, transportAndLifting, deliveryAddress, deliveryMobile, cashAccount, lifting, clientName, null);
        }
    }

    /** DC_FIRST: issue one challan now (single warehouse). */
    public record IssueChallanRequest(
        UUID shopId, UUID customerId, UUID salespersonId, UUID warehouseId,
        List<Allocation> allocations,
        String priceOverrideBy,
        String discountBy
    ) {}

    /** One editable line sent back from the consolidation form. */
    public record LineOverride(UUID dcLineId, BigDecimal unitPrice, BigDecimal discountAmt) {}

    /** DC_FIRST consolidation at day end: roll a customer's challans into one SO. */
    public record ConsolidateRequest(UUID customerId, String paymentMode, String creditOverrideBy,
        String priceOverrideBy, String discountBy, BigDecimal transportAndLifting, List<LineOverride> lineOverrides,
        String cashAccount,      // bank ledger code when paymentMode = BANK; null = default deposit bank
        BigDecimal lifting) {}   // the lifting part of transportAndLifting; null = not split

    /** One challan line surfaced for the consolidation review form. */
    public record ChallanLineView(UUID dcLineId, String dcNo, String tokenNo, UUID productId, String productName,
        UUID warehouseId,
        BigDecimal qty, BigDecimal unitPrice, BigDecimal unitCost, BigDecimal discountAmt,
        BigDecimal priceLower, BigDecimal priceUpper) {}

    public record OrderResult(UUID soId, String soNo, List<UUID> challanIds, BigDecimal totalValue, BigDecimal totalCost) {}

    /** Fulfil part or all of one backordered line, from one warehouse. */
    public record FulfillLine(UUID soLineId, UUID warehouseId, BigDecimal qty) {}
    public record FulfillRequest(List<FulfillLine> lines) {}
    /** Edit an order: a line with id changes that line (blank id = new line); lines left out are removed.
     *  discountAmt: the line's flat discount (ignored on a line already partly delivered). */
    public record EditLine(UUID id, UUID productId, BigDecimal qty, BigDecimal unitPrice, BigDecimal discountAmt) {}
    public record EditOrderRequest(UUID customerId, List<EditLine> lines, BigDecimal transportAndLifting, BigDecimal lifting,
                                   String reason, String priceOverrideBy, String creditOverrideBy) {}
    public record ReasonRequest(String reason) {}
    /** Change product on a token not yet picked up: the full new list for that token, from the same warehouse. */
    public record ChangeTokenRequest(List<EditLine> lines, String reason) {}

    /** One sales-order line surfaced for the orders list / fulfillment screen. `service` = a Service
     *  product (e.g. Pasting): no stock and no warehouse, it goes along with the goods of a pickup. */
    public record SoLineView(UUID id, UUID productId, String productName,
        BigDecimal qty, BigDecimal qtyPending, BigDecimal unitPrice, boolean service) {}

    /** One pickup (delivery challan) under an order, for the pickup-history view. */
    public record PickupLine(UUID productId, String productName, BigDecimal qty) {}
    public record PickupView(UUID dcId, String dcNo, java.time.LocalDate date,
        String warehouseName, List<PickupLine> lines, String tokenNo) {}
}
