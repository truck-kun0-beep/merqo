package com.merqo.procurement.persistence;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Repository for {@link PurchaseOrderLine} items (mutable only while parent PO is DRAFT). */
public interface PurchaseOrderLineRepository extends JpaRepository<PurchaseOrderLine, UUID> {

    List<PurchaseOrderLine> findByPurchaseOrderIdOrderByLineOrderAsc(UUID purchaseOrderId);

    List<PurchaseOrderLine> findByPurchaseOrderIdInOrderByLineOrderAsc(
            Collection<UUID> purchaseOrderIds);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from PurchaseOrderLine l where l.purchaseOrderId = :purchaseOrderId")
    void deleteAllByPurchaseOrderId(@Param("purchaseOrderId") UUID purchaseOrderId);

    @Query(
            """
            select l from PurchaseOrderLine l, PurchaseOrder po
            where l.purchaseOrderId = po.id
              and po.destinationLocationId = :locationId
              and po.status in :statuses
            """)
    List<PurchaseOrderLine> findOpenLinesAtLocation(
            @Param("locationId") UUID locationId,
            @Param("statuses")
                    Collection<com.merqo.procurement.domain.PurchaseOrderStatus> statuses);
}
