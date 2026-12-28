package com.mim.erp.master;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ColorCodeRepository extends JpaRepository<ColorCode, UUID> {
    List<ColorCode> findAllByOrderByNameAsc();
    Optional<ColorCode> findByNameIgnoreCase(String name);
}
