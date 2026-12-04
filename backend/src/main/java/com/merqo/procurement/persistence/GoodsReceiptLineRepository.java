package com.merqo.procurement.persistence;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Append-only repository for {@link GoodsReceiptLine}.
 *
 * <p><b>No update or delete methods are declared.</b>
 */
public interface GoodsReceiptLineRepository extends JpaRepository<GoodsReceiptLine, UUID> {

    List<GoodsReceiptLine> findByGoodsReceiptId(UUID goodsReceiptId);

    List<GoodsReceiptLine> findByGoodsReceiptIdIn(Collection<UUID> goodsReceiptIds);

    List<GoodsReceiptLine> findByPurchaseOrderLineIdIn(Collection<UUID> poLineIds);

    @Query(
            """
            select coalesce(sum(l.quantity), 0) from GoodsReceiptLine l
            where l.purchaseOrderLineId = :poLineId
            """)
    int sumReceivedForPoLine(@Param("poLineId") UUID poLineId);

    @Query(
            """
            select l from GoodsReceiptLine l, GoodsReceipt gr
            where l.goodsReceiptId = gr.id
              and l.variantId = :variantId
            order by gr.receivedAt desc
            """)
    List<GoodsReceiptLine> findByVariantIdOrderedDesc(@Param("variantId") UUID variantId);

    @Query(
            """
            select l from GoodsReceiptLine l, GoodsReceipt gr
            where l.goodsReceiptId = gr.id
              and l.variantId = :variantId
              and gr.supplierId = :supplierId
            order by gr.receivedAt desc
            """)
    List<GoodsReceiptLine> findByVariantAndSupplierOrderedDesc(
            @Param("variantId") UUID variantId, @Param("supplierId") UUID supplierId);

    @Query(
            """
            select distinct l.variantId from GoodsReceiptLine l, GoodsReceipt gr
            where l.goodsReceiptId = gr.id
              and gr.supplierId = :supplierId
            """)
    List<UUID> findDistinctVariantIdsBySupplierId(@Param("supplierId") UUID supplierId);
}
