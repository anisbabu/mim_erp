package com.mim.erp.sales;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import com.fasterxml.jackson.annotation.JsonIgnore;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Entity @Table(name = "sales_order")
@Getter @Setter
public class SalesOrder {
    @Id @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    private String soNo;
    @Column(name = "shop_id")     private UUID shopId;
    @Column(name = "customer_id") private UUID customerId;
    @Column(name = "salesperson_id") private UUID salespersonId;
    @Column(name = "created_by", updatable = false) private UUID createdBy;   // who entered it; may not be the salesperson
    private String workflow;       // SO_FIRST | DC_FIRST
    private String paymentMode;     // CASH | BANK | CREDIT
    @Column(name = "cash_account") private String cashAccount;   // bank ledger code when paymentMode = BANK; null = default deposit bank
    private String status = "DRAFT";
    private int revision;           // times edited; the invoice then prints "Revised"
    private String changeReason;    // why it was last edited, cancelled or closed
    private LocalDate orderDate;
    @Column(name = "created_at", insertable = false, updatable = false)
    private java.time.OffsetDateTime createdAt;   // newest first within a day; the number's prefix has changed over time
    private String creditOverrideBy;  // audit: who authorised an over-limit credit sale
    private String discountBy;        // audit: who authorised the discount
    private BigDecimal transportAndLifting = BigDecimal.ZERO;   // total of both
    private BigDecimal lifting;       // the lifting part of that total; null = older sale, typed as one amount
    @Column(name = "delivery_address") private String deliveryAddress;  // overrides customer address for this order only
    @Column(name = "delivery_address_bn") private String deliveryAddressBn;  // the same in Bangla, for the prints
    @Column(name = "delivery_mobile")  private String deliveryMobile;
    @Column(name = "client_name")      private String clientName;       // Market Bill sale: who actually bought

    @JsonIgnore
    @OneToMany(mappedBy = "so", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("lineNo")
    private List<SoLine> lines = new ArrayList<>();
}
