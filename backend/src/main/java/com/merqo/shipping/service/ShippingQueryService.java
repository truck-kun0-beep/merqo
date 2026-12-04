package com.merqo.shipping.service;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.merqo.access.AccessContext;
import com.merqo.access.Permission;
import com.merqo.common.error.ConflictException;
import com.merqo.common.error.ErrorCodes;
import com.merqo.common.error.NotFoundException;
import com.merqo.common.money.Money;
import com.merqo.common.time.BusinessTime;
import com.merqo.common.web.PageRequest;
import com.merqo.common.web.PageResponse;
import com.merqo.location.Location;
import com.merqo.location.LocationRepository;
import com.merqo.orders.Order;
import com.merqo.orders.OrderLine;
import com.merqo.orders.OrderLineRepository;
import com.merqo.orders.OrderRepository;
import com.merqo.orders.domain.OrderStatus;
import com.merqo.orders.domain.PhoneNumber;
import com.merqo.payments.OrderPaymentPositionService;
import com.merqo.settings.SettingKey;
import com.merqo.settings.SettingService;
import com.merqo.shipping.ShippingDtos.PackingLineView;
import com.merqo.shipping.ShippingDtos.ShipmentDetailView;
import com.merqo.shipping.ShippingDtos.ShipmentEventView;
import com.merqo.shipping.ShippingDtos.ShipmentListItemView;
import com.merqo.shipping.ShippingDtos.ShipmentReturnProgressView;
import com.merqo.shipping.ShippingDtos.ShipmentReturnReceiptView;
import com.merqo.shipping.ShippingDtos.ShipmentView;
import com.merqo.shipping.ShippingDtos.ShippingExceptionItemView;
import com.merqo.shipping.ShippingDtos.ShippingExceptionsView;
import com.merqo.shipping.ShippingDtos.ShippingSummaryView;
import com.merqo.shipping.domain.BookingOutcome;
import com.merqo.shipping.domain.Courier;
import com.merqo.shipping.domain.ShipmentStatus;
import com.merqo.shipping.domain.StaleShipmentPolicy;
import com.merqo.shipping.persistence.CourierBookingAttempt;
import com.merqo.shipping.persistence.CourierBookingAttemptRepository;
import com.merqo.shipping.persistence.Shipment;
import com.merqo.shipping.persistence.ShipmentEvent;
import com.merqo.shipping.persistence.ShipmentEventRepository;
import com.merqo.shipping.persistence.ShipmentRepository;
import com.merqo.shipping.persistence.ShipmentReturnReceipt;
import com.merqo.shipping.persistence.ShipmentReturnReceiptRepository;
import com.merqo.user.AppUser;
import com.merqo.user.AppUserRepository;

/**
 * Read-only query facade for shipment listing, detail views, summary counts, and shipping
 * exceptions within strict online-warehouse scope.
 */
@Service
public class ShippingQueryService {

    private final ShipmentRepository shipmentRepository;
    private final ShipmentEventRepository eventRepository;
    private final ShipmentReturnReceiptRepository receiptRepository;
    private final CourierBookingAttemptRepository attemptRepository;
    private final OrderRepository orderRepository;
    private final OrderLineRepository orderLineRepository;
    private final LocationRepository locationRepository;
    private final AppUserRepository userRepository;
    private final OrderPaymentPositionService paymentPositionService;
    private final ShipmentReturnService returnService;
    private final ShippingService shippingService;
    private final SettingService settingService;
    private final Clock clock;

    public ShippingQueryService(
            ShipmentRepository shipmentRepository,
            ShipmentEventRepository eventRepository,
            ShipmentReturnReceiptRepository receiptRepository,
            CourierBookingAttemptRepository attemptRepository,
            OrderRepository orderRepository,
            OrderLineRepository orderLineRepository,
            LocationRepository locationRepository,
            AppUserRepository userRepository,
            OrderPaymentPositionService paymentPositionService,
            ShipmentReturnService returnService,
            ShippingService shippingService,
            SettingService settingService,
            Clock clock) {
        this.shipmentRepository = shipmentRepository;
        this.eventRepository = eventRepository;
        this.receiptRepository = receiptRepository;
        this.attemptRepository = attemptRepository;
        this.orderRepository = orderRepository;
        this.orderLineRepository = orderLineRepository;
        this.locationRepository = locationRepository;
        this.userRepository = userRepository;
        this.paymentPositionService = paymentPositionService;
        this.returnService = returnService;
        this.shippingService = shippingService;
        this.settingService = settingService;
        this.clock = clock;
    }

    /** Lists shipments at the online warehouse with filtering and pagination. */
    @Transactional(readOnly = true)
    public PageResponse<ShipmentListItemView> listShipments(
            AccessContext context,
            Courier courier,
            String group,
            String orderNumber,
            String consignmentId,
            String phone,
            Boolean staleOnly,
            LocalDate fromDate,
            LocalDate toDate,
            PageRequest pageRequest) {
        Location warehouse = requireWarehouseView(context);
        int staleDays = settingService.get(SettingKey.SHIPPING_STALE_DAYS, Integer.class);
        Instant fromInstant = fromDate == null ? null : BusinessTime.startOfBusinessDay(fromDate);
        Instant toInstant = toDate == null ? null : BusinessTime.endOfBusinessDay(toDate);

        String normalizedOrderNum = trimToNullLower(orderNumber);
        String normalizedConsignment = trimToNullLower(consignmentId);
        String normalizedPhone = normalizePhoneFilter(phone);
        String normalizedGroup = trimToNullLower(group);

        List<Order> warehouseOrders =
                orderRepository.findAll(
                        (root, q, cb) -> cb.equal(root.get("locationId"), warehouse.getId()));
        Map<UUID, Order> orderMap = new HashMap<>(warehouseOrders.size());
        for (Order o : warehouseOrders) {
            orderMap.put(o.getId(), o);
        }

        List<Shipment> allShipments = shipmentRepository.findAll();
        allShipments.sort(Comparator.comparing(Shipment::getBookedAt).reversed());

        List<ShipmentListItemView> filtered = new ArrayList<>();
        for (Shipment shipment : allShipments) {
            Order order = orderMap.get(shipment.getOrderId());
            if (order == null) {
                continue;
            }
            if (courier != null && shipment.getCourier() != courier) {
                continue;
            }
            if (normalizedOrderNum != null
                    && !order.getOrderNumber()
                            .toLowerCase(Locale.ROOT)
                            .contains(normalizedOrderNum)) {
                continue;
            }
            if (normalizedConsignment != null
                    && !shipment.getConsignmentId()
                            .toLowerCase(Locale.ROOT)
                            .contains(normalizedConsignment)) {
                continue;
            }
            if (normalizedPhone != null
                    && (shipment.getRecipientPhone() == null
                            || !shipment.getRecipientPhone()
                                    .toLowerCase(Locale.ROOT)
                                    .contains(normalizedPhone))) {
                continue;
            }
            if (fromInstant != null && shipment.getBookedAt().isBefore(fromInstant)) {
                continue;
            }
            if (toInstant != null && !shipment.getBookedAt().isBefore(toInstant)) {
                continue;
            }

            List<ShipmentEvent> events =
                    eventRepository.findByShipmentIdOrderByRecordedAtAsc(shipment.getId());
            ShipmentEvent latest = events.isEmpty() ? null : events.getLast();
            ShipmentStatus status = latest == null ? null : latest.getStatus();
            String rawStatus = latest == null ? null : latest.getRawStatus();
            Instant latestAt = latest == null ? shipment.getBookedAt() : latest.getRecordedAt();
            boolean stale = StaleShipmentPolicy.isStale(status, latestAt, staleDays, clock);
            boolean mismatch = hasCollectedMismatch(shipment, order, events);
            boolean needsReview =
                    (latest != null && latest.isNeedsReview())
                            || status == ShipmentStatus.UNKNOWN
                            || mismatch;

            ShipmentReturnProgressView returnProgress = returnService.getProgress(shipment, order);
            boolean returnPending =
                    returnProgress.totalExpected() > 0 && !returnProgress.complete();

            if (Boolean.TRUE.equals(staleOnly) && !stale) {
                continue;
            }
            if (normalizedGroup != null
                    && !matchesGroup(
                            normalizedGroup,
                            status,
                            order.getStatus(),
                            stale,
                            needsReview,
                            returnPending)) {
                continue;
            }

            filtered.add(
                    new ShipmentListItemView(
                            shipment.getId(),
                            shipment.getShipmentNumber(),
                            order.getId(),
                            order.getOrderNumber(),
                            order.getStatus(),
                            shipment.getCourier(),
                            shipment.getConsignmentId(),
                            shipment.getTrackingCode(),
                            shipment.getRecipientName(),
                            shipment.getRecipientPhone(),
                            status,
                            rawStatus,
                            shipment.getSource().name(),
                            shipment.getCodAmount(),
                            shipment.getBookedAt(),
                            latestAt,
                            stale,
                            needsReview,
                            mismatch,
                            returnPending,
                            returnProgress.totalRemaining()));
        }

        int total = filtered.size();
        int page = Math.max(0, pageRequest.page());
        int size = Math.max(1, pageRequest.size());
        int fromIdx = Math.min(page * size, total);
        int toIdx = Math.min(fromIdx + size, total);
        List<ShipmentListItemView> slice = filtered.subList(fromIdx, toIdx);
        int totalPages = (int) Math.ceil((double) total / size);
        return new PageResponse<>(
                List.copyOf(slice), page, size, total, totalPages, page + 1 >= totalPages);
    }

    /** Returns full shipment detail, event timeline, return progress, and packing lines. */
    @Transactional(readOnly = true)
    public ShipmentDetailView getDetail(AccessContext context, UUID shipmentId) {
        Shipment shipment =
                shipmentRepository
                        .findById(shipmentId)
                        .orElseThrow(() -> new NotFoundException("Shipment not found."));
        Order order =
                orderRepository
                        .findById(shipment.getOrderId())
                        .orElseThrow(() -> new NotFoundException("Order not found."));
        requireWarehouseLocationAndPermission(
                context, order.getLocationId(), Permission.SHIPMENT_VIEW);

        int staleDays = settingService.get(SettingKey.SHIPPING_STALE_DAYS, Integer.class);
        List<ShipmentEvent> rawEvents =
                eventRepository.findByShipmentIdOrderByRecordedAtAsc(shipment.getId());
        ShipmentEvent latest = rawEvents.isEmpty() ? null : rawEvents.getLast();
        ShipmentStatus status = latest == null ? null : latest.getStatus();
        String rawStatus = latest == null ? null : latest.getRawStatus();
        Instant latestAt = latest == null ? shipment.getBookedAt() : latest.getRecordedAt();
        boolean stale = StaleShipmentPolicy.isStale(status, latestAt, staleDays, clock);
        boolean mismatch = hasCollectedMismatch(shipment, order, rawEvents);
        boolean needsReview =
                (latest != null && latest.isNeedsReview())
                        || status == ShipmentStatus.UNKNOWN
                        || mismatch;

        List<ShipmentReturnReceipt> rawReceipts =
                receiptRepository.findByShipmentIdOrderByReceivedAtAsc(shipment.getId());
        Map<UUID, String> usernames = loadUsernames(rawEvents, rawReceipts);

        List<ShipmentEventView> eventViews =
                rawEvents.stream()
                        .map(
                                e ->
                                        new ShipmentEventView(
                                                e.getId(),
                                                e.getStatus(),
                                                e.getRawStatus(),
                                                e.getSource().name(),
                                                e.getActorId(),
                                                e.getActorId() == null
                                                        ? "system"
                                                        : usernames.getOrDefault(
                                                                e.getActorId(), "unknown"),
                                                e.getOccurredAt(),
                                                e.getRecordedAt(),
                                                e.getReportedCollected(),
                                                e.getDeliveryCharge(),
                                                e.getReason(),
                                                e.getNote(),
                                                e.isNeedsReview()))
                        .toList();

        List<OrderLine> orderLines =
                orderLineRepository.findByOrderIdOrderByLineIndexAsc(order.getId());
        Map<UUID, OrderLine> lineById = new HashMap<>();
        List<PackingLineView> packingLines = new ArrayList<>(orderLines.size());
        for (OrderLine ol : orderLines) {
            lineById.put(ol.getId(), ol);
            packingLines.add(
                    new PackingLineView(
                            ol.getSkuSnapshot(),
                            ol.getProductNameSnapshot(),
                            ol.getColorSnapshot(),
                            ol.getSizeSnapshot(),
                            ol.getQuantity()));
        }

        List<ShipmentReturnReceiptView> receiptViews =
                rawReceipts.stream()
                        .map(
                                r -> {
                                    OrderLine line = lineById.get(r.getOrderLineId());
                                    return new ShipmentReturnReceiptView(
                                            r.getId(),
                                            r.getOrderLineId(),
                                            line == null ? null : line.getSkuSnapshot(),
                                            line == null ? null : line.getProductNameSnapshot(),
                                            r.getQuantity(),
                                            r.getReceivedBy(),
                                            usernames.getOrDefault(r.getReceivedBy(), "unknown"),
                                            r.getReceivedAt(),
                                            r.getNote());
                                })
                        .toList();

        ShipmentReturnProgressView returnProgress = returnService.getProgress(shipment, order);
        boolean supportsCancel = shippingService.provider(shipment.getCourier()).supportsCancel();
        Location fulfillmentLoc =
                locationRepository.findById(order.effectiveFulfillmentLocationId()).orElse(null);

        return new ShipmentDetailView(
                toShipmentView(shipment, status, rawStatus),
                order.getOrderNumber(),
                order.getStatus(),
                order.effectiveFulfillmentLocationId(),
                fulfillmentLoc != null ? fulfillmentLoc.getCode() : null,
                fulfillmentLoc != null ? fulfillmentLoc.getName() : null,
                order.getCustomerName(),
                shipment.getRecipientName(),
                shipment.getRecipientPhone(),
                shipment.getRecipientAddress(),
                shipment.getNote(),
                stale,
                needsReview,
                mismatch,
                supportsCancel,
                latestAt,
                eventViews,
                returnProgress,
                receiptViews,
                List.copyOf(packingLines));
    }

    /** Returns shipping queue counts at the online warehouse. */
    @Transactional(readOnly = true)
    public ShippingSummaryView summary(AccessContext context) {
        Location warehouse = requireWarehouseView(context);
        int staleDays = settingService.get(SettingKey.SHIPPING_STALE_DAYS, Integer.class);

        List<Order> orders =
                orderRepository.findAll(
                        (root, q, cb) -> cb.equal(root.get("locationId"), warehouse.getId()));
        Map<UUID, Order> orderMap = new HashMap<>(orders.size());
        long confirmedOrders = 0;
        long readyToShipOrders = 0;
        for (Order o : orders) {
            orderMap.put(o.getId(), o);
            if (o.getStatus() == OrderStatus.CONFIRMED) {
                confirmedOrders++;
            } else if (o.getStatus() == OrderStatus.READY_TO_SHIP) {
                readyToShipOrders++;
            }
        }

        long activeShipments = 0;
        long inTransitShipments = 0;
        long deliveredShipments = 0;
        long returnsAwaitingReceipt = 0;
        long staleCount = 0;

        for (Shipment s : shipmentRepository.findAll()) {
            Order order = orderMap.get(s.getOrderId());
            if (order == null) {
                continue;
            }
            ShipmentEvent latest =
                    eventRepository.findFirstByShipmentIdOrderByRecordedAtDesc(s.getId());
            ShipmentStatus status = latest == null ? null : latest.getStatus();
            Instant latestAt = latest == null ? s.getBookedAt() : latest.getRecordedAt();
            if (status != null && status.isActive()) {
                activeShipments++;
                if (status == ShipmentStatus.PICKED_UP
                        || status == ShipmentStatus.IN_TRANSIT
                        || status == ShipmentStatus.OUT_FOR_DELIVERY
                        || status == ShipmentStatus.ON_HOLD) {
                    inTransitShipments++;
                }
            }
            if (status == ShipmentStatus.DELIVERED) {
                deliveredShipments++;
            }
            if (StaleShipmentPolicy.isStale(status, latestAt, staleDays, clock)) {
                staleCount++;
            }
            ShipmentReturnProgressView rp = returnService.getProgress(s, order);
            if (rp.totalExpected() > 0 && !rp.complete()) {
                returnsAwaitingReceipt++;
            }
        }

        ShippingExceptionsView exceptions = buildExceptions(warehouse, staleDays);
        return new ShippingSummaryView(
                confirmedOrders,
                readyToShipOrders,
                activeShipments,
                inTransitShipments,
                deliveredShipments,
                returnsAwaitingReceipt,
                exceptions.totalCount(),
                staleCount);
    }

    /** Returns categorized actionable shipping exceptions at the online warehouse. */
    @Transactional(readOnly = true)
    public ShippingExceptionsView exceptions(AccessContext context) {
        Location warehouse = requireWarehouseView(context);
        int staleDays = settingService.get(SettingKey.SHIPPING_STALE_DAYS, Integer.class);
        return buildExceptions(warehouse, staleDays);
    }

    private ShippingExceptionsView buildExceptions(Location warehouse, int staleDays) {
        List<Order> orders =
                orderRepository.findAll(
                        (root, q, cb) -> cb.equal(root.get("locationId"), warehouse.getId()));
        Map<UUID, Order> orderMap = new HashMap<>(orders.size());
        for (Order o : orders) {
            orderMap.put(o.getId(), o);
        }

        List<ShippingExceptionItemView> failedOrUnknownBookings = new ArrayList<>();
        List<ShippingExceptionItemView> staleShipments = new ArrayList<>();
        List<ShippingExceptionItemView> needsReviewShipments = new ArrayList<>();
        List<ShippingExceptionItemView> collectedMismatchShipments = new ArrayList<>();
        List<ShippingExceptionItemView> unknownStatusShipments = new ArrayList<>();
        List<ShippingExceptionItemView> awaitingReturnReceipts = new ArrayList<>();
        List<ShippingExceptionItemView> allItems = new ArrayList<>();

        // 1. Booking attempts whose latest state for an unbooked ready order is FAILED or UNKNOWN
        Map<UUID, List<Shipment>> shipmentsByOrder = new HashMap<>();
        for (Shipment s : shipmentRepository.findAll()) {
            if (orderMap.containsKey(s.getOrderId())) {
                shipmentsByOrder.computeIfAbsent(s.getOrderId(), k -> new ArrayList<>()).add(s);
            }
        }

        for (Order order : orders) {
            if (order.getStatus() != OrderStatus.READY_TO_SHIP) {
                continue;
            }
            boolean hasActive = false;
            for (Shipment s : shipmentsByOrder.getOrDefault(order.getId(), List.of())) {
                ShipmentEvent ev =
                        eventRepository.findFirstByShipmentIdOrderByRecordedAtDesc(s.getId());
                if (ev != null && ev.getStatus().isActive()) {
                    hasActive = true;
                    break;
                }
            }
            if (hasActive) {
                continue;
            }
            List<CourierBookingAttempt> attempts =
                    attemptRepository.findByOrderIdOrderByStartedAtDesc(order.getId());
            if (!attempts.isEmpty()) {
                CourierBookingAttempt latestAttempt = attempts.getFirst();
                if (latestAttempt.getState() == BookingOutcome.FAILED
                        || latestAttempt.getState() == BookingOutcome.UNKNOWN) {
                    String type =
                            latestAttempt.getState() == BookingOutcome.UNKNOWN
                                    ? "BOOKING_UNKNOWN"
                                    : "BOOKING_FAILED";
                    ShippingExceptionItemView item =
                            new ShippingExceptionItemView(
                                    type,
                                    order.getId(),
                                    order.getOrderNumber(),
                                    null,
                                    null,
                                    latestAttempt.getCourier(),
                                    null,
                                    null,
                                    null,
                                    latestAttempt.getErrorCode(),
                                    latestAttempt.getErrorMessage(),
                                    latestAttempt.getFinishedAt() != null
                                            ? latestAttempt.getFinishedAt()
                                            : latestAttempt.getStartedAt(),
                                    0);
                    failedOrUnknownBookings.add(item);
                    allItems.add(item);
                }
            }
        }

        // 2. Shipment-level exceptions
        for (Map.Entry<UUID, List<Shipment>> entry : shipmentsByOrder.entrySet()) {
            Order order = orderMap.get(entry.getKey());
            for (Shipment s : entry.getValue()) {
                List<ShipmentEvent> events =
                        eventRepository.findByShipmentIdOrderByRecordedAtAsc(s.getId());
                ShipmentEvent latest = events.isEmpty() ? null : events.getLast();
                ShipmentStatus status = latest == null ? null : latest.getStatus();
                String rawStatus = latest == null ? null : latest.getRawStatus();
                Instant latestAt = latest == null ? s.getBookedAt() : latest.getRecordedAt();

                if (StaleShipmentPolicy.isStale(status, latestAt, staleDays, clock)) {
                    ShippingExceptionItemView item =
                            exceptionItem("STALE", order, s, status, rawStatus, latestAt, 0);
                    staleShipments.add(item);
                    allItems.add(item);
                }
                if (status == ShipmentStatus.UNKNOWN) {
                    ShippingExceptionItemView item =
                            exceptionItem(
                                    "UNKNOWN_STATUS", order, s, status, rawStatus, latestAt, 0);
                    unknownStatusShipments.add(item);
                    allItems.add(item);
                }
                if (hasCollectedMismatch(s, order, events)) {
                    ShippingExceptionItemView item =
                            exceptionItem(
                                    "COLLECTED_MISMATCH", order, s, status, rawStatus, latestAt, 0);
                    collectedMismatchShipments.add(item);
                    allItems.add(item);
                }
                if (latest != null
                        && latest.isNeedsReview()
                        && status == ShipmentStatus.PARTIAL_DELIVERED) {
                    ShippingExceptionItemView item =
                            exceptionItem(
                                    "PARTIAL_DELIVERY_REVIEW",
                                    order,
                                    s,
                                    status,
                                    rawStatus,
                                    latestAt,
                                    0);
                    needsReviewShipments.add(item);
                    allItems.add(item);
                } else if (latest != null
                        && latest.isNeedsReview()
                        && status != ShipmentStatus.UNKNOWN
                        && !hasCollectedMismatch(s, order, events)) {
                    ShippingExceptionItemView item =
                            exceptionItem("NEEDS_REVIEW", order, s, status, rawStatus, latestAt, 0);
                    needsReviewShipments.add(item);
                    allItems.add(item);
                }

                ShipmentReturnProgressView rp = returnService.getProgress(s, order);
                if (rp.totalExpected() > 0 && !rp.complete()) {
                    ShippingExceptionItemView item =
                            exceptionItem(
                                    "AWAITING_RETURN_RECEIPT",
                                    order,
                                    s,
                                    status,
                                    rawStatus,
                                    latestAt,
                                    rp.totalRemaining());
                    awaitingReturnReceipts.add(item);
                    allItems.add(item);
                }
            }
        }

        allItems.sort(Comparator.comparing(ShippingExceptionItemView::occurredAt).reversed());

        return new ShippingExceptionsView(
                allItems.size(),
                List.copyOf(failedOrUnknownBookings),
                List.copyOf(staleShipments),
                List.copyOf(needsReviewShipments),
                List.copyOf(collectedMismatchShipments),
                List.copyOf(unknownStatusShipments),
                List.copyOf(awaitingReturnReceipts),
                List.copyOf(allItems));
    }

    private static ShippingExceptionItemView exceptionItem(
            String type,
            Order order,
            Shipment s,
            ShipmentStatus status,
            String rawStatus,
            Instant occurredAt,
            int outstandingReturnQty) {
        return new ShippingExceptionItemView(
                type,
                order.getId(),
                order.getOrderNumber(),
                s.getId(),
                s.getShipmentNumber(),
                s.getCourier(),
                s.getConsignmentId(),
                status,
                rawStatus,
                null,
                null,
                occurredAt,
                outstandingReturnQty);
    }

    private boolean hasCollectedMismatch(
            Shipment shipment, Order order, List<ShipmentEvent> events) {
        for (ShipmentEvent e : events) {
            if ("COLLECTED_MISMATCH".equals(e.getReason())) {
                return true;
            }
            if (e.getStatus() == ShipmentStatus.DELIVERED
                    && e.isNeedsReview()
                    && e.getReportedCollected() != null
                    && Money.of(e.getReportedCollected())
                                    .compareTo(Money.of(shipment.getCodAmount()))
                            != 0) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesGroup(
            String group,
            ShipmentStatus status,
            OrderStatus orderStatus,
            boolean stale,
            boolean needsReview,
            boolean returnPending) {
        return switch (group) {
            case "ready" ->
                    status == ShipmentStatus.BOOKED || status == ShipmentStatus.PICKUP_PENDING;
            case "active" -> status != null && status.isActive();
            case "delivered" -> status == ShipmentStatus.DELIVERED;
            case "returns" ->
                    returnPending
                            || orderStatus == OrderStatus.REFUSED
                            || orderStatus == OrderStatus.RETURNED
                            || status == ShipmentStatus.DELIVERY_FAILED
                            || status == ShipmentStatus.RETURNING
                            || status == ShipmentStatus.RETURNED_TO_SENDER;
            case "exceptions" ->
                    stale
                            || needsReview
                            || returnPending
                            || status == ShipmentStatus.UNKNOWN
                            || status == ShipmentStatus.PARTIAL_DELIVERED;
            default -> true;
        };
    }

    private Location requireWarehouseView(AccessContext context) {
        Location warehouse =
                locationRepository
                        .findFirstByOnlineFulfillmentTrueAndActiveTrue()
                        .orElseThrow(
                                () ->
                                        new ConflictException(
                                                ErrorCodes.ONLINE_LOCATION_NOT_SET,
                                                "No active warehouse is configured for online"
                                                        + " fulfillment."));
        requireWarehouseLocationAndPermission(context, warehouse.getId(), Permission.SHIPMENT_VIEW);
        return warehouse;
    }

    private static void requireWarehouseLocationAndPermission(
            AccessContext context, UUID locationId, Permission permission) {
        if (context.isOwner()) {
            return;
        }
        context.requireInScope(locationId);
        context.require(permission, locationId);
    }

    private Map<UUID, String> loadUsernames(
            List<ShipmentEvent> events, List<ShipmentReturnReceipt> receipts) {
        List<UUID> ids = new ArrayList<>();
        for (ShipmentEvent e : events) {
            if (e.getActorId() != null) {
                ids.add(e.getActorId());
            }
        }
        for (ShipmentReturnReceipt r : receipts) {
            ids.add(r.getReceivedBy());
        }
        if (ids.isEmpty()) {
            return Map.of();
        }
        Map<UUID, String> names = new LinkedHashMap<>();
        for (AppUser u : userRepository.findAllById(ids)) {
            names.put(u.getId(), u.getUsername());
        }
        return names;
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

    private static String trimToNullLower(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return raw.trim().toLowerCase(Locale.ROOT);
    }

    private static String normalizePhoneFilter(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        PhoneNumber parsed = PhoneNumber.parse(raw.trim());
        if (parsed.normalized() != null) {
            return parsed.normalized().toLowerCase(Locale.ROOT);
        }
        return raw.trim().toLowerCase(Locale.ROOT);
    }
}
