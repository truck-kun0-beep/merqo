package com.merqo.pos;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Append-only persistence contract for {@link SaleReturn}.
 *
 * <p>Responsibility: read and insert returns and look up idempotent replays and demo keys.
 *
 * <p>OOP concept: <b>Repository Abstraction &amp; Append-Only Contract</b> — exposes no update or
 * delete operations.
 */
public interface SaleReturnRepository extends JpaRepository<SaleReturn, UUID> {

    List<SaleReturn> findBySaleIdOrderByCreatedAtDesc(UUID saleId);

    Optional<SaleReturn> findByCreatedByAndIdempotencyKey(UUID createdBy, String idempotencyKey);

    Optional<SaleReturn> findByDemoKey(String demoKey);
}
