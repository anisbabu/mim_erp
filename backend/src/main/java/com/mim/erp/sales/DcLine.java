package com.mim.erp.sales;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import com.fasterxml.jackson.annotation.JsonIgnore;
import java.math.BigDecimal;
import java.util.UUID;

/** Each challan line consumes one FIFO layer, capturing cost + selling price for margin. */
@Entity @Table(name = "dc_line")
@Getter @Setter
public class DcLine {
    @Id @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY) @JoinColumn(name = "dc_id")
    private DeliveryChallan dc;

    @Column(name = "product_id")     private UUID productId;
    @Column(name = "stock_layer_id") private UUID stockLayerId;
    private BigDecimal qty;
    private BigDecimal unitCost;       // from FIFO layer
    private BigDecimal unitPrice;      // net selling price (after discount)
    private BigDecimal discountAmt = java.math.BigDecimal.ZERO;  // flat line discount amount
    private BigDecimal vatRate = java.math.BigDecimal.ZERO;      // VAT % inside the price, captured at sale
    private String priceOverrideBy;    // audit: who authorised out-of-band price (null when in band)

    // Master/Detail grouping: lines sharing groupNo belong to one customer-visible Master row
    // (e.g. "Board + HPL"); null = standalone line, today's behavior.
    @Column(name = "group_no") private Integer groupNo;
    @Column(name = "group_name") private String groupName;
    @Column(name = "group_name_bn") private String groupNameBn;
    @Column(name = "group_qty") private BigDecimal groupQty;

    // Service line only (e.g. Pasting): the outside vendor unitCost is actually owed to — null for a
    // stocked line, where cost is the FIFO layer and owed to nobody in particular.
    @Column(name = "service_supplier_id") private UUID serviceSupplierId;
}
