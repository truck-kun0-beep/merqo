package com.merqo.procurement.persistence;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Repository for mutable {@link SupplierVariant} product links. */
public interface SupplierVariantRepository extends JpaRepository<SupplierVariant, UUID> {

    Optional<SupplierVariant> findBySupplierIdAndVariantId(UUID supplierId, UUID variantId);

    List<SupplierVariant> findBySupplierIdOrderByUpdatedAtDesc(UUID supplierId);

    List<SupplierVariant> findByVariantId(UUID variantId);

    List<SupplierVariant> findByVariantIdIn(Collection<UUID> variantIds);

    Optional<SupplierVariant> findByVariantIdAndPreferredTrue(UUID variantId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(
            """
            update SupplierVariant sv
            set sv.preferred = false
            where sv.variantId = :variantId and sv.preferred = true and sv.supplierId <> :keepSupplierId
            """)
    int clearOtherPreferred(
            @Param("variantId") UUID variantId, @Param("keepSupplierId") UUID keepSupplierId);

    void deleteBySupplierIdAndVariantId(UUID supplierId, UUID variantId);
}
