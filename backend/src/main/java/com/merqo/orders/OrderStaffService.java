package com.merqo.orders;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import jakarta.persistence.criteria.Predicate;
import jakarta.servlet.http.HttpServletRequest;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.merqo.access.AccessContext;
import com.merqo.access.Permission;
import com.merqo.audit.AuditAction;
import com.merqo.audit.AuditEvent;
import com.merqo.audit.AuditService;
import com.merqo.catalog.Product;
import com.merqo.catalog.ProductRepository;
import com.merqo.catalog.ProductVariant;
import com.merqo.catalog.ProductVariantRepository;
import com.merqo.common.error.ConflictException;
import com.merqo.common.error.ErrorCodes;
import com.merqo.common.error.ForbiddenException;
import com.merqo.common.error.NotFoundException;
import com.merqo.common.error.ValidationException;
import com.merqo.common.time.BusinessTime;
import com.merqo.common.web.PageRequest;
import com.merqo.common.web.PageResponse;
import com.merqo.inventory.InventoryCommand;
import com.merqo.inventory.InventoryPolicy;
import com.merqo.inventory.InventoryPolicyRepository;
import com.merqo.inventory.InventoryService;
import com.merqo.inventory.StockBalance;
import com.merqo.inventory.domain.MovementType;
import com.merqo.location.Location;
import com.merqo.location.LocationRepository;
import com.merqo.orders.OrderDtos.FulfillmentLocationRef;
import com.merqo.orders.OrderDtos.LocationStockAvailabilityView;
import com.merqo.orders.OrderDtos.OrderCallLogView;
import com.merqo.orders.OrderDtos.OrderCancelResponse;
import com.merqo.orders.OrderDtos.OrderCountsView;
import com.merqo.orders.OrderDtos.OrderDetailView;
import com.merqo.orders.OrderDtos.OrderFlagsView;
import com.merqo.orders.OrderDtos.OrderLineView;
import com.merqo.orders.OrderDtos.OrderStatusHistoryView;
import com.merqo.orders.OrderDtos.OrderSummaryView;
import com.merqo.orders.OrderDtos.StockSnapshotView;
import com.merqo.orders.OrderDtos.WarehouseAvailabilityResponse;
import com.merqo.orders.OrderDtos.WarehouseAvailabilityRow;
import com.merqo.orders.PhoneRiskService.PhoneRiskSnapshot;
import com.merqo.orders.domain.CallResult;
import com.merqo.orders.domain.CancelReason;
import com.merqo.orders.domain.DeclineReason;
import com.merqo.orders.domain.OnlineAvailabilityCalculator;
import com.merqo.orders.domain.OrderChannel;
import com.merqo.orders.domain.OrderRuleException;
import com.merqo.orders.domain.OrderStatus;
import com.merqo.orders.domain.OrderTransitions;
import com.merqo.orders.domain.PhoneNumber;
import com.merqo.orders.domain.PhoneRiskPolicy.RiskTier;
import com.merqo.payments.OrderPaymentPositionService;
import com.merqo.payments.PaymentDtos.OrderPaymentPositionView;
import com.merqo.settings.SettingKey;
import com.merqo.settings.SettingService;
import com.merqo.shipping.ShippingDtos.OrderShipmentPositionView;
import com.merqo.shipping.ShippingDtos.ShipmentView;
import com.merqo.shipping.domain.ShipmentStatus;
import com.merqo.shipping.domain.ShippingRuleException;
import com.merqo.shipping.persistence.CourierBookingAttempt;
import com.merqo.shipping.persistence.CourierBookingAttemptRepository;
import com.merqo.shipping.persistence.Shipment;
import com.merqo.shipping.persistence.ShipmentEvent;
import com.merqo.shipping.persistence.ShipmentEventRepository;
import com.merqo.shipping.persistence.ShipmentPartialReturnRepository;
import com.merqo.shipping.persistence.ShipmentRepository;
import com.merqo.shipping.service.ShipmentReturnService;
import com.merqo.user.AppUser;
import com.merqo.user.AppUserRepository;

/**
 * Staff workflows for reviewing, calling, editing, confirming (hard reserving stock), declining,
 * cancelling, and inspecting online/manual orders within strict warehouse scope.
 */
@Service
public class OrderStaffService {

    private final OrderRepository orderRepository;
    private final OrderLineRepository orderLineRepository;
    private final OrderCallLogRepository callLogRepository;
    private final OrderStatusHistoryRepository statusHistoryRepository;
    private final CustomerService customerService;
    private final PhoneRiskService phoneRiskService;
    private final LocationRepository locationRepository;
    private final InventoryService inventoryService;
    private final InventoryPolicyRepository policyRepository;
    private final OrderSoftHoldReader softHoldReader;
    private final ProductVariantRepository variantRepository;
    private final ProductRepository productRepository;
    private final AppUserRepository userRepository;
    private final SettingService settingService;
    private final AuditService auditService;
    private final OrderPaymentPositionService paymentPositionService;
    private final ShipmentRepository shipmentRepository;
    private final ShipmentEventRepository shipmentEventRepository;
    private final ShipmentPartialReturnRepository partialReturnRepository;
    private final ShipmentReturnService shipmentReturnService;
    private final CourierBookingAttemptRepository bookingAttemptRepository;
    private final Clock clock;

    public OrderStaffService(
            OrderRepository orderRepository,
            OrderLineRepository orderLineRepository,
            OrderCallLogRepository callLogRepository,
            OrderStatusHistoryRepository statusHistoryRepository,
            CustomerService customerService,
            PhoneRiskService phoneRiskService,
            LocationRepository locationRepository,
            InventoryService inventoryService,
            InventoryPolicyRepository policyRepository,
            OrderSoftHoldReader softHoldReader,
            ProductVariantRepository variantRepository,
            ProductRepository productRepository,
            AppUserRepository userRepository,
            SettingService settingService,
            AuditService auditService,
            OrderPaymentPositionService paymentPositionService,
            ShipmentRepository shipmentRepository,
            ShipmentEventRepository shipmentEventRepository,
            ShipmentPartialReturnRepository partialReturnRepository,
            ShipmentReturnService shipmentReturnService,
            CourierBookingAttemptRepository bookingAttemptRepository,
            Clock clock) {
        this.orderRepository = orderRepository;
        this.orderLineRepository = orderLineRepository;
        this.callLogRepository = callLogRepository;
        this.statusHistoryRepository = statusHistoryRepository;
        this.customerService = customerService;
        this.phoneRiskService = phoneRiskService;
        this.locationRepository = locationRepository;
        this.inventoryService = inventoryService;
        this.policyRepository = policyRepository;
        this.softHoldReader = softHoldReader;
        this.variantRepository = variantRepository;
        this.productRepository = productRepository;
        this.userRepository = userRepository;
        this.settingService = settingService;
        this.auditService = auditService;
        this.paymentPositionService = paymentPositionService;
        this.shipmentRepository = shipmentRepository;
        this.shipmentEventRepository = shipmentEventRepository;
        this.partialReturnRepository = partialReturnRepository;
        this.shipmentReturnService = shipmentReturnService;
        this.bookingAttemptRepository = bookingAttemptRepository;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public PageResponse<OrderSummaryView> listOrders(
            AccessContext context,
            OrderStatus status,
            OrderChannel channel,
            Boolean needsAction,
            Boolean priceMismatch,
            Boolean invalidPhone,
            Boolean cancellationRequested,
            String q,
            LocalDate fromDate,
            LocalDate toDate,
            PageRequest pageRequest) {
        Set<UUID> visibleLocations = requireAnyOrderViewScope(context);
        Instant fromInstant = fromDate == null ? null : BusinessTime.startOfBusinessDay(fromDate);
        Instant toInstant = toDate == null ? null : BusinessTime.endOfBusinessDay(toDate);

        Specification<Order> spec =
                (root, query, cb) -> {
                    List<Predicate> predicates = new ArrayList<>();
                    predicates.add(
                            cb.or(
                                    root.get("locationId").in(visibleLocations),
                                    cb.and(
                                            cb.isNotNull(root.get("fulfillmentLocationId")),
                                            root.get("fulfillmentLocationId")
                                                    .in(visibleLocations))));
                    if (status != null) {
                        predicates.add(cb.equal(root.get("status"), status));
                    }
                    if (channel != null) {
                        predicates.add(cb.equal(root.get("channel"), channel));
                    }
                    if (Boolean.TRUE.equals(needsAction)) {
                        predicates.add(
                                root.get("status")
                                        .in(
                                                List.of(
                                                        OrderStatus.PENDING_CONFIRMATION,
                                                        OrderStatus.FOLLOW_UP)));
                    }
                    if (Boolean.TRUE.equals(priceMismatch)) {
                        predicates.add(cb.isTrue(root.get("priceMismatch")));
                    }
                    if (Boolean.TRUE.equals(invalidPhone)) {
                        predicates.add(cb.isNull(root.get("phoneNormalized")));
                    }
                    if (Boolean.TRUE.equals(cancellationRequested)) {
                        predicates.add(cb.isNotNull(root.get("cancellationRequestedAt")));
                    }
                    if (fromInstant != null) {
                        predicates.add(cb.greaterThanOrEqualTo(root.get("createdAt"), fromInstant));
                    }
                    if (toInstant != null) {
                        predicates.add(cb.lessThan(root.get("createdAt"), toInstant));
                    }
                    if (q != null && !q.isBlank()) {
                        String pattern = "%" + q.trim().toLowerCase(Locale.ROOT) + "%";
                        predicates.add(
                                cb.or(
                                        cb.like(cb.lower(root.get("orderNumber")), pattern),
                                        cb.like(
                                                cb.lower(
                                                        cb.coalesce(
                                                                root.get("externalOrderId"), "")),
                                                pattern),
                                        cb.like(cb.lower(root.get("customerName")), pattern),
                                        cb.like(cb.lower(root.get("phoneRaw")), pattern),
                                        cb.like(
                                                cb.lower(
                                                        cb.coalesce(
                                                                root.get("phoneNormalized"), "")),
                                                pattern)));
                    }
                    return cb.and(predicates.toArray(new Predicate[0]));
                };

        Pageable pageable = pageRequest.toSpring();
        Page<Order> page = orderRepository.findAll(spec, pageable);
        Map<UUID, Location> locationsById = loadLocationsMap();
        return PageResponse.of(page.map(order -> toSummaryView(order, locationsById, context)));
    }

    @Transactional(readOnly = true)
    public OrderCountsView counts(AccessContext context) {
        Set<UUID> visibleLocations = requireAnyOrderViewScope(context);
        long pending =
                countInLocationsAndStatus(visibleLocations, OrderStatus.PENDING_CONFIRMATION);
        long followUp = countInLocationsAndStatus(visibleLocations, OrderStatus.FOLLOW_UP);
        long confirmed = countInLocationsAndStatus(visibleLocations, OrderStatus.CONFIRMED);
        return new OrderCountsView(pending, followUp, pending + followUp, confirmed);
    }

    @Transactional(readOnly = true)
    public OrderDetailView getDetail(AccessContext context, UUID orderId) {
        Order order =
                orderRepository
                        .findById(orderId)
                        .orElseThrow(() -> new NotFoundException("Order not found."));
        boolean canSeeDesk =
                canAccessOrderAt(context, order.getLocationId(), Permission.ORDER_VIEW);
        UUID effectiveFulfillment = order.effectiveFulfillmentLocationId();
        boolean canSeeFulfillment =
                !effectiveFulfillment.equals(order.getLocationId())
                        && canAccessOrderAt(context, effectiveFulfillment, Permission.ORDER_VIEW);
        if (!canSeeDesk && !canSeeFulfillment) {
            requireWarehouseOrDeny(context, effectiveFulfillment, Permission.ORDER_VIEW);
        }
        return buildDetailView(context, order);
    }

    @Transactional
    public OrderDetailView logCall(
            AccessContext context,
            UUID orderId,
            CallResult result,
            String note,
            Instant followUpAt) {
        if (result == null) {
            throw new ValidationException(ErrorCodes.VALIDATION_FAILED, "Call result is required.");
        }
        String cleanNote = note == null ? null : note.trim();
        if (result.requiresNote() && (cleanNote == null || cleanNote.isEmpty())) {
            throw new ValidationException(
                    ErrorCodes.CALL_NOTE_REQUIRED,
                    "A note is required when the customer does not answer normally.");
        }

        Order order = loadScopedOrder(context, orderId, Permission.ORDER_CALL, true);
        if (order.getStatus() != OrderStatus.PENDING_CONFIRMATION
                && order.getStatus() != OrderStatus.FOLLOW_UP) {
            throw new OrderRuleException(
                    ErrorCodes.INVALID_TRANSITION,
                    409,
                    "Calls can only be logged while an order awaits confirmation.");
        }

        Instant now = Instant.now(clock);
        Instant effectiveFollowUp = null;
        if (result.expectsFollowUp()) {
            if (followUpAt != null) {
                effectiveFollowUp = followUpAt;
            } else {
                int defaultMinutes =
                        settingService.get(
                                SettingKey.ORDERS_FOLLOW_UP_DEFAULT_MINUTES, Integer.class);
                effectiveFollowUp = now.plus(defaultMinutes, ChronoUnit.MINUTES);
            }
            order.setFollowUpAt(effectiveFollowUp);
            if (order.getStatus() == OrderStatus.PENDING_CONFIRMATION) {
                OrderTransitions.requireTransition(
                        OrderStatus.PENDING_CONFIRMATION, OrderStatus.FOLLOW_UP);
                order.setStatus(OrderStatus.FOLLOW_UP);
                statusHistoryRepository.save(
                        new OrderStatusHistory(
                                UUID.randomUUID(),
                                order.getId(),
                                OrderStatus.PENDING_CONFIRMATION,
                                OrderStatus.FOLLOW_UP,
                                context.getUserId(),
                                "user:" + context.getUsername(),
                                result.name(),
                                cleanNote,
                                now));
            }
            orderRepository.save(order);
        }

        int attemptNumber = callLogRepository.countByOrderId(order.getId()) + 1;
        callLogRepository.save(
                new OrderCallLog(
                        UUID.randomUUID(),
                        order.getId(),
                        attemptNumber,
                        result,
                        cleanNote,
                        effectiveFollowUp,
                        context.getUserId(),
                        now));

        return buildDetailView(context, order);
    }

    @Transactional
    public OrderDetailView editCustomer(
            AccessContext context,
            UUID orderId,
            String customerName,
            String phoneInput,
            String address,
            String district,
            String note,
            HttpServletRequest request) {
        Order order = loadScopedOrder(context, orderId, Permission.ORDER_CALL, true);
        if (order.getStatus() != OrderStatus.PENDING_CONFIRMATION
                && order.getStatus() != OrderStatus.FOLLOW_UP) {
            throw new OrderRuleException(
                    ErrorCodes.INVALID_TRANSITION,
                    409,
                    "Customer details can only be edited before order confirmation.");
        }

        String trimmedName = customerName == null ? "" : customerName.trim();
        String trimmedAddress = address == null ? "" : address.trim();
        if (trimmedName.isEmpty() || trimmedAddress.isEmpty()) {
            throw new ValidationException(
                    ErrorCodes.VALIDATION_FAILED, "Customer name and address are required.");
        }

        PhoneNumber parsedPhone = PhoneNumber.parse(phoneInput);
        if (!parsedPhone.isValid()) {
            throw new ValidationException(
                    ErrorCodes.INVALID_PHONE,
                    "Phone must be a valid Bangladeshi mobile number (e.g. 01712345678).");
        }

        Customer customer =
                customerService.findOrCreateByPhone(parsedPhone.normalized(), trimmedName);

        String oldName = order.getCustomerName();
        String oldPhone = order.getPhoneRaw();
        String oldAddress = order.getAddress();

        order.setCustomerId(customer.getId());
        order.setCustomerName(trimmedName);
        order.setPhoneRaw(parsedPhone.raw());
        order.setPhoneNormalized(parsedPhone.normalized());
        order.setAddress(trimmedAddress);
        order.setDistrict(district == null || district.isBlank() ? null : district.trim());
        if (note != null) {
            order.setNote(note.isBlank() ? null : note.trim());
        }
        orderRepository.save(order);

        auditService.record(
                new AuditEvent.Builder(AuditAction.ORDER_CUSTOMER_EDITED, "order")
                        .entityId(order.getId())
                        .locationId(order.getLocationId())
                        .actor(context.getUserId(), context.getUsername())
                        .added("orderNumber", order.getOrderNumber())
                        .changed("customerName", oldName, trimmedName)
                        .changed("phoneRaw", oldPhone, parsedPhone.raw())
                        .changed("address", oldAddress, trimmedAddress)
                        .build(),
                request);

        return buildDetailView(context, order);
    }

    @Transactional
    public OrderDetailView confirm(
            AccessContext context, UUID orderId, String note, HttpServletRequest request) {
        return confirm(context, orderId, null, note, request);
    }

    @Transactional
    public OrderDetailView confirm(
            AccessContext context,
            UUID orderId,
            UUID fulfillmentLocationId,
            String note,
            HttpServletRequest request) {
        Order order = loadScopedOrder(context, orderId, Permission.ORDER_CONFIRM, true);
        OrderStatus previous = order.getStatus();
        OrderTransitions.requireTransition(previous, OrderStatus.CONFIRMED);

        if (order.getPhoneNormalized() == null || order.getPhoneNormalized().isBlank()) {
            throw new ValidationException(
                    ErrorCodes.INVALID_PHONE,
                    "A valid normalized phone number is required before confirming this order.");
        }

        UUID targetLocationId =
                fulfillmentLocationId != null ? fulfillmentLocationId : order.getLocationId();
        Location targetLoc =
                locationRepository
                        .findById(targetLocationId)
                        .orElseThrow(() -> new NotFoundException("Fulfilment location not found."));
        if (!targetLoc.isActive()) {
            throw new ValidationException(
                    ErrorCodes.VALIDATION_FAILED, "Only an active location may fulfil this order.");
        }

        List<OrderLine> lines =
                new ArrayList<>(
                        orderLineRepository.findByOrderIdOrderByLineIndexAsc(order.getId()));
        // Deterministic ordering avoids balance row lock-order deadlocks when concurrent orders
        // reserve overlapping multi-line baskets.
        lines.sort(Comparator.comparing(OrderLine::getVariantId));

        // Lock and verify availability across all lines in deterministic order so all failing lines
        // and alternative fulfilling locations are reported cleanly on INSUFFICIENT_STOCK.
        checkStockAndSuggestAlternatives(targetLoc, lines);

        for (OrderLine line : lines) {
            inventoryService.reserve(
                    new InventoryCommand(
                            targetLocationId,
                            line.getVariantId(),
                            -line.getQuantity(),
                            MovementType.ADJUSTMENT_OUT,
                            "ORDER",
                            order.getId(),
                            "ORDER_CONFIRMED",
                            order.getOrderNumber(),
                            null,
                            context.getUserId(),
                            null));
        }

        Instant now = Instant.now(clock);
        order.setFulfillmentLocationId(targetLocationId);
        order.setStatus(OrderStatus.CONFIRMED);
        order.setConfirmedAt(now);
        orderRepository.save(order);

        String cleanNote = note == null || note.isBlank() ? null : note.trim();
        String historyNote =
                targetLocationId.equals(order.getLocationId())
                        ? cleanNote
                        : (cleanNote == null
                                ? "Fulfil from " + targetLoc.getName()
                                : cleanNote + " (Fulfil from " + targetLoc.getName() + ")");
        statusHistoryRepository.save(
                new OrderStatusHistory(
                        UUID.randomUUID(),
                        order.getId(),
                        previous,
                        OrderStatus.CONFIRMED,
                        context.getUserId(),
                        "user:" + context.getUsername(),
                        "ORDER_CONFIRMED",
                        historyNote,
                        now));

        auditService.record(
                new AuditEvent.Builder(AuditAction.ORDER_CONFIRMED, "order")
                        .entityId(order.getId())
                        .locationId(order.getLocationId())
                        .actor(context.getUserId(), context.getUsername())
                        .added("orderNumber", order.getOrderNumber())
                        .added("fulfillmentLocationId", targetLocationId)
                        .added("fulfillmentLocationCode", targetLoc.getCode())
                        .changed("status", previous.name(), OrderStatus.CONFIRMED.name())
                        .added("total", order.getTotal())
                        .build(),
                request);

        return buildDetailView(context, order);
    }

    @Transactional
    public OrderDetailView changeFulfillmentLocation(
            AccessContext context,
            UUID orderId,
            UUID newLocationId,
            String note,
            HttpServletRequest request) {
        Order order = loadScopedOrder(context, orderId, Permission.ORDER_CONFIRM, true);
        if (!shipmentRepository.findByOrderIdOrderByBookedAtDesc(order.getId()).isEmpty()) {
            throw new ShippingRuleException(
                    ErrorCodes.SHIPMENT_ACTIVE,
                    409,
                    "Cannot change fulfilment location after a shipment has been created.");
        }
        if (order.getStatus() != OrderStatus.CONFIRMED) {
            throw new OrderRuleException(
                    ErrorCodes.INVALID_TRANSITION,
                    409,
                    "Fulfilment location can only be changed while the order is CONFIRMED.");
        }

        UUID oldLocationId = order.effectiveFulfillmentLocationId();
        if (newLocationId == null) {
            throw new ValidationException(
                    ErrorCodes.VALIDATION_FAILED, "Fulfilment location id is required.");
        }
        if (oldLocationId.equals(newLocationId)) {
            throw new ValidationException(
                    ErrorCodes.VALIDATION_FAILED,
                    "Order is already assigned to fulfil from this location.");
        }

        Location oldLoc = locationRepository.findById(oldLocationId).orElse(null);
        Location newLoc =
                locationRepository
                        .findById(newLocationId)
                        .orElseThrow(() -> new NotFoundException("Fulfilment location not found."));
        if (!newLoc.isActive()) {
            throw new ValidationException(
                    ErrorCodes.VALIDATION_FAILED, "Only an active location may fulfil this order.");
        }

        List<OrderLine> lines =
                new ArrayList<>(
                        orderLineRepository.findByOrderIdOrderByLineIndexAsc(order.getId()));
        lines.sort(Comparator.comparing(OrderLine::getVariantId));

        boolean releaseFirst = oldLocationId.compareTo(newLocationId) < 0;
        if (releaseFirst) {
            for (OrderLine line : lines) {
                inventoryService.balanceOfLocked(oldLocationId, line.getVariantId());
            }
        }
        checkStockAndSuggestAlternatives(newLoc, lines);

        // Lock in deterministic location UUID order per variant to prevent AB-BA deadlocks across
        // concurrent location moves.
        for (OrderLine line : lines) {
            InventoryCommand releaseCmd =
                    new InventoryCommand(
                            oldLocationId,
                            line.getVariantId(),
                            line.getQuantity(),
                            MovementType.ADJUSTMENT_IN,
                            "ORDER",
                            order.getId(),
                            "FULFILLMENT_LOCATION_CHANGED",
                            order.getOrderNumber(),
                            null,
                            context.getUserId(),
                            null);
            InventoryCommand reserveCmd =
                    new InventoryCommand(
                            newLocationId,
                            line.getVariantId(),
                            -line.getQuantity(),
                            MovementType.ADJUSTMENT_OUT,
                            "ORDER",
                            order.getId(),
                            "FULFILLMENT_LOCATION_CHANGED",
                            order.getOrderNumber(),
                            null,
                            context.getUserId(),
                            null);
            if (releaseFirst) {
                inventoryService.release(releaseCmd);
                inventoryService.reserve(reserveCmd);
            } else {
                inventoryService.reserve(reserveCmd);
                inventoryService.release(releaseCmd);
            }
        }

        Instant now = Instant.now(clock);
        order.setFulfillmentLocationId(newLocationId);
        orderRepository.save(order);

        String cleanNote = note == null || note.isBlank() ? null : note.trim();
        String fromName = oldLoc != null ? oldLoc.getName() : oldLocationId.toString();
        String moveSummary = "Moved fulfilment from " + fromName + " to " + newLoc.getName();
        String historyNote = cleanNote == null ? moveSummary : moveSummary + " — " + cleanNote;

        statusHistoryRepository.save(
                new OrderStatusHistory(
                        UUID.randomUUID(),
                        order.getId(),
                        OrderStatus.CONFIRMED,
                        OrderStatus.CONFIRMED,
                        context.getUserId(),
                        "user:" + context.getUsername(),
                        "FULFILLMENT_LOCATION_CHANGED",
                        historyNote,
                        now));

        auditService.record(
                new AuditEvent.Builder(AuditAction.ORDER_FULFILLMENT_LOCATION_CHANGED, "order")
                        .entityId(order.getId())
                        .locationId(order.getLocationId())
                        .actor(context.getUserId(), context.getUsername())
                        .added("orderNumber", order.getOrderNumber())
                        .changed(
                                "fulfillmentLocationId",
                                oldLocationId.toString(),
                                newLocationId.toString())
                        .added("newLocationCode", newLoc.getCode())
                        .build(),
                request);

        return buildDetailView(context, order);
    }

    @Transactional
    public OrderDetailView decline(
            AccessContext context,
            UUID orderId,
            DeclineReason reason,
            String note,
            HttpServletRequest request) {
        if (reason == null) {
            throw new ValidationException(
                    ErrorCodes.VALIDATION_FAILED, "Decline reason is required.");
        }
        String cleanNote = note == null ? null : note.trim();
        if (reason.requiresNote() && (cleanNote == null || cleanNote.isEmpty())) {
            throw new ValidationException(
                    ErrorCodes.REASON_REQUIRED,
                    "Please explain the decline reason when choosing OTHER.");
        }

        Order order = loadScopedOrder(context, orderId, Permission.ORDER_DECLINE, true);
        OrderStatus previous = order.getStatus();
        OrderTransitions.requireTransition(previous, OrderStatus.DECLINED);

        Instant now = Instant.now(clock);
        order.setStatus(OrderStatus.DECLINED);
        order.setClosedAt(now);
        orderRepository.save(order);

        statusHistoryRepository.save(
                new OrderStatusHistory(
                        UUID.randomUUID(),
                        order.getId(),
                        previous,
                        OrderStatus.DECLINED,
                        context.getUserId(),
                        "user:" + context.getUsername(),
                        reason.name(),
                        cleanNote,
                        now));

        auditService.record(
                new AuditEvent.Builder(AuditAction.ORDER_DECLINED, "order")
                        .entityId(order.getId())
                        .locationId(order.getLocationId())
                        .actor(context.getUserId(), context.getUsername())
                        .added("orderNumber", order.getOrderNumber())
                        .changed("status", previous.name(), OrderStatus.DECLINED.name())
                        .added("reason", reason.name())
                        .build(),
                request);

        return buildDetailView(context, order);
    }

    @Transactional
    public OrderCancelResponse cancel(
            AccessContext context,
            UUID orderId,
            CancelReason reason,
            String note,
            HttpServletRequest request) {
        if (reason == null) {
            throw new ValidationException(
                    ErrorCodes.VALIDATION_FAILED, "Cancel reason is required.");
        }
        String cleanNote = note == null ? null : note.trim();
        if (reason.requiresNote() && (cleanNote == null || cleanNote.isEmpty())) {
            throw new ValidationException(
                    ErrorCodes.REASON_REQUIRED,
                    "Please explain the cancellation reason when choosing OTHER.");
        }

        Order order = loadScopedOrder(context, orderId, Permission.ORDER_CANCEL, true);
        OrderStatus previous = order.getStatus();
        OrderTransitions.requireTransition(previous, OrderStatus.CANCELLED);

        if (hasActiveShipment(order.getId())) {
            throw new ShippingRuleException(
                    ErrorCodes.SHIPMENT_ACTIVE,
                    409,
                    "This order has an active shipment. Cancel the shipment first.");
        }

        boolean releasedReservation = previous.holdsReservation();
        UUID releaseLocationId = order.effectiveFulfillmentLocationId();
        if (releasedReservation) {
            List<OrderLine> lines =
                    new ArrayList<>(
                            orderLineRepository.findByOrderIdOrderByLineIndexAsc(order.getId()));
            lines.sort(Comparator.comparing(OrderLine::getVariantId));
            for (OrderLine line : lines) {
                inventoryService.release(
                        new InventoryCommand(
                                releaseLocationId,
                                line.getVariantId(),
                                line.getQuantity(),
                                MovementType.ADJUSTMENT_IN,
                                "ORDER",
                                order.getId(),
                                "ORDER_CANCELLED",
                                order.getOrderNumber(),
                                null,
                                context.getUserId(),
                                null));
            }
        }

        Instant now = Instant.now(clock);
        order.setStatus(OrderStatus.CANCELLED);
        order.setClosedAt(now);
        orderRepository.save(order);

        statusHistoryRepository.save(
                new OrderStatusHistory(
                        UUID.randomUUID(),
                        order.getId(),
                        previous,
                        OrderStatus.CANCELLED,
                        context.getUserId(),
                        "user:" + context.getUsername(),
                        reason.name(),
                        cleanNote,
                        now));

        boolean advanceClaimed = order.getAdvanceAmount().signum() > 0;
        auditService.record(
                new AuditEvent.Builder(AuditAction.ORDER_CANCELLED, "order")
                        .entityId(order.getId())
                        .locationId(order.getLocationId())
                        .actor(context.getUserId(), context.getUsername())
                        .added("orderNumber", order.getOrderNumber())
                        .changed("status", previous.name(), OrderStatus.CANCELLED.name())
                        .added("reason", reason.name())
                        .added("releasedReservation", releasedReservation)
                        .added("customerContacted", true)
                        .added("advanceClaimed", advanceClaimed)
                        .build(),
                request);

        return new OrderCancelResponse(
                buildDetailView(context, order),
                releasedReservation,
                true,
                advanceClaimed,
                order.getAdvanceAmount());
    }

    @Transactional
    public OrderDetailView requestCancellation(
            AccessContext context, UUID orderId, String note, HttpServletRequest request) {
        String cleanNote = note == null ? "" : note.trim();
        if (cleanNote.isEmpty()) {
            throw new ValidationException(
                    ErrorCodes.REASON_REQUIRED,
                    "A note explaining the cancellation request is required.");
        }

        Order order = loadScopedOrder(context, orderId, Permission.ORDER_CALL, true);
        if (order.getStatus() == OrderStatus.CANCELLED
                || order.getStatus() == OrderStatus.DECLINED) {
            throw new OrderRuleException(
                    ErrorCodes.INVALID_TRANSITION,
                    409,
                    "Closed orders cannot be flagged for cancellation.");
        }

        Instant now = Instant.now(clock);
        order.setCancellationRequestedAt(now);
        order.setCancellationRequestNote(cleanNote);
        orderRepository.save(order);

        auditService.record(
                new AuditEvent.Builder(AuditAction.ORDER_CANCELLATION_REQUESTED, "order")
                        .entityId(order.getId())
                        .locationId(order.getLocationId())
                        .actor(context.getUserId(), context.getUsername())
                        .added("orderNumber", order.getOrderNumber())
                        .added("note", cleanNote)
                        .build(),
                request);

        return buildDetailView(context, order);
    }

    @Transactional(readOnly = true)
    public WarehouseAvailabilityResponse warehouseAvailability(
            AccessContext context, List<String> skus, String q) {
        Location warehouse =
                locationRepository
                        .findFirstByOnlineFulfillmentTrueAndActiveTrue()
                        .orElseThrow(
                                () ->
                                        new ConflictException(
                                                ErrorCodes.ONLINE_LOCATION_NOT_SET,
                                                "No active warehouse is configured for online"
                                                        + " fulfillment."));

        requireWarehouseOrDeny(context, warehouse.getId(), Permission.ORDER_VIEW);
        requireWarehouseOrDeny(context, warehouse.getId(), Permission.INVENTORY_VIEW);

        List<Location> activeLocations = locationRepository.findByActiveTrueOrderByCodeAsc();
        List<ProductVariant> variants = resolveAvailabilityVariants(skus, q);
        List<WarehouseAvailabilityRow> rows = new ArrayList<>();
        Map<UUID, Product> productCache = new HashMap<>();

        Set<UUID> allSkusFulfillableIds = new LinkedHashSet<>();
        for (Location loc : activeLocations) {
            allSkusFulfillableIds.add(loc.getId());
        }

        for (ProductVariant variant : variants) {
            Product product =
                    productCache.computeIfAbsent(
                            variant.getProductId(),
                            pid -> productRepository.findById(pid).orElse(null));
            String productName = product != null ? product.getName() : variant.getSku();
            StockSnapshotView snapshot = snapshotFor(warehouse.getId(), variant.getId());

            List<LocationStockAvailabilityView> locViews =
                    buildPerLocationAvailability(
                            context, warehouse.getId(), variant.getId(), 1, activeLocations);
            List<FulfillmentLocationRef> lineFulfillers = new ArrayList<>();
            Set<UUID> thisSkuFulfillable = new LinkedHashSet<>();
            for (LocationStockAvailabilityView locView : locViews) {
                if (Boolean.TRUE.equals(locView.canFulfilLine())) {
                    thisSkuFulfillable.add(locView.locationId());
                    lineFulfillers.add(
                            new FulfillmentLocationRef(
                                    locView.locationId(),
                                    locView.locationCode(),
                                    locView.locationName(),
                                    locView.locationType()));
                }
            }
            allSkusFulfillableIds.retainAll(thisSkuFulfillable);

            rows.add(
                    new WarehouseAvailabilityRow(
                            variant.getId(),
                            variant.getSku(),
                            productName,
                            variant.getColor(),
                            variant.getSize(),
                            snapshot.onHand(),
                            snapshot.reserved(),
                            snapshot.softHolds(),
                            snapshot.safetyStock(),
                            snapshot.available(),
                            locViews,
                            lineFulfillers));
        }

        List<FulfillmentLocationRef> responseFulfillers =
                variants.isEmpty()
                        ? List.of()
                        : activeLocations.stream()
                                .filter(loc -> allSkusFulfillableIds.contains(loc.getId()))
                                .map(
                                        loc ->
                                                new FulfillmentLocationRef(
                                                        loc.getId(),
                                                        loc.getCode(),
                                                        loc.getName(),
                                                        loc.getLocationType().name()))
                                .toList();

        return new WarehouseAvailabilityResponse(
                warehouse.getId(), warehouse.getCode(), rows, responseFulfillers);
    }

    private List<ProductVariant> resolveAvailabilityVariants(List<String> skus, String q) {
        if (skus != null && !skus.isEmpty()) {
            Set<String> seen = new LinkedHashSet<>();
            List<ProductVariant> result = new ArrayList<>();
            for (String rawSku : skus) {
                if (rawSku == null || rawSku.isBlank()) {
                    continue;
                }
                String trimmed = rawSku.trim();
                if (!seen.add(trimmed.toLowerCase(Locale.ROOT))) {
                    continue;
                }
                variantRepository
                        .findBySkuIgnoreCase(trimmed)
                        .filter(ProductVariant::isActive)
                        .ifPresent(result::add);
            }
            return result;
        }
        return variantRepository
                .search(
                        q == null ? "" : q.trim(),
                        true,
                        org.springframework.data.domain.PageRequest.of(
                                0, 50, Sort.by(Sort.Direction.ASC, "sku")))
                .getContent();
    }

    private Set<UUID> requireAnyOrderViewScope(AccessContext context) {
        Set<UUID> allIds = Set.copyOf(locationRepository.findAllIds());
        Set<UUID> visible = context.visibleLocationIds(Permission.ORDER_VIEW, allIds);
        if (visible.isEmpty()) {
            throw new ForbiddenException(
                    ErrorCodes.FORBIDDEN, "You do not have permission to view orders.");
        }
        return visible;
    }

    private Order loadScopedOrder(
            AccessContext context, UUID orderId, Permission requiredPermission, boolean forUpdate) {
        Order order =
                (forUpdate
                                ? orderRepository.findByIdForUpdate(orderId)
                                : orderRepository.findById(orderId))
                        .orElseThrow(() -> new NotFoundException("Order not found."));

        requireWarehouseOrDeny(context, order.getLocationId(), requiredPermission);
        return order;
    }

    /**
     * Enforces branch isolation (404) for managers outside WH scope before permission checks, while
     * denying unpermitted staff (e.g. cashiers) with 403.
     */
    static void requireWarehouseOrDeny(
            AccessContext context, UUID locationId, Permission permission) {
        if (context.isOwner()) {
            return;
        }
        if (context.getAccountType() == com.merqo.access.AccountType.MANAGER) {
            context.requireInScope(locationId);
            context.require(permission, locationId);
            return;
        }
        if (context.visibleLocationIds(permission).isEmpty()) {
            throw new ForbiddenException(
                    ErrorCodes.FORBIDDEN,
                    "You do not have the permission " + permission.name() + ".");
        }
        context.requireInScope(locationId);
        context.require(permission, locationId);
    }

    private long countInLocationsAndStatus(Set<UUID> locations, OrderStatus status) {
        return orderRepository.count(
                (root, query, cb) ->
                        cb.and(
                                cb.or(
                                        root.get("locationId").in(locations),
                                        cb.and(
                                                cb.isNotNull(root.get("fulfillmentLocationId")),
                                                root.get("fulfillmentLocationId").in(locations))),
                                cb.equal(root.get("status"), status)));
    }

    private OrderSummaryView toSummaryView(
            Order order, Map<UUID, Location> locationsById, AccessContext context) {
        boolean canSeeDesk =
                canAccessOrderAt(context, order.getLocationId(), Permission.ORDER_VIEW);
        UUID effectiveFulfillmentId = order.effectiveFulfillmentLocationId();
        Location fulfillmentLoc = locationsById.get(effectiveFulfillmentId);
        String fulfillmentCode = fulfillmentLoc != null ? fulfillmentLoc.getCode() : null;
        String fulfillmentName = fulfillmentLoc != null ? fulfillmentLoc.getName() : null;

        int callAttempts = canSeeDesk ? callLogRepository.countByOrderId(order.getId()) : 0;
        PhoneRiskSnapshot risk =
                canSeeDesk
                        ? phoneRiskService.evaluate(order.getPhoneNormalized(), order.getId())
                        : null;
        OrderFlagsView flags =
                new OrderFlagsView(
                        canSeeDesk && order.isPriceMismatch(),
                        order.getPhoneNormalized() == null,
                        risk != null && risk.riskTier() == RiskTier.HIGH,
                        order.getCancellationRequestedAt() != null);
        return new OrderSummaryView(
                order.getId(),
                order.getOrderNumber(),
                order.getChannel(),
                order.getStatus(),
                order.getLocationId(),
                effectiveFulfillmentId,
                fulfillmentCode,
                fulfillmentName,
                order.getCustomerName(),
                order.getPhoneRaw(),
                order.getPhoneNormalized(),
                order.getDistrict(),
                order.getSourceLabel(),
                order.getExternalOrderId(),
                canSeeDesk ? order.getSubtotal() : null,
                canSeeDesk ? order.getDiscountTotal() : null,
                canSeeDesk ? order.getShippingFee() : null,
                canSeeDesk ? order.getTotal() : null,
                canSeeDesk ? order.getPaymentMode() : null,
                canSeeDesk ? order.getAdvanceAmount() : null,
                canSeeDesk ? order.getCodAmount() : null,
                flags,
                risk != null ? risk.riskTier() : null,
                callAttempts,
                order.getFollowUpAt(),
                order.getCancellationRequestedAt(),
                order.getCreatedAt(),
                order.getConfirmedAt(),
                order.getClosedAt());
    }

    OrderDetailView buildDetailView(AccessContext context, Order order) {
        boolean canSeeDesk =
                canAccessOrderAt(context, order.getLocationId(), Permission.ORDER_VIEW);
        boolean readOnlyBranchView = !canSeeDesk;
        boolean includeStock =
                canSeeDesk && context.can(Permission.INVENTORY_VIEW, order.getLocationId());

        UUID effectiveFulfillmentId = order.effectiveFulfillmentLocationId();
        List<Location> activeLocations = locationRepository.findByActiveTrueOrderByCodeAsc();
        Map<UUID, Location> locationsById = new HashMap<>();
        for (Location loc : locationRepository.findAll()) {
            locationsById.put(loc.getId(), loc);
        }
        Location fulfillmentLoc = locationsById.get(effectiveFulfillmentId);
        String fulfillmentCode = fulfillmentLoc != null ? fulfillmentLoc.getCode() : null;
        String fulfillmentName = fulfillmentLoc != null ? fulfillmentLoc.getName() : null;

        List<OrderLine> rawLines =
                orderLineRepository.findByOrderIdOrderByLineIndexAsc(order.getId());
        List<OrderLineView> lines = new ArrayList<>();
        Set<UUID> orderFulfillerIds = new LinkedHashSet<>();
        if (canSeeDesk) {
            for (Location loc : activeLocations) {
                orderFulfillerIds.add(loc.getId());
            }
        }

        for (OrderLine line : rawLines) {
            StockSnapshotView availability =
                    includeStock ? snapshotFor(order.getLocationId(), line.getVariantId()) : null;
            List<LocationStockAvailabilityView> locAvail = null;
            if (canSeeDesk) {
                locAvail =
                        buildPerLocationAvailability(
                                context,
                                order.getLocationId(),
                                line.getVariantId(),
                                line.getQuantity(),
                                activeLocations);
                Set<UUID> lineFulfillers = new LinkedHashSet<>();
                for (LocationStockAvailabilityView view : locAvail) {
                    if (Boolean.TRUE.equals(view.canFulfilLine())) {
                        lineFulfillers.add(view.locationId());
                    }
                }
                orderFulfillerIds.retainAll(lineFulfillers);
            }
            lines.add(
                    new OrderLineView(
                            line.getId(),
                            line.getLineIndex(),
                            line.getVariantId(),
                            line.getProductNameSnapshot(),
                            line.getSkuSnapshot(),
                            line.getBarcodeSnapshot(),
                            line.getColorSnapshot(),
                            line.getSizeSnapshot(),
                            line.getQuantity(),
                            canSeeDesk ? line.getUnitPrice() : null,
                            canSeeDesk ? line.getLineTotal() : null,
                            canSeeDesk ? line.getCatalogOnlinePrice() : null,
                            availability,
                            locAvail));
        }

        List<FulfillmentLocationRef> canFulfilLocations =
                canSeeDesk && !rawLines.isEmpty()
                        ? activeLocations.stream()
                                .filter(loc -> orderFulfillerIds.contains(loc.getId()))
                                .map(
                                        loc ->
                                                new FulfillmentLocationRef(
                                                        loc.getId(),
                                                        loc.getCode(),
                                                        loc.getName(),
                                                        loc.getLocationType().name()))
                                .toList()
                        : null;

        List<OrderCallLogView> callLogs = null;
        if (canSeeDesk) {
            List<OrderCallLog> rawCalls =
                    callLogRepository.findByOrderIdOrderByAttemptNumberAsc(order.getId());
            Map<UUID, String> usernames = new HashMap<>();
            callLogs = new ArrayList<>();
            for (OrderCallLog c : rawCalls) {
                String uname =
                        usernames.computeIfAbsent(
                                c.getCalledBy(),
                                uid ->
                                        userRepository
                                                .findById(uid)
                                                .map(AppUser::getUsername)
                                                .orElse("unknown"));
                callLogs.add(
                        new OrderCallLogView(
                                c.getId(),
                                c.getAttemptNumber(),
                                c.getResult(),
                                c.getNote(),
                                c.getFollowUpAt(),
                                c.getCalledBy(),
                                uname,
                                c.getCalledAt()));
            }
        }

        List<OrderStatusHistoryView> history =
                statusHistoryRepository.findByOrderIdOrderByCreatedAtAsc(order.getId()).stream()
                        .map(
                                h ->
                                        new OrderStatusHistoryView(
                                                h.getId(),
                                                h.getFromStatus(),
                                                h.getToStatus(),
                                                h.getChangedBy(),
                                                h.getActorLabel(),
                                                h.getReason(),
                                                h.getNote(),
                                                h.getCreatedAt()))
                        .toList();

        PhoneRiskSnapshot risk =
                canSeeDesk
                        ? phoneRiskService.evaluate(order.getPhoneNormalized(), order.getId())
                        : null;
        OrderFlagsView flags =
                new OrderFlagsView(
                        canSeeDesk && order.isPriceMismatch(),
                        order.getPhoneNormalized() == null,
                        risk != null && risk.riskTier() == RiskTier.HIGH,
                        order.getCancellationRequestedAt() != null);

        OrderPaymentPositionView paymentPosition =
                canSeeDesk ? paymentPositionService.computePositionView(order) : null;
        OrderShipmentPositionView shipmentPosition =
                canSeeDesk ? buildShipmentPosition(order) : null;

        return new OrderDetailView(
                order.getId(),
                order.getOrderNumber(),
                order.getChannel(),
                order.getStatus(),
                order.getLocationId(),
                effectiveFulfillmentId,
                fulfillmentCode,
                fulfillmentName,
                readOnlyBranchView,
                order.getCustomerId(),
                order.getCustomerName(),
                order.getPhoneRaw(),
                order.getPhoneNormalized(),
                order.getAddress(),
                order.getDistrict(),
                order.getNote(),
                order.getSourceLabel(),
                order.getExternalOrderId(),
                canSeeDesk ? order.getSubtotal() : null,
                canSeeDesk ? order.getDiscountTotal() : null,
                canSeeDesk ? order.getShippingFee() : null,
                canSeeDesk ? order.getTotal() : null,
                canSeeDesk ? order.getPaymentMode() : null,
                canSeeDesk ? order.getAdvanceAmount() : null,
                canSeeDesk ? order.getCodAmount() : null,
                canSeeDesk ? order.getClaimedAdvanceMethod() : null,
                canSeeDesk ? order.getClaimedAdvanceReference() : null,
                flags,
                risk != null ? risk.history() : null,
                risk != null ? risk.riskTier() : null,
                order.getFollowUpAt(),
                order.getCancellationRequestedAt(),
                order.getCancellationRequestNote(),
                order.getCreatedAt(),
                order.getConfirmedAt(),
                order.getClosedAt(),
                lines,
                callLogs,
                history,
                paymentPosition,
                paymentPosition != null ? paymentPosition.readyForShipment() : null,
                shipmentPosition != null ? shipmentPosition.activeShipment() : null,
                shipmentPosition,
                canFulfilLocations);
    }

    private void checkStockAndSuggestAlternatives(Location targetLoc, List<OrderLine> lines) {
        List<String> shortages = new ArrayList<>();
        for (OrderLine line : lines) {
            StockBalance bal =
                    inventoryService.balanceOfLocked(targetLoc.getId(), line.getVariantId());
            int onHand = bal == null ? 0 : bal.getOnHand();
            int reserved = bal == null ? 0 : bal.getReserved();
            int available = OnlineAvailabilityCalculator.availableAtLocation(onHand, reserved);
            if (available < line.getQuantity()) {
                shortages.add(
                        line.getSkuSnapshot()
                                + " (need "
                                + line.getQuantity()
                                + ", available "
                                + available
                                + ")");
            }
        }
        if (shortages.isEmpty()) {
            return;
        }
        List<Location> activeLocations = locationRepository.findByActiveTrueOrderByCodeAsc();
        List<String> canFulfilNames = new ArrayList<>();
        for (Location loc : activeLocations) {
            if (loc.getId().equals(targetLoc.getId())) {
                continue;
            }
            boolean allOk = true;
            for (OrderLine line : lines) {
                StockBalance bal = inventoryService.balanceOf(loc.getId(), line.getVariantId());
                int available =
                        OnlineAvailabilityCalculator.availableAtLocation(
                                bal == null ? 0 : bal.getOnHand(),
                                bal == null ? 0 : bal.getReserved());
                if (available < line.getQuantity()) {
                    allOk = false;
                    break;
                }
            }
            if (allOk) {
                canFulfilNames.add(loc.getName() + " (" + loc.getCode() + ")");
            }
        }
        String msg =
                "Insufficient stock at "
                        + targetLoc.getName()
                        + " for: "
                        + String.join(", ", shortages)
                        + "."
                        + (canFulfilNames.isEmpty()
                                ? ""
                                : " Can fully fulfil from: "
                                        + String.join(", ", canFulfilNames)
                                        + ".");
        throw new ConflictException(ErrorCodes.INSUFFICIENT_STOCK, msg);
    }

    private List<LocationStockAvailabilityView> buildPerLocationAvailability(
            AccessContext context,
            UUID deskLocationId,
            UUID variantId,
            int neededQty,
            List<Location> activeLocations) {
        List<LocationStockAvailabilityView> list = new ArrayList<>(activeLocations.size());
        for (Location loc : activeLocations) {
            StockBalance bal = inventoryService.balanceOf(loc.getId(), variantId);
            int onHand = bal == null ? 0 : bal.getOnHand();
            int reserved = bal == null ? 0 : bal.getReserved();
            int available = OnlineAvailabilityCalculator.availableAtLocation(onHand, reserved);
            boolean canSeeRaw = context.can(Permission.INVENTORY_VIEW, loc.getId());
            list.add(
                    new LocationStockAvailabilityView(
                            loc.getId(),
                            loc.getCode(),
                            loc.getName(),
                            loc.getLocationType().name(),
                            loc.getId().equals(deskLocationId),
                            loc.isSellsOnline(),
                            canSeeRaw ? onHand : null,
                            canSeeRaw ? reserved : null,
                            available,
                            available >= neededQty));
        }
        return list;
    }

    private boolean canAccessOrderAt(
            AccessContext context, UUID locationId, Permission permission) {
        if (context.isOwner()) {
            return true;
        }
        return context.isInScope(locationId) && context.can(permission, locationId);
    }

    private Map<UUID, Location> loadLocationsMap() {
        Map<UUID, Location> map = new HashMap<>();
        for (Location loc : locationRepository.findAll()) {
            map.put(loc.getId(), loc);
        }
        return map;
    }

    private boolean hasActiveShipment(UUID orderId) {
        for (Shipment shipment : shipmentRepository.findByOrderIdOrderByBookedAtDesc(orderId)) {
            ShipmentEvent latest =
                    shipmentEventRepository.findFirstByShipmentIdOrderByRecordedAtDesc(
                            shipment.getId());
            if (latest != null && latest.getStatus().isActive()) {
                return true;
            }
        }
        return false;
    }

    private OrderShipmentPositionView buildShipmentPosition(Order order) {
        List<Shipment> shipments =
                shipmentRepository.findByOrderIdOrderByBookedAtDesc(order.getId());
        ShipmentView active = null;
        ShipmentView latestView = null;
        boolean needsReview = false;
        for (Shipment shipment : shipments) {
            ShipmentEvent latestEvent =
                    shipmentEventRepository.findFirstByShipmentIdOrderByRecordedAtDesc(
                            shipment.getId());
            ShipmentStatus status = latestEvent == null ? null : latestEvent.getStatus();
            String rawStatus = latestEvent == null ? null : latestEvent.getRawStatus();
            ShipmentView view =
                    new ShipmentView(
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
            if (latestView == null) {
                latestView = view;
                needsReview =
                        latestEvent != null
                                && (latestEvent.isNeedsReview()
                                        || latestEvent.getStatus() == ShipmentStatus.UNKNOWN);
            }
            if (active == null && status != null && status.isActive()) {
                active = view;
            }
        }
        List<CourierBookingAttempt> attempts =
                bookingAttemptRepository.findByOrderIdOrderByStartedAtDesc(order.getId());
        CourierBookingAttempt latestAttempt = attempts.isEmpty() ? null : attempts.getFirst();
        boolean returnPending = order.getStatus() == OrderStatus.REFUSED;
        if (!returnPending && order.getStatus() == OrderStatus.DELIVERED && !shipments.isEmpty()) {
            Shipment latestEntity = shipments.getFirst();
            if (!partialReturnRepository
                    .findByShipmentIdOrderByOrderLineIdAsc(latestEntity.getId())
                    .isEmpty()) {
                returnPending = !shipmentReturnService.getProgress(latestEntity, order).complete();
            }
        }
        return new OrderShipmentPositionView(
                active != null,
                active,
                latestView,
                latestAttempt == null ? null : latestAttempt.getState().name(),
                latestAttempt == null ? null : latestAttempt.getErrorCode(),
                latestAttempt == null ? null : latestAttempt.getErrorMessage(),
                shipments.size(),
                needsReview,
                returnPending);
    }

    private StockSnapshotView snapshotFor(UUID warehouseId, UUID variantId) {
        StockBalance balance = inventoryService.balanceOf(warehouseId, variantId);
        int onHand = balance == null ? 0 : balance.getOnHand();
        int reserved = balance == null ? 0 : balance.getReserved();
        int safety =
                policyRepository
                        .findByLocationIdAndVariantId(warehouseId, variantId)
                        .map(InventoryPolicy::getOnlineSafetyStock)
                        .orElse(0);
        int softHolds = softHoldReader.softHoldForVariant(warehouseId, variantId);
        int available = OnlineAvailabilityCalculator.available(onHand, reserved, softHolds, safety);
        return new StockSnapshotView(onHand, reserved, softHolds, safety, available);
    }
}
