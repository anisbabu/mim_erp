package com.mim.erp.purchase;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import com.fasterxml.jackson.annotation.JsonIgnore;
import java.math.BigDecimal;
import java.util.UUID;

@Entity @Table(name = "grn_line")
@Getter @Setter
public class GrnLine {
    @Id @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY) @JoinColumn(name = "grn_id")
    private GoodsReceipt grn;

    @Column(name = "po_line_id") private UUID poLineId;
    @Column(name = "received_product_id") private UUID receivedProductId;  // what actually arrived
    private BigDecimal qtyReceived;
    private BigDecimal unitPrice;   // supplier's billed price (PO price unless approved otherwise)
    private BigDecimal unitCost;    // landed: billed price + share of freight
    private boolean pricePending;   // unitPrice is an estimate until the supplier's bill
    private BigDecimal billedPrice; // the real price from the bill (set when a pending line is billed)
}
