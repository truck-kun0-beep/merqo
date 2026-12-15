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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.merqo.catalog.VariantCostHistoryRepository;
import com.merqo.orders.domain.OrderStatus;
import com.merqo.tenancy.Business;
import com.merqo.tenancy.BusinessRepository;
import com.merqo.tenancy.TenantContext;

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
    private final BusinessRepository businessRepository;
    private final TransactionTemplate transactionTemplate;

    public OrderCostSnapshotBackfill(
            OrderLineRepository orderLineRepository,
            OrderRepository orderRepository,
            OrderStatusHistoryRepository statusHistoryRepository,
            VariantCostHistoryRepository costHistoryRepository,
            BusinessRepository businessRepository,
            PlatformTransactionManager transactionManager) {
        this.orderLineRepository = orderLineRepository;
        this.orderRepository = orderRepository;
        this.statusHistoryRepository = statusHistoryRepository;
        this.costHistoryRepository = costHistoryRepository;
        this.businessRepository = businessRepository;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    @Override
    public void run(ApplicationArguments args) {
        int totalUpdated = 0;
        for (Business business :
                businessRepository.findByStatusOrderByCreatedAtAsc(Business.Status.ACTIVE)) {
            totalUpdated += backfillForBusiness(business.getId());
        }
        if (totalUpdated > 0) {
            log.info(
                    "Backfilled unit_cost_snapshot on {} shipped/delivered order line(s).",
                    totalUpdated);
        }
    }

    /** Runs backfill strictly within the given active business, clearing context afterwards. */
    public int backfillForBusiness(UUID businessId) {
        if (businessId == null) {
            return 0;
        }
        Business business = businessRepository.findById(businessId).orElse(null);
        if (business == null || business.getStatus() != Business.Status.ACTIVE) {
            return 0;
        }
        return TenantContext.callWith(businessId, this::backfillMissingSnapshots);
    }

    /**
     * Populates missing {@code unit_cost_snapshot} values on post-shipped order lines for the
     * active {@link TenantContext}. Fails closed (does nothing and returns {@code 0}) when no
     * tenant is bound. Idempotent.
     *
     * @return count of order lines updated
     */
    public int backfillMissingSnapshots() {
        if (TenantContext.get() == null) {
            return 0;
        }
        Integer count = transactionTemplate.execute(status -> doBackfillMissingSnapshots());
        return count != null ? count : 0;
    }

    private int doBackfillMissingSnapshots() {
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
