package com.merqo.shipping.persistence;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import com.merqo.tenancy.TenantOwned;

/**
 * Append-only closure of a shipment return that came back short (missing units explained by a
 * required note).
 */
@Entity
@Table(name = "shipment_return_closures")
public class ShipmentReturnClosure extends TenantOwned {

    @Id private UUID id;

    @Column(name = "shipment_id", nullable = false)
    private UUID shipmentId;

    @Column(name = "closed_by", nullable = false)
    private UUID closedBy;

    @Column(name = "closed_at", nullable = false)
    private Instant closedAt;

    @Column(name = "note", nullable = false, columnDefinition = "text")
    private String note;

    @Column(name = "demo_key", length = 60)
    private String demoKey;

    protected ShipmentReturnClosure() {}

    public ShipmentReturnClosure(
            UUID id,
            UUID shipmentId,
            UUID closedBy,
            Instant closedAt,
            String note,
            String demoKey) {
        this.id = id;
        this.shipmentId = shipmentId;
        this.closedBy = closedBy;
        this.closedAt = closedAt;
        this.note = note;
        this.demoKey = demoKey;
    }

    public UUID getId() {
        return id;
    }

    public UUID getShipmentId() {
        return shipmentId;
    }

    public UUID getClosedBy() {
        return closedBy;
    }

    public Instant getClosedAt() {
        return closedAt;
    }

    public String getNote() {
        return note;
    }

    public String getDemoKey() {
        return demoKey;
    }
}
