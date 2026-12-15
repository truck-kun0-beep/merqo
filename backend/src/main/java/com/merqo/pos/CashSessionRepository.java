package com.merqo.pos;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Persistence contract for {@link CashSession}.
 *
 * <p>Responsibility: query cash sessions by cashier, location, demo key, and status.
 *
 * <p>OOP concept: <b>Repository Abstraction</b> — isolates SQL/JPA queries behind a typed data
 * access contract.
 */
public interface CashSessionRepository extends JpaRepository<CashSession, UUID> {

    Optional<CashSession> findByCashierIdAndStatus(UUID cashierId, CashSessionStatus status);

    Optional<CashSession> findByCashierIdAndLocationIdAndStatus(
            UUID cashierId, UUID locationId, CashSessionStatus status);

    Optional<CashSession> findByIdAndLocationIdIn(UUID id, Collection<UUID> locationIds);

    Optional<CashSession> findByDemoKey(String demoKey);

    List<CashSession> findByLocationIdInOrderByOpenedAtDesc(Collection<UUID> locationIds);
}
