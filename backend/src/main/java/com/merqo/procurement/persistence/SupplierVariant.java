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
 * Mutable supplier-to-variant link holding optional supplier SKU, agreed unit cost, lead time, and
 * whether this supplier is the preferred supplier for the variant.
 */
@Entity
@Table(name = "supplier_variants")
public class SupplierVariant extends TenantOwned {

    @Id private UUID id;

    @Column(name = "supplier_id", nullable = false)
    private UUID supplierId;

    @Column(name = "variant_id", nullable = false)
    private UUID variantId;

    @Column(name = "supplier_sku", length = 80)
    private String supplierSku;

    @Column(name = "agreed_unit_cost", precision = 14, scale = 2)
    private BigDecimal agreedUnitCost;

    @Column(name = "lead_time_days")
    private Integer leadTimeDays;

    @Column(name = "is_preferred", nullable = false)
    private boolean preferred;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected SupplierVariant() {}

    public SupplierVariant(
            UUID id,
            UUID supplierId,
            UUID variantId,
            String supplierSku,
            BigDecimal agreedUnitCost,
            Integer leadTimeDays,
            boolean preferred,
            Instant updatedAt) {
        this.id = id;
        this.supplierId = supplierId;
        this.variantId = variantId;
        this.supplierSku = supplierSku;
        this.agreedUnitCost = agreedUnitCost;
        this.leadTimeDays = leadTimeDays;
        this.preferred = preferred;
        this.updatedAt = updatedAt;
    }

    public UUID getId() {
        return id;
    }

    public UUID getSupplierId() {
        return supplierId;
    }

    public UUID getVariantId() {
        return variantId;
    }

    public String getSupplierSku() {
        return supplierSku;
    }

    public BigDecimal getAgreedUnitCost() {
        return agreedUnitCost;
    }

    public Integer getLeadTimeDays() {
        return leadTimeDays;
    }

    public boolean isPreferred() {
        return preferred;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void update(
            String supplierSku,
            BigDecimal agreedUnitCost,
            Integer leadTimeDays,
            boolean preferred,
            Instant updatedAt) {
        this.supplierSku = supplierSku;
        this.agreedUnitCost = agreedUnitCost;
        this.leadTimeDays = leadTimeDays;
        this.preferred = preferred;
        this.updatedAt = updatedAt;
    }

    public void setPreferred(boolean preferred, Instant updatedAt) {
        this.preferred = preferred;
        this.updatedAt = updatedAt;
    }
}
