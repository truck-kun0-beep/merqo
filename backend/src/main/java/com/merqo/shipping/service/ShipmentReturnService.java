package com.merqo.shipping.service;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.merqo.access.AccessContext;
import com.merqo.access.Permission;
import com.merqo.audit.AuditAction;
import com.merqo.audit.AuditEvent;
import com.merqo.audit.AuditService;
import com.merqo.common.error.ErrorCodes;
import com.merqo.common.error.NotFoundException;
import com.merqo.common.error.ValidationException;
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
import com.merqo.shipping.ShippingDtos.CloseReturnShortRequest;
import com.merqo.shipping.ShippingDtos.ReceiveReturnRequest;
import com.merqo.shipping.ShippingDtos.ReturnLineProgressView;
import com.merqo.shipping.ShippingDtos.ReturnLineReceiptInput;
import com.merqo.shipping.ShippingDtos.ShipmentReturnProgressView;
import com.merqo.shipping.domain.ShipmentReturnRules;
import com.merqo.shipping.domain.ShipmentReturnRules.ReturnLine;
import com.merqo.shipping.domain.ShipmentReturnRules.ReturnPosition;
import com.merqo.shipping.domain.ShipmentStatus;
import com.merqo.shipping.domain.ShipmentStatusProgression;
import com.merqo.shipping.domain.ShippingRuleException;
import com.merqo.shipping.persistence.Shipment;
import com.merqo.shipping.persistence.ShipmentEvent;
import com.merqo.shipping.persistence.ShipmentEventRepository;
import com.merqo.shipping.persistence.ShipmentPartialReturn;
import com.merqo.shipping.persistence.ShipmentPartialReturnRepository;
import com.merqo.shipping.persistence.ShipmentRepository;
import com.merqo.shipping.persistence.ShipmentReturnClosure;
import com.merqo.shipping.persistence.ShipmentReturnClosureRepository;
import com.merqo.shipping.persistence.ShipmentReturnReceipt;
import com.merqo.shipping.persistence.ShipmentReturnReceiptRepository;

/**
 * Handles return-to-origin receipts into Phase 3 inspection, short-return closures, and order
 * transition to {@code RETURNED}.
 */
@Service
public class ShipmentReturnService {

    private final ShipmentRepository shipmentRepository;
    private final ShipmentEventRepository eventRepository;
    private final ShipmentReturnReceiptRepository receiptRepository;
    private final ShipmentReturnClosureRepository closureRepository;
    private final ShipmentPartialReturnRepository partialReturnRepository;
    private final OrderRepository orderRepository;
    private final OrderLineRepository orderLineRepository;
    private final OrderStatusHistoryRepository statusHistoryRepository;
    private final InventoryService inventoryService;
    private final AuditService auditService;
    private final Clock clock;

    public ShipmentReturnService(
            ShipmentRepository shipmentRepository,
            ShipmentEventRepository eventRepository,
            ShipmentReturnReceiptRepository receiptRepository,
            ShipmentReturnClosureRepository closureRepository,
            ShipmentPartialReturnRepository partialReturnRepository,
            OrderRepository orderRepository,
            OrderLineRepository orderLineRepository,
            OrderStatusHistoryRepository statusHistoryRepository,
            InventoryService inventoryService,
            AuditService auditService,
            Clock clock) {
        this.shipmentRepository = shipmentRepository;
        this.eventRepository = eventRepository;
        this.receiptRepository = receiptRepository;
        this.closureRepository = closureRepository;
        this.partialReturnRepository = partialReturnRepository;
        this.orderRepository = orderRepository;
        this.orderLineRepository = orderLineRepository;
        this.statusHistoryRepository = statusHistoryRepository;
        this.inventoryService = inventoryService;
        this.auditService = auditService;
        this.clock = clock;
    }

    /** Receives returned units for a shipment directly into Phase 3 warehouse inspection. */
    @Transactional
    public ShipmentReturnProgressView receiveReturn(
            AccessContext context,
            UUID shipmentId,
            ReceiveReturnRequest body,
            HttpServletRequest httpRequest) {
        if (body == null || body.lines() == null || body.lines().isEmpty()) {
            throw new ValidationException(
                    ErrorCodes.VALIDATION_FAILED, "At least one return line is required.");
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

        List<ShipmentPartialReturn> partialReturns =
                partialReturnRepository.findByShipmentIdOrderByOrderLineIdAsc(shipment.getId());
        if (!isReturnEligible(order, partialReturns)) {
            throw new ShippingRuleException(
                    ErrorCodes.INVALID_TRANSITION,
                    409,
                    "Returns can only be received for refused orders or resolved partial deliveries.");
        }

        if (closureRepository.existsByShipmentId(shipment.getId())) {
            throw new ShippingRuleException(
                    ErrorCodes.INVALID_TRANSITION,
                    409,
                    "This shipment return has already been closed short.");
        }

        List<OrderLine> orderLines =
                orderLineRepository.findByOrderIdOrderByLineIndexAsc(order.getId());
        Map<UUID, OrderLine> lineById = new HashMap<>();
        for (OrderLine ol : orderLines) {
            lineById.put(ol.getId(), ol);
        }

        Map<Long, Integer> expectedByIndex =
                buildExpectedQuantities(order, orderLines, partialReturns);
        Map<Long, Integer> receivedByIndex = buildReceivedQuantities(shipment.getId(), lineById);
        ReturnPosition before =
                ShipmentReturnRules.position(expectedByIndex, receivedByIndex, false);
        Map<Long, ReturnLine> ruleLineByIndex = new HashMap<>();
        for (ReturnLine rl : before.lines()) {
            ruleLineByIndex.put(rl.orderLineId(), rl);
        }

        Set<UUID> seenLineIds = new HashSet<>();
        for (ReturnLineReceiptInput input : body.lines()) {
            if (input.orderLineId() == null || !seenLineIds.add(input.orderLineId())) {
                throw new ValidationException(
                        ErrorCodes.VALIDATION_FAILED,
                        "Each returned line must appear once with a valid orderLineId.");
            }
            OrderLine line = lineById.get(input.orderLineId());
            if (line == null) {
                ShipmentReturnRules.requireReceivable(null, input.quantity());
            }
            ReturnLine rl = ruleLineByIndex.get((long) line.getLineIndex());
            ShipmentReturnRules.requireReceivable(rl, input.quantity());
        }

        Instant now = Instant.now(clock);
        String cleanNote = trimToNull(body.note());
        int totalReceivedNow = 0;

        for (ReturnLineReceiptInput input : body.lines()) {
            OrderLine line = lineById.get(input.orderLineId());
            receiptRepository.save(
                    new ShipmentReturnReceipt(
                            UUID.randomUUID(),
                            shipment.getId(),
                            line.getId(),
                            input.quantity(),
                            context.getUserId(),
                            now,
                            cleanNote,
                            null));
            inventoryService.receiveToInspection(
                    new InventoryCommand(
                            order.effectiveFulfillmentLocationId(),
                            line.getVariantId(),
                            input.quantity(),
                            MovementType.ONLINE_RETURN,
                            "SHIPMENT_RETURN",
                            shipment.getId(),
                            "SHIPMENT_RETURN_RECEIVED",
                            cleanNote,
                            null,
                            context.getUserId(),
                            null));
            totalReceivedNow += input.quantity();
            receivedByIndex.merge((long) line.getLineIndex(), input.quantity(), Integer::sum);
        }

        auditService.record(
                new AuditEvent.Builder(AuditAction.SHIPMENT_RETURN_RECEIVED, "shipment")
                        .entityId(shipment.getId())
                        .locationId(order.effectiveFulfillmentLocationId())
                        .actor(context.getUserId(), context.getUsername())
                        .added("orderNumber", order.getOrderNumber())
                        .added("shipmentNumber", shipment.getShipmentNumber())
                        .added("quantityReceived", totalReceivedNow)
                        .build(),
                httpRequest);

        ReturnPosition after =
                ShipmentReturnRules.position(expectedByIndex, receivedByIndex, false);
        if (ShipmentReturnRules.isComplete(after)) {
            completeReturn(context, shipment, order, now, httpRequest);
        }

        return buildProgressView(
                shipment.getId(), orderLines, expectedByIndex, receivedByIndex, Optional.empty());
    }

    /** Closes a return short with a required note explaining missing items. */
    @Transactional
    public ShipmentReturnProgressView closeReturnShort(
            AccessContext context,
            UUID shipmentId,
            CloseReturnShortRequest body,
            HttpServletRequest httpRequest) {
        String cleanNote = body == null ? null : trimToNull(body.note());
        if (cleanNote == null) {
            throw new ValidationException(
                    ErrorCodes.REASON_REQUIRED,
                    "A note explaining missing units is required to close a return short.");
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

        List<ShipmentPartialReturn> partialReturns =
                partialReturnRepository.findByShipmentIdOrderByOrderLineIdAsc(shipment.getId());
        if (!isReturnEligible(order, partialReturns)) {
            throw new ShippingRuleException(
                    ErrorCodes.INVALID_TRANSITION,
                    409,
                    "Only refused orders or resolved partial deliveries can be closed short.");
        }
        if (closureRepository.existsByShipmentId(shipment.getId())) {
            throw new ShippingRuleException(
                    ErrorCodes.INVALID_TRANSITION,
                    409,
                    "This shipment return has already been closed short.");
        }

        List<OrderLine> orderLines =
                orderLineRepository.findByOrderIdOrderByLineIndexAsc(order.getId());
        Map<UUID, OrderLine> lineById = new HashMap<>();
        for (OrderLine ol : orderLines) {
            lineById.put(ol.getId(), ol);
        }
        Map<Long, Integer> expectedByIndex =
                buildExpectedQuantities(order, orderLines, partialReturns);
        Map<Long, Integer> receivedByIndex = buildReceivedQuantities(shipment.getId(), lineById);
        ReturnPosition before =
                ShipmentReturnRules.position(expectedByIndex, receivedByIndex, false);
        if (before.isComplete()) {
            throw new ShippingRuleException(
                    ErrorCodes.INVALID_TRANSITION,
                    409,
                    "All expected units for this return have already been received.");
        }

        Instant now = Instant.now(clock);
        ShipmentReturnClosure closure =
                closureRepository.save(
                        new ShipmentReturnClosure(
                                UUID.randomUUID(),
                                shipment.getId(),
                                context.getUserId(),
                                now,
                                cleanNote,
                                null));

        auditService.record(
                new AuditEvent.Builder(AuditAction.SHIPMENT_RETURN_CLOSED_SHORT, "shipment")
                        .entityId(shipment.getId())
                        .locationId(order.getLocationId())
                        .actor(context.getUserId(), context.getUsername())
                        .added("orderNumber", order.getOrderNumber())
                        .added("shipmentNumber", shipment.getShipmentNumber())
                        .added("outstandingQuantity", before.outstandingQuantity())
                        .added("note", cleanNote)
                        .build(),
                httpRequest);

        completeReturn(context, shipment, order, now, httpRequest);

        return buildProgressView(
                shipment.getId(),
                orderLines,
                expectedByIndex,
                receivedByIndex,
                Optional.of(closure));
    }

    /**
     * Computes derived return progress for a shipment (used by detail, exceptions, and order
     * views).
     */
    @Transactional(readOnly = true)
    public ShipmentReturnProgressView getProgress(Shipment shipment, Order order) {
        List<OrderLine> orderLines =
                orderLineRepository.findByOrderIdOrderByLineIndexAsc(order.getId());
        List<ShipmentPartialReturn> partialReturns =
                partialReturnRepository.findByShipmentIdOrderByOrderLineIdAsc(shipment.getId());
        Map<UUID, OrderLine> lineById = new HashMap<>();
        for (OrderLine ol : orderLines) {
            lineById.put(ol.getId(), ol);
        }
        Map<Long, Integer> expectedByIndex =
                buildExpectedQuantities(order, orderLines, partialReturns);
        Map<Long, Integer> receivedByIndex = buildReceivedQuantities(shipment.getId(), lineById);
        Optional<ShipmentReturnClosure> closure =
                closureRepository.findByShipmentId(shipment.getId());
        return buildProgressView(
                shipment.getId(), orderLines, expectedByIndex, receivedByIndex, closure);
    }

    private void completeReturn(
            AccessContext context,
            Shipment shipment,
            Order order,
            Instant now,
            HttpServletRequest httpRequest) {
        ShipmentEvent latest =
                eventRepository.findFirstByShipmentIdOrderByRecordedAtDesc(shipment.getId());
        ShipmentStatus currentStatus = latest == null ? null : latest.getStatus();
        if (currentStatus != ShipmentStatus.RETURNED_TO_SENDER
                && ShipmentStatusProgression.mayApply(
                        currentStatus, ShipmentStatus.RETURNED_TO_SENDER)) {
            eventRepository.save(
                    new ShipmentEvent(
                            UUID.randomUUID(),
                            shipment.getId(),
                            ShipmentStatus.RETURNED_TO_SENDER,
                            "Returned to Sender",
                            ShipmentEvent.Source.MANUAL,
                            context.getUserId(),
                            now,
                            now,
                            null,
                            null,
                            "RETURN_COMPLETED",
                            null,
                            false,
                            null));
        }

        if (order.getStatus() == OrderStatus.REFUSED) {
            OrderTransitions.requireTransition(OrderStatus.REFUSED, OrderStatus.RETURNED);
            order.setStatus(OrderStatus.RETURNED);
            order.setClosedAt(now);
            orderRepository.save(order);

            statusHistoryRepository.save(
                    new OrderStatusHistory(
                            UUID.randomUUID(),
                            order.getId(),
                            OrderStatus.REFUSED,
                            OrderStatus.RETURNED,
                            context.getUserId(),
                            "user:" + context.getUsername(),
                            "SHIPMENT_RETURN_COMPLETED",
                            null,
                            now));

            auditService.record(
                    new AuditEvent.Builder(AuditAction.ORDER_RETURNED, "order")
                            .entityId(order.getId())
                            .locationId(order.getLocationId())
                            .actor(context.getUserId(), context.getUsername())
                            .added("orderNumber", order.getOrderNumber())
                            .changed(
                                    "status",
                                    OrderStatus.REFUSED.name(),
                                    OrderStatus.RETURNED.name())
                            .build(),
                    httpRequest);
        }
    }

    private boolean isReturnEligible(Order order, List<ShipmentPartialReturn> partialReturns) {
        if (order.getStatus() == OrderStatus.REFUSED) {
            return true;
        }
        return order.getStatus() == OrderStatus.DELIVERED && !partialReturns.isEmpty();
    }

    private Map<Long, Integer> buildExpectedQuantities(
            Order order, List<OrderLine> orderLines, List<ShipmentPartialReturn> partialReturns) {
        Map<Long, Integer> expected = new LinkedHashMap<>();
        if (!partialReturns.isEmpty()) {
            Map<UUID, Integer> partialByLineId = new HashMap<>();
            for (ShipmentPartialReturn pr : partialReturns) {
                partialByLineId.put(pr.getOrderLineId(), pr.getQuantity());
            }
            for (OrderLine line : orderLines) {
                expected.put(
                        (long) line.getLineIndex(), partialByLineId.getOrDefault(line.getId(), 0));
            }
            return expected;
        }
        if (order.getStatus() == OrderStatus.REFUSED || order.getStatus() == OrderStatus.RETURNED) {
            for (OrderLine line : orderLines) {
                expected.put((long) line.getLineIndex(), line.getQuantity());
            }
            return expected;
        }
        for (OrderLine line : orderLines) {
            expected.put((long) line.getLineIndex(), 0);
        }
        return expected;
    }

    private Map<Long, Integer> buildReceivedQuantities(
            UUID shipmentId, Map<UUID, OrderLine> lineById) {
        Map<Long, Integer> received = new HashMap<>();
        for (ShipmentReturnReceipt receipt :
                receiptRepository.findByShipmentIdOrderByReceivedAtAsc(shipmentId)) {
            OrderLine line = lineById.get(receipt.getOrderLineId());
            if (line != null) {
                received.merge((long) line.getLineIndex(), receipt.getQuantity(), Integer::sum);
            }
        }
        return received;
    }

    private ShipmentReturnProgressView buildProgressView(
            UUID shipmentId,
            List<OrderLine> orderLines,
            Map<Long, Integer> expectedByIndex,
            Map<Long, Integer> receivedByIndex,
            Optional<ShipmentReturnClosure> closure) {
        ReturnPosition position =
                ShipmentReturnRules.position(expectedByIndex, receivedByIndex, closure.isPresent());
        Map<Long, ReturnLine> byIndex = new HashMap<>();
        for (ReturnLine rl : position.lines()) {
            byIndex.put(rl.orderLineId(), rl);
        }
        List<ReturnLineProgressView> lineViews = new ArrayList<>(orderLines.size());
        int totalExpected = 0;
        int totalReceived = 0;
        for (OrderLine ol : orderLines) {
            ReturnLine rl = byIndex.get((long) ol.getLineIndex());
            int exp = rl == null ? 0 : rl.shippedQuantity();
            int rec = rl == null ? 0 : rl.receivedQuantity();
            int rem = rl == null ? 0 : rl.receivableQuantity();
            totalExpected += exp;
            totalReceived += rec;
            lineViews.add(
                    new ReturnLineProgressView(
                            ol.getId(),
                            ol.getVariantId(),
                            ol.getSkuSnapshot(),
                            ol.getProductNameSnapshot(),
                            exp,
                            rec,
                            rem));
        }
        return new ShipmentReturnProgressView(
                shipmentId,
                closure.isPresent(),
                closure.map(ShipmentReturnClosure::getNote).orElse(null),
                ShipmentReturnRules.isComplete(position),
                totalExpected,
                totalReceived,
                position.outstandingQuantity(),
                List.copyOf(lineViews));
    }

    private void requireLocation(AccessContext context, UUID locationId, Permission permission) {
        if (context.isOwner()) {
            return;
        }
        context.requireInScope(locationId);
        context.require(permission, locationId);
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
