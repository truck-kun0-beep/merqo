package com.merqo.shipping.persistence;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Append-only expected return quantity for one order line captured when resolving a partial
 * delivery.
 */
@Entity
@Table(name = "shipment_partial_returns")
public class ShipmentPartialReturn {

    @Id private UUID id;

    @Column(name = "shipment_id", nullable = false)
    private UUID shipmentId;

    @Column(name = "order_line_id", nullable = false)
    private UUID orderLineId;

    @Column(name = "quantity", nullable = false)
    private int quantity;

    @Column(name = "recorded_by", nullable = false)
    private UUID recordedBy;

    @Column(name = "recorded_at", nullable = false)
    private Instant recordedAt;

    protected ShipmentPartialReturn() {}

    public ShipmentPartialReturn(
            UUID id,
            UUID shipmentId,
            UUID orderLineId,
            int quantity,
            UUID recordedBy,
            Instant recordedAt) {
        this.id = id;
        this.shipmentId = shipmentId;
        this.orderLineId = orderLineId;
        this.quantity = quantity;
        this.recordedBy = recordedBy;
        this.recordedAt = recordedAt;
    }

    public UUID getId() {
        return id;
    }

    public UUID getShipmentId() {
        return shipmentId;
    }

    public UUID getOrderLineId() {
        return orderLineId;
    }

    public int getQuantity() {
        return quantity;
    }

    public UUID getRecordedBy() {
        return recordedBy;
    }

    public Instant getRecordedAt() {
        return recordedAt;
    }
}
