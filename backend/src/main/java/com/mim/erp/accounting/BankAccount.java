package com.mim.erp.accounting;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import java.math.BigDecimal;
import java.util.UUID;

/** A bank account (or overdraft) and the ledger its money is posted to. V111. */
@Entity @Table(name = "bank_account")
@Getter @Setter
public class BankAccount {
    @Id @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    @Column(name = "account_id") private UUID accountId;
    private String bankName;
    private String branch;
    private String accountName;
    private String accountNo;
    private String kind = "CURRENT";   // CURRENT | SAVINGS | OD | FDR
    private String routingNo;
    private BigDecimal odLimit;
    private String note;
}
