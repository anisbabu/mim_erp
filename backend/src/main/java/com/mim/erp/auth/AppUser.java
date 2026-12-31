package com.mim.erp.auth;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

@Entity @Table(name = "app_user")
@Getter @Setter
public class AppUser {
    @Id @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    private String username;
    private String passwordHash;
    private String fullName;
    private String fullNameBn;
    private String mobile;
    private String role;            // SALESPERSON | MANAGER | ACCOUNTANT | ADMIN | INVENTORY | ACCOUNTS_OFFICER
    private boolean active = true;
    /** The HR employee this login is (customer.salesperson_id points at employee); null = not linked. */
    @Column(name = "employee_id")
    private UUID employeeId;
    /** Ledger the trade discount on this person's sales is booked to; null = Sales Discount (4010). */
    @Column(name = "discount_account_id")
    private UUID discountAccountId;
    /** ADMIN who may also read the activity log. Set only by migration / SQL, never through the API. */
    @Column(name = "super_admin")
    private boolean superAdmin = false;

    /** Shops this user is assigned to. Empty for ADMIN/ACCOUNTANT (company-wide). */
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "user_shop", joinColumns = @JoinColumn(name = "user_id"))
    @Column(name = "shop_id")
    private Set<UUID> shopIds = new HashSet<>();

    public boolean isSuperAdmin() { return superAdmin; }
}
