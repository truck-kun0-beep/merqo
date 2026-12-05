package com.merqo.finance.service;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import com.merqo.common.money.Money;
import com.merqo.finance.domain.PeriodRange;
import com.merqo.finance.domain.ProfitFacts.CashMovements;

/**
 * Aggregated SQL fact queries for Phase 8 profit calculation and reporting.
 *
 * <p>All queries execute fixed O(1) GROUP BY SQL statements grouped by location and {@code
 * Asia/Dhaka} calendar date without per-row entity loading.
 */
@Repository
public class FinanceFactRepository {

    private final NamedParameterJdbcTemplate jdbc;

    public FinanceFactRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Aggregated financial facts for one location over a date range. */
    public record LocationFacts(
            UUID locationId,
            Money posNetSales,
            Money posReturnsNet,
            Money posGrossCogs,
            Money posReturnCogs,
            Money orderGoodsNetSales,
            Money orderDeliveryIncome,
            Money orderCogs,
            Money shrinkage,
            Money courierFees,
            Money posPayments,
            Money verifiedOnlinePayments,
            Money courierSettlementsReceived,
            Money posRefunds,
            Money onlineRefundPayouts,
            long posSalesCount,
            long onlineOrdersShippedCount,
            long onlineOrdersRefusedCount) {

        public static LocationFacts empty(UUID locationId) {
            return new LocationFacts(
                    locationId,
                    Money.ZERO,
                    Money.ZERO,
                    Money.ZERO,
                    Money.ZERO,
                    Money.ZERO,
                    Money.ZERO,
                    Money.ZERO,
                    Money.ZERO,
                    Money.ZERO,
                    Money.ZERO,
                    Money.ZERO,
                    Money.ZERO,
                    Money.ZERO,
                    Money.ZERO,
                    0L,
                    0L,
                    0L);
        }

        public Money totalNetSales() {
            return posNetSales.minus(posReturnsNet).plus(orderGoodsNetSales);
        }

        public Money totalCogs() {
            return posGrossCogs.minus(posReturnCogs).plus(orderCogs);
        }

        public CashMovements cashMovements() {
            return new CashMovements(
                    posPayments,
                    verifiedOnlinePayments,
                    courierSettlementsReceived,
                    posRefunds,
                    onlineRefundPayouts);
        }
    }

    /** Daily aggregated fact bucket for trend charts. */
    public record DailyTrendFact(
            LocalDate date,
            Money netSales,
            Money deliveryIncome,
            Money cogs,
            Money shrinkage,
            Money courierFees) {}

    public Map<UUID, LocationFacts> fetchLocationFacts(
            PeriodRange range, Collection<UUID> locationIds) {
        Map<UUID, MutableLocFacts> acc = new LinkedHashMap<>();
        if (locationIds == null || locationIds.isEmpty()) {
            return Map.of();
        }
        for (UUID id : locationIds) {
            acc.put(id, new MutableLocFacts(id));
        }

        MapSqlParameterSource params = rangeParams(range, locationIds);

        // 1. POS Sales header (net sales ex-tax & count) + sale_payments cash
        jdbc.query(
                """
                SELECT s.location_id,
                       COUNT(*)::bigint AS sales_count,
                       COALESCE(SUM(s.total - s.tax_total), 0) AS pos_net_sales,
                       COALESCE(SUM(s.total), 0) AS pos_payments
                FROM sales s
                WHERE s.location_id IN (:locationIds)
                  AND s.created_at >= :startTs
                  AND s.created_at < :endTs
                GROUP BY s.location_id
                """,
                params,
                rs -> {
                    MutableLocFacts f = acc.get(rs.getObject("location_id", UUID.class));
                    if (f != null) {
                        f.posSalesCount = rs.getLong("sales_count");
                        f.posNetSales = Money.of(rs.getBigDecimal("pos_net_sales"));
                        f.posPayments = Money.of(rs.getBigDecimal("pos_payments"));
                    }
                });

        // 2. POS Gross COGS (grouped from sale_lines)
        jdbc.query(
                """
                SELECT s.location_id,
                       COALESCE(SUM(sl.quantity * COALESCE(sl.unit_cost_snapshot, 0)), 0) AS pos_cogs
                FROM sale_lines sl
                JOIN sales s ON s.id = sl.sale_id
                WHERE s.location_id IN (:locationIds)
                  AND s.created_at >= :startTs
                  AND s.created_at < :endTs
                GROUP BY s.location_id
                """,
                params,
                rs -> {
                    MutableLocFacts f = acc.get(rs.getObject("location_id", UUID.class));
                    if (f != null) {
                        f.posGrossCogs = Money.of(rs.getBigDecimal("pos_cogs"));
                    }
                });

        // 3. POS Returns (ex-tax net deduction, COGS reversal, and cash refund payout)
        jdbc.query(
                """
                SELECT sr.location_id,
                       COALESCE(SUM(sr.refund_amount), 0) AS pos_refunds
                FROM sale_returns sr
                WHERE sr.location_id IN (:locationIds)
                  AND sr.created_at >= :startTs
                  AND sr.created_at < :endTs
                GROUP BY sr.location_id
                """,
                params,
                rs -> {
                    MutableLocFacts f = acc.get(rs.getObject("location_id", UUID.class));
                    if (f != null) {
                        f.posRefunds = Money.of(rs.getBigDecimal("pos_refunds"));
                    }
                });

        jdbc.query(
                """
                SELECT sr.location_id,
                       COALESCE(SUM(ROUND(
                           CASE WHEN sl.line_total > 0
                                THEN srl.refund_amount * (sl.line_total - sl.tax_amount) / sl.line_total
                                ELSE srl.refund_amount
                           END, 2)), 0) AS return_net_sales,
                       COALESCE(SUM(srl.quantity * COALESCE(sl.unit_cost_snapshot, 0)), 0) AS return_cogs
                FROM sale_return_lines srl
                JOIN sale_returns sr ON sr.id = srl.sale_return_id
                JOIN sale_lines sl ON sl.id = srl.sale_line_id
                WHERE sr.location_id IN (:locationIds)
                  AND sr.created_at >= :startTs
                  AND sr.created_at < :endTs
                GROUP BY sr.location_id
                """,
                params,
                rs -> {
                    MutableLocFacts f = acc.get(rs.getObject("location_id", UUID.class));
                    if (f != null) {
                        f.posReturnsNet = Money.of(rs.getBigDecimal("return_net_sales"));
                        f.posReturnCogs = Money.of(rs.getBigDecimal("return_cogs"));
                    }
                });

        // 4. Online & Manual Orders recognized at first SHIPPED timestamp (handles partial delivery
        // & refused/returned)
        jdbc.query(
                """
                WITH first_ship AS (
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
                per_order AS (
                    SELECT o.id,
                           COALESCE(o.fulfillment_location_id, o.location_id) AS loc_id,
                           o.status,
                           o.subtotal,
                           o.discount_total,
                           o.shipping_fee,
                           COALESCE(SUM(
                               CASE WHEN o.status IN ('REFUSED', 'RETURNED') THEN 0
                                    ELSE ROUND(
                                        ol.line_total * GREATEST(0, ol.quantity - COALESCE(pbl.returned_qty, 0))::numeric
                                        / ol.quantity, 2)
                               END
                           ), 0) AS delivered_subtotal,
                           COALESCE(SUM(
                               CASE WHEN o.status IN ('REFUSED', 'RETURNED') THEN 0
                                    ELSE GREATEST(0, ol.quantity - COALESCE(pbl.returned_qty, 0))
                                         * COALESCE(
                                             ol.unit_cost_snapshot,
                                             (SELECT vch.value FROM variant_cost_history vch
                                              WHERE vch.variant_id = ol.variant_id
                                                AND vch.effective_from <= fs.shipped_at
                                              ORDER BY vch.effective_from DESC, vch.created_at DESC
                                              LIMIT 1),
                                             0)
                               END
                           ), 0) AS order_cogs
                    FROM orders o
                    JOIN first_ship fs ON fs.order_id = o.id
                    JOIN order_lines ol ON ol.order_id = o.id
                    LEFT JOIN partial_by_line pbl ON pbl.order_id = o.id AND pbl.order_line_id = ol.id
                    WHERE COALESCE(o.fulfillment_location_id, o.location_id) IN (:locationIds)
                      AND fs.shipped_at >= :startTs
                      AND fs.shipped_at < :endTs
                    GROUP BY o.id, COALESCE(o.fulfillment_location_id, o.location_id),
                             o.status, o.subtotal, o.discount_total, o.shipping_fee
                )
                SELECT loc_id,
                       COUNT(*) FILTER (WHERE status IN ('SHIPPED', 'DELIVERED') AND delivered_subtotal > 0)::bigint AS shipped_count,
                       COUNT(*) FILTER (WHERE status IN ('REFUSED', 'RETURNED'))::bigint AS refused_count,
                       COALESCE(SUM(
                           CASE WHEN status IN ('REFUSED', 'RETURNED') OR delivered_subtotal <= 0 THEN 0
                                ELSE GREATEST(0, delivered_subtotal -
                                     CASE WHEN subtotal > 0
                                          THEN ROUND(discount_total * delivered_subtotal / subtotal, 2)
                                          ELSE 0
                                     END)
                           END
                       ), 0) AS order_goods_net,
                       COALESCE(SUM(
                           CASE WHEN status IN ('REFUSED', 'RETURNED') OR delivered_subtotal <= 0 THEN 0
                                ELSE shipping_fee
                           END
                       ), 0) AS order_delivery_income,
                       COALESCE(SUM(order_cogs), 0) AS order_cogs
                FROM per_order
                GROUP BY loc_id
                """,
                params,
                rs -> {
                    MutableLocFacts f = acc.get(rs.getObject("loc_id", UUID.class));
                    if (f != null) {
                        f.onlineOrdersShippedCount = rs.getLong("shipped_count");
                        f.onlineOrdersRefusedCount = rs.getLong("refused_count");
                        f.orderGoodsNetSales = Money.of(rs.getBigDecimal("order_goods_net"));
                        f.orderDeliveryIncome = Money.of(rs.getBigDecimal("order_delivery_income"));
                        f.orderCogs = Money.of(rs.getBigDecimal("order_cogs"));
                    }
                });

        // 5. Shrinkage (INSPECTION_WRITE_OFF, ADJUSTMENT_OUT, negative COUNT_CORRECTION)
        jdbc.query(
                """
                SELECT sm.location_id,
                       COALESCE(SUM(
                           ABS(sm.quantity_delta) * COALESCE(
                               sm.unit_cost,
                               (SELECT vch.value FROM variant_cost_history vch
                                WHERE vch.variant_id = sm.variant_id
                                  AND vch.effective_from <= sm.created_at
                                ORDER BY vch.effective_from DESC, vch.created_at DESC
                                LIMIT 1),
                               0)
                       ), 0) AS shrinkage
                FROM stock_movements sm
                WHERE sm.location_id IN (:locationIds)
                  AND sm.created_at >= :startTs
                  AND sm.created_at < :endTs
                  AND (
                      sm.movement_type IN ('INSPECTION_WRITE_OFF', 'ADJUSTMENT_OUT')
                      OR (sm.movement_type = 'COUNT_CORRECTION' AND sm.quantity_delta < 0)
                  )
                GROUP BY sm.location_id
                """,
                params,
                rs -> {
                    MutableLocFacts f = acc.get(rs.getObject("location_id", UUID.class));
                    if (f != null) {
                        f.shrinkage = Money.of(rs.getBigDecimal("shrinkage"));
                    }
                });

        // 6. Courier settlements received & fees (received_on date)
        jdbc.query(
                """
                SELECT COALESCE(o.fulfillment_location_id, o.location_id) AS loc_id,
                       COALESCE(SUM(csl.fee), 0) AS courier_fees,
                       COALESCE(SUM(csl.net), 0) AS settlements_received
                FROM courier_settlement_lines csl
                JOIN courier_settlements cs ON cs.id = csl.settlement_id
                JOIN orders o ON o.id = csl.order_id
                WHERE COALESCE(o.fulfillment_location_id, o.location_id) IN (:locationIds)
                  AND cs.received_on BETWEEN :fromDate AND :toDate
                GROUP BY COALESCE(o.fulfillment_location_id, o.location_id)
                """,
                params,
                rs -> {
                    MutableLocFacts f = acc.get(rs.getObject("loc_id", UUID.class));
                    if (f != null) {
                        f.courierFees = Money.of(rs.getBigDecimal("courier_fees"));
                        f.courierSettlementsReceived =
                                Money.of(rs.getBigDecimal("settlements_received"));
                    }
                });

        // 7. Verified online payments & online refund payouts (cash basis by decision / paid
        // timestamps)
        jdbc.query(
                """
                SELECT COALESCE(o.fulfillment_location_id, o.location_id) AS loc_id,
                       COALESCE(SUM(op.amount), 0) AS verified_paid
                FROM payment_decisions pd
                JOIN order_payments op ON op.id = pd.payment_id
                JOIN orders o ON o.id = op.order_id
                WHERE pd.decision = 'VERIFIED'
                  AND COALESCE(o.fulfillment_location_id, o.location_id) IN (:locationIds)
                  AND pd.decided_at >= :startTs
                  AND pd.decided_at < :endTs
                GROUP BY COALESCE(o.fulfillment_location_id, o.location_id)
                """,
                params,
                rs -> {
                    MutableLocFacts f = acc.get(rs.getObject("loc_id", UUID.class));
                    if (f != null) {
                        f.verifiedOnlinePayments = Money.of(rs.getBigDecimal("verified_paid"));
                    }
                });

        jdbc.query(
                """
                SELECT COALESCE(o.fulfillment_location_id, o.location_id) AS loc_id,
                       COALESCE(SUM(rr.amount), 0) AS refund_payouts
                FROM refund_events re
                JOIN refund_requests rr ON rr.id = re.refund_id
                JOIN orders o ON o.id = rr.order_id
                WHERE re.event_type = 'PAID'
                  AND COALESCE(o.fulfillment_location_id, o.location_id) IN (:locationIds)
                  AND re.created_at >= :startTs
                  AND re.created_at < :endTs
                GROUP BY COALESCE(o.fulfillment_location_id, o.location_id)
                """,
                params,
                rs -> {
                    MutableLocFacts f = acc.get(rs.getObject("loc_id", UUID.class));
                    if (f != null) {
                        f.onlineRefundPayouts = Money.of(rs.getBigDecimal("refund_payouts"));
                    }
                });

        Map<UUID, LocationFacts> out = new LinkedHashMap<>();
        acc.forEach((id, m) -> out.put(id, m.toImmutable()));
        return out;
    }

    /** Daily Asia/Dhaka revenue, COGS, shrinkage, and courier fees across a set of locations. */
    public Map<LocalDate, DailyTrendFact> fetchDailyTrendFacts(
            PeriodRange range, Collection<UUID> locationIds) {
        if (locationIds == null || locationIds.isEmpty()) {
            return Map.of();
        }
        Map<LocalDate, MutableDaily> byDay = new HashMap<>();
        MapSqlParameterSource params = rangeParams(range, locationIds);

        // POS Sales revenue + COGS per Dhaka date
        jdbc.query(
                """
                SELECT (s.created_at AT TIME ZONE 'Asia/Dhaka')::date AS biz_date,
                       COALESCE(SUM(sl.line_total - sl.tax_amount), 0) AS net_sales,
                       COALESCE(SUM(sl.quantity * COALESCE(sl.unit_cost_snapshot, 0)), 0) AS cogs
                FROM sale_lines sl
                JOIN sales s ON s.id = sl.sale_id
                WHERE s.location_id IN (:locationIds)
                  AND s.created_at >= :startTs
                  AND s.created_at < :endTs
                GROUP BY (s.created_at AT TIME ZONE 'Asia/Dhaka')::date
                """,
                params,
                rs -> {
                    LocalDate day = rs.getDate("biz_date").toLocalDate();
                    MutableDaily d = byDay.computeIfAbsent(day, MutableDaily::new);
                    d.netSales = d.netSales.plus(Money.of(rs.getBigDecimal("net_sales")));
                    d.cogs = d.cogs.plus(Money.of(rs.getBigDecimal("cogs")));
                });

        // POS Returns per Dhaka date
        jdbc.query(
                """
                SELECT (sr.created_at AT TIME ZONE 'Asia/Dhaka')::date AS biz_date,
                       COALESCE(SUM(ROUND(
                           CASE WHEN sl.line_total > 0
                                THEN srl.refund_amount * (sl.line_total - sl.tax_amount) / sl.line_total
                                ELSE srl.refund_amount
                           END, 2)), 0) AS return_net,
                       COALESCE(SUM(srl.quantity * COALESCE(sl.unit_cost_snapshot, 0)), 0) AS return_cogs
                FROM sale_return_lines srl
                JOIN sale_returns sr ON sr.id = srl.sale_return_id
                JOIN sale_lines sl ON sl.id = srl.sale_line_id
                WHERE sr.location_id IN (:locationIds)
                  AND sr.created_at >= :startTs
                  AND sr.created_at < :endTs
                GROUP BY (sr.created_at AT TIME ZONE 'Asia/Dhaka')::date
                """,
                params,
                rs -> {
                    LocalDate day = rs.getDate("biz_date").toLocalDate();
                    MutableDaily d = byDay.computeIfAbsent(day, MutableDaily::new);
                    d.netSales = d.netSales.minus(Money.of(rs.getBigDecimal("return_net")));
                    d.cogs = d.cogs.minus(Money.of(rs.getBigDecimal("return_cogs")));
                });

        // Online / Manual orders recognized on first SHIPPED Dhaka date
        jdbc.query(
                """
                WITH first_ship AS (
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
                per_order AS (
                    SELECT o.id,
                           (fs.shipped_at AT TIME ZONE 'Asia/Dhaka')::date AS biz_date,
                           o.status,
                           o.subtotal,
                           o.discount_total,
                           o.shipping_fee,
                           COALESCE(SUM(
                               CASE WHEN o.status IN ('REFUSED', 'RETURNED') THEN 0
                                    ELSE ROUND(
                                        ol.line_total * GREATEST(0, ol.quantity - COALESCE(pbl.returned_qty, 0))::numeric
                                        / ol.quantity, 2)
                               END
                           ), 0) AS delivered_subtotal,
                           COALESCE(SUM(
                               CASE WHEN o.status IN ('REFUSED', 'RETURNED') THEN 0
                                    ELSE GREATEST(0, ol.quantity - COALESCE(pbl.returned_qty, 0))
                                         * COALESCE(
                                             ol.unit_cost_snapshot,
                                             (SELECT vch.value FROM variant_cost_history vch
                                              WHERE vch.variant_id = ol.variant_id
                                                AND vch.effective_from <= fs.shipped_at
                                              ORDER BY vch.effective_from DESC, vch.created_at DESC
                                              LIMIT 1),
                                             0)
                               END
                           ), 0) AS order_cogs
                    FROM orders o
                    JOIN first_ship fs ON fs.order_id = o.id
                    JOIN order_lines ol ON ol.order_id = o.id
                    LEFT JOIN partial_by_line pbl ON pbl.order_id = o.id AND pbl.order_line_id = ol.id
                    WHERE COALESCE(o.fulfillment_location_id, o.location_id) IN (:locationIds)
                      AND fs.shipped_at >= :startTs
                      AND fs.shipped_at < :endTs
                    GROUP BY o.id, (fs.shipped_at AT TIME ZONE 'Asia/Dhaka')::date,
                             o.status, o.subtotal, o.discount_total, o.shipping_fee
                )
                SELECT biz_date,
                       COALESCE(SUM(
                           CASE WHEN status IN ('REFUSED', 'RETURNED') OR delivered_subtotal <= 0 THEN 0
                                ELSE GREATEST(0, delivered_subtotal -
                                     CASE WHEN subtotal > 0
                                          THEN ROUND(discount_total * delivered_subtotal / subtotal, 2)
                                          ELSE 0
                                     END)
                           END
                       ), 0) AS net_sales,
                       COALESCE(SUM(
                           CASE WHEN status IN ('REFUSED', 'RETURNED') OR delivered_subtotal <= 0 THEN 0
                                ELSE shipping_fee
                           END
                       ), 0) AS delivery_income,
                       COALESCE(SUM(order_cogs), 0) AS order_cogs
                FROM per_order
                GROUP BY biz_date
                """,
                params,
                rs -> {
                    LocalDate day = rs.getDate("biz_date").toLocalDate();
                    MutableDaily d = byDay.computeIfAbsent(day, MutableDaily::new);
                    d.netSales = d.netSales.plus(Money.of(rs.getBigDecimal("net_sales")));
                    d.deliveryIncome =
                            d.deliveryIncome.plus(Money.of(rs.getBigDecimal("delivery_income")));
                    d.cogs = d.cogs.plus(Money.of(rs.getBigDecimal("order_cogs")));
                });

        // Shrinkage per Dhaka date
        jdbc.query(
                """
                SELECT (sm.created_at AT TIME ZONE 'Asia/Dhaka')::date AS biz_date,
                       COALESCE(SUM(
                           ABS(sm.quantity_delta) * COALESCE(
                               sm.unit_cost,
                               (SELECT vch.value FROM variant_cost_history vch
                                WHERE vch.variant_id = sm.variant_id
                                  AND vch.effective_from <= sm.created_at
                                ORDER BY vch.effective_from DESC, vch.created_at DESC
                                LIMIT 1),
                               0)
                       ), 0) AS shrinkage
                FROM stock_movements sm
                WHERE sm.location_id IN (:locationIds)
                  AND sm.created_at >= :startTs
                  AND sm.created_at < :endTs
                  AND (
                      sm.movement_type IN ('INSPECTION_WRITE_OFF', 'ADJUSTMENT_OUT')
                      OR (sm.movement_type = 'COUNT_CORRECTION' AND sm.quantity_delta < 0)
                  )
                GROUP BY (sm.created_at AT TIME ZONE 'Asia/Dhaka')::date
                """,
                params,
                rs -> {
                    LocalDate day = rs.getDate("biz_date").toLocalDate();
                    MutableDaily d = byDay.computeIfAbsent(day, MutableDaily::new);
                    d.shrinkage = d.shrinkage.plus(Money.of(rs.getBigDecimal("shrinkage")));
                });

        // Courier fees per received_on date
        jdbc.query(
                """
                SELECT cs.received_on AS biz_date,
                       COALESCE(SUM(csl.fee), 0) AS courier_fees
                FROM courier_settlement_lines csl
                JOIN courier_settlements cs ON cs.id = csl.settlement_id
                JOIN orders o ON o.id = csl.order_id
                WHERE COALESCE(o.fulfillment_location_id, o.location_id) IN (:locationIds)
                  AND cs.received_on BETWEEN :fromDate AND :toDate
                GROUP BY cs.received_on
                """,
                params,
                rs -> {
                    LocalDate day = rs.getDate("biz_date").toLocalDate();
                    MutableDaily d = byDay.computeIfAbsent(day, MutableDaily::new);
                    d.courierFees = d.courierFees.plus(Money.of(rs.getBigDecimal("courier_fees")));
                });

        Map<LocalDate, DailyTrendFact> result = new HashMap<>();
        byDay.forEach((day, m) -> result.put(day, m.toImmutable()));
        return result;
    }

    /** Monthly net sales ex-tax per location across a set of months for BY_SALES allocation. */
    public Map<UUID, Money> fetchMonthlyNetSalesForAllLocations(
            LocalDate firstDay, LocalDate lastDay, Collection<UUID> locationIds) {
        if (locationIds == null || locationIds.isEmpty()) {
            return Map.of();
        }
        PeriodRange monthRange = new PeriodRange(firstDay, lastDay);
        Map<UUID, LocationFacts> facts = fetchLocationFacts(monthRange, locationIds);
        Map<UUID, Money> sales = new LinkedHashMap<>();
        facts.forEach(
                (id, f) -> {
                    Money net = f.totalNetSales();
                    sales.put(id, net.isNegative() ? Money.ZERO : net);
                });
        return sales;
    }

    private static MapSqlParameterSource rangeParams(
            PeriodRange range, Collection<UUID> locationIds) {
        return new MapSqlParameterSource()
                .addValue("locationIds", new ArrayList<>(locationIds))
                .addValue("startTs", Timestamp.from(range.startInstant()))
                .addValue("endTs", Timestamp.from(range.endExclusiveInstant()))
                .addValue("fromDate", Date.valueOf(range.from()))
                .addValue("toDate", Date.valueOf(range.to()));
    }

    private static final class MutableLocFacts {
        final UUID locationId;
        Money posNetSales = Money.ZERO;
        Money posReturnsNet = Money.ZERO;
        Money posGrossCogs = Money.ZERO;
        Money posReturnCogs = Money.ZERO;
        Money orderGoodsNetSales = Money.ZERO;
        Money orderDeliveryIncome = Money.ZERO;
        Money orderCogs = Money.ZERO;
        Money shrinkage = Money.ZERO;
        Money courierFees = Money.ZERO;
        Money posPayments = Money.ZERO;
        Money verifiedOnlinePayments = Money.ZERO;
        Money courierSettlementsReceived = Money.ZERO;
        Money posRefunds = Money.ZERO;
        Money onlineRefundPayouts = Money.ZERO;
        long posSalesCount = 0;
        long onlineOrdersShippedCount = 0;
        long onlineOrdersRefusedCount = 0;

        MutableLocFacts(UUID locationId) {
            this.locationId = locationId;
        }

        LocationFacts toImmutable() {
            return new LocationFacts(
                    locationId,
                    posNetSales,
                    posReturnsNet,
                    posGrossCogs,
                    posReturnCogs,
                    orderGoodsNetSales,
                    orderDeliveryIncome,
                    orderCogs,
                    shrinkage,
                    courierFees,
                    posPayments,
                    verifiedOnlinePayments,
                    courierSettlementsReceived,
                    posRefunds,
                    onlineRefundPayouts,
                    posSalesCount,
                    onlineOrdersShippedCount,
                    onlineOrdersRefusedCount);
        }
    }

    private static final class MutableDaily {
        final LocalDate date;
        Money netSales = Money.ZERO;
        Money deliveryIncome = Money.ZERO;
        Money cogs = Money.ZERO;
        Money shrinkage = Money.ZERO;
        Money courierFees = Money.ZERO;

        MutableDaily(LocalDate date) {
            this.date = date;
        }

        DailyTrendFact toImmutable() {
            return new DailyTrendFact(date, netSales, deliveryIncome, cogs, shrinkage, courierFees);
        }
    }
}
