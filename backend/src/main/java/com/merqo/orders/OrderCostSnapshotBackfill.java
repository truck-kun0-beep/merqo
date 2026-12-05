package com.merqo.orders;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.merqo.catalog.VariantCostHistoryRepository;
import com.merqo.orders.domain.OrderStatus;

/**
 * Idempotent startup backfill populating {@code order_lines.unit_cost_snapshot} for orders that
 * were already {@code SHIPPED}, {@code DELIVERED}, {@code REFUSED}, or {@code RETURNED} prior to
 * Phase 8 using each variant's cost history as of the order's ship timestamp.
 */
@Component
@Order(200)
public class OrderCostSnapshotBackfill implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(OrderCostSnapshotBackfill.class);

    private static final Set<OrderStatus> POST_SHIP_STATUSES =
            Set.of(
                    OrderStatus.SHIPPED,
                    OrderStatus.DELIVERED,
                    OrderStatus.REFUSED,
                    OrderStatus.RETURNED);

    private final OrderLineRepository orderLineRepository;
    private final OrderRepository orderRepository;
    private final OrderStatusHistoryRepository statusHistoryRepository;
    private final VariantCostHistoryRepository costHistoryRepository;

    public OrderCostSnapshotBackfill(
            OrderLineRepository orderLineRepository,
            OrderRepository orderRepository,
            OrderStatusHistoryRepository statusHistoryRepository,
            VariantCostHistoryRepository costHistoryRepository) {
        this.orderLineRepository = orderLineRepository;
        this.orderRepository = orderRepository;
        this.statusHistoryRepository = statusHistoryRepository;
        this.costHistoryRepository = costHistoryRepository;
    }

    @Override
    public void run(ApplicationArguments args) {
        int updated = backfillMissingSnapshots();
        if (updated > 0) {
            log.info(
                    "Backfilled unit_cost_snapshot on {} shipped/delivered order line(s).",
                    updated);
        }
    }

    /**
     * Populates missing {@code unit_cost_snapshot} values on post-shipped order lines using the
     * variant cost as of the order's {@code SHIPPED} history timestamp. Idempotent: lines already
     * having a snapshot are never modified, and running twice produces 0 updates the second time.
     *
     * @return count of order lines updated
     */
    @Transactional
    public int backfillMissingSnapshots() {
        List<OrderLine> missing =
                orderLineRepository.findMissingCostSnapshotLines(POST_SHIP_STATUSES);
        if (missing.isEmpty()) {
            return 0;
        }

        Collection<UUID> orderIds =
                missing.stream().map(OrderLine::getOrderId).collect(Collectors.toSet());

        Map<UUID, Instant> shippedAtByOrder = new HashMap<>();
        for (OrderStatusHistory h :
                statusHistoryRepository.findByOrderIdInAndToStatusOrderByCreatedAtAsc(
                        orderIds, OrderStatus.SHIPPED)) {
            shippedAtByOrder.putIfAbsent(h.getOrderId(), h.getCreatedAt());
        }

        // Fall back cleanly if legacy test data recorded final status without an explicit SHIPPED
        // row.
        Map<UUID, com.merqo.orders.Order> ordersById = new HashMap<>();
        for (com.merqo.orders.Order order : orderRepository.findAllById(orderIds)) {
            ordersById.put(order.getId(), order);
        }

        int updated = 0;
        for (OrderLine line : missing) {
            Instant shipAt = shippedAtByOrder.get(line.getOrderId());
            if (shipAt == null) {
                com.merqo.orders.Order order = ordersById.get(line.getOrderId());
                if (order == null) {
                    continue;
                }
                shipAt = order.getClosedAt() != null ? order.getClosedAt() : order.getCreatedAt();
            }
            BigDecimal cost =
                    costHistoryRepository.findCostAsOf(line.getVariantId(), shipAt).orElse(null);
            if (cost != null) {
                line.setUnitCostSnapshot(cost);
                updated++;
            }
        }
        if (updated > 0) {
            orderLineRepository.saveAll(missing);
        }
        return updated;
    }
}
