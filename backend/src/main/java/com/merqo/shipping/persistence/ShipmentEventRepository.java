package com.merqo.shipping.persistence;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/**
 * The database access for the timeline of the parcels.
 *
 * <p>Responsibility: read and write the {@code shipment_events} table. The table is append only,
 * so the repository declares no update and no delete method.
 *
 * <p>OOP concept: the interface is the contract the service depends on.
 */
public interface ShipmentEventRepository extends JpaRepository<ShipmentEvent, UUID> {

    /**
     * The timeline of one parcel, oldest first.
     *
     * @param shipmentId the parcel
     * @return the events
     */
    List<ShipmentEvent> findByShipmentIdOrderByRecordedAtAsc(UUID shipmentId);

    /**
     * The latest event of one parcel.
     *
     * <p>The current status of a parcel is derived from this row, so it is read on its own.
     *
     * @param shipmentId the parcel
     * @return the latest event, if the parcel has one
     */
    ShipmentEvent findFirstByShipmentIdOrderByRecordedAtDesc(UUID shipmentId);
}
