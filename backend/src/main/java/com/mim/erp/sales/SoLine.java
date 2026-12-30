package com.mim.erp.sales;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import com.fasterxml.jackson.annotation.JsonIgnore;
import java.math.BigDecimal;
import java.util.UUID;

@Entity @Table(name = "so_line")
@Getter @Setter
public class SoLine {
    @Id @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY) @JoinColumn(name = "so_id")
    private SalesOrder so;

    @Column(name = "product_id") private UUID productId;
    @Column(name = "dc_id") private UUID dcId;   // originating challan (DC_FIRST); null for SO_FIRST order lines
    private BigDecimal qty;
    private BigDecimal unitPrice;        // net selling price (after discount)
    private BigDecimal discountAmt = java.math.BigDecimal.ZERO;  // flat line discount amount
    @Column(name = "discount_pct") private BigDecimal discountPct;  // the % typed on a Discount Sale line; null = none typed
    private BigDecimal vatRate = java.math.BigDecimal.ZERO;      // VAT % inside the price, captured at sale
    @Column(name = "qty_pending") private BigDecimal qtyPending = java.math.BigDecimal.ZERO;  // not yet delivered (backorder)
    private String priceOverrideBy;       // audit: who authorised out-of-band price
    private Integer lineNo;

    // Master/Detail grouping: lines sharing groupNo belong to one customer-visible Master row
    // (e.g. "Board + HPL"); null = standalone line, today's behavior.
    @Column(name = "group_no") private Integer groupNo;
    @Column(name = "group_name") private String groupName;
    @Column(name = "group_name_bn") private String groupNameBn;
    @Column(name = "group_qty") private BigDecimal groupQty;

    // Service line only (e.g. Pasting): what's owed to the outside vendor, and which vendor — typed in
    // at order time since there's no FIFO layer to read a cost from later, carried through to Fulfill.
    @Column(name = "service_cost") private BigDecimal serviceCost;
    @Column(name = "service_supplier_id") private UUID serviceSupplierId;
}
