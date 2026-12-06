package com.mim.erp.hr;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

@Entity @Table(name = "employee")
@Getter @Setter
public class Employee {
    @Id @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    private String code;
    private String name;
    private String nameBn;
    private String designation;
    private String designationBn;
    @Column(name = "shop_id") private UUID shopId;
    private String mobile;
    private LocalDate joiningDate;

    // personal / HR info
    private String nid;
    private LocalDate dob;
    private String bloodGroup;
    private String emergencyContact;
    private String presentAddress;
    private String permanentAddress;
    private LocalDate exitDate;
    private String fatherName;
    private String motherName;
    private String religion;
    private String nationality;
    private String height;
    private String educationalQualification;
    @Column(columnDefinition = "text") private String jobExperience;

    // salary structure
    private BigDecimal basicSalary = BigDecimal.ZERO;
    private BigDecimal dailyConveyance = BigDecimal.ZERO;   // daily conveyance / tiffin, per day
    private BigDecimal transport = BigDecimal.ZERO;         // transport allowance — Marketing designation only
    private boolean active = true;

    /** Convenience: gross = basic + daily conveyance + transport allowance. */
    @Transient
    public BigDecimal getGrossSalary() {
        return basicSalary.add(dailyConveyance).add(transport);
    }
}
