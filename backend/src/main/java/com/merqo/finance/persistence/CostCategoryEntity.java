package com.merqo.finance.persistence;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import com.merqo.finance.domain.CostCategory;
import com.merqo.finance.domain.CostKind;
import com.merqo.tenancy.TenantOwned;

/** Mutable master entity representing an operating cost category. */
@Entity
@Table(name = "cost_categories")
public class CostCategoryEntity extends TenantOwned {

    @Id private UUID id;

    @Column(name = "code", nullable = false, length = 40)
    private String code;

    @Column(name = "label", nullable = false, length = 120)
    private String label;

    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false, length = 20)
    private CostKind kind;

    @Column(name = "is_active", nullable = false)
    private boolean isActive;

    @Column(name = "is_system", nullable = false)
    private boolean isSystem;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected CostCategoryEntity() {}

    public CostCategoryEntity(
            UUID id,
            String code,
            String label,
            CostKind kind,
            boolean isActive,
            boolean isSystem,
            int sortOrder,
            Instant createdAt,
            Instant updatedAt) {
        this.id = id;
        this.code = code;
        this.label = label;
        this.kind = kind;
        this.isActive = isActive;
        this.isSystem = isSystem;
        this.sortOrder = sortOrder;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
    }

    public CostCategory toDomain() {
        return new CostCategory(id, code, label, kind, isActive, isSystem, sortOrder);
    }

    public UUID getId() {
        return id;
    }

    public String getCode() {
        return code;
    }

    public String getLabel() {
        return label;
    }

    public void setLabel(String label) {
        this.label = label;
    }

    public CostKind getKind() {
        return kind;
    }

    public void setKind(CostKind kind) {
        this.kind = kind;
    }

    public boolean isActive() {
        return isActive;
    }

    public void setActive(boolean active) {
        isActive = active;
    }

    public boolean isSystem() {
        return isSystem;
    }

    public int getSortOrder() {
        return sortOrder;
    }

    public void setSortOrder(int sortOrder) {
        this.sortOrder = sortOrder;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}
