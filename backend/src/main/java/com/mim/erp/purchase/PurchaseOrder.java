package com.mim.erp.purchase;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import com.fasterxml.jackson.annotation.JsonIgnore;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Entity @Table(name = "purchase_order")
@Getter @Setter
public class PurchaseOrder {
    @Id @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    private String poNo;
    @Column(name = "supplier_id") private UUID supplierId;
    private LocalDate orderDate;
    private String status = "OPEN";   // OPEN | CLOSED | CANCELLED
    private String note;
    private int revision;           // times edited
    private String changeReason;    // why it was last edited, cancelled or closed
    private boolean pricePending;   // the supplier has not given prices: lines carry an estimate until the bill

    @Column(name = "created_at", insertable = false, updatable = false)
    private java.time.OffsetDateTime createdAt;

    @JsonIgnore
    @OneToMany(mappedBy = "po", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("lineNo")
    private List<PoLine> lines = new ArrayList<>();
}
