package com.merqo.shipping.persistence;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Append-only repository for {@link ShipmentReturnReceipt}. Declares no update or delete methods.
 */
public interface ShipmentReturnReceiptRepository
        extends JpaRepository<ShipmentReturnReceipt, UUID> {

    List<ShipmentReturnReceipt> findByShipmentIdOrderByReceivedAtAsc(UUID shipmentId);

    Optional<ShipmentReturnReceipt> findByDemoKey(String demoKey);
}
