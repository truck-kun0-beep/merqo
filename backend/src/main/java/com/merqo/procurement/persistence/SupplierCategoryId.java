package com.merqo.procurement.persistence;

import java.io.Serializable;
import java.util.Objects;
import java.util.UUID;

/** Composite primary key for {@link SupplierCategory}. */
public class SupplierCategoryId implements Serializable {

    private static final long serialVersionUID = 1L;

    private UUID supplierId;
    private UUID categoryId;

    public SupplierCategoryId() {}

    public SupplierCategoryId(UUID supplierId, UUID categoryId) {
        this.supplierId = supplierId;
        this.categoryId = categoryId;
    }

    public UUID getSupplierId() {
        return supplierId;
    }

    public UUID getCategoryId() {
        return categoryId;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof SupplierCategoryId that)) {
            return false;
        }
        return Objects.equals(supplierId, that.supplierId)
                && Objects.equals(categoryId, that.categoryId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(supplierId, categoryId);
    }
}
