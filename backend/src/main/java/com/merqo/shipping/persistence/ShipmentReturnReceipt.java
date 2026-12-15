package com.merqo.shipping.persistence;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import com.merqo.tenancy.TenantOwned;

/** Append-only record of returned parcel units received back into inspection. */
@Entity
@Table(name = "shipment_return_receipts")
public class ShipmentReturnReceipt extends TenantOwned {

    @Id private UUID id;

    @Column(name = "shipment_id", nullable = false)
    private UUID shipmentId;

    @Column(name = "order_line_id", nullable = false)
    private UUID orderLineId;

    @Column(name = "quantity", nullable = false)
    private int quantity;

    @Column(name = "received_by", nullable = false)
    private UUID receivedBy;

    @Column(name = "received_at", nullable = false)
    private Instant receivedAt;

    @Column(name = "note", columnDefinition = "text")
    private String note;

    @Column(name = "demo_key", length = 60)
    private String demoKey;

    protected ShipmentReturnReceipt() {}

    public ShipmentReturnReceipt(
            UUID id,
            UUID shipmentId,
            UUID orderLineId,
            int quantity,
            UUID receivedBy,
            Instant receivedAt,
            String note,
            String demoKey) {
        this.id = id;
        this.shipmentId = shipmentId;
        this.orderLineId = orderLineId;
        this.quantity = quantity;
        this.receivedBy = receivedBy;
        this.receivedAt = receivedAt;
        this.note = note;
        this.demoKey = demoKey;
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

    public UUID getReceivedBy() {
        return receivedBy;
    }

    public Instant getReceivedAt() {
        return receivedAt;
    }

    public String getNote() {
        return note;
    }

    public String getDemoKey() {
        return demoKey;
    }
}
