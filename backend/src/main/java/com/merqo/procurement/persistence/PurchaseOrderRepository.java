package com.merqo.procurement.persistence;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.merqo.procurement.domain.PurchaseOrderStatus;

/** Repository for {@link PurchaseOrder} headers. */
public interface PurchaseOrderRepository extends JpaRepository<PurchaseOrder, UUID> {

    @Query(value = "SELECT nextval('po_number_sequence')", nativeQuery = true)
    long nextPoSequence();

    Optional<PurchaseOrder> findByDemoKey(String demoKey);

    List<PurchaseOrder> findByDemoKeyNotNull();

    Optional<PurchaseOrder> findByPoNumber(String poNumber);

    Optional<PurchaseOrder> findByQuickIdempotencyKey(String quickIdempotencyKey);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select po from PurchaseOrder po where po.id = :id")
    Optional<PurchaseOrder> findByIdForUpdate(@Param("id") UUID id);

    boolean existsBySupplierIdAndStatusIn(
            UUID supplierId, Collection<PurchaseOrderStatus> statuses);

    boolean existsByDestinationLocationIdAndStatusIn(
            UUID destinationLocationId, Collection<PurchaseOrderStatus> statuses);

    @Query(
            """
            select distinct po from PurchaseOrder po, PurchaseOrderLine l
            where po.id = l.purchaseOrderId
              and l.variantId = :variantId
              and po.status in :statuses
            """)
    List<PurchaseOrder> findOpenByVariantId(
            @Param("variantId") UUID variantId,
            @Param("statuses") Collection<PurchaseOrderStatus> statuses);

    long countByStatus(PurchaseOrderStatus status);

    long countByStatusIn(Collection<PurchaseOrderStatus> statuses);

    long countByDestinationLocationIdInAndStatusIn(
            Collection<UUID> locationIds, Collection<PurchaseOrderStatus> statuses);
}
