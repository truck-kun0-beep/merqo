package com.merqo.procurement.persistence;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import com.merqo.procurement.domain.LedgerEntryType;
import com.merqo.procurement.domain.SupplierPaymentMethod;
import com.merqo.tenancy.TenantOwned;

/**
 * Append-only supplier financial ledger entry. Protected by a database trigger refusing {@code
 * UPDATE} and {@code DELETE}. Supplier balances and payables aging are always derived from these
 * rows.
 */
@Entity
@Table(name = "supplier_ledger_entries")
public class SupplierLedgerEntry extends TenantOwned {

    @Id private UUID id;

    @Column(name = "entry_number", nullable = false, length = 30)
    private String entryNumber;

    @Column(name = "supplier_id", nullable = false)
    private UUID supplierId;

    @Enumerated(EnumType.STRING)
    @Column(name = "entry_type", nullable = false, length = 30)
    private LedgerEntryType entryType;

    @Column(name = "amount", nullable = false, precision = 14, scale = 2)
    private BigDecimal amount;

    @Column(name = "entry_date", nullable = false)
    private LocalDate entryDate;

    @Column(name = "purchase_order_id")
    private UUID purchaseOrderId;

    @Column(name = "goods_receipt_id")
    private UUID goodsReceiptId;

    @Enumerated(EnumType.STRING)
    @Column(name = "method", length = 20)
    private SupplierPaymentMethod method;

    @Column(name = "reference", length = 64)
    private String reference;

    @Column(name = "note", columnDefinition = "text")
    private String note;

    @Column(name = "idempotency_key", length = 120)
    private String idempotencyKey;

    @Column(name = "request_hash", length = 128)
    private String requestHash;

    @Column(name = "created_by", nullable = false)
    private UUID createdBy;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "demo_key", length = 60)
    private String demoKey;

    protected SupplierLedgerEntry() {}

    public SupplierLedgerEntry(
            UUID id,
            String entryNumber,
            UUID supplierId,
            LedgerEntryType entryType,
            BigDecimal amount,
            LocalDate entryDate,
            UUID purchaseOrderId,
            UUID goodsReceiptId,
            SupplierPaymentMethod method,
            String reference,
            String note,
            String idempotencyKey,
            String requestHash,
            UUID createdBy,
            Instant createdAt) {
        this.id = id;
        this.entryNumber = entryNumber;
        this.supplierId = supplierId;
        this.entryType = entryType;
        this.amount = amount;
        this.entryDate = entryDate;
        this.purchaseOrderId = purchaseOrderId;
        this.goodsReceiptId = goodsReceiptId;
        this.method = method;
        this.reference = reference;
        this.note = note;
        this.idempotencyKey = idempotencyKey;
        this.requestHash = requestHash;
        this.createdBy = createdBy;
        this.createdAt = createdAt;
    }

    public UUID getId() {
        return id;
    }

    public String getEntryNumber() {
        return entryNumber;
    }

    public UUID getSupplierId() {
        return supplierId;
    }

    public LedgerEntryType getEntryType() {
        return entryType;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public LocalDate getEntryDate() {
        return entryDate;
    }

    public UUID getPurchaseOrderId() {
        return purchaseOrderId;
    }

    public UUID getGoodsReceiptId() {
        return goodsReceiptId;
    }

    public SupplierPaymentMethod getMethod() {
        return method;
    }

    public String getReference() {
        return reference;
    }

    public String getNote() {
        return note;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public String getRequestHash() {
        return requestHash;
    }

    public UUID getCreatedBy() {
        return createdBy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public String getDemoKey() {
        return demoKey;
    }

    public void setDemoKey(String demoKey) {
        this.demoKey = demoKey;
    }
}
