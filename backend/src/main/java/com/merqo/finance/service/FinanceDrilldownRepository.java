package com.merqo.finance.service;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import com.merqo.common.money.Money;
import com.merqo.finance.domain.PeriodRange;

/**
 * Aggregated SQL queries for Slice D drill-down reports: branches, products, staff, stock
 * valuation, debts, capital investment, and order fulfillment performance.
 */
@Repository
public class FinanceDrilldownRepository {

    private final NamedParameterJdbcTemplate jdbc;

    public FinanceDrilldownRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Operational counts per location for Branch Ranking. */
    public record BranchOperationalStats(
            UUID locationId, int activeEmployees, long orderCount, long cancelledCount) {}

    /** Aggregated variant sales, returns, discounts, and COGS over a date range. */
    public record ProductFactRow(
            UUID productId,
            UUID variantId,
            String sku,
            String productName,
            String variantLabel,
            String categoryName,
            String brandName,
            long netUnits,
            long unitsReturned,
            long grossUnitsDenominator,
            Money listValueBeforeDiscount,
            Money discountGiven,
            Money netSales,
            Money cogs) {}

    /** Per-user POS, order handling, and shipping activity metrics. */
    public record StaffActivityRow(
            UUID userId,
            String username,
            String fullName,
            String accountType,
            long posSalesCount,
            Money posNetSales,
            Money manualDiscountTotal,
            long posReturnsCount,
            Money posRefundsTotal,
            long receiptReprintsCount,
            long callAttemptsCount,
            long ordersConfirmedCount,
            long ordersDeclinedCount,
            long manualOrdersCreatedCount,
            long shipmentsBookedCount,
            long returnsReceivedCount) {}

    /** Per-location stock bucket snapshot + current unit cost. */
    public record LocationStockRow(
            UUID locationId,
            String locationCode,
            String locationName,
            int onHandUnits,
            int inInspectionUnits,
            Money stockValueAtCost,
            Money inInspectionValue,
            int unitsWithCouriers,
            Money withCouriersValue,
            int inTransitUnits,
            Money inTransitValue) {}

    /** Per-(location, variant) stock + last sold date for dead-stock & overstock evaluation. */
    public record VariantStockItemRow(
            UUID locationId,
            String locationCode,
            UUID variantId,
            String sku,
            String productName,
            String variantLabel,
            int onHand,
            int inInspection,
            int reorderPoint,
            BigDecimal currentUnitCost,
            LocalDate lastSoldDate,
            int unitsSoldLast30Days,
            BigDecimal avgDailyUnitsSold,
            LocalDate oldestMovementDate) {}

    /** Net payable/advance per supplier. */
    public record SupplierDebtRow(
            UUID supplierId,
            String supplierName,
            BigDecimal netBalance,
            LocalDate oldestPurchaseDate,
            Integer paymentTermsDays) {}

    /** Courier COD balances and unverified payment summary. */
    public record CourierReceivableSummary(
            String courier,
            BigDecimal totalCodCollected,
            BigDecimal totalSettledGross,
            BigDecimal balanceWithCourier,
            long unsettledOrdersCount) {}

    /** Order fulfillment funnel, channel, courier, and timing stats. */
    public record OrderPerformanceData(
            long totalCreated,
            long pendingConfirmation,
            long followUp,
            long confirmed,
            long declined,
            long cancelled,
            long readyToShip,
            long shipped,
            long delivered,
            long refused,
            long returned,
            Double avgConfirmationMinutes,
            Double avgShipMinutes,
            List<ChannelPerfRow> channels,
            List<CourierPerfRow> couriers) {}

    /** Order count & net revenue by channel. */
    public record ChannelPerfRow(
            String channel, long ordersCount, long cancelledOrDeclined, BigDecimal netSales) {}

    /** Shipment outcome breakdown by courier. */
    public record CourierPerfRow(
            String courier,
            long totalShipments,
            long deliveredCount,
            long refusedOrReturnedCount,
            long activeInTransitCount) {}

    public Map<UUID, BranchOperationalStats> fetchBranchOperationalStats(
            PeriodRange range, Collection<UUID> locationIds) {
        if (locationIds == null || locationIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, Integer> empCounts = new HashMap<>();
        jdbc.query(
                """
                SELECT la.location_id, COUNT(DISTINCT la.user_id)::int AS emp_cnt
                FROM location_assignments la
                JOIN app_users u ON u.id = la.user_id
                WHERE la.ended_at IS NULL
                  AND u.is_active = TRUE
                  AND la.location_id IN (:locationIds)
                GROUP BY la.location_id
                """,
                new MapSqlParameterSource("locationIds", new ArrayList<>(locationIds)),
                rs -> {
                    empCounts.put(rs.getObject("location_id", UUID.class), rs.getInt("emp_cnt"));
                });

        Map<UUID, Long> orderCounts = new HashMap<>();
        Map<UUID, Long> cancelCounts = new HashMap<>();
        jdbc.query(
                """
                SELECT COALESCE(o.fulfillment_location_id, o.location_id) AS loc_id,
                       COUNT(*)::bigint AS total_cnt,
                       COUNT(*) FILTER (WHERE o.status IN ('CANCELLED', 'DECLINED'))::bigint AS cancel_cnt
                FROM orders o
                WHERE COALESCE(o.fulfillment_location_id, o.location_id) IN (:locationIds)
                  AND o.created_at >= :startTs
                  AND o.created_at < :endTs
                GROUP BY COALESCE(o.fulfillment_location_id, o.location_id)
                """,
                rangeParams(range, locationIds),
                rs -> {
                    UUID loc = rs.getObject("loc_id", UUID.class);
                    orderCounts.put(loc, rs.getLong("total_cnt"));
                    cancelCounts.put(loc, rs.getLong("cancel_cnt"));
                });

        Map<UUID, BranchOperationalStats> out = new LinkedHashMap<>();
        for (UUID id : locationIds) {
            out.put(
                    id,
                    new BranchOperationalStats(
                            id,
                            empCounts.getOrDefault(id, 0),
                            orderCounts.getOrDefault(id, 0L),
                            cancelCounts.getOrDefault(id, 0L)));
        }
        return out;
    }

    public List<ProductFactRow> fetchProductFacts(
            PeriodRange range,
            Collection<UUID> locationIds,
            UUID categoryId,
            UUID brandId,
            String search) {
        if (locationIds == null || locationIds.isEmpty()) {
            return List.of();
        }
        MapSqlParameterSource params =
                rangeParams(range, locationIds)
                        .addValue("categoryId", categoryId)
                        .addValue("brandId", brandId)
                        .addValue(
                                "search",
                                search == null || search.isBlank() ? null : search.trim());

        return jdbc.query(
                """
                WITH pos_sales AS (
                    SELECT sl.variant_id,
                           SUM(sl.quantity)::bigint AS units_sold,
                           SUM(sl.quantity * sl.list_price) AS list_val,
                           SUM(sl.promotion_discount + sl.manual_discount + sl.bill_discount_allocated) AS discounts,
                           SUM(sl.line_total - sl.tax_amount) AS net_sales,
                           SUM(sl.quantity * COALESCE(sl.unit_cost_snapshot, 0)) AS cogs
                    FROM sale_lines sl
                    JOIN sales s ON s.id = sl.sale_id
                    WHERE s.location_id IN (:locationIds)
                      AND s.created_at >= :startTs
                      AND s.created_at < :endTs
                    GROUP BY sl.variant_id
                ),
                pos_returns AS (
                    SELECT srl.variant_id,
                           SUM(srl.quantity)::bigint AS ret_units,
                           SUM(ROUND(
                               CASE WHEN sl.line_total > 0
                                    THEN srl.refund_amount * (sl.line_total - sl.tax_amount) / sl.line_total
                                    ELSE srl.refund_amount
                               END, 2)) AS ret_net,
                           SUM(srl.quantity * COALESCE(sl.unit_cost_snapshot, 0)) AS ret_cogs
                    FROM sale_return_lines srl
                    JOIN sale_returns sr ON sr.id = srl.sale_return_id
                    JOIN sale_lines sl ON sl.id = srl.sale_line_id
                    WHERE sr.location_id IN (:locationIds)
                      AND sr.created_at >= :startTs
                      AND sr.created_at < :endTs
                    GROUP BY srl.variant_id
                ),
                first_ship AS (
                    SELECT osh.order_id, MIN(osh.created_at) AS shipped_at
                    FROM order_status_history osh
                    WHERE osh.to_status = 'SHIPPED'
                    GROUP BY osh.order_id
                ),
                partial_by_line AS (
                    SELECT sh.order_id, spr.order_line_id, SUM(spr.quantity) AS returned_qty
                    FROM shipment_partial_returns spr
                    JOIN shipments sh ON sh.id = spr.shipment_id
                    GROUP BY sh.order_id, spr.order_line_id
                ),
                order_agg AS (
                    SELECT ol.variant_id,
                           SUM(CASE WHEN o.status IN ('REFUSED', 'RETURNED') THEN 0
                                    ELSE GREATEST(0, ol.quantity - COALESCE(pbl.returned_qty, 0))
                               END)::bigint AS net_units,
                           SUM(CASE WHEN o.status IN ('REFUSED', 'RETURNED') THEN ol.quantity
                                    ELSE LEAST(ol.quantity, COALESCE(pbl.returned_qty, 0))
                               END)::bigint AS ret_units,
                           SUM(ol.quantity)::bigint AS gross_units,
                           SUM(CASE WHEN o.status IN ('REFUSED', 'RETURNED') THEN 0
                                    ELSE ol.unit_price * GREATEST(0, ol.quantity - COALESCE(pbl.returned_qty, 0))
                               END) AS list_val,
                           SUM(CASE WHEN o.status IN ('REFUSED', 'RETURNED') OR o.subtotal <= 0 THEN 0
                                    ELSE ROUND(
                                        o.discount_total * ROUND(
                                            ol.line_total * GREATEST(0, ol.quantity - COALESCE(pbl.returned_qty, 0))::numeric / ol.quantity, 2
                                        ) / o.subtotal, 2)
                               END) AS alloc_disc,
                           SUM(CASE WHEN o.status IN ('REFUSED', 'RETURNED') THEN 0
                                    ELSE ROUND(
                                        ol.line_total * GREATEST(0, ol.quantity - COALESCE(pbl.returned_qty, 0))::numeric / ol.quantity, 2)
                                        - CASE WHEN o.subtotal > 0
                                               THEN ROUND(
                                                   o.discount_total * ROUND(
                                                       ol.line_total * GREATEST(0, ol.quantity - COALESCE(pbl.returned_qty, 0))::numeric / ol.quantity, 2
                                                   ) / o.subtotal, 2)
                                               ELSE 0
                                          END
                               END) AS net_sales,
                           SUM(CASE WHEN o.status IN ('REFUSED', 'RETURNED') THEN 0
                                    ELSE GREATEST(0, ol.quantity - COALESCE(pbl.returned_qty, 0))
                                         * COALESCE(
                                             ol.unit_cost_snapshot,
                                             (SELECT vch.value FROM variant_cost_history vch
                                              WHERE vch.variant_id = ol.variant_id
                                                AND vch.effective_from <= fs.shipped_at
                                              ORDER BY vch.effective_from DESC, vch.created_at DESC
                                              LIMIT 1),
                                             0)
                               END) AS cogs
                    FROM orders o
                    JOIN first_ship fs ON fs.order_id = o.id
                    JOIN order_lines ol ON ol.order_id = o.id
                    LEFT JOIN partial_by_line pbl ON pbl.order_id = o.id AND pbl.order_line_id = ol.id
                    WHERE COALESCE(o.fulfillment_location_id, o.location_id) IN (:locationIds)
                      AND fs.shipped_at >= :startTs
                      AND fs.shipped_at < :endTs
                    GROUP BY ol.variant_id
                )
                SELECT p.id AS product_id,
                       pv.id AS variant_id,
                       pv.sku,
                       p.name AS product_name,
                       TRIM(BOTH ' / ' FROM CONCAT_WS(' / ', NULLIF(pv.color, ''), NULLIF(pv.size, ''), NULLIF(pv.other_attribute, ''))) AS variant_label,
                       c.name AS category_name,
                       b.name AS brand_name,
                       (COALESCE(ps.units_sold, 0) - COALESCE(pr.ret_units, 0) + COALESCE(oa.net_units, 0))::bigint AS net_units,
                       (COALESCE(pr.ret_units, 0) + COALESCE(oa.ret_units, 0))::bigint AS units_returned,
                       (COALESCE(ps.units_sold, 0) + COALESCE(oa.gross_units, 0))::bigint AS gross_units_denom,
                       (COALESCE(ps.list_val, 0) + COALESCE(oa.list_val, 0)) AS list_val,
                       (COALESCE(ps.discounts, 0) + COALESCE(oa.alloc_disc, 0)) AS discount_given,
                       (COALESCE(ps.net_sales, 0) - COALESCE(pr.ret_net, 0) + COALESCE(oa.net_sales, 0)) AS net_sales,
                       (COALESCE(ps.cogs, 0) - COALESCE(pr.ret_cogs, 0) + COALESCE(oa.cogs, 0)) AS cogs
                FROM product_variants pv
                JOIN products p ON p.id = pv.product_id
                LEFT JOIN categories c ON c.id = p.category_id
                LEFT JOIN brands b ON b.id = p.brand_id
                LEFT JOIN pos_sales ps ON ps.variant_id = pv.id
                LEFT JOIN pos_returns pr ON pr.variant_id = pv.id
                LEFT JOIN order_agg oa ON oa.variant_id = pv.id
                WHERE (ps.variant_id IS NOT NULL OR pr.variant_id IS NOT NULL OR oa.variant_id IS NOT NULL)
                  AND (CAST(:categoryId AS UUID) IS NULL OR p.category_id = CAST(:categoryId AS UUID))
                  AND (CAST(:brandId AS UUID) IS NULL OR p.brand_id = CAST(:brandId AS UUID))
                  AND (CAST(:search AS TEXT) IS NULL
                       OR LOWER(pv.sku) LIKE LOWER(CONCAT('%', CAST(:search AS TEXT), '%'))
                       OR LOWER(p.name) LIKE LOWER(CONCAT('%', CAST(:search AS TEXT), '%')))
                """,
                params,
                (rs, rowNum) ->
                        new ProductFactRow(
                                rs.getObject("product_id", UUID.class),
                                rs.getObject("variant_id", UUID.class),
                                rs.getString("sku"),
                                rs.getString("product_name"),
                                rs.getString("variant_label"),
                                rs.getString("category_name"),
                                rs.getString("brand_name"),
                                rs.getLong("net_units"),
                                rs.getLong("units_returned"),
                                rs.getLong("gross_units_denom"),
                                Money.of(rs.getBigDecimal("list_val")),
                                Money.of(rs.getBigDecimal("discount_given")),
                                Money.of(rs.getBigDecimal("net_sales")),
                                Money.of(rs.getBigDecimal("cogs"))));
    }

    public List<StaffActivityRow> fetchStaffStats(PeriodRange range, Collection<UUID> locationIds) {
        if (locationIds == null || locationIds.isEmpty()) {
            return List.of();
        }
        MapSqlParameterSource params = rangeParams(range, locationIds);
        return jdbc.query(
                """
                WITH pos_s AS (
                    SELECT s.cashier_id AS uid,
                           COUNT(*)::bigint AS sales_cnt,
                           COALESCE(SUM(s.total - s.tax_total), 0) AS net_sales,
                           COALESCE(SUM(s.manual_discount), 0) AS manual_disc
                    FROM sales s
                    WHERE s.location_id IN (:locationIds)
                      AND s.created_at >= :startTs AND s.created_at < :endTs
                    GROUP BY s.cashier_id
                ),
                pos_r AS (
                    SELECT sr.created_by AS uid,
                           COUNT(*)::bigint AS ret_cnt,
                           COALESCE(SUM(sr.refund_amount), 0) AS ref_total
                    FROM sale_returns sr
                    WHERE sr.location_id IN (:locationIds)
                      AND sr.created_at >= :startTs AND sr.created_at < :endTs
                    GROUP BY sr.created_by
                ),
                reprints AS (
                    SELECT rr.printed_by AS uid,
                           COUNT(*)::bigint AS reprint_cnt
                    FROM receipt_reprints rr
                    JOIN sales s ON s.id = rr.sale_id
                    WHERE s.location_id IN (:locationIds)
                      AND rr.printed_at >= :startTs AND rr.printed_at < :endTs
                    GROUP BY rr.printed_by
                ),
                calls AS (
                    SELECT cl.called_by AS uid,
                           COUNT(*)::bigint AS call_cnt
                    FROM order_call_logs cl
                    JOIN orders o ON o.id = cl.order_id
                    WHERE COALESCE(o.fulfillment_location_id, o.location_id) IN (:locationIds)
                      AND cl.called_at >= :startTs AND cl.called_at < :endTs
                    GROUP BY cl.called_by
                ),
                ord_status AS (
                    SELECT osh.changed_by AS uid,
                           COUNT(*) FILTER (WHERE osh.to_status = 'CONFIRMED')::bigint AS conf_cnt,
                           COUNT(*) FILTER (WHERE osh.to_status = 'DECLINED')::bigint AS dec_cnt
                    FROM order_status_history osh
                    JOIN orders o ON o.id = osh.order_id
                    WHERE osh.changed_by IS NOT NULL
                      AND COALESCE(o.fulfillment_location_id, o.location_id) IN (:locationIds)
                      AND osh.created_at >= :startTs AND osh.created_at < :endTs
                    GROUP BY osh.changed_by
                ),
                manual_ord AS (
                    SELECT o.created_by AS uid,
                           COUNT(*)::bigint AS manual_cnt
                    FROM orders o
                    WHERE o.channel = 'MANUAL'
                      AND o.created_by IS NOT NULL
                      AND COALESCE(o.fulfillment_location_id, o.location_id) IN (:locationIds)
                      AND o.created_at >= :startTs AND o.created_at < :endTs
                    GROUP BY o.created_by
                ),
                ship_book AS (
                    SELECT sh.booked_by AS uid,
                           COUNT(*)::bigint AS booked_cnt
                    FROM shipments sh
                    JOIN orders o ON o.id = sh.order_id
                    WHERE COALESCE(o.fulfillment_location_id, o.location_id) IN (:locationIds)
                      AND sh.booked_at >= :startTs AND sh.booked_at < :endTs
                    GROUP BY sh.booked_by
                ),
                ship_ret AS (
                    SELECT srr.received_by AS uid,
                           COUNT(*)::bigint AS ret_rec_cnt
                    FROM shipment_return_receipts srr
                    JOIN shipments sh ON sh.id = srr.shipment_id
                    JOIN orders o ON o.id = sh.order_id
                    WHERE COALESCE(o.fulfillment_location_id, o.location_id) IN (:locationIds)
                      AND srr.received_at >= :startTs AND srr.received_at < :endTs
                    GROUP BY srr.received_by
                ),
                active_uids AS (
                    SELECT uid FROM pos_s
                    UNION SELECT uid FROM pos_r
                    UNION SELECT uid FROM reprints
                    UNION SELECT uid FROM calls
                    UNION SELECT uid FROM ord_status
                    UNION SELECT uid FROM manual_ord
                    UNION SELECT uid FROM ship_book
                    UNION SELECT uid FROM ship_ret
                )
                SELECT u.id AS user_id,
                       u.username,
                       u.full_name,
                       u.account_type,
                       COALESCE(ps.sales_cnt, 0)::bigint AS pos_sales_count,
                       COALESCE(ps.net_sales, 0) AS pos_net_sales,
                       COALESCE(ps.manual_disc, 0) AS manual_discount_total,
                       COALESCE(pr.ret_cnt, 0)::bigint AS pos_returns_count,
                       COALESCE(pr.ref_total, 0) AS pos_refunds_total,
                       COALESCE(rp.reprint_cnt, 0)::bigint AS receipt_reprints_count,
                       COALESCE(ca.call_cnt, 0)::bigint AS call_attempts_count,
                       COALESCE(os.conf_cnt, 0)::bigint AS orders_confirmed_count,
                       COALESCE(os.dec_cnt, 0)::bigint AS orders_declined_count,
                       COALESCE(mo.manual_cnt, 0)::bigint AS manual_orders_created_count,
                       COALESCE(sb.booked_cnt, 0)::bigint AS shipments_booked_count,
                       COALESCE(sr2.ret_rec_cnt, 0)::bigint AS returns_received_count
                FROM active_uids a
                JOIN app_users u ON u.id = a.uid
                LEFT JOIN pos_s ps ON ps.uid = u.id
                LEFT JOIN pos_r pr ON pr.uid = u.id
                LEFT JOIN reprints rp ON rp.uid = u.id
                LEFT JOIN calls ca ON ca.uid = u.id
                LEFT JOIN ord_status os ON os.uid = u.id
                LEFT JOIN manual_ord mo ON mo.uid = u.id
                LEFT JOIN ship_book sb ON sb.uid = u.id
                LEFT JOIN ship_ret sr2 ON sr2.uid = u.id
                ORDER BY COALESCE(ps.net_sales, 0) DESC, COALESCE(os.conf_cnt, 0) DESC, u.full_name ASC
                """,
                params,
                (rs, rowNum) ->
                        new StaffActivityRow(
                                rs.getObject("user_id", UUID.class),
                                rs.getString("username"),
                                rs.getString("full_name"),
                                rs.getString("account_type"),
                                rs.getLong("pos_sales_count"),
                                Money.of(rs.getBigDecimal("pos_net_sales")),
                                Money.of(rs.getBigDecimal("manual_discount_total")),
                                rs.getLong("pos_returns_count"),
                                Money.of(rs.getBigDecimal("pos_refunds_total")),
                                rs.getLong("receipt_reprints_count"),
                                rs.getLong("call_attempts_count"),
                                rs.getLong("orders_confirmed_count"),
                                rs.getLong("orders_declined_count"),
                                rs.getLong("manual_orders_created_count"),
                                rs.getLong("shipments_booked_count"),
                                rs.getLong("returns_received_count")));
    }

    public List<LocationStockRow> fetchLocationStockRows(Collection<UUID> locationIds) {
        if (locationIds == null || locationIds.isEmpty()) {
            return List.of();
        }
        MapSqlParameterSource params =
                new MapSqlParameterSource("locationIds", new ArrayList<>(locationIds));
        return jdbc.query(
                """
                WITH latest_cost AS (
                    SELECT DISTINCT ON (vch.variant_id) vch.variant_id, vch.value AS unit_cost
                    FROM variant_cost_history vch
                    ORDER BY vch.variant_id, vch.effective_from DESC, vch.created_at DESC
                ),
                bal AS (
                    SELECT ib.location_id,
                           COALESCE(SUM(ib.on_hand), 0)::int AS on_hand_units,
                           COALESCE(SUM(ib.in_inspection), 0)::int AS in_insp_units,
                           COALESCE(SUM(ib.on_hand * COALESCE(lc.unit_cost, 0)), 0) AS on_hand_val,
                           COALESCE(SUM(ib.in_inspection * COALESCE(lc.unit_cost, 0)), 0) AS insp_val
                    FROM inventory_balances ib
                    LEFT JOIN latest_cost lc ON lc.variant_id = ib.variant_id
                    WHERE ib.location_id IN (:locationIds)
                    GROUP BY ib.location_id
                ),
                couriers AS (
                    SELECT COALESCE(o.fulfillment_location_id, o.location_id) AS loc_id,
                           COALESCE(SUM(ol.quantity), 0)::int AS units_with_couriers,
                           COALESCE(SUM(ol.quantity * COALESCE(ol.unit_cost_snapshot, lc.unit_cost, 0)), 0) AS courier_val
                    FROM orders o
                    JOIN order_lines ol ON ol.order_id = o.id
                    LEFT JOIN latest_cost lc ON lc.variant_id = ol.variant_id
                    WHERE o.status = 'SHIPPED'
                      AND COALESCE(o.fulfillment_location_id, o.location_id) IN (:locationIds)
                    GROUP BY COALESCE(o.fulfillment_location_id, o.location_id)
                ),
                transit AS (
                    SELECT st.destination_location_id AS loc_id,
                           COALESCE(SUM(GREATEST(0, sti.dispatched_qty - sti.received_qty - sti.shortage_qty)), 0)::int AS in_transit_units,
                           COALESCE(SUM(GREATEST(0, sti.dispatched_qty - sti.received_qty - sti.shortage_qty) * COALESCE(lc.unit_cost, 0)), 0) AS transit_val
                    FROM stock_transfers st
                    JOIN stock_transfer_items sti ON sti.transfer_id = st.id
                    LEFT JOIN latest_cost lc ON lc.variant_id = sti.variant_id
                    WHERE st.status IN ('DISPATCHED', 'PARTIALLY_RECEIVED')
                      AND st.destination_location_id IN (:locationIds)
                    GROUP BY st.destination_location_id
                )
                SELECT l.id AS location_id,
                       l.code AS location_code,
                       l.name AS location_name,
                       COALESCE(b.on_hand_units, 0)::int AS on_hand_units,
                       COALESCE(b.in_insp_units, 0)::int AS in_inspection_units,
                       COALESCE(b.on_hand_val, 0) AS stock_value_at_cost,
                       COALESCE(b.insp_val, 0) AS in_inspection_value,
                       COALESCE(c.units_with_couriers, 0)::int AS units_with_couriers,
                       COALESCE(c.courier_val, 0) AS with_couriers_value,
                       COALESCE(t.in_transit_units, 0)::int AS in_transit_units,
                       COALESCE(t.transit_val, 0) AS in_transit_value
                FROM locations l
                LEFT JOIN bal b ON b.location_id = l.id
                LEFT JOIN couriers c ON c.loc_id = l.id
                LEFT JOIN transit t ON t.loc_id = l.id
                WHERE l.id IN (:locationIds)
                ORDER BY l.code ASC
                """,
                params,
                (rs, rowNum) ->
                        new LocationStockRow(
                                rs.getObject("location_id", UUID.class),
                                rs.getString("location_code"),
                                rs.getString("location_name"),
                                rs.getInt("on_hand_units"),
                                rs.getInt("in_inspection_units"),
                                Money.of(rs.getBigDecimal("stock_value_at_cost")),
                                Money.of(rs.getBigDecimal("in_inspection_value")),
                                rs.getInt("units_with_couriers"),
                                Money.of(rs.getBigDecimal("with_couriers_value")),
                                rs.getInt("in_transit_units"),
                                Money.of(rs.getBigDecimal("in_transit_value"))));
    }

    public List<VariantStockItemRow> fetchVariantStockItems(
            Collection<UUID> locationIds, LocalDate today, int defaultReorderPoint) {
        if (locationIds == null || locationIds.isEmpty()) {
            return List.of();
        }
        Instant cutoff30 =
                today.minusDays(30)
                        .atStartOfDay(com.merqo.common.time.BusinessTime.BUSINESS_ZONE)
                        .toInstant();
        MapSqlParameterSource params =
                new MapSqlParameterSource()
                        .addValue("locationIds", new ArrayList<>(locationIds))
                        .addValue("cutoff30", Timestamp.from(cutoff30))
                        .addValue("defaultReorder", defaultReorderPoint);

        return jdbc.query(
                """
                WITH latest_cost AS (
                    SELECT DISTINCT ON (vch.variant_id) vch.variant_id, vch.value AS unit_cost
                    FROM variant_cost_history vch
                    ORDER BY vch.variant_id, vch.effective_from DESC, vch.created_at DESC
                ),
                pos_last AS (
                    SELECT s.location_id, sl.variant_id,
                           MAX((s.created_at AT TIME ZONE 'Asia/Dhaka')::date) AS last_sold_date,
                           COALESCE(SUM(CASE WHEN s.created_at >= :cutoff30 THEN sl.quantity ELSE 0 END), 0)::int AS qty30
                    FROM sale_lines sl
                    JOIN sales s ON s.id = sl.sale_id
                    WHERE s.location_id IN (:locationIds)
                    GROUP BY s.location_id, sl.variant_id
                ),
                ord_last AS (
                    SELECT COALESCE(o.fulfillment_location_id, o.location_id) AS location_id,
                           ol.variant_id,
                           MAX((osh.shipped_at AT TIME ZONE 'Asia/Dhaka')::date) AS last_sold_date,
                           COALESCE(SUM(CASE WHEN osh.shipped_at >= :cutoff30 THEN ol.quantity ELSE 0 END), 0)::int AS qty30
                    FROM orders o
                    JOIN (
                        SELECT order_id, MIN(created_at) AS shipped_at
                        FROM order_status_history WHERE to_status = 'SHIPPED' GROUP BY order_id
                    ) osh ON osh.order_id = o.id
                    JOIN order_lines ol ON ol.order_id = o.id
                    WHERE o.status IN ('SHIPPED', 'DELIVERED')
                      AND COALESCE(o.fulfillment_location_id, o.location_id) IN (:locationIds)
                    GROUP BY COALESCE(o.fulfillment_location_id, o.location_id), ol.variant_id
                ),
                first_mv AS (
                    SELECT sm.location_id, sm.variant_id,
                           MIN((sm.created_at AT TIME ZONE 'Asia/Dhaka')::date) AS first_mv_date
                    FROM stock_movements sm
                    WHERE sm.location_id IN (:locationIds)
                    GROUP BY sm.location_id, sm.variant_id
                )
                SELECT ib.location_id,
                       l.code AS location_code,
                       pv.id AS variant_id,
                       pv.sku,
                       p.name AS product_name,
                       TRIM(BOTH ' / ' FROM CONCAT_WS(' / ', NULLIF(pv.color, ''), NULLIF(pv.size, ''), NULLIF(pv.other_attribute, ''))) AS variant_label,
                       ib.on_hand,
                       ib.in_inspection,
                       COALESCE(ip.reorder_point, :defaultReorder) AS reorder_point,
                       COALESCE(lc.unit_cost, 0) AS unit_cost,
                       GREATEST(pl.last_sold_date, ol.last_sold_date) AS last_sold_date,
                       (COALESCE(pl.qty30, 0) + COALESCE(ol.qty30, 0))::int AS qty30,
                       fm.first_mv_date
                FROM inventory_balances ib
                JOIN locations l ON l.id = ib.location_id
                JOIN product_variants pv ON pv.id = ib.variant_id
                JOIN products p ON p.id = pv.product_id
                LEFT JOIN inventory_policies ip ON ip.location_id = ib.location_id AND ip.variant_id = ib.variant_id
                LEFT JOIN latest_cost lc ON lc.variant_id = ib.variant_id
                LEFT JOIN pos_last pl ON pl.location_id = ib.location_id AND pl.variant_id = ib.variant_id
                LEFT JOIN ord_last ol ON ol.location_id = ib.location_id AND ol.variant_id = ib.variant_id
                LEFT JOIN first_mv fm ON fm.location_id = ib.location_id AND fm.variant_id = ib.variant_id
                WHERE ib.location_id IN (:locationIds)
                  AND (ib.on_hand > 0 OR ib.in_inspection > 0)
                """,
                params,
                (rs, rowNum) -> {
                    int qty30 = rs.getInt("qty30");
                    java.sql.Date lastSold = rs.getDate("last_sold_date");
                    java.sql.Date firstMv = rs.getDate("first_mv_date");
                    BigDecimal avgDaily =
                            BigDecimal.valueOf(qty30)
                                    .divide(
                                            BigDecimal.valueOf(30),
                                            4,
                                            java.math.RoundingMode.HALF_UP);
                    return new VariantStockItemRow(
                            rs.getObject("location_id", UUID.class),
                            rs.getString("location_code"),
                            rs.getObject("variant_id", UUID.class),
                            rs.getString("sku"),
                            rs.getString("product_name"),
                            rs.getString("variant_label"),
                            rs.getInt("on_hand"),
                            rs.getInt("in_inspection"),
                            rs.getInt("reorder_point"),
                            rs.getBigDecimal("unit_cost"),
                            lastSold != null ? lastSold.toLocalDate() : null,
                            qty30,
                            avgDaily,
                            firstMv != null ? firstMv.toLocalDate() : null);
                });
    }

    public List<SupplierDebtRow> fetchSupplierDebts() {
        return jdbc.query(
                """
                SELECT s.id AS supplier_id,
                       s.name AS supplier_name,
                       s.payment_terms_days,
                       COALESCE(SUM(
                           CASE WHEN sle.entry_type IN ('PURCHASE', 'ADJUSTMENT_CREDIT', 'OPENING_PAYABLE')
                                THEN sle.amount
                                ELSE -sle.amount
                           END
                       ), 0) AS net_balance,
                       MIN(sle.entry_date) FILTER (WHERE sle.entry_type IN ('PURCHASE', 'OPENING_PAYABLE')) AS oldest_purchase_date
                FROM suppliers s
                JOIN supplier_ledger_entries sle ON sle.supplier_id = s.id
                GROUP BY s.id, s.name, s.payment_terms_days
                HAVING COALESCE(SUM(
                           CASE WHEN sle.entry_type IN ('PURCHASE', 'ADJUSTMENT_CREDIT', 'OPENING_PAYABLE')
                                THEN sle.amount
                                ELSE -sle.amount
                           END
                       ), 0) <> 0
                ORDER BY ABS(COALESCE(SUM(
                           CASE WHEN sle.entry_type IN ('PURCHASE', 'ADJUSTMENT_CREDIT', 'OPENING_PAYABLE')
                                THEN sle.amount
                                ELSE -sle.amount
                           END
                       ), 0)) DESC, s.name ASC
                """,
                (rs, rowNum) -> {
                    java.sql.Date d = rs.getDate("oldest_purchase_date");
                    Object termsObj = rs.getObject("payment_terms_days");
                    return new SupplierDebtRow(
                            rs.getObject("supplier_id", UUID.class),
                            rs.getString("supplier_name"),
                            rs.getBigDecimal("net_balance"),
                            d != null ? d.toLocalDate() : null,
                            termsObj != null ? ((Number) termsObj).intValue() : null);
                });
    }

    public List<CourierReceivableSummary> fetchCourierReceivables(Collection<UUID> locationIds) {
        if (locationIds == null || locationIds.isEmpty()) {
            return List.of();
        }
        return jdbc.query(
                """
                WITH collected AS (
                    SELECT cc.courier,
                           cc.order_id,
                           SUM(cc.amount) AS collected_amt
                    FROM cod_collections cc
                    JOIN orders o ON o.id = cc.order_id
                    WHERE COALESCE(o.fulfillment_location_id, o.location_id) IN (:locationIds)
                    GROUP BY cc.courier, cc.order_id
                ),
                settled AS (
                    SELECT csl.order_id,
                           SUM(csl.cod_collected_amount) AS settled_amt
                    FROM courier_settlement_lines csl
                    JOIN orders o ON o.id = csl.order_id
                    WHERE COALESCE(o.fulfillment_location_id, o.location_id) IN (:locationIds)
                    GROUP BY csl.order_id
                )
                SELECT c.courier,
                       COALESCE(SUM(c.collected_amt), 0) AS total_collected,
                       COALESCE(SUM(COALESCE(s.settled_amt, 0)), 0) AS total_settled,
                       COALESCE(SUM(GREATEST(0, c.collected_amt - COALESCE(s.settled_amt, 0))), 0) AS with_courier,
                       COUNT(*) FILTER (WHERE c.collected_amt - COALESCE(s.settled_amt, 0) > 0)::bigint AS unsettled_orders
                FROM collected c
                LEFT JOIN settled s ON s.order_id = c.order_id
                GROUP BY c.courier
                ORDER BY c.courier ASC
                """,
                new MapSqlParameterSource("locationIds", new ArrayList<>(locationIds)),
                (rs, rowNum) ->
                        new CourierReceivableSummary(
                                rs.getString("courier"),
                                rs.getBigDecimal("total_collected"),
                                rs.getBigDecimal("total_settled"),
                                rs.getBigDecimal("with_courier"),
                                rs.getLong("unsettled_orders")));
    }

    public OrderPaymentPendingSummary fetchUnverifiedOnlinePayments(Collection<UUID> locationIds) {
        if (locationIds == null || locationIds.isEmpty()) {
            return new OrderPaymentPendingSummary(0L, Money.ZERO);
        }
        return jdbc.queryForObject(
                """
                SELECT COUNT(*)::bigint AS cnt,
                       COALESCE(SUM(op.amount), 0) AS total_amt
                FROM order_payments op
                JOIN orders o ON o.id = op.order_id
                LEFT JOIN payment_decisions pd ON pd.payment_id = op.id
                WHERE pd.id IS NULL
                  AND COALESCE(o.fulfillment_location_id, o.location_id) IN (:locationIds)
                """,
                new MapSqlParameterSource("locationIds", new ArrayList<>(locationIds)),
                (rs, rowNum) ->
                        new OrderPaymentPendingSummary(
                                rs.getLong("cnt"), Money.of(rs.getBigDecimal("total_amt"))));
    }

    /** Count & sum of unverified customer payment claims. */
    public record OrderPaymentPendingSummary(long count, Money amount) {}

    public OrderPerformanceData fetchOrderPerformance(
            PeriodRange range, Collection<UUID> locationIds) {
        if (locationIds == null || locationIds.isEmpty()) {
            return new OrderPerformanceData(
                    0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, null, null, List.of(), List.of());
        }
        MapSqlParameterSource params = rangeParams(range, locationIds);

        Map<String, Object> header =
                jdbc.queryForMap(
                        """
                        WITH first_ship AS (
                            SELECT osh.order_id, MIN(osh.created_at) AS shipped_at
                            FROM order_status_history osh
                            WHERE osh.to_status = 'SHIPPED'
                            GROUP BY osh.order_id
                        )
                        SELECT COUNT(*)::bigint AS total_created,
                               COUNT(*) FILTER (WHERE o.status = 'PENDING_CONFIRMATION')::bigint AS pending_cnt,
                               COUNT(*) FILTER (WHERE o.status = 'FOLLOW_UP')::bigint AS follow_up_cnt,
                               COUNT(*) FILTER (WHERE o.status = 'CONFIRMED')::bigint AS confirmed_cnt,
                               COUNT(*) FILTER (WHERE o.status = 'DECLINED')::bigint AS declined_cnt,
                               COUNT(*) FILTER (WHERE o.status = 'CANCELLED')::bigint AS cancelled_cnt,
                               COUNT(*) FILTER (WHERE o.status = 'READY_TO_SHIP')::bigint AS ready_cnt,
                               COUNT(*) FILTER (WHERE o.status = 'SHIPPED')::bigint AS shipped_cnt,
                               COUNT(*) FILTER (WHERE o.status = 'DELIVERED')::bigint AS delivered_cnt,
                               COUNT(*) FILTER (WHERE o.status = 'REFUSED')::bigint AS refused_cnt,
                               COUNT(*) FILTER (WHERE o.status = 'RETURNED')::bigint AS returned_cnt,
                               AVG(EXTRACT(EPOCH FROM (o.confirmed_at - o.created_at)) / 60.0)
                                   FILTER (WHERE o.confirmed_at IS NOT NULL) AS avg_conf_min,
                               AVG(EXTRACT(EPOCH FROM (fs.shipped_at - o.confirmed_at)) / 60.0)
                                   FILTER (WHERE o.confirmed_at IS NOT NULL AND fs.shipped_at IS NOT NULL) AS avg_ship_min
                        FROM orders o
                        LEFT JOIN first_ship fs ON fs.order_id = o.id
                        WHERE COALESCE(o.fulfillment_location_id, o.location_id) IN (:locationIds)
                          AND o.created_at >= :startTs AND o.created_at < :endTs
                        """,
                        params);

        List<ChannelPerfRow> channels =
                jdbc.query(
                        """
                        SELECT o.channel,
                               COUNT(*)::bigint AS cnt,
                               COUNT(*) FILTER (WHERE o.status IN ('CANCELLED', 'DECLINED'))::bigint AS canc_cnt,
                               COALESCE(SUM(CASE WHEN o.status IN ('SHIPPED', 'DELIVERED')
                                                 THEN o.subtotal - o.discount_total ELSE 0 END), 0) AS net_sales
                        FROM orders o
                        WHERE COALESCE(o.fulfillment_location_id, o.location_id) IN (:locationIds)
                          AND o.created_at >= :startTs AND o.created_at < :endTs
                        GROUP BY o.channel
                        ORDER BY o.channel ASC
                        """,
                        params,
                        (rs, rn) ->
                                new ChannelPerfRow(
                                        rs.getString("channel"),
                                        rs.getLong("cnt"),
                                        rs.getLong("canc_cnt"),
                                        rs.getBigDecimal("net_sales")));

        List<CourierPerfRow> couriers =
                jdbc.query(
                        """
                        SELECT sh.courier,
                               COUNT(*)::bigint AS total_shipments,
                               COUNT(*) FILTER (WHERE o.status = 'DELIVERED')::bigint AS delivered_cnt,
                               COUNT(*) FILTER (WHERE o.status IN ('REFUSED', 'RETURNED'))::bigint AS refused_cnt,
                               COUNT(*) FILTER (WHERE o.status = 'SHIPPED')::bigint AS in_transit_cnt
                        FROM shipments sh
                        JOIN orders o ON o.id = sh.order_id
                        WHERE COALESCE(o.fulfillment_location_id, o.location_id) IN (:locationIds)
                          AND sh.booked_at >= :startTs AND sh.booked_at < :endTs
                        GROUP BY sh.courier
                        ORDER BY sh.courier ASC
                        """,
                        params,
                        (rs, rn) ->
                                new CourierPerfRow(
                                        rs.getString("courier"),
                                        rs.getLong("total_shipments"),
                                        rs.getLong("delivered_cnt"),
                                        rs.getLong("refused_cnt"),
                                        rs.getLong("in_transit_cnt")));

        Number avgConf = (Number) header.get("avg_conf_min");
        Number avgShip = (Number) header.get("avg_ship_min");

        return new OrderPerformanceData(
                ((Number) header.get("total_created")).longValue(),
                ((Number) header.get("pending_cnt")).longValue(),
                ((Number) header.get("follow_up_cnt")).longValue(),
                ((Number) header.get("confirmed_cnt")).longValue(),
                ((Number) header.get("declined_cnt")).longValue(),
                ((Number) header.get("cancelled_cnt")).longValue(),
                ((Number) header.get("ready_cnt")).longValue(),
                ((Number) header.get("shipped_cnt")).longValue(),
                ((Number) header.get("delivered_cnt")).longValue(),
                ((Number) header.get("refused_cnt")).longValue(),
                ((Number) header.get("returned_cnt")).longValue(),
                avgConf != null ? roundTwo(avgConf.doubleValue()) : null,
                avgShip != null ? roundTwo(avgShip.doubleValue()) : null,
                channels,
                couriers);
    }

    public CapitalTotals fetchCapitalTotals() {
        return jdbc.queryForObject(
                """
                SELECT COALESCE(SUM(CASE WHEN entry_type = 'INVESTMENT' THEN amount ELSE 0 END), 0) AS invested,
                       COALESCE(SUM(CASE WHEN entry_type = 'WITHDRAWAL' THEN amount ELSE 0 END), 0) AS withdrawn
                FROM capital_entries
                """,
                new MapSqlParameterSource(),
                (rs, rn) ->
                        new CapitalTotals(
                                Money.of(rs.getBigDecimal("invested")),
                                Money.of(rs.getBigDecimal("withdrawn"))));
    }

    /** Invested and withdrawn sums from capital_entries. */
    public record CapitalTotals(Money invested, Money withdrawn) {}

    private static Double roundTwo(double v) {
        return BigDecimal.valueOf(v).setScale(2, java.math.RoundingMode.HALF_UP).doubleValue();
    }

    private static MapSqlParameterSource rangeParams(
            PeriodRange range, Collection<UUID> locationIds) {
        return new MapSqlParameterSource()
                .addValue("locationIds", new ArrayList<>(locationIds))
                .addValue("startTs", Timestamp.from(range.startInstant()))
                .addValue("endTs", Timestamp.from(range.endExclusiveInstant()))
                .addValue("fromDate", java.sql.Date.valueOf(range.from()))
                .addValue("toDate", java.sql.Date.valueOf(range.to()));
    }
}
