package com.merqo.shipping.persistence;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.merqo.shipping.domain.Courier;

/**
 * The database access for the booking records of the parcels.
 *
 * <p>Responsibility: read and write the {@code shipments} table. The table is append only, so the
 * repository declares no update and no delete method.
 *
 * <p>OOP concept: the interface is the contract the service depends on.
 */
public interface ShipmentRepository extends JpaRepository<Shipment, UUID> {

    /**
     * The next number of the human readable shipment numbers.
     *
     * @return the sequence value
     */
    @Query(value = "SELECT nextval('shipment_number_sequence')", nativeQuery = true)
    long nextShipmentSequence();

    /**
     * Every parcel of one order, newest first.
     *
     * @param orderId the order
     * @return the parcels
     */
    List<Shipment> findByOrderIdOrderByBookedAtDesc(UUID orderId);

    /**
     * One parcel by the identifier the courier knows it by.
     *
     * @param courier the courier
     * @param consignmentId the identifier of the parcel
     * @return the parcel, if it is known
     */
    Optional<Shipment> findByCourierAndConsignmentId(Courier courier, String consignmentId);

    /**
     * One parcel by its human readable number.
     *
     * @param shipmentNumber the number of the parcel
     * @return the parcel, if it is known
     */
    Optional<Shipment> findByShipmentNumber(String shipmentNumber);

    /**
     * One parcel, locked so that two workers cannot change it at the same time.
     *
     * @param id the id of the parcel
     * @return the parcel, if it is known
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from Shipment s where s.id = :id")
    Optional<Shipment> findByIdForUpdate(@Param("id") UUID id);

    /**
     * Up to {@code limit} active parcels ordered by oldest latest event first for status polling.
     */
    @Query(
            value =
                    """
                    SELECT s.*
                    FROM shipments s
                    JOIN LATERAL (
                        SELECT e.status, e.recorded_at
                        FROM shipment_events e
                        WHERE e.shipment_id = s.id
                        ORDER BY e.recorded_at DESC
                        LIMIT 1
                    ) latest ON TRUE
                    WHERE latest.status IN (
                        'BOOKED', 'PICKUP_PENDING', 'PICKED_UP', 'IN_TRANSIT',
                        'OUT_FOR_DELIVERY', 'ON_HOLD', 'DELIVERY_FAILED', 'RETURNING', 'UNKNOWN'
                    )
                    ORDER BY latest.recorded_at ASC
                    LIMIT :limit
                    """,
            nativeQuery = true)
    List<Shipment> findActiveForPolling(@Param("limit") int limit);

    /** Delivered parcels for a courier, newest delivery first, for settlement suggestions. */
    @Query(
            value =
                    """
                    SELECT s.*
                    FROM shipments s
                    JOIN LATERAL (
                        SELECT e.status, e.recorded_at
                        FROM shipment_events e
                        WHERE e.shipment_id = s.id
                        ORDER BY e.recorded_at DESC
                        LIMIT 1
                    ) latest ON TRUE
                    WHERE s.courier = :courier AND latest.status = 'DELIVERED'
                    ORDER BY latest.recorded_at DESC
                    """,
            nativeQuery = true)
    List<Shipment> findDeliveredByCourier(@Param("courier") String courier);
}
