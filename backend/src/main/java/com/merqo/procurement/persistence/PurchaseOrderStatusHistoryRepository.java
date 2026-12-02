package com.merqo.procurement.persistence;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Append-only repository for {@link PurchaseOrderStatusHistory}.
 *
 * <p><b>No update or delete methods are declared.</b>
 */
public interface PurchaseOrderStatusHistoryRepository
        extends JpaRepository<PurchaseOrderStatusHistory, UUID> {

    List<PurchaseOrderStatusHistory> findByPurchaseOrderIdOrderByCreatedAtAsc(UUID purchaseOrderId);
}
