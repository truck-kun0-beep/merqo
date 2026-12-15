package com.merqo.procurement.persistence;

import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;

import com.merqo.tenancy.TenantOwned;

/** Join entity linking a supplier to a product category they supply. */
@Entity
@Table(name = "supplier_categories")
@IdClass(SupplierCategoryId.class)
public class SupplierCategory extends TenantOwned {

    @Id
    @Column(name = "supplier_id", nullable = false)
    private UUID supplierId;

    @Id
    @Column(name = "category_id", nullable = false)
    private UUID categoryId;

    protected SupplierCategory() {}

    public SupplierCategory(UUID supplierId, UUID categoryId) {
        this.supplierId = supplierId;
        this.categoryId = categoryId;
    }

    public UUID getSupplierId() {
        return supplierId;
    }

    public UUID getCategoryId() {
        return categoryId;
    }
}
