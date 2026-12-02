package com.merqo.procurement.persistence;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/** Repository for {@link SupplierCategory} links. */
public interface SupplierCategoryRepository
        extends JpaRepository<SupplierCategory, SupplierCategoryId> {

    List<SupplierCategory> findBySupplierId(UUID supplierId);

    List<SupplierCategory> findBySupplierIdIn(Collection<UUID> supplierIds);

    List<SupplierCategory> findByCategoryId(UUID categoryId);

    void deleteBySupplierId(UUID supplierId);
}
