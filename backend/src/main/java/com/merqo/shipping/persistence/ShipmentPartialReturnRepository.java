package com.merqo.shipping.persistence;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Append-only repository for {@link ShipmentPartialReturn}. Declares no update or delete methods.
 */
public interface ShipmentPartialReturnRepository
        extends JpaRepository<ShipmentPartialReturn, UUID> {

    List<ShipmentPartialReturn> findByShipmentIdOrderByOrderLineIdAsc(UUID shipmentId);
}
