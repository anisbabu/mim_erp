package com.mim.erp.master;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import java.util.UUID;

@Entity @Table(name = "brand")
@Getter @Setter
public class Brand {
    @Id @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    private String name;
}
