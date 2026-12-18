package com.mim.erp.sales;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public interface DeliveryChallanRepository extends JpaRepository<DeliveryChallan, UUID> {
    /** Row lock for the gate pickup: two phones confirming the same token at once can't both stamp it. */
    /** Gate pass typed by hand: the exact token number (TN#000001). */
    @Query(value = "SELECT CAST(id AS text) FROM delivery_challan WHERE upper(token_no) = upper(:no)", nativeQuery = true)
    List<String> findIdsByTokenNo(@Param("no") String no);

    /** Fallback for the first tokens, numbered SC#000001…: match on the digits alone. */
    @Query(value = "SELECT CAST(id AS text) FROM delivery_challan WHERE ltrim(regexp_replace(token_no, '[^0-9]', '', 'g'), '0') = :digits",
        nativeQuery = true)
    List<String> findIdsByTokenDigits(@Param("digits") String digits);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT dc FROM DeliveryChallan dc WHERE dc.id = :id")
    java.util.Optional<DeliveryChallan> findByIdForUpdate(@Param("id") UUID id);

    List<DeliveryChallan> findByCustomerIdAndChallanDateAndStatus(
        UUID customerId, LocalDate challanDate, String status);

    // soId is null = not on any order yet; a challan of an order-first sale is already invoiced by its order
    List<DeliveryChallan> findByStatusAndSoIdIsNull(String status);
    List<DeliveryChallan> findByCustomerIdAndStatusAndSoIdIsNull(UUID customerId, String status);
    List<DeliveryChallan> findAllByOrderByChallanDateDescTokenNoDesc();
    List<DeliveryChallan> findBySalespersonIdOrderByChallanDateDescTokenNoDesc(UUID salespersonId);
    @Query("SELECT DISTINCT dc FROM DeliveryChallan dc LEFT JOIN FETCH dc.lines WHERE dc.soId = :soId")
    List<DeliveryChallan> findBySoIdWithLines(@Param("soId") UUID soId);

    @Query("SELECT dc FROM DeliveryChallan dc LEFT JOIN FETCH dc.lines WHERE dc.id = :id")
    java.util.Optional<DeliveryChallan> findByIdWithLines(@Param("id") UUID id);
}
