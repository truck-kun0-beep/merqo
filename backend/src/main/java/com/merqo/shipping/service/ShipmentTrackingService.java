package com.merqo.shipping.service;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import jakarta.servlet.http.HttpServletRequest;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.merqo.access.AccessContext;
import com.merqo.access.Permission;
import com.merqo.audit.AuditAction;
import com.merqo.audit.AuditEvent;
import com.merqo.audit.AuditService;
import com.merqo.catalog.VariantCostHistoryRepository;
import com.merqo.common.error.ErrorCodes;
import com.merqo.common.error.NotFoundException;
import com.merqo.common.error.ValidationException;
import com.merqo.common.money.Money;
import com.merqo.common.time.BusinessTime;
import com.merqo.inventory.InventoryCommand;
import com.merqo.inventory.InventoryService;
import com.merqo.inventory.domain.MovementType;
import com.merqo.orders.Order;
import com.merqo.orders.OrderLine;
import com.merqo.orders.OrderLineRepository;
import com.merqo.orders.OrderRepository;
import com.merqo.orders.OrderStatusHistory;
import com.merqo.orders.OrderStatusHistoryRepository;
import com.merqo.orders.domain.OrderStatus;
import com.merqo.orders.domain.OrderTransitions;
import com.merqo.payments.CodCollection;
import com.merqo.payments.CodCollectionRepository;
import com.merqo.payments.OrderPaymentPositionService;
import com.merqo.payments.domain.CodRules;
import com.merqo.payments.domain.OrderPaymentPosition;
import com.merqo.shipping.ShippingDtos.CodSettlementSuggestionView;
import com.merqo.shipping.ShippingDtos.PartialReturnLineInput;
import com.merqo.shipping.ShippingDtos.ResolvePartialRequest;
import com.merqo.shipping.ShippingDtos.ResolvePartialView;
import com.merqo.shipping.ShippingDtos.ShipmentView;
import com.merqo.shipping.domain.Courier;
import com.merqo.shipping.domain.CourierException;
import com.merqo.shipping.domain.DeliveryCollectionPolicy;
import com.merqo.shipping.domain.DeliveryCollectionPolicy.CollectionDecision;
import com.merqo.shipping.domain.DeliveryCollectionPolicy.Flag;
import com.merqo.shipping.domain.OrderShipmentSync;
import com.merqo.shipping.domain.OrderShipmentSync.SyncDecision;
import com.merqo.shipping.domain.ShipmentStatus;
import com.merqo.shipping.domain.ShipmentStatusProgression;
import com.merqo.shipping.domain.ShipmentStatusProgression.Decision;
import com.merqo.shipping.domain.ShippingRuleException;
import com.merqo.shipping.domain.TrackingResult;
import com.merqo.shipping.persistence.Shipment;
import com.merqo.shipping.persistence.ShipmentEvent;
import com.merqo.shipping.persistence.ShipmentEventRepository;
import com.merqo.shipping.persistence.ShipmentPartialReturn;
import com.merqo.shipping.persistence.ShipmentPartialReturnRepository;
import com.merqo.shipping.persistence.ShipmentRepository;

/**
 * Single tracking, stock-fulfilment, automatic COD collection, and partial-delivery resolution path
 * shared by the poller, manual refresh, manual override, and Demo Console simulator.
 */
@Service
public class ShipmentTrackingService {

    private static final Logger log = LoggerFactory.getLogger(ShipmentTrackingService.class);
    private static final int POLL_BATCH_LIMIT = 50;
    private static final long REFRESH_COOLDOWN_SECONDS = 30L;

    private static final Set<ShipmentStatus> ALLOWED_OVERRIDE_STATUSES =
            EnumSet.of(
                    ShipmentStatus.PICKUP_PENDING,
                    ShipmentStatus.PICKED_UP,
                    ShipmentStatus.IN_TRANSIT,
                    ShipmentStatus.OUT_FOR_DELIVERY,
                    ShipmentStatus.ON_HOLD,
                    ShipmentStatus.DELIVERED,
                    ShipmentStatus.PARTIAL_DELIVERED,
                    ShipmentStatus.DELIVERY_FAILED,
                    ShipmentStatus.RETURNING,
                    ShipmentStatus.RETURNED_TO_SENDER);

    private final ShipmentRepository shipmentRepository;
    private final ShipmentEventRepository eventRepository;
    private final ShipmentPartialReturnRepository partialReturnRepository;
    private final OrderRepository orderRepository;
    private final OrderLineRepository orderLineRepository;
    private final OrderStatusHistoryRepository statusHistoryRepository;
    private final OrderPaymentPositionService paymentPositionService;
    private final CodCollectionRepository codCollectionRepository;
    private final InventoryService inventoryService;
    private final ShippingService shippingService;
    private final VariantCostHistoryRepository costHistoryRepository;
    private final AuditService auditService;
    private final Clock clock;
    private final TransactionTemplate ownTransaction;
    private final Map<UUID, Instant> lastRefreshByShipment = new ConcurrentHashMap<>();

    public ShipmentTrackingService(
            ShipmentRepository shipmentRepository,
            ShipmentEventRepository eventRepository,
            ShipmentPartialReturnRepository partialReturnRepository,
            OrderRepository orderRepository,
            OrderLineRepository orderLineRepository,
            OrderStatusHistoryRepository statusHistoryRepository,
            OrderPaymentPositionService paymentPositionService,
            CodCollectionRepository codCollectionRepository,
            InventoryService inventoryService,
            ShippingService shippingService,
            VariantCostHistoryRepository costHistoryRepository,
            AuditService auditService,
            Clock clock,
            PlatformTransactionManager transactionManager) {
        this.shipmentRepository = shipmentRepository;
        this.eventRepository = eventRepository;
        this.partialReturnRepository = partialReturnRepository;
        this.orderRepository = orderRepository;
        this.orderLineRepository = orderLineRepository;
        this.statusHistoryRepository = statusHistoryRepository;
        this.paymentPositionService = paymentPositionService;
        this.codCollectionRepository = codCollectionRepository;
        this.inventoryService = inventoryService;
        this.shippingService = shippingService;
        this.costHistoryRepository = costHistoryRepository;
        this.auditService = auditService;
        this.clock = clock;
        this.ownTransaction = new TransactionTemplate(transactionManager);
        this.ownTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /**
     * Applies a courier or manual status change through one locked, idempotent path.
     *
     * <p>Locks the shipment row then the order row, consults {@link ShipmentStatusProgression},
     * writes the event when status or raw status changed, runs {@link OrderShipmentSync}, fulfils
     * warehouse stock at {@code SHIPPED}, and records at most one automatic COD collection at
     * {@code DELIVERED}.
     */
    @Transactional
    public ShipmentView applyStatus(
            UUID shipmentId,
            ShipmentStatus incomingStatus,
            String rawStatus,
            ShipmentEvent.Source source,
            UUID actorId,
            String actorUsername,
            Instant occurredAt,
            BigDecimal reportedCollected,
            BigDecimal deliveryCharge,
            String reason,
            String note,
            HttpServletRequest httpRequest) {
        Shipment shipment =
                shipmentRepository
                        .findByIdForUpdate(shipmentId)
                        .orElseThrow(() -> new NotFoundException("Shipment not found."));
        Order order =
                orderRepository
                        .findByIdForUpdate(shipment.getOrderId())
                        .orElseThrow(() -> new NotFoundException("Order not found."));

        ShipmentEvent latest =
                eventRepository.findFirstByShipmentIdOrderByRecordedAtDesc(shipment.getId());
        ShipmentStatus currentStatus = latest == null ? null : latest.getStatus();
        String currentRaw = latest == null ? null : latest.getRawStatus();

        Decision decision = ShipmentStatusProgression.decide(currentStatus, incomingStatus);
        if (decision == Decision.IGNORE) {
            return toShipmentView(shipment, currentStatus, currentRaw);
        }
        if (decision == Decision.REJECT) {
            if (source == ShipmentEvent.Source.MANUAL) {
                throw new ShippingRuleException(
                        ErrorCodes.STATUS_NOT_ALLOWED,
                        409,
                        "Status " + incomingStatus + " cannot follow " + currentStatus + ".");
            }
            log.warn(
                    "Ignored regressive courier status shipmentId={} current={} incoming={}",
                    shipment.getId(),
                    currentStatus,
                    incomingStatus);
            return toShipmentView(shipment, currentStatus, currentRaw);
        }

        if (latest != null
                && latest.getStatus() == incomingStatus
                && Objects.equals(latest.getRawStatus(), rawStatus)) {
            return toShipmentView(shipment, currentStatus, currentRaw);
        }

        Instant now = Instant.now(clock);
        Instant effectiveOccurredAt = occurredAt != null ? occurredAt : now;

        // If a parcel jumps straight from BOOKED/READY_TO_SHIP to DELIVERED or REFUSED without an
        // intermediate PICKED_UP event, step through SHIPPED first so warehouse reservations are
        // always fulfilled cleanly once.
        if (order.getStatus() == OrderStatus.READY_TO_SHIP
                && (incomingStatus == ShipmentStatus.DELIVERED
                        || incomingStatus == ShipmentStatus.PARTIAL_DELIVERED
                        || incomingStatus == ShipmentStatus.DELIVERY_FAILED
                        || incomingStatus == ShipmentStatus.RETURNING)) {
            transitionOrderToShipped(
                    order,
                    actorId,
                    actorUsername,
                    "COURIER_STATUS_" + incomingStatus.name(),
                    now,
                    httpRequest);
        }

        SyncDecision sync = OrderShipmentSync.decide(order.getStatus(), incomingStatus);
        CollectionDecision codDecision = null;
        if (sync.targetOrderStatus() == OrderStatus.DELIVERED) {
            OrderPaymentPosition position = paymentPositionService.computePosition(order);
            Money reportedMoney = reportedCollected == null ? null : Money.of(reportedCollected);
            codDecision =
                    DeliveryCollectionPolicy.decide(
                            position.codExpected(),
                            position.codCollected(),
                            Money.of(shipment.getCodAmount()),
                            reportedMoney);
        }

        boolean hasMismatch = codDecision != null && codDecision.hasFlag(Flag.COLLECTED_MISMATCH);
        boolean needsReview =
                sync.needsReview() || incomingStatus == ShipmentStatus.UNKNOWN || hasMismatch;
        String eventReason = trimToNull(reason);
        if (hasMismatch && eventReason == null) {
            eventReason = "COLLECTED_MISMATCH";
        }
        String eventNote = trimToNull(note);
        if (eventReason != null && eventReason.length() > 40) {
            if (eventNote == null) {
                eventNote = eventReason;
            }
            eventReason = eventReason.substring(0, 40);
        }

        eventRepository.save(
                new ShipmentEvent(
                        UUID.randomUUID(),
                        shipment.getId(),
                        incomingStatus,
                        trimToNull(rawStatus),
                        source,
                        actorId,
                        effectiveOccurredAt,
                        now,
                        reportedCollected,
                        deliveryCharge,
                        eventReason,
                        eventNote,
                        needsReview,
                        null));

        if (sync.changesOrderStatus()) {
            OrderStatus next = sync.targetOrderStatus();
            if (next == OrderStatus.SHIPPED) {
                transitionOrderToShipped(
                        order,
                        actorId,
                        actorUsername,
                        "SHIPMENT_" + incomingStatus.name(),
                        now,
                        httpRequest);
            } else if (next == OrderStatus.DELIVERED) {
                transitionOrderToDelivered(
                        order, shipment, codDecision, actorId, actorUsername, now, httpRequest);
            } else if (next == OrderStatus.REFUSED) {
                transitionOrderToRefused(
                        order,
                        actorId,
                        actorUsername,
                        "SHIPMENT_" + incomingStatus.name(),
                        now,
                        httpRequest);
            }
        }

        return toShipmentView(shipment, incomingStatus, rawStatus);
    }

    /**
     * Fetches the latest status from the courier (outside any DB transaction, rate-limited to once
     * every 30 seconds per shipment) and applies it through {@link #applyStatus}.
     */
    public ShipmentView refreshShipment(
            AccessContext context, UUID shipmentId, HttpServletRequest httpRequest) {
        ShipmentSnapshot snap =
                ownTransaction.execute(
                        status -> {
                            Shipment shipment =
                                    shipmentRepository
                                            .findById(shipmentId)
                                            .orElseThrow(
                                                    () ->
                                                            new NotFoundException(
                                                                    "Shipment not found."));
                            Order order =
                                    orderRepository
                                            .findById(shipment.getOrderId())
                                            .orElseThrow(
                                                    () ->
                                                            new NotFoundException(
                                                                    "Order not found."));
                            requireLocation(
                                    context, order.getLocationId(), Permission.SHIPMENT_UPDATE);
                            return new ShipmentSnapshot(
                                    shipment.getId(),
                                    shipment.getCourier(),
                                    shipment.getConsignmentId());
                        });

        Instant now = Instant.now(clock);
        Instant previous = lastRefreshByShipment.get(snap.shipmentId());
        if (previous != null && previous.plusSeconds(REFRESH_COOLDOWN_SECONDS).isAfter(now)) {
            throw new ShippingRuleException(
                    ErrorCodes.REFRESH_TOO_SOON,
                    429,
                    "This shipment was refreshed recently. Please wait 30 seconds.");
        }
        lastRefreshByShipment.put(snap.shipmentId(), now);

        TrackingResult result =
                shippingService.provider(snap.courier()).track(snap.consignmentId());
        return ownTransaction.execute(
                status ->
                        applyStatus(
                                snap.shipmentId(),
                                result.status(),
                                result.rawStatus(),
                                ShipmentEvent.Source.COURIER_REFRESH,
                                context.getUserId(),
                                context.getUsername(),
                                result.occurredAt(),
                                result.collectedAmount(),
                                result.deliveryCharge(),
                                null,
                                null,
                                httpRequest));
    }

    /** Applies an audited staff manual status override. */
    @Transactional
    public ShipmentView overrideStatus(
            AccessContext context,
            UUID shipmentId,
            ShipmentStatus targetStatus,
            String reason,
            BigDecimal collectedAmount,
            BigDecimal deliveryCharge,
            String note,
            HttpServletRequest httpRequest) {
        String cleanReason = trimToNull(reason);
        if (cleanReason == null) {
            throw new ValidationException(
                    ErrorCodes.REASON_REQUIRED,
                    "A reason is required for a manual status override.");
        }
        if (targetStatus == null || !ALLOWED_OVERRIDE_STATUSES.contains(targetStatus)) {
            throw new ShippingRuleException(
                    ErrorCodes.STATUS_NOT_ALLOWED,
                    409,
                    "Manual override to " + targetStatus + " is not allowed.");
        }

        Shipment shipment =
                shipmentRepository
                        .findByIdForUpdate(shipmentId)
                        .orElseThrow(() -> new NotFoundException("Shipment not found."));
        Order order =
                orderRepository
                        .findByIdForUpdate(shipment.getOrderId())
                        .orElseThrow(() -> new NotFoundException("Order not found."));
        requireLocation(context, order.getLocationId(), Permission.SHIPMENT_UPDATE);

        if (targetStatus == ShipmentStatus.DELIVERED) {
            OrderPaymentPosition position = paymentPositionService.computePosition(order);
            if (position.codExpected().minus(position.codCollected()).compareTo(Money.ZERO) > 0
                    && collectedAmount == null) {
                throw new ValidationException(
                        ErrorCodes.VALIDATION_FAILED,
                        "Collected COD amount is required when marking a COD shipment delivered.");
            }
        }

        ShipmentEvent latest =
                eventRepository.findFirstByShipmentIdOrderByRecordedAtDesc(shipment.getId());
        ShipmentStatus previousStatus = latest == null ? null : latest.getStatus();

        ShipmentView updated =
                applyStatus(
                        shipment.getId(),
                        targetStatus,
                        targetStatus.name(),
                        ShipmentEvent.Source.MANUAL,
                        context.getUserId(),
                        context.getUsername(),
                        Instant.now(clock),
                        collectedAmount,
                        deliveryCharge,
                        cleanReason,
                        note,
                        httpRequest);

        auditService.record(
                new AuditEvent.Builder(AuditAction.SHIPMENT_STATUS_OVERRIDDEN, "shipment")
                        .entityId(shipment.getId())
                        .locationId(order.getLocationId())
                        .actor(context.getUserId(), context.getUsername())
                        .added("orderNumber", order.getOrderNumber())
                        .added("consignmentId", shipment.getConsignmentId())
                        .added("reason", cleanReason)
                        .changed(
                                "status",
                                previousStatus == null ? null : previousStatus.name(),
                                targetStatus.name())
                        .build(),
                httpRequest);

        return updated;
    }

    /**
     * Resolves a {@code PARTIAL_DELIVERED} shipment by recording the collected COD amount and the
     * per-line quantities expected back through the return-receipt workflow.
     */
    @Transactional
    public ResolvePartialView resolvePartialDelivery(
            AccessContext context,
            UUID shipmentId,
            ResolvePartialRequest body,
            HttpServletRequest httpRequest) {
        if (body == null || body.collectedAmount() == null || body.collectedAmount().signum() < 0) {
            throw new ValidationException(
                    ErrorCodes.VALIDATION_FAILED, "Collected amount must be zero or greater.");
        }
        if (body.returnedLines() == null || body.returnedLines().isEmpty()) {
            throw new ValidationException(
                    ErrorCodes.VALIDATION_FAILED,
                    "At least one returned line quantity is required to resolve a partial delivery.");
        }

        Shipment shipment =
                shipmentRepository
                        .findByIdForUpdate(shipmentId)
                        .orElseThrow(() -> new NotFoundException("Shipment not found."));
        Order order =
                orderRepository
                        .findByIdForUpdate(shipment.getOrderId())
                        .orElseThrow(() -> new NotFoundException("Order not found."));
        requireLocation(context, order.getLocationId(), Permission.SHIPMENT_UPDATE);

        ShipmentEvent latest =
                eventRepository.findFirstByShipmentIdOrderByRecordedAtDesc(shipment.getId());
        if (latest == null || latest.getStatus() != ShipmentStatus.PARTIAL_DELIVERED) {
            throw new ShippingRuleException(
                    ErrorCodes.INVALID_TRANSITION,
                    409,
                    "Only a PARTIAL_DELIVERED shipment can be resolved.");
        }

        List<OrderLine> orderLines =
                orderLineRepository.findByOrderIdOrderByLineIndexAsc(order.getId());
        Map<UUID, OrderLine> byId = new HashMap<>();
        for (OrderLine line : orderLines) {
            byId.put(line.getId(), line);
        }

        Set<UUID> seenLines = new HashSet<>();
        int totalReturned = 0;
        List<PartialReturnLineInput> normalizedLines = new ArrayList<>();
        for (PartialReturnLineInput input : body.returnedLines()) {
            if (input.orderLineId() == null || !seenLines.add(input.orderLineId())) {
                throw new ValidationException(
                        ErrorCodes.VALIDATION_FAILED,
                        "Each returned line must appear at most once.");
            }
            OrderLine line = byId.get(input.orderLineId());
            if (line == null) {
                throw new ValidationException(
                        ErrorCodes.VALIDATION_FAILED,
                        "Returned line does not belong to this order.");
            }
            if (input.quantity() < 0) {
                throw new ValidationException(
                        ErrorCodes.VALIDATION_FAILED, "Returned quantity cannot be negative.");
            }
            if (input.quantity() > line.getQuantity()) {
                throw new ShippingRuleException(
                        ErrorCodes.RETURN_QUANTITY_EXCEEDED,
                        422,
                        "Returned quantity cannot exceed shipped quantity.");
            }
            if (input.quantity() > 0) {
                totalReturned += input.quantity();
                normalizedLines.add(input);
            }
        }
        if (totalReturned <= 0) {
            throw new ValidationException(
                    ErrorCodes.VALIDATION_FAILED,
                    "At least one unit must be marked for return on a partial delivery.");
        }

        Instant now = Instant.now(clock);
        if (order.getStatus() == OrderStatus.READY_TO_SHIP) {
            transitionOrderToShipped(
                    order,
                    context.getUserId(),
                    context.getUsername(),
                    "PARTIAL_DELIVERY_RESOLVED",
                    now,
                    httpRequest);
        }

        OrderPaymentPosition position = paymentPositionService.computePosition(order);
        CollectionDecision codDecision =
                DeliveryCollectionPolicy.decide(
                        position.codExpected(),
                        position.codCollected(),
                        Money.of(shipment.getCodAmount()),
                        Money.of(body.collectedAmount()));
        boolean mismatch = codDecision.hasFlag(Flag.COLLECTED_MISMATCH);

        eventRepository.save(
                new ShipmentEvent(
                        UUID.randomUUID(),
                        shipment.getId(),
                        ShipmentStatus.DELIVERED,
                        "Partial Delivery Resolved",
                        ShipmentEvent.Source.MANUAL,
                        context.getUserId(),
                        now,
                        now,
                        body.collectedAmount(),
                        null,
                        "PARTIAL_DELIVERY_RESOLVED",
                        trimToNull(body.note()),
                        mismatch,
                        null));

        for (PartialReturnLineInput item : normalizedLines) {
            partialReturnRepository.save(
                    new ShipmentPartialReturn(
                            UUID.randomUUID(),
                            shipment.getId(),
                            item.orderLineId(),
                            item.quantity(),
                            context.getUserId(),
                            now));
        }

        transitionOrderToDelivered(
                order,
                shipment,
                codDecision,
                context.getUserId(),
                context.getUsername(),
                now,
                httpRequest);

        auditService.record(
                new AuditEvent.Builder(AuditAction.SHIPMENT_STATUS_OVERRIDDEN, "shipment")
                        .entityId(shipment.getId())
                        .locationId(order.getLocationId())
                        .actor(context.getUserId(), context.getUsername())
                        .added("orderNumber", order.getOrderNumber())
                        .added("reason", "PARTIAL_DELIVERY_RESOLVED")
                        .added("expectedReturnQuantity", totalReturned)
                        .changed(
                                "status",
                                ShipmentStatus.PARTIAL_DELIVERED.name(),
                                ShipmentStatus.DELIVERED.name())
                        .build(),
                httpRequest);

        return new ResolvePartialView(
                toShipmentView(shipment, ShipmentStatus.DELIVERED, "Partial Delivery Resolved"),
                order.getStatus(),
                codDecision.amountToCollect().amount(),
                mismatch,
                totalReturned);
    }

    /**
     * Polls up to 50 active shipments oldest-checked-first without holding DB locks across HTTP
     * calls.
     */
    public int pollBatch() {
        List<Shipment> active = shipmentRepository.findActiveForPolling(POLL_BATCH_LIMIT);
        int processed = 0;
        for (Shipment shipment : active) {
            if (!shippingService.isConfigured(shipment.getCourier())) {
                continue;
            }
            try {
                TrackingResult result =
                        shippingService
                                .provider(shipment.getCourier())
                                .track(shipment.getConsignmentId());
                ownTransaction.executeWithoutResult(
                        status ->
                                applyStatus(
                                        shipment.getId(),
                                        result.status(),
                                        result.rawStatus(),
                                        ShipmentEvent.Source.COURIER_POLL,
                                        null,
                                        "poller",
                                        result.occurredAt(),
                                        result.collectedAmount(),
                                        result.deliveryCharge(),
                                        null,
                                        null,
                                        null));
                processed++;
            } catch (CourierException ex) {
                log.warn(
                        "Courier poll failed shipmentId={} courier={} code={}",
                        shipment.getId(),
                        shipment.getCourier(),
                        ex.getErrorCode());
            } catch (RuntimeException ex) {
                log.warn(
                        "Unexpected poll error shipmentId={} courier={}",
                        shipment.getId(),
                        shipment.getCourier());
            }
        }
        return processed;
    }

    /**
     * Suggests delivered shipments with unsettled COD balances for prefilling a courier settlement.
     */
    @Transactional(readOnly = true)
    public List<CodSettlementSuggestionView> suggestSettlements(
            AccessContext context, Courier courier) {
        context.requireGlobal(Permission.COD_SETTLEMENT_MANAGE);
        List<Shipment> delivered = shipmentRepository.findDeliveredByCourier(courier.name());
        if (delivered.isEmpty()) {
            return List.of();
        }
        Map<UUID, Order> orderCache = new HashMap<>();
        for (Order o :
                orderRepository.findAllById(
                        delivered.stream().map(Shipment::getOrderId).distinct().toList())) {
            orderCache.put(o.getId(), o);
        }
        List<CodSettlementSuggestionView> suggestions = new ArrayList<>();
        for (Shipment s : delivered) {
            Order order = orderCache.get(s.getOrderId());
            if (order == null) {
                continue;
            }
            OrderPaymentPosition pos = paymentPositionService.computePosition(order);
            if (pos.codWithCourier().compareTo(Money.ZERO) <= 0) {
                continue;
            }
            ShipmentEvent latest =
                    eventRepository.findFirstByShipmentIdOrderByRecordedAtDesc(s.getId());
            suggestions.add(
                    new CodSettlementSuggestionView(
                            order.getId(),
                            order.getOrderNumber(),
                            s.getId(),
                            s.getShipmentNumber(),
                            s.getConsignmentId(),
                            s.getCourier(),
                            pos.codCollected().amount(),
                            pos.codWithCourier().amount(),
                            latest == null ? s.getBookedAt() : latest.getOccurredAt()));
        }
        return List.copyOf(suggestions);
    }

    private void transitionOrderToShipped(
            Order order,
            UUID actorId,
            String actorUsername,
            String reason,
            Instant now,
            HttpServletRequest httpRequest) {
        OrderStatus previous = order.getStatus();
        OrderTransitions.requireTransition(previous, OrderStatus.SHIPPED);

        List<OrderLine> lines =
                new ArrayList<>(
                        orderLineRepository.findByOrderIdOrderByLineIndexAsc(order.getId()));
        lines.sort(Comparator.comparing(OrderLine::getVariantId));
        for (OrderLine line : lines) {
            if (line.getUnitCostSnapshot() == null) {
                costHistoryRepository
                        .findCostAsOf(line.getVariantId(), now)
                        .ifPresent(line::setUnitCostSnapshot);
            }
            inventoryService.fulfillReservation(
                    new InventoryCommand(
                            order.effectiveFulfillmentLocationId(),
                            line.getVariantId(),
                            -line.getQuantity(),
                            MovementType.ONLINE_SHIPMENT,
                            "ORDER",
                            order.getId(),
                            "ORDER_SHIPPED",
                            order.getOrderNumber(),
                            null,
                            actorId,
                            null));
        }
        orderLineRepository.saveAll(lines);

        order.setStatus(OrderStatus.SHIPPED);
        orderRepository.save(order);

        statusHistoryRepository.save(
                new OrderStatusHistory(
                        UUID.randomUUID(),
                        order.getId(),
                        previous,
                        OrderStatus.SHIPPED,
                        actorId,
                        actorUsername == null ? "system:poller" : "user:" + actorUsername,
                        reason,
                        null,
                        now));

        auditService.record(
                new AuditEvent.Builder(AuditAction.ORDER_SHIPPED, "order")
                        .entityId(order.getId())
                        .locationId(order.effectiveFulfillmentLocationId())
                        .actor(actorId, actorUsername == null ? "system:poller" : actorUsername)
                        .added("orderNumber", order.getOrderNumber())
                        .changed("status", previous.name(), OrderStatus.SHIPPED.name())
                        .build(),
                httpRequest);
    }

    private void transitionOrderToDelivered(
            Order order,
            Shipment shipment,
            CollectionDecision codDecision,
            UUID actorId,
            String actorUsername,
            Instant now,
            HttpServletRequest httpRequest) {
        OrderStatus previous = order.getStatus();
        OrderTransitions.requireTransition(previous, OrderStatus.DELIVERED);
        order.setStatus(OrderStatus.DELIVERED);
        order.setClosedAt(now);
        orderRepository.save(order);

        statusHistoryRepository.save(
                new OrderStatusHistory(
                        UUID.randomUUID(),
                        order.getId(),
                        previous,
                        OrderStatus.DELIVERED,
                        actorId,
                        actorUsername == null ? "system:poller" : "user:" + actorUsername,
                        "SHIPMENT_DELIVERED",
                        null,
                        now));

        auditService.record(
                new AuditEvent.Builder(AuditAction.ORDER_DELIVERED, "order")
                        .entityId(order.getId())
                        .locationId(order.getLocationId())
                        .actor(actorId, actorUsername == null ? "system:poller" : actorUsername)
                        .added("orderNumber", order.getOrderNumber())
                        .changed("status", previous.name(), OrderStatus.DELIVERED.name())
                        .build(),
                httpRequest);

        if (codDecision != null
                && codDecision.amountToCollect().compareTo(Money.ZERO) > 0
                && !codCollectionRepository.existsByShipmentIdAndSource(
                        shipment.getId(), CodCollection.Source.AUTO_DELIVERY)) {
            UUID recorder = actorId != null ? actorId : shipment.getBookedBy();
            CodCollection saved =
                    codCollectionRepository.saveAndFlush(
                            CodCollection.autoDelivery(
                                    UUID.randomUUID(),
                                    order.getId(),
                                    shipment.getId(),
                                    CodRules.Courier.valueOf(shipment.getCourier().name()),
                                    codDecision.amountToCollect().amount(),
                                    BusinessTime.toBusinessDate(now),
                                    recorder,
                                    now,
                                    "Auto-recorded on delivery of "
                                            + shipment.getShipmentNumber()));

            auditService.record(
                    new AuditEvent.Builder(AuditAction.COD_AUTO_RECORDED, "COD_COLLECTION")
                            .entityId(saved.getId())
                            .locationId(order.getLocationId())
                            .actor(
                                    recorder,
                                    actorUsername == null ? "system:poller" : actorUsername)
                            .added("orderNumber", order.getOrderNumber())
                            .added("shipmentNumber", shipment.getShipmentNumber())
                            .added("courier", shipment.getCourier().name())
                            .added("amount", codDecision.amountToCollect().amount().toPlainString())
                            .added("mismatch", codDecision.hasFlag(Flag.COLLECTED_MISMATCH))
                            .build(),
                    httpRequest);
        }
    }

    private void transitionOrderToRefused(
            Order order,
            UUID actorId,
            String actorUsername,
            String reason,
            Instant now,
            HttpServletRequest httpRequest) {
        OrderStatus previous = order.getStatus();
        OrderTransitions.requireTransition(previous, OrderStatus.REFUSED);
        order.setStatus(OrderStatus.REFUSED);
        order.setClosedAt(now);
        orderRepository.save(order);

        statusHistoryRepository.save(
                new OrderStatusHistory(
                        UUID.randomUUID(),
                        order.getId(),
                        previous,
                        OrderStatus.REFUSED,
                        actorId,
                        actorUsername == null ? "system:poller" : "user:" + actorUsername,
                        reason,
                        null,
                        now));

        auditService.record(
                new AuditEvent.Builder(AuditAction.ORDER_REFUSED, "order")
                        .entityId(order.getId())
                        .locationId(order.getLocationId())
                        .actor(actorId, actorUsername == null ? "system:poller" : actorUsername)
                        .added("orderNumber", order.getOrderNumber())
                        .changed("status", previous.name(), OrderStatus.REFUSED.name())
                        .build(),
                httpRequest);
    }

    private void requireLocation(AccessContext context, UUID locationId, Permission permission) {
        if (context.isOwner()) {
            return;
        }
        context.requireInScope(locationId);
        context.require(permission, locationId);
    }

    private static ShipmentView toShipmentView(
            Shipment shipment, ShipmentStatus status, String rawStatus) {
        return new ShipmentView(
                shipment.getId(),
                shipment.getShipmentNumber(),
                shipment.getOrderId(),
                shipment.getCourier(),
                shipment.getConsignmentId(),
                shipment.getTrackingCode(),
                shipment.getMerchantRef(),
                status,
                rawStatus,
                shipment.getSource().name(),
                shipment.getCodAmount(),
                shipment.getWeightKg(),
                shipment.getItemSummary(),
                shipment.getCityName(),
                shipment.getZoneName(),
                shipment.getAreaName(),
                shipment.getBookedAt());
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private record ShipmentSnapshot(UUID shipmentId, Courier courier, String consignmentId) {}
}
