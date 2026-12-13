package com.mim.erp.master;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.mim.erp.common.ApiException;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** A customer's identity papers and security cheque; readable by admin, manager and accountant only. */
@Entity @Table(name = "customer_papers")
@Getter @Setter
public class CustomerPapers {
    @Id private UUID customerId;
    private String nid;
    private LocalDate dob;
    private String tradeLicense;
    private String tin;
    private String bin;
    private String securityChequeNo;
    private String securityChequeBank;
    private LocalDate securityChequeDate;
    private BigDecimal securityChequeAmount;

    // pictures travel in with the form as data URLs: null = unchanged, "" = remove
    @Transient @JsonProperty(access = JsonProperty.Access.WRITE_ONLY) private String customerPicture;
    @Transient @JsonProperty(access = JsonProperty.Access.WRITE_ONLY) private String chequePicture;
    @Transient private boolean hasCustomerPicture;
    @Transient private boolean hasChequePicture;

    /** A new credit customer must have every paper; the cheque's date and amount may stay open. */
    void requireComplete() {
        List<String> missing = new ArrayList<>();
        if (blank(nid)) missing.add("NID");
        if (dob == null) missing.add("Date of birth");
        if (blank(tradeLicense)) missing.add("Trade licence no");
        if (blank(tin)) missing.add("TIN");
        if (blank(bin)) missing.add("BIN");
        if (blank(securityChequeNo)) missing.add("Security cheque no");
        if (blank(securityChequeBank)) missing.add("Security cheque bank");
        if (!missing.isEmpty()) throw new ApiException("Required for a credit customer: " + String.join(", ", missing));
    }

    static boolean blank(String s) { return s == null || s.isBlank(); }
}
