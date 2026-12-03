package com.merqo.procurement.persistence;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/**
 * Append-only repository for {@link GoodsReceipt}.
 *
 * <p><b>No update or delete methods are declared.</b>
 */
public interface GoodsReceiptRepository extends JpaRepository<GoodsReceipt, UUID> {

    @Query(value = "SELECT nextval('goods_receipt_number_sequence')", nativeQuery = true)
    long nextReceiptSequence();

    Optional<GoodsReceipt> findByDemoKey(String demoKey);

    List<GoodsReceipt> findByDemoKeyNotNull();

    Optional<GoodsReceipt> findByPurchaseOrderIdAndIdempotencyKey(
            UUID purchaseOrderId, String idempotencyKey);

    boolean existsBySupplierIdAndChallanNumber(UUID supplierId, String challanNumber);

    List<GoodsReceipt> findByPurchaseOrderIdOrderByReceivedAtDesc(UUID purchaseOrderId);

    List<GoodsReceipt> findBySupplierIdOrderByReceivedAtDesc(UUID supplierId);

    List<GoodsReceipt> findByLocationIdOrderByReceivedAtDesc(UUID locationId);

    List<GoodsReceipt> findAllByOrderByReceivedAtDesc();
}
