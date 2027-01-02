package com.mim.erp.sales;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import com.fasterxml.jackson.annotation.JsonIgnore;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Entity @Table(name = "delivery_challan")
@Getter @Setter
public class DeliveryChallan {
    @Id @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    private String dcNo;
    private String tokenNo;             // TN#000010 (the first ones SC#000001), printed on the token: one per warehouse per pickup
    @Column(name = "so_id")        private UUID soId;        // nullable in DC_FIRST until consolidated
    @Column(name = "shop_id")      private UUID shopId;
    @Column(name = "customer_id")  private UUID customerId;
    @Column(name = "salesperson_id") private UUID salespersonId;
    @Column(name = "warehouse_id") private UUID warehouseId;  // ONE warehouse per challan; null = only services
    private LocalDate challanDate;
    private String status = "ISSUED";   // ISSUED | CONSOLIDATED | CANCELLED
    private String discountBy;          // audit: who authorised the discount
    @Column(name = "discount_sale") private boolean discountSale = false;   // any line had a discount — came from the Discount Sale form
    private java.time.OffsetDateTime collectedAt;   // set once, when warehouse staff confirm the gate-pass QR scan — null = not yet picked up
    @Column(name = "collected_by") private UUID collectedBy;   // app_user who confirmed the pickup

    @JsonIgnore
    @OneToMany(mappedBy = "dc", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<DcLine> lines = new ArrayList<>();
}
