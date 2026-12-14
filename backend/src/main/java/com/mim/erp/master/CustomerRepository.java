package com.mim.erp.master;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import java.util.List;
import java.util.UUID;

public interface CustomerRepository extends JpaRepository<Customer, UUID> {

    List<Customer> findAllByOrderByCreatedAtDesc();

    boolean existsByParentId(UUID parentId);

    /** A root customer plus every descendant under it (sister concerns, sites), any depth. */
    @Query(value = """
        WITH RECURSIVE tree AS (
            SELECT id FROM customer WHERE id = :rootId
            UNION ALL
            SELECT c.id FROM customer c JOIN tree t ON c.parent_id = t.id
        )
        SELECT id FROM tree
    """, nativeQuery = true)
    List<UUID> findSubtreeIds(UUID rootId);
}
