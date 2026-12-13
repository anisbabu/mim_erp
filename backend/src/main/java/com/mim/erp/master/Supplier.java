package com.mim.erp.master;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import java.math.BigDecimal;
import java.util.UUID;

@Entity @Table(name = "supplier")
@Getter @Setter
public class Supplier {
    @Id @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    private String code;
    private String name;
    private String nameBn;
    private String mobile;
    private String mobile2;
    private String mobile3;
    private String address;
    private UUID groupId;
    private int creditDays;   // a supplier bill is due this many days after the bill date
    private BigDecimal creditAmount;   // how much the supplier allows us to owe; null = not set. For information, nothing is blocked
}
