package com.merqo.procurement.persistence;

import java.time.Instant;
import java.time.LocalDate;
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
 * Purchase order header entity. Mutable only while {@code status == DRAFT}; lifecycle transitions
 * are enforced via {@link com.merqo.procurement.domain.PurchaseOrderTransitions}.
 */
@Entity
@Table(name = "purchase_orders")
public class PurchaseOrder extends TenantOwned {

    /** Origin channel of the purchase order. */
    public enum Source {
        MANUAL,
        QUICK,
        SUGGESTION
    }

    /** Channel used when marking a PO as sent. */
    public enum SentVia {
        WHATSAPP,
        CALL,
        OTHER
    }

    @Id private UUID id;

    @Column(name = "po_number", nullable = false, length = 30)
    private String poNumber;

    @Column(name = "supplier_id", nullable = false)
    private UUID supplierId;

    @Column(name = "destination_location_id", nullable = false)
    private UUID destinationLocationId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 30)
    private PurchaseOrderStatus status;

    @Column(name = "note", columnDefinition = "text")
    private String note;

    @Column(name = "expected_date")
    private LocalDate expectedDate;

    @Enumerated(EnumType.STRING)
    @Column(name = "source", nullable = false, length = 20)
    private Source source;

    @Column(name = "quick_idempotency_key", length = 120)
    private String quickIdempotencyKey;

    @Column(name = "quick_request_hash", length = 128)
    private String quickRequestHash;

    @Column(name = "created_by", nullable = false)
    private UUID createdBy;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "approved_by")
    private UUID approvedBy;

    @Column(name = "approved_at")
    private Instant approvedAt;

    @Column(name = "sent_at")
    private Instant sentAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "sent_via", length = 20)
    private SentVia sentVia;

    @Column(name = "closed_at")
    private Instant closedAt;

    @Column(name = "closed_note", columnDefinition = "text")
    private String closedNote;

    @Column(name = "demo_key", length = 60)
    private String demoKey;

    protected PurchaseOrder() {}

    public PurchaseOrder(
            UUID id,
            String poNumber,
            UUID supplierId,
            UUID destinationLocationId,
            String note,
            LocalDate expectedDate,
            Source source,
            UUID createdBy,
            Instant now) {
        this.id = id;
        this.poNumber = poNumber;
        this.supplierId = supplierId;
        this.destinationLocationId = destinationLocationId;
        this.status = PurchaseOrderStatus.DRAFT;
        this.note = note;
        this.expectedDate = expectedDate;
        this.source = source == null ? Source.MANUAL : source;
        this.createdBy = createdBy;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public UUID getId() {
        return id;
    }

    public String getPoNumber() {
        return poNumber;
    }

    public UUID getSupplierId() {
        return supplierId;
    }

    public UUID getDestinationLocationId() {
        return destinationLocationId;
    }

    public PurchaseOrderStatus getStatus() {
        return status;
    }

    public String getNote() {
        return note;
    }

    public LocalDate getExpectedDate() {
        return expectedDate;
    }

    public Source getSource() {
        return source;
    }

    public String getQuickIdempotencyKey() {
        return quickIdempotencyKey;
    }

    public String getQuickRequestHash() {
        return quickRequestHash;
    }

    public UUID getCreatedBy() {
        return createdBy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public UUID getApprovedBy() {
        return approvedBy;
    }

    public Instant getApprovedAt() {
        return approvedAt;
    }

    public Instant getSentAt() {
        return sentAt;
    }

    public SentVia getSentVia() {
        return sentVia;
    }

    public Instant getClosedAt() {
        return closedAt;
    }

    public String getClosedNote() {
        return closedNote;
    }

    public String getDemoKey() {
        return demoKey;
    }

    public void updateDraft(
            UUID supplierId,
            UUID destinationLocationId,
            String note,
            LocalDate expectedDate,
            Instant updatedAt) {
        this.supplierId = supplierId;
        this.destinationLocationId = destinationLocationId;
        this.note = note;
        this.expectedDate = expectedDate;
        this.updatedAt = updatedAt;
    }

    public void markApproved(UUID approvedBy, Instant approvedAt) {
        this.status = PurchaseOrderStatus.APPROVED;
        this.approvedBy = approvedBy;
        this.approvedAt = approvedAt;
        this.updatedAt = approvedAt;
    }

    public void markSent(SentVia sentVia, Instant sentAt) {
        this.status = PurchaseOrderStatus.SENT;
        this.sentVia = sentVia;
        this.sentAt = sentAt;
        this.updatedAt = sentAt;
    }

    public void applyReceivingStatus(PurchaseOrderStatus nextStatus, Instant now) {
        this.status = nextStatus;
        this.updatedAt = now;
    }

    public void markClosedShort(String closedNote, Instant closedAt) {
        this.status = PurchaseOrderStatus.CLOSED_SHORT;
        this.closedNote = closedNote;
        this.closedAt = closedAt;
        this.updatedAt = closedAt;
    }

    public void markCancelled(String closedNote, Instant closedAt) {
        this.status = PurchaseOrderStatus.CANCELLED;
        this.closedNote = closedNote;
        this.closedAt = closedAt;
        this.updatedAt = closedAt;
    }

    public void setQuickIdempotency(String quickIdempotencyKey, String quickRequestHash) {
        this.quickIdempotencyKey = quickIdempotencyKey;
        this.quickRequestHash = quickRequestHash;
    }

    public void setDemoKey(String demoKey) {
        this.demoKey = demoKey;
    }
}
