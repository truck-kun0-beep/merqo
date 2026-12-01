package com.merqo.shipping.persistence;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Append-only repository for {@link ShipmentReturnClosure}. Declares no update or delete methods.
 */
public interface ShipmentReturnClosureRepository
        extends JpaRepository<ShipmentReturnClosure, UUID> {

    Optional<ShipmentReturnClosure> findByShipmentId(UUID shipmentId);

    boolean existsByShipmentId(UUID shipmentId);

    Optional<ShipmentReturnClosure> findByDemoKey(String demoKey);
}
