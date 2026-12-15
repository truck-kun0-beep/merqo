package com.merqo.procurement.persistence;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import com.merqo.tenancy.TenantOwned;

/**
 * Append-only goods receipt header (GRN). Protected by a database trigger refusing {@code UPDATE}
 * and {@code DELETE}.
 */
@Entity
@Table(name = "goods_receipts")
public class GoodsReceipt extends TenantOwned {

    @Id private UUID id;

    @Column(name = "receipt_number", nullable = false, length = 30)
    private String receiptNumber;

    @Column(name = "purchase_order_id", nullable = false)
    private UUID purchaseOrderId;

    @Column(name = "supplier_id", nullable = false)
    private UUID supplierId;

    @Column(name = "location_id", nullable = false)
    private UUID locationId;

    @Column(name = "challan_number", length = 80)
    private String challanNumber;

    @Column(name = "note", columnDefinition = "text")
    private String note;

    @Column(name = "received_by", nullable = false)
    private UUID receivedBy;

    @Column(name = "received_at", nullable = false)
    private Instant receivedAt;

    @Column(name = "idempotency_key", nullable = false, length = 120)
    private String idempotencyKey;

    @Column(name = "request_hash", nullable = false, length = 128)
    private String requestHash;

    @Column(name = "total_value", nullable = false, precision = 14, scale = 2)
    private BigDecimal totalValue;

    @Column(name = "demo_key", length = 60)
    private String demoKey;

    protected GoodsReceipt() {}

    public GoodsReceipt(
            UUID id,
            String receiptNumber,
            UUID purchaseOrderId,
            UUID supplierId,
            UUID locationId,
            String challanNumber,
            String note,
            UUID receivedBy,
            Instant receivedAt,
            String idempotencyKey,
            String requestHash,
            BigDecimal totalValue) {
        this.id = id;
        this.receiptNumber = receiptNumber;
        this.purchaseOrderId = purchaseOrderId;
        this.supplierId = supplierId;
        this.locationId = locationId;
        this.challanNumber = challanNumber;
        this.note = note;
        this.receivedBy = receivedBy;
        this.receivedAt = receivedAt;
        this.idempotencyKey = idempotencyKey;
        this.requestHash = requestHash;
        this.totalValue = totalValue;
    }

    public UUID getId() {
        return id;
    }

    public String getReceiptNumber() {
        return receiptNumber;
    }

    public UUID getPurchaseOrderId() {
        return purchaseOrderId;
    }

    public UUID getSupplierId() {
        return supplierId;
    }

    public UUID getLocationId() {
        return locationId;
    }

    public String getChallanNumber() {
        return challanNumber;
    }

    public String getNote() {
        return note;
    }

    public UUID getReceivedBy() {
        return receivedBy;
    }

    public Instant getReceivedAt() {
        return receivedAt;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public String getRequestHash() {
        return requestHash;
    }

    public BigDecimal getTotalValue() {
        return totalValue;
    }

    public String getDemoKey() {
        return demoKey;
    }

    public void setDemoKey(String demoKey) {
        this.demoKey = demoKey;
    }
}
