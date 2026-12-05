package com.merqo.finance.service;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

import com.merqo.finance.domain.policy.InsightContext.InsightReadPort;
import com.merqo.orders.domain.OrderStatus;

/** Parameterized, batched SQL queries powering all 15 Action Center {@code InsightRule} beans. */
@Service
public class ActionCenterReadPort implements InsightReadPort {

    private final NamedParameterJdbcTemplate jdbc;

    public ActionCenterReadPort(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record LowStockRow(
            UUID locationId,
            String locationCode,
            UUID variantId,
            String sku,
            String productName,
            int onHand,
            int reorderPoint,
            Instant updatedAt) {}

    public record SupplierPriceRiseRow(
            UUID supplierId,
            String supplierName,
            UUID variantId,
            String sku,
            String productName,
            UUID destinationLocationId,
            BigDecimal prevCost,
            BigDecimal latestCost,
            BigDecimal changePercent,
            Instant receivedAt) {}

    public record OrderFollowUpRow(
            UUID orderId,
            String orderNumber,
            UUID locationId,
            OrderStatus status,
            Instant createdAt,
            Instant followUpAt,
            String customerName) {}

    public record RefusalRiskRow(
            UUID orderId,
            String orderNumber,
            UUID locationId,
            String phoneNormalized,
            long priorRefusals,
            Instant createdAt) {}

    public record CodGapRow(
            UUID orderId,
            String orderNumber,
            UUID locationId,
            String courier,
            BigDecimal gapAmount,
            LocalDate earliestCollectedOn) {}

    public record UnusualAdjustmentRow(
            UUID adjustmentId,
            String number,
            UUID locationId,
            String reason,
            BigDecimal totalValueAtCost,
            Instant createdAt) {}

    public record InspectionWriteOffFlagRow(
            UUID movementId,
            UUID locationId,
            UUID variantId,
            String sku,
            String productName,
            int quantity,
            BigDecimal valueAtCost,
            Instant createdAt) {}

    public record PaymentOverdueRow(
            UUID paymentId,
            String paymentNumber,
            UUID orderId,
            String orderNumber,
            UUID locationId,
            BigDecimal amount,
            Instant recordedAt) {}

    public record ShippingExceptionRow(
            UUID shipmentId,
            String shipmentNumber,
            UUID orderId,
            String orderNumber,
            UUID locationId,
            String courier,
            String rawStatus,
            Instant lastEventAt) {}

    public record RefundDueRow(
            UUID refundId,
            String refundNumber,
            UUID orderId,
            String orderNumber,
            UUID locationId,
            BigDecimal amount,
            String status,
            Instant requestedAt) {}

    public record PoApprovalRow(
            UUID poId,
            String poNumber,
            UUID destinationLocationId,
            String supplierName,
            long lineCount,
            Instant createdAt) {}

    public record BelowCostVariantRow(
            UUID variantId,
            String sku,
            String productName,
            BigDecimal sellingPrice,
            BigDecimal currentCost,
            Instant costUpdatedAt) {}

    public List<LowStockRow> findLowStock(Collection<UUID> locationIds, int defaultReorderPoint) {
        if (empty(locationIds)) return List.of();
        return jdbc.query(
                """
                SELECT ib.location_id,
                       l.code AS location_code,
                       pv.id AS variant_id,
                       pv.sku,
                       p.name AS product_name,
                       ib.on_hand,
                       COALESCE(ip.reorder_point, :defaultReorder) AS reorder_point,
                       ib.updated_at
                FROM inventory_balances ib
                JOIN locations l ON l.id = ib.location_id
                JOIN product_variants pv ON pv.id = ib.variant_id
                JOIN products p ON p.id = pv.product_id
                LEFT JOIN inventory_policies ip ON ip.location_id = ib.location_id AND ip.variant_id = ib.variant_id
                WHERE ib.location_id IN (:locationIds)
                  AND pv.is_active = TRUE
                  AND p.is_active = TRUE
                  AND ib.on_hand <= COALESCE(ip.reorder_point, :defaultReorder)
                ORDER BY ib.on_hand ASC, pv.sku ASC
                LIMIT 40
                """,
                new MapSqlParameterSource()
                        .addValue("locationIds", new ArrayList<>(locationIds))
                        .addValue("defaultReorder", defaultReorderPoint),
                (rs, rn) ->
                        new LowStockRow(
                                rs.getObject("location_id", UUID.class),
                                rs.getString("location_code"),
                                rs.getObject("variant_id", UUID.class),
                                rs.getString("sku"),
                                rs.getString("product_name"),
                                rs.getInt("on_hand"),
                                rs.getInt("reorder_point"),
                                ts(rs.getTimestamp("updated_at"))));
    }

    public List<SupplierPriceRiseRow> findSupplierPriceRises(Collection<UUID> locationIds) {
        if (empty(locationIds)) return List.of();
        return jdbc.query(
                """
                WITH ordered_receipts AS (
                    SELECT gr.supplier_id,
                           s.name AS supplier_name,
                           gr.location_id AS destination_location_id,
                           grl.variant_id,
                           grl.sku_snapshot AS sku,
                           grl.product_name_snapshot AS product_name,
                           grl.unit_cost,
                           gr.received_at,
                           ROW_NUMBER() OVER (
                               PARTITION BY gr.supplier_id, grl.variant_id
                               ORDER BY gr.received_at DESC, grl.id DESC
                           ) AS rn
                    FROM goods_receipt_lines grl
                    JOIN goods_receipts gr ON gr.id = grl.goods_receipt_id
                    JOIN suppliers s ON s.id = gr.supplier_id
                    WHERE gr.location_id IN (:locationIds)
                )
                SELECT cur.supplier_id,
                       cur.supplier_name,
                       cur.variant_id,
                       cur.sku,
                       cur.product_name,
                       cur.destination_location_id,
                       prev.unit_cost AS prev_cost,
                       cur.unit_cost AS latest_cost,
                       CASE WHEN prev.unit_cost > 0
                            THEN ROUND(((cur.unit_cost - prev.unit_cost) * 100.0) / prev.unit_cost, 2)
                            ELSE 0
                       END AS change_pct,
                       cur.received_at
                FROM ordered_receipts cur
                JOIN ordered_receipts prev
                  ON prev.supplier_id = cur.supplier_id
                 AND prev.variant_id = cur.variant_id
                 AND prev.rn = 2
                WHERE cur.rn = 1
                  AND cur.unit_cost > prev.unit_cost
                ORDER BY change_pct DESC, cur.received_at DESC
                LIMIT 40
                """,
                new MapSqlParameterSource("locationIds", new ArrayList<>(locationIds)),
                (rs, rn) ->
                        new SupplierPriceRiseRow(
                                rs.getObject("supplier_id", UUID.class),
                                rs.getString("supplier_name"),
                                rs.getObject("variant_id", UUID.class),
                                rs.getString("sku"),
                                rs.getString("product_name"),
                                rs.getObject("destination_location_id", UUID.class),
                                rs.getBigDecimal("prev_cost"),
                                rs.getBigDecimal("latest_cost"),
                                rs.getBigDecimal("change_pct"),
                                ts(rs.getTimestamp("received_at"))));
    }

    public List<OrderFollowUpRow> findOrderFollowUps(Collection<UUID> locationIds) {
        if (empty(locationIds)) return List.of();
        return jdbc.query(
                """
                SELECT o.id,
                       o.order_number,
                       COALESCE(o.fulfillment_location_id, o.location_id) AS loc_id,
                       o.status,
                       o.created_at,
                       o.follow_up_at,
                       o.customer_name
                FROM orders o
                WHERE COALESCE(o.fulfillment_location_id, o.location_id) IN (:locationIds)
                  AND o.status IN ('PENDING_CONFIRMATION', 'FOLLOW_UP')
                ORDER BY o.created_at ASC
                LIMIT 50
                """,
                new MapSqlParameterSource("locationIds", new ArrayList<>(locationIds)),
                (rs, rn) ->
                        new OrderFollowUpRow(
                                rs.getObject("id", UUID.class),
                                rs.getString("order_number"),
                                rs.getObject("loc_id", UUID.class),
                                OrderStatus.valueOf(rs.getString("status")),
                                ts(rs.getTimestamp("created_at")),
                                ts(rs.getTimestamp("follow_up_at")),
                                rs.getString("customer_name")));
    }

    public List<RefusalRiskRow> findHighRefusalRiskOrders(
            Collection<UUID> locationIds, int minRefusalCount) {
        if (empty(locationIds)) return List.of();
        return jdbc.query(
                """
                WITH refused_counts AS (
                    SELECT o2.phone_normalized, COUNT(*)::bigint AS ref_cnt
                    FROM orders o2
                    WHERE o2.phone_normalized IS NOT NULL
                      AND o2.status IN ('REFUSED', 'RETURNED')
                    GROUP BY o2.phone_normalized
                    HAVING COUNT(*) >= :minCount
                )
                SELECT o.id,
                       o.order_number,
                       COALESCE(o.fulfillment_location_id, o.location_id) AS loc_id,
                       o.phone_normalized,
                       rc.ref_cnt,
                       o.created_at
                FROM orders o
                JOIN refused_counts rc ON rc.phone_normalized = o.phone_normalized
                WHERE COALESCE(o.fulfillment_location_id, o.location_id) IN (:locationIds)
                  AND o.status IN ('PENDING_CONFIRMATION', 'FOLLOW_UP', 'CONFIRMED', 'READY_TO_SHIP')
                ORDER BY rc.ref_cnt DESC, o.created_at ASC
                LIMIT 40
                """,
                new MapSqlParameterSource()
                        .addValue("locationIds", new ArrayList<>(locationIds))
                        .addValue("minCount", minRefusalCount),
                (rs, rn) ->
                        new RefusalRiskRow(
                                rs.getObject("id", UUID.class),
                                rs.getString("order_number"),
                                rs.getObject("loc_id", UUID.class),
                                rs.getString("phone_normalized"),
                                rs.getLong("ref_cnt"),
                                ts(rs.getTimestamp("created_at"))));
    }

    public List<CodGapRow> findCodGaps(Collection<UUID> locationIds) {
        if (empty(locationIds)) return List.of();
        return jdbc.query(
                """
                WITH coll AS (
                    SELECT cc.order_id,
                           MIN(cc.courier) AS courier,
                           SUM(cc.amount) AS collected,
                           MIN(cc.collected_on) AS first_collected_on
                    FROM cod_collections cc
                    GROUP BY cc.order_id
                ),
                sett AS (
                    SELECT csl.order_id, SUM(csl.cod_collected_amount) AS settled
                    FROM courier_settlement_lines csl
                    GROUP BY csl.order_id
                )
                SELECT o.id,
                       o.order_number,
                       COALESCE(o.fulfillment_location_id, o.location_id) AS loc_id,
                       c.courier,
                       (c.collected - COALESCE(s.settled, 0)) AS gap_amount,
                       c.first_collected_on
                FROM coll c
                JOIN orders o ON o.id = c.order_id
                LEFT JOIN sett s ON s.order_id = c.order_id
                WHERE COALESCE(o.fulfillment_location_id, o.location_id) IN (:locationIds)
                  AND (c.collected - COALESCE(s.settled, 0)) > 0
                ORDER BY c.first_collected_on ASC
                LIMIT 50
                """,
                new MapSqlParameterSource("locationIds", new ArrayList<>(locationIds)),
                (rs, rn) ->
                        new CodGapRow(
                                rs.getObject("id", UUID.class),
                                rs.getString("order_number"),
                                rs.getObject("loc_id", UUID.class),
                                rs.getString("courier"),
                                rs.getBigDecimal("gap_amount"),
                                rs.getDate("first_collected_on").toLocalDate()));
    }

    public List<UnusualAdjustmentRow> findFlaggedAdjustments(
            Collection<UUID> locationIds, Instant since) {
        if (empty(locationIds)) return List.of();
        return jdbc.query(
                """
                SELECT sa.id,
                       sa.number,
                       sa.location_id,
                       sa.reason,
                       sa.total_value_at_cost,
                       sa.created_at
                FROM stock_adjustments sa
                WHERE sa.location_id IN (:locationIds)
                  AND sa.is_flagged = TRUE
                  AND sa.created_at >= :since
                ORDER BY sa.created_at DESC
                LIMIT 30
                """,
                new MapSqlParameterSource()
                        .addValue("locationIds", new ArrayList<>(locationIds))
                        .addValue("since", Timestamp.from(since)),
                (rs, rn) ->
                        new UnusualAdjustmentRow(
                                rs.getObject("id", UUID.class),
                                rs.getString("number"),
                                rs.getObject("location_id", UUID.class),
                                rs.getString("reason"),
                                rs.getBigDecimal("total_value_at_cost"),
                                ts(rs.getTimestamp("created_at"))));
    }

    public List<InspectionWriteOffFlagRow> findUnusualInspectionWriteOffs(
            Collection<UUID> locationIds, Instant since, BigDecimal thresholdValue) {
        if (empty(locationIds)) return List.of();
        return jdbc.query(
                """
                SELECT sm.id,
                       sm.location_id,
                       sm.variant_id,
                       pv.sku,
                       p.name AS product_name,
                       ABS(sm.quantity_delta) AS qty,
                       (ABS(sm.quantity_delta) * COALESCE(sm.unit_cost, 0)) AS val_at_cost,
                       sm.created_at
                FROM stock_movements sm
                JOIN product_variants pv ON pv.id = sm.variant_id
                JOIN products p ON p.id = pv.product_id
                WHERE sm.location_id IN (:locationIds)
                  AND sm.movement_type = 'INSPECTION_WRITE_OFF'
                  AND sm.created_at >= :since
                  AND (ABS(sm.quantity_delta) * COALESCE(sm.unit_cost, 0)) >= :threshold
                ORDER BY sm.created_at DESC
                LIMIT 30
                """,
                new MapSqlParameterSource()
                        .addValue("locationIds", new ArrayList<>(locationIds))
                        .addValue("since", Timestamp.from(since))
                        .addValue("threshold", thresholdValue),
                (rs, rn) ->
                        new InspectionWriteOffFlagRow(
                                rs.getObject("id", UUID.class),
                                rs.getObject("location_id", UUID.class),
                                rs.getObject("variant_id", UUID.class),
                                rs.getString("sku"),
                                rs.getString("product_name"),
                                rs.getInt("qty"),
                                rs.getBigDecimal("val_at_cost"),
                                ts(rs.getTimestamp("created_at"))));
    }

    public List<PaymentOverdueRow> findOverdueUnverifiedPayments(
            Collection<UUID> locationIds, Instant olderThan) {
        if (empty(locationIds)) return List.of();
        return jdbc.query(
                """
                SELECT op.id AS payment_id,
                       op.payment_number,
                       o.id AS order_id,
                       o.order_number,
                       COALESCE(o.fulfillment_location_id, o.location_id) AS loc_id,
                       op.amount,
                       op.recorded_at
                FROM order_payments op
                JOIN orders o ON o.id = op.order_id
                LEFT JOIN payment_decisions pd ON pd.payment_id = op.id
                WHERE pd.id IS NULL
                  AND COALESCE(o.fulfillment_location_id, o.location_id) IN (:locationIds)
                  AND op.recorded_at <= :olderThan
                ORDER BY op.recorded_at ASC
                LIMIT 40
                """,
                new MapSqlParameterSource()
                        .addValue("locationIds", new ArrayList<>(locationIds))
                        .addValue("olderThan", Timestamp.from(olderThan)),
                (rs, rn) ->
                        new PaymentOverdueRow(
                                rs.getObject("payment_id", UUID.class),
                                rs.getString("payment_number"),
                                rs.getObject("order_id", UUID.class),
                                rs.getString("order_number"),
                                rs.getObject("loc_id", UUID.class),
                                rs.getBigDecimal("amount"),
                                ts(rs.getTimestamp("recorded_at"))));
    }

    public List<ShippingExceptionRow> findShippingExceptions(
            Collection<UUID> locationIds, Instant staleBefore) {
        if (empty(locationIds)) return List.of();
        return jdbc.query(
                """
                WITH latest_event AS (
                    SELECT DISTINCT ON (se.shipment_id)
                           se.shipment_id,
                           se.status,
                           se.occurred_at
                    FROM shipment_events se
                    ORDER BY se.shipment_id, se.occurred_at DESC, se.recorded_at DESC
                )
                SELECT sh.id AS shipment_id,
                       sh.shipment_number,
                       o.id AS order_id,
                       o.order_number,
                       COALESCE(o.fulfillment_location_id, o.location_id) AS loc_id,
                       sh.courier,
                       COALESCE(le.status, o.status) AS status_label,
                       COALESCE(le.occurred_at, sh.booked_at) AS last_event_at
                FROM shipments sh
                JOIN orders o ON o.id = sh.order_id
                LEFT JOIN latest_event le ON le.shipment_id = sh.id
                LEFT JOIN shipment_return_closures src ON src.shipment_id = sh.id
                WHERE COALESCE(o.fulfillment_location_id, o.location_id) IN (:locationIds)
                  AND (
                      le.status IN ('DELIVERY_FAILED', 'ON_HOLD')
                      OR (o.status = 'SHIPPED' AND COALESCE(le.occurred_at, sh.booked_at) <= :staleBefore)
                      OR (o.status = 'REFUSED' AND src.id IS NULL AND NOT EXISTS (
                          SELECT 1 FROM shipment_return_receipts srr WHERE srr.shipment_id = sh.id
                      ))
                  )
                ORDER BY COALESCE(le.occurred_at, sh.booked_at) ASC
                LIMIT 40
                """,
                new MapSqlParameterSource()
                        .addValue("locationIds", new ArrayList<>(locationIds))
                        .addValue("staleBefore", Timestamp.from(staleBefore)),
                (rs, rn) ->
                        new ShippingExceptionRow(
                                rs.getObject("shipment_id", UUID.class),
                                rs.getString("shipment_number"),
                                rs.getObject("order_id", UUID.class),
                                rs.getString("order_number"),
                                rs.getObject("loc_id", UUID.class),
                                rs.getString("courier"),
                                rs.getString("status_label"),
                                ts(rs.getTimestamp("last_event_at"))));
    }

    public List<RefundDueRow> findPendingRefunds(Collection<UUID> locationIds) {
        if (empty(locationIds)) return List.of();
        return jdbc.query(
                """
                SELECT rr.id AS refund_id,
                       rr.refund_number,
                       o.id AS order_id,
                       o.order_number,
                       COALESCE(o.fulfillment_location_id, o.location_id) AS loc_id,
                       rr.amount,
                       CASE WHEN EXISTS (
                           SELECT 1 FROM refund_events re
                           WHERE re.refund_id = rr.id AND re.event_type = 'APPROVED'
                       ) THEN 'APPROVED' ELSE 'REQUESTED' END AS status,
                       rr.requested_at
                FROM refund_requests rr
                JOIN orders o ON o.id = rr.order_id
                WHERE COALESCE(o.fulfillment_location_id, o.location_id) IN (:locationIds)
                  AND NOT EXISTS (
                      SELECT 1 FROM refund_events re
                      WHERE re.refund_id = rr.id AND re.event_type IN ('REJECTED', 'PAID')
                  )
                ORDER BY rr.requested_at ASC
                LIMIT 40
                """,
                new MapSqlParameterSource("locationIds", new ArrayList<>(locationIds)),
                (rs, rn) ->
                        new RefundDueRow(
                                rs.getObject("refund_id", UUID.class),
                                rs.getString("refund_number"),
                                rs.getObject("order_id", UUID.class),
                                rs.getString("order_number"),
                                rs.getObject("loc_id", UUID.class),
                                rs.getBigDecimal("amount"),
                                rs.getString("status"),
                                ts(rs.getTimestamp("requested_at"))));
    }

    public List<PoApprovalRow> findPosAwaitingApproval(Collection<UUID> locationIds) {
        if (empty(locationIds)) return List.of();
        return jdbc.query(
                """
                SELECT po.id AS po_id,
                       po.po_number,
                       po.destination_location_id,
                       s.name AS supplier_name,
                       COUNT(pol.id)::bigint AS line_count,
                       po.created_at
                FROM purchase_orders po
                JOIN suppliers s ON s.id = po.supplier_id
                JOIN purchase_order_lines pol ON pol.purchase_order_id = po.id
                WHERE po.status = 'DRAFT'
                  AND po.destination_location_id IN (:locationIds)
                GROUP BY po.id, po.po_number, po.destination_location_id, s.name, po.created_at
                ORDER BY po.created_at ASC
                LIMIT 40
                """,
                new MapSqlParameterSource("locationIds", new ArrayList<>(locationIds)),
                (rs, rn) ->
                        new PoApprovalRow(
                                rs.getObject("po_id", UUID.class),
                                rs.getString("po_number"),
                                rs.getObject("destination_location_id", UUID.class),
                                rs.getString("supplier_name"),
                                rs.getLong("line_count"),
                                ts(rs.getTimestamp("created_at"))));
    }

    public List<BelowCostVariantRow> findBelowCostVariants() {
        return jdbc.query(
                """
                WITH latest_cost AS (
                    SELECT DISTINCT ON (vch.variant_id)
                           vch.variant_id,
                           vch.value AS unit_cost,
                           vch.created_at
                    FROM variant_cost_history vch
                    ORDER BY vch.variant_id, vch.effective_from DESC, vch.created_at DESC
                )
                SELECT pv.id AS variant_id,
                       pv.sku,
                       p.name AS product_name,
                       pv.selling_price,
                       lc.unit_cost,
                       GREATEST(pv.updated_at, lc.created_at) AS occurred_at
                FROM product_variants pv
                JOIN products p ON p.id = pv.product_id
                JOIN latest_cost lc ON lc.variant_id = pv.id
                WHERE pv.is_active = TRUE
                  AND p.is_active = TRUE
                  AND pv.selling_price < lc.unit_cost
                ORDER BY (lc.unit_cost - pv.selling_price) DESC, pv.sku ASC
                LIMIT 40
                """,
                new MapSqlParameterSource(),
                (rs, rn) ->
                        new BelowCostVariantRow(
                                rs.getObject("variant_id", UUID.class),
                                rs.getString("sku"),
                                rs.getString("product_name"),
                                rs.getBigDecimal("selling_price"),
                                rs.getBigDecimal("unit_cost"),
                                ts(rs.getTimestamp("occurred_at"))));
    }

    private static Instant ts(Timestamp t) {
        return t == null ? null : t.toInstant();
    }

    private static boolean empty(Collection<?> c) {
        return c == null || c.isEmpty();
    }
}
