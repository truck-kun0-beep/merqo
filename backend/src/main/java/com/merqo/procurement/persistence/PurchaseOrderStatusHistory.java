package com.merqo.procurement.persistence;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import com.merqo.procurement.domain.PurchaseOrderStatus;
import com.merqo.tenancy.TenantOwned;

/**
 * Append-only status transition record for a purchase order. Protected by a database trigger
 * refusing {@code UPDATE} and {@code DELETE}.
 */
@Entity
@Table(name = "purchase_order_status_history")
public class PurchaseOrderStatusHistory extends TenantOwned {

    @Id private UUID id;

    @Column(name = "purchase_order_id", nullable = false)
    private UUID purchaseOrderId;

    @Enumerated(EnumType.STRING)
    @Column(name = "from_status", length = 30)
    private PurchaseOrderStatus fromStatus;

    @Enumerated(EnumType.STRING)
    @Column(name = "to_status", nullable = false, length = 30)
    private PurchaseOrderStatus toStatus;

    @Column(name = "changed_by", nullable = false)
    private UUID changedBy;

    @Column(name = "reason", length = 60)
    private String reason;

    @Column(name = "note", columnDefinition = "text")
    private String note;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected PurchaseOrderStatusHistory() {}

    public PurchaseOrderStatusHistory(
            UUID id,
            UUID purchaseOrderId,
            PurchaseOrderStatus fromStatus,
            PurchaseOrderStatus toStatus,
            UUID changedBy,
            String reason,
            String note,
            Instant createdAt) {
        this.id = id;
        this.purchaseOrderId = purchaseOrderId;
        this.fromStatus = fromStatus;
        this.toStatus = toStatus;
        this.changedBy = changedBy;
        this.reason = reason;
        this.note = note;
        this.createdAt = createdAt;
    }

    public UUID getId() {
        return id;
    }

    public UUID getPurchaseOrderId() {
        return purchaseOrderId;
    }

    public PurchaseOrderStatus getFromStatus() {
        return fromStatus;
    }

    public PurchaseOrderStatus getToStatus() {
        return toStatus;
    }

    public UUID getChangedBy() {
        return changedBy;
    }

    public String getReason() {
        return reason;
    }

    public String getNote() {
        return note;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
