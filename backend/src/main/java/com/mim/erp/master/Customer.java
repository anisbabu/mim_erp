package com.mim.erp.master;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import java.math.BigDecimal;
import java.util.UUID;

@Entity @Table(name = "customer")
@Getter @Setter
public class Customer {
    @Id @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    private String code;
    private String name;
    private String nameBn;
    private String type;            // INDIVIDUAL | PARTY
    private String mobile;
    private String address;
    private String addressBn;       // the one printed on invoices, challans and tokens in both languages
    private String otherPhones;     // further numbers, comma separated; mobile is the main one
    private String fax;
    private String email;
    private String contactPerson;
    // column is NOT NULL DEFAULT 0 in the DB, same Hibernate-always-sends-explicit-value gotcha as creditDays
    private BigDecimal creditLimit = BigDecimal.ZERO; // PARTY only, root of the hierarchy only — descendants inherit, not stored
    // column is NOT NULL DEFAULT 0 in the DB, but Hibernate always sends an explicit value on
    // INSERT (never relies on the column default) — default it here too, or a new party customer
    // with the field left blank fails the save with a DB constraint violation.
    private Integer creditDays = 0; // PARTY only, root only
    private UUID salespersonId;     // PARTY only, root only — the employee who looks after this account

    // Group / Sister Concern / Site hierarchy: null = this customer is a root (a Group, or a
    // standalone party with no structure above it). Credit limit/days/salesperson live only on
    // the root; every descendant (sister concern, site) draws against the root's shared limit.
    private UUID parentId;

    // delivery address details — helps the driver find the drop-off
    private String deliveryAddress;
    private String deliveryLandmark;
    private String deliveryContactName;
    private String deliveryContactPhone;
    private String deliveryNote;
    private String deliveryMapLink;

    /** Papers sent along with the form; stored apart and never returned here (every user can read the customer list). */
    @Transient @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
    private CustomerPapers papers;

    @Column(name = "created_at", insertable = false, updatable = false)
    private java.time.OffsetDateTime createdAt;
}
