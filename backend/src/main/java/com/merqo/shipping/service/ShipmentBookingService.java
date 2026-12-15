package com.merqo.shipping.service;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

import jakarta.servlet.http.HttpServletRequest;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.merqo.access.AccessContext;
import com.merqo.access.Permission;
import com.merqo.audit.AuditAction;
import com.merqo.audit.AuditEvent;
import com.merqo.audit.AuditService;
import com.merqo.common.error.ConflictException;
import com.merqo.common.error.ErrorCodes;
import com.merqo.common.error.NotFoundException;
import com.merqo.common.error.ValidationException;
import com.merqo.common.money.Money;
import com.merqo.orders.Order;
import com.merqo.orders.OrderLine;
import com.merqo.orders.OrderLineRepository;
import com.merqo.orders.OrderRepository;
import com.merqo.orders.OrderStatusHistory;
import com.merqo.orders.OrderStatusHistoryRepository;
import com.merqo.orders.domain.OrderStatus;
import com.merqo.orders.domain.OrderTransitions;
import com.merqo.orders.domain.PhoneNumber;
import com.merqo.payments.OrderPaymentPositionService;
import com.merqo.payments.domain.OrderPaymentPosition;
import com.merqo.settings.SettingKey;
import com.merqo.settings.SettingService;
import com.merqo.shipping.ShippingDtos.BookingCheckView;
import com.merqo.shipping.ShippingDtos.BookingPrefillView;
import com.merqo.shipping.ShippingDtos.LocationCandidateView;
import com.merqo.shipping.ShippingDtos.ShipmentCancelView;
import com.merqo.shipping.ShippingDtos.ShipmentView;
import com.merqo.shipping.domain.AddressMatcher;
import com.merqo.shipping.domain.BookingOutcome;
import com.merqo.shipping.domain.BookingPrefillBuilder;
import com.merqo.shipping.domain.BookingPrefillBuilder.PrefillLine;
import com.merqo.shipping.domain.BookingRequest;
import com.merqo.shipping.domain.BookingResult;
import com.merqo.shipping.domain.BookingRetryPolicy;
import com.merqo.shipping.domain.CodAmountPolicy;
import com.merqo.shipping.domain.Courier;
import com.merqo.shipping.domain.CourierException;
import com.merqo.shipping.domain.CourierProvider;
import com.merqo.shipping.domain.CourierUnavailableException;
import com.merqo.shipping.domain.LocationCandidate;
import com.merqo.shipping.domain.LocationCandidate.LocationKind;
import com.merqo.shipping.domain.ReadyForShipmentGuard;
import com.merqo.shipping.domain.ShipmentStatus;
import com.merqo.shipping.domain.ShippingRuleException;
import com.merqo.shipping.persistence.CourierBookingAttempt;
import com.merqo.shipping.persistence.CourierBookingAttemptRepository;
import com.merqo.shipping.persistence.Shipment;
import com.merqo.shipping.persistence.ShipmentEvent;
import com.merqo.shipping.persistence.ShipmentEventRepository;
import com.merqo.shipping.persistence.ShipmentRepository;
import com.merqo.tenancy.NumberService;

/**
 * Books parcels with a courier, and holds the rules around it.
 *
 * <p>Responsibility: mark an order ready to ship, build the booking form out of the order, book the
 * parcel, look a parcel up after a timeout, record a consignment number by hand and cancel a parcel
 * that was not picked up yet.
 *
 * <p>The most important rule of this class is the transaction boundary of a booking:
 *
 * <ol>
 *   <li>The order is validated and locked briefly.
 *   <li>The attempt is written in its own transaction, and the transaction is closed.
 *   <li>Only then the courier is called. No database transaction and no connection is open during
 *       the call, so a slow courier never holds the pool and never holds a row lock.
 *   <li>The result is written in a new transaction.
 * </ol>
 *
 * <p>Because the call sits between two transactions, a crash in the middle leaves an attempt in the
 * state {@code REQUESTED}. The staff then use the check of the booking, which asks the courier
 * whether it has the parcel. That is the only way out of an unknown outcome, and it is why a second
 * parcel is never booked for one order.
 *
 * <p>The COD amount is always computed by the server out of the payment position of the order. A
 * number sent by the browser is ignored, so a tampered request cannot change the cash the courier
 * collects.
 *
 * <p>OOP concepts demonstrated:
 *
 * <ul>
 *   <li><b>Service / transaction boundary</b> - the class owns the order of the three transactions.
 *   <li><b>Dependency injection</b> - the collaborators arrive through the constructor.
 *   <li><b>Facade</b> - the controller asks this service and never touches a repository.
 * </ul>
 */
@Service
public class ShipmentBookingService {

    private static final Logger log = LoggerFactory.getLogger(ShipmentBookingService.class);

    /** The states of an attempt that block a new booking of the same order. */
    private static final List<BookingOutcome> OPEN_STATES =
            List.of(BookingOutcome.REQUESTED, BookingOutcome.UNKNOWN);

    private final OrderRepository orderRepository;
    private final OrderLineRepository orderLineRepository;
    private final OrderStatusHistoryRepository statusHistoryRepository;
    private final OrderPaymentPositionService paymentPositionService;
    private final ShipmentRepository shipmentRepository;
    private final ShipmentEventRepository eventRepository;
    private final CourierBookingAttemptRepository attemptRepository;
    private final ShippingService shippingService;
    private final CourierLocationService locationService;
    private final SettingService settingService;
    private final AuditService auditService;
    private final NumberService numberService;
    private final Clock clock;

    /**
     * The transaction that holds one step of a booking.
     *
     * <p>The booking never runs inside a caller transaction. Every step opens its own transaction
     * and closes it again, so the courier is called with no transaction and no connection open.
     */
    private final TransactionTemplate ownTransaction;

    /**
     * Creates the service.
     *
     * @param orderRepository the orders
     * @param orderLineRepository the lines of the orders
     * @param statusHistoryRepository the status timeline of the orders
     * @param paymentPositionService the derived payment position of an order
     * @param shipmentRepository the parcels
     * @param eventRepository the timeline of the parcels
     * @param attemptRepository the booking attempts
     * @param shippingService the courier registry
     * @param locationService the cached location directory
     * @param settingService the business settings
     * @param auditService the audit log
     * @param clock the clock
     * @param transactionManager the transaction manager of the application
     */
    public ShipmentBookingService(
            OrderRepository orderRepository,
            OrderLineRepository orderLineRepository,
            OrderStatusHistoryRepository statusHistoryRepository,
            OrderPaymentPositionService paymentPositionService,
            ShipmentRepository shipmentRepository,
            ShipmentEventRepository eventRepository,
            CourierBookingAttemptRepository attemptRepository,
            ShippingService shippingService,
            CourierLocationService locationService,
            SettingService settingService,
            AuditService auditService,
            NumberService numberService,
            Clock clock,
            PlatformTransactionManager transactionManager) {
        this.orderRepository = orderRepository;
        this.orderLineRepository = orderLineRepository;
        this.statusHistoryRepository = statusHistoryRepository;
        this.paymentPositionService = paymentPositionService;
        this.shipmentRepository = shipmentRepository;
        this.eventRepository = eventRepository;
        this.attemptRepository = attemptRepository;
        this.shippingService = shippingService;
        this.locationService = locationService;
        this.settingService = settingService;
        this.auditService = auditService;
        this.numberService = numberService;
        this.clock = clock;
        this.ownTransaction = new TransactionTemplate(transactionManager);
        this.ownTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    // -----------------------------------------------------------------------
    // Marking an order ready to ship.
    // -----------------------------------------------------------------------

    /**
     * Marks an order ready to ship.
     *
     * <p>The order has to be confirmed, its payment has to be settled and its phone number has to
     * be a valid mobile number, because the rider calls it before the delivery.
     *
     * @param context the access context of the caller
     * @param orderId the order
     * @param request the current request
     * @return the status the order has now
     */
    @Transactional
    public OrderStatus markReady(AccessContext context, UUID orderId, HttpServletRequest request) {
        Order order = loadOrder(context, orderId, Permission.SHIPMENT_BOOK, true);
        OrderStatus previous = order.getStatus();
        OrderTransitions.requireTransition(previous, OrderStatus.READY_TO_SHIP);

        OrderPaymentPosition position = paymentPositionService.computePosition(order);
        ReadyForShipmentGuard.requireReady(previous, position, order.getPhoneNormalized());

        Instant now = Instant.now(clock);
        order.setStatus(OrderStatus.READY_TO_SHIP);
        orderRepository.save(order);

        statusHistoryRepository.save(
                new OrderStatusHistory(
                        UUID.randomUUID(),
                        order.getId(),
                        previous,
                        OrderStatus.READY_TO_SHIP,
                        context.getUserId(),
                        "user:" + context.getUsername(),
                        "ORDER_MARKED_READY",
                        null,
                        now));

        auditService.record(
                new AuditEvent.Builder(AuditAction.ORDER_MARKED_READY, "order")
                        .entityId(order.getId())
                        .locationId(order.getLocationId())
                        .actor(context.getUserId(), context.getUsername())
                        .added("orderNumber", order.getOrderNumber())
                        .changed("status", previous.name(), OrderStatus.READY_TO_SHIP.name())
                        .build(),
                request);

        return OrderStatus.READY_TO_SHIP;
    }

    /**
     * Takes the ready to ship mark off an order again.
     *
     * <p>The order goes back to {@code CONFIRMED} and keeps its stock reservation. It is only
     * possible while no active shipment exists, because a parcel that is already on its way may not
     * be un-booked.
     *
     * @param context the access context of the caller
     * @param orderId the order
     * @param request the current request
     * @return the status the order has now
     */
    @Transactional
    public OrderStatus unmarkReady(
            AccessContext context, UUID orderId, HttpServletRequest request) {
        Order order = loadOrder(context, orderId, Permission.SHIPMENT_BOOK, true);
        OrderStatus previous = order.getStatus();
        OrderTransitions.requireTransition(previous, OrderStatus.CONFIRMED);

        if (hasActiveShipment(order.getId())) {
            throw new ShippingRuleException(
                    ErrorCodes.SHIPMENT_ACTIVE,
                    409,
                    "This order already has a parcel on its way. Cancel the parcel first.");
        }

        Instant now = Instant.now(clock);
        order.setStatus(OrderStatus.CONFIRMED);
        orderRepository.save(order);

        statusHistoryRepository.save(
                new OrderStatusHistory(
                        UUID.randomUUID(),
                        order.getId(),
                        previous,
                        OrderStatus.CONFIRMED,
                        context.getUserId(),
                        "user:" + context.getUsername(),
                        "ORDER_UNMARKED_READY",
                        null,
                        now));

        auditService.record(
                new AuditEvent.Builder(AuditAction.ORDER_UNMARKED_READY, "order")
                        .entityId(order.getId())
                        .locationId(order.getLocationId())
                        .actor(context.getUserId(), context.getUsername())
                        .added("orderNumber", order.getOrderNumber())
                        .changed("status", previous.name(), OrderStatus.CONFIRMED.name())
                        .build(),
                request);

        return OrderStatus.CONFIRMED;
    }

    // -----------------------------------------------------------------------
    // The booking form.
    // -----------------------------------------------------------------------

    /**
     * Lists every parcel booked for an order, newest first.
     *
     * @param context the access context of the caller
     * @param orderId the order
     * @return the parcels
     */
    @Transactional(readOnly = true)
    public List<ShipmentView> listByOrder(AccessContext context, UUID orderId) {
        Order order = loadOrder(context, orderId, Permission.SHIPMENT_VIEW, false);
        List<Shipment> shipments =
                shipmentRepository.findByOrderIdOrderByBookedAtDesc(order.getId());
        List<ShipmentView> views = new ArrayList<>(shipments.size());
        for (Shipment shipment : shipments) {
            ShipmentEvent latest =
                    eventRepository.findFirstByShipmentIdOrderByRecordedAtDesc(shipment.getId());
            ShipmentStatus status = latest == null ? null : latest.getStatus();
            String rawStatus = latest == null ? null : latest.getRawStatus();
            views.add(toShipmentView(shipment, status, rawStatus));
        }
        return List.copyOf(views);
    }

    /**
     * Builds the booking form of an order, already filled in.
     *
     * <p>The COD amount is the cash the order still owes, computed by the server. The location
     * candidates come from the cached directory of the courier and are ranked against the address
     * of the order, so the staff sees the best match first.
     *
     * @param context the access context of the caller
     * @param orderId the order
     * @param courier the courier the form is filled in for
     * @return the filled in form
     */
    @Transactional
    public BookingPrefillView prefill(AccessContext context, UUID orderId, Courier courier) {
        Order order = loadOrder(context, orderId, Permission.SHIPMENT_BOOK, false);
        OrderPaymentPosition position = paymentPositionService.computePosition(order);

        List<PrefillLine> lines = prefillLines(order.getId());
        BigDecimal weightKg = defaultWeightKg();
        Money codAmount = CodAmountPolicy.amountToCollect(position.codUncollected());
        boolean locationMatched = false;

        List<LocationCandidateView> cities = List.of();
        List<LocationCandidateView> zones = List.of();
        List<LocationCandidateView> areas = List.of();
        if (courier.needsLocationIds()) {
            if (!locationService.hasCities(courier)) {
                locationService.cities(courier);
            }
            cities =
                    candidateViews(
                            locationService.rankedCandidates(
                                    courier,
                                    order.getDistrict(),
                                    order.getAddress(),
                                    LocationKind.CITY));
            zones =
                    candidateViews(
                            locationService.rankedCandidates(
                                    courier,
                                    order.getDistrict(),
                                    order.getAddress(),
                                    LocationKind.ZONE));
            areas =
                    candidateViews(
                            locationService.rankedCandidates(
                                    courier,
                                    order.getDistrict(),
                                    order.getAddress(),
                                    LocationKind.AREA));
            locationMatched =
                    !cities.isEmpty() && !zones.isEmpty() && areas.isEmpty()
                            ? cities.getFirst().selected() && zones.getFirst().selected()
                            : !cities.isEmpty()
                                    && !zones.isEmpty()
                                    && !areas.isEmpty()
                                    && cities.getFirst().selected()
                                    && zones.getFirst().selected()
                                    && areas.getFirst().selected();
        }

        BookingPrefillBuilder.BookingPrefill prefill =
                BookingPrefillBuilder.build(
                        courier,
                        order.getCustomerName(),
                        order.getPhoneNormalized(),
                        order.getAddress(),
                        lines,
                        weightKg.doubleValue(),
                        codAmount,
                        position.readyForShipment(),
                        locationMatched,
                        order.getOrderNumber(),
                        order.getNote());

        return new BookingPrefillView(
                order.getId(),
                order.getOrderNumber(),
                courier,
                prefill.recipientName(),
                prefill.recipientPhone(),
                prefill.recipientAddress(),
                prefill.itemSummary(),
                prefill.weightKg(),
                prefill.codAmount().amount(),
                true,
                prefill.merchantRef(),
                prefill.note(),
                prefill.warnings(),
                cities,
                zones,
                areas,
                position.readyForShipment());
    }

    // -----------------------------------------------------------------------
    // Booking.
    // -----------------------------------------------------------------------

    /**
     * Books a parcel with a courier.
     *
     * <p>The three transactions of a booking are described at the top of this class. The call to
     * the courier happens between them, so no transaction is open while the courier is asked.
     *
     * @param context the access context of the caller
     * @param orderId the order
     * @param courier the courier
     * @param recipientName the name of the recipient, which staff may correct
     * @param recipientPhone the phone number of the recipient, which staff may correct
     * @param recipientAddress the address of the recipient, which staff may correct
     * @param cityId the courier city identifier, may be {@code null}
     * @param zoneId the courier zone identifier, may be {@code null}
     * @param areaId the courier area identifier, may be {@code null}
     * @param itemSummary the summary of the goods, may be {@code null}
     * @param weightKg the weight of the parcel, may be {@code null}
     * @param note the note for the rider, may be {@code null}
     * @param idempotencyKey the key that makes the booking repeatable
     * @param request the current request
     * @return the parcel that was booked
     */
    public ShipmentView book(
            AccessContext context,
            UUID orderId,
            Courier courier,
            String recipientName,
            String recipientPhone,
            String recipientAddress,
            String cityId,
            String zoneId,
            String areaId,
            String itemSummary,
            BigDecimal weightKg,
            String note,
            String idempotencyKey,
            HttpServletRequest request) {
        String key = requireIdempotencyKey(idempotencyKey);

        // Step 1: validate the booking, lock the order and write the attempt in one
        // short transaction. The lock is released when the transaction ends, so a
        // second booking for the same order waits here and is then refused.
        BookingPreparation preparation =
                ownTransaction.execute(
                        status ->
                                prepareAndStartBooking(
                                        context,
                                        orderId,
                                        courier,
                                        recipientName,
                                        recipientPhone,
                                        recipientAddress,
                                        cityId,
                                        zoneId,
                                        areaId,
                                        itemSummary,
                                        weightKg,
                                        note,
                                        key));

        // The same idempotency key always gives the same result.
        if (preparation.existingShipment() != null) {
            return preparation.existingShipment();
        }

        CourierBookingAttempt attempt = preparation.startedAttempt();

        // Step 2: call the courier. No transaction and no connection is open here.
        BookingResult result;
        try {
            result = callCourier(preparation);
        } catch (CourierException failure) {
            failAttemptInOwnTransaction(
                    context,
                    attempt.getId(),
                    preparation.order().getLocationId(),
                    preparation.order().getOrderNumber(),
                    preparation.courier(),
                    failure,
                    request);
            throw failure;
        } catch (RuntimeException failure) {
            failAttemptInOwnTransaction(
                    context,
                    attempt.getId(),
                    preparation.order().getLocationId(),
                    preparation.order().getOrderNumber(),
                    preparation.courier(),
                    null,
                    request);
            throw failure;
        }

        // Step 3: write the result in a new transaction.
        return ownTransaction.execute(
                status -> finishBooking(context, preparation, attempt, result, request));
    }

    /**
     * Records a consignment number that staff wrote down by hand.
     *
     * <p>This is the way out when the courier API is down or the credentials are missing. The
     * parcel is tracked from then on like any other parcel.
     *
     * @param context the access context of the caller
     * @param orderId the order
     * @param courier the courier
     * @param consignmentId the identifier of the parcel at the courier
     * @param trackingCode the tracking code of the parcel, may be {@code null}
     * @param deliveryCharge the delivery charge the courier reported, may be {@code null}
     * @param note the note, may be {@code null}
     * @param request the current request
     * @return the parcel that was recorded
     */
    @Transactional
    public ShipmentView recordManual(
            AccessContext context,
            UUID orderId,
            Courier courier,
            String consignmentId,
            String trackingCode,
            BigDecimal deliveryCharge,
            String note,
            HttpServletRequest request) {
        Order order = loadOrder(context, orderId, Permission.SHIPMENT_BOOK, true);
        if (order.getStatus() != OrderStatus.READY_TO_SHIP) {
            throw new ShippingRuleException(
                    ErrorCodes.INVALID_TRANSITION,
                    409,
                    "Only an order that is ready to ship may get a parcel.");
        }
        if (hasActiveShipment(order.getId())) {
            throw new ShippingRuleException(
                    ErrorCodes.SHIPMENT_EXISTS, 409, "This order already has an active parcel.");
        }
        if (consignmentId == null || consignmentId.isBlank()) {
            throw new ValidationException(
                    ErrorCodes.VALIDATION_FAILED, "The consignment number is required.");
        }
        String cleanConsignment = consignmentId.trim();
        if (shipmentRepository
                .findByCourierAndConsignmentId(courier, cleanConsignment)
                .isPresent()) {
            throw new ConflictException(
                    ErrorCodes.DUPLICATE_REFERENCE,
                    "A parcel with this consignment number already exists for this courier.");
        }

        OrderPaymentPosition position = paymentPositionService.computePosition(order);
        Money codAmount = CodAmountPolicy.amountToCollect(position.codUncollected());
        Instant now = Instant.now(clock);

        Shipment shipment =
                new Shipment(
                        UUID.randomUUID(),
                        nextShipmentNumber(),
                        order.getId(),
                        courier,
                        Shipment.Source.MANUAL,
                        cleanConsignment,
                        trimToNull(trackingCode),
                        order.getOrderNumber(),
                        order.getCustomerName(),
                        order.getPhoneNormalized(),
                        order.getAddress(),
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        codAmount.amount(),
                        defaultWeightKg(),
                        null,
                        trimToNull(note),
                        context.getUserId(),
                        now,
                        null);
        shipmentRepository.save(shipment);

        eventRepository.save(
                new ShipmentEvent(
                        UUID.randomUUID(),
                        shipment.getId(),
                        ShipmentStatus.BOOKED,
                        "Booked",
                        ShipmentEvent.Source.BOOKING,
                        context.getUserId(),
                        now,
                        now,
                        null,
                        deliveryCharge,
                        "MANUAL_CONSIGNMENT",
                        trimToNull(note),
                        false,
                        null));

        auditService.record(
                new AuditEvent.Builder(AuditAction.SHIPMENT_MANUAL_RECORDED, "shipment")
                        .entityId(shipment.getId())
                        .locationId(order.getLocationId())
                        .actor(context.getUserId(), context.getUsername())
                        .added("orderNumber", order.getOrderNumber())
                        .added("courier", courier.name())
                        .added("consignmentId", cleanConsignment)
                        .added("shipmentNumber", shipment.getShipmentNumber())
                        .build(),
                request);

        return toShipmentView(shipment, ShipmentStatus.BOOKED, "Booked");
    }

    /**
     * Looks a parcel up with the courier, so an unknown booking attempt can be settled.
     *
     * <p>When the courier has the parcel, the attempt becomes a success and the parcel is adopted.
     * When the courier definitely has none, the attempt becomes a failure and a new booking is
     * allowed.
     *
     * @param context the access context of the caller
     * @param orderId the order
     * @param request the current request
     * @return what the check found
     */
    @Transactional
    public BookingCheckView checkBooking(
            AccessContext context, UUID orderId, HttpServletRequest request) {
        Order order = loadOrder(context, orderId, Permission.SHIPMENT_BOOK, true);
        String merchantRef = order.getOrderNumber();

        List<CourierBookingAttempt> attempts =
                attemptRepository.findByOrderIdOrderByStartedAtDesc(order.getId());
        if (attempts.isEmpty()) {
            return new BookingCheckView(
                    order.getId(),
                    null,
                    merchantRef,
                    null,
                    null,
                    true,
                    "This order was never booked, so there is nothing to check.");
        }

        CourierBookingAttempt latest = attempts.getFirst();
        Courier courier = latest.getCourier();

        if (latest.getState() == BookingOutcome.SUCCEEDED && latest.getShipmentId() != null) {
            Shipment existing =
                    shipmentRepository
                            .findById(latest.getShipmentId())
                            .orElseThrow(() -> new NotFoundException("Shipment not found."));
            ShipmentEvent latestEvent =
                    eventRepository.findFirstByShipmentIdOrderByRecordedAtDesc(existing.getId());
            ShipmentStatus status =
                    latestEvent == null ? ShipmentStatus.BOOKED : latestEvent.getStatus();
            String rawStatus = latestEvent == null ? "Booked" : latestEvent.getRawStatus();
            return new BookingCheckView(
                    order.getId(),
                    courier,
                    merchantRef,
                    toShipmentView(existing, status, rawStatus),
                    BookingOutcome.SUCCEEDED.name(),
                    true,
                    "This booking already succeeded.");
        }

        if (latest.getState() == BookingOutcome.FAILED) {
            return new BookingCheckView(
                    order.getId(),
                    courier,
                    merchantRef,
                    null,
                    BookingOutcome.FAILED.name(),
                    true,
                    "The last booking attempt failed. The order may be booked again.");
        }

        Optional<BookingResult> found;
        try {
            found = shippingService.provider(courier).findByMerchantRef(merchantRef);
        } catch (CourierException failure) {
            throw failure;
        }

        if (found.isPresent()) {
            BookingResult result = found.get();
            Shipment shipment = findOrCreateShipmentFromLookup(context, order, result);
            latest.finish(
                    BookingOutcome.SUCCEEDED, null, null, shipment.getId(), Instant.now(clock));
            attemptRepository.save(latest);

            auditService.record(
                    new AuditEvent.Builder(AuditAction.SHIPMENT_BOOKED, "shipment")
                            .entityId(shipment.getId())
                            .locationId(order.getLocationId())
                            .actor(context.getUserId(), context.getUsername())
                            .added("orderNumber", order.getOrderNumber())
                            .added("courier", courier.name())
                            .added("consignmentId", shipment.getConsignmentId())
                            .added("adopted", true)
                            .build(),
                    request);

            ShipmentStatus adoptedStatus =
                    result.status() == null ? ShipmentStatus.BOOKED : result.status();
            return new BookingCheckView(
                    order.getId(),
                    courier,
                    merchantRef,
                    toShipmentView(shipment, adoptedStatus, result.rawStatus()),
                    BookingOutcome.SUCCEEDED.name(),
                    true,
                    "The courier has the parcel. The booking was adopted.");
        }

        BookingOutcome newState =
                BookingRetryPolicy.stateAfterLookup(BookingOutcome.UNKNOWN, false);
        latest.finish(newState, null, null, null, Instant.now(clock));
        attemptRepository.save(latest);

        return new BookingCheckView(
                order.getId(),
                courier,
                merchantRef,
                null,
                newState.name(),
                true,
                "The courier does not have the parcel. The order may be booked again.");
    }

    /**
     * Cancels a parcel that was not picked up yet.
     *
     * <p>When the courier has no cancel call, staff have to cancel the parcel in the courier panel
     * and confirm it here. The order stays ready to ship and may be booked again.
     *
     * @param context the access context of the caller
     * @param shipmentId the parcel
     * @param cancelledInCourierPanel whether staff cancelled the parcel in the courier panel
     * @param note the note, may be {@code null}
     * @param request the current request
     * @return the parcel after the cancel
     */
    @Transactional
    public ShipmentCancelView cancelShipment(
            AccessContext context,
            UUID shipmentId,
            boolean cancelledInCourierPanel,
            String note,
            HttpServletRequest request) {
        Shipment shipment =
                shipmentRepository
                        .findByIdForUpdate(shipmentId)
                        .orElseThrow(() -> new NotFoundException("Shipment not found."));
        Order order =
                orderRepository
                        .findById(shipment.getOrderId())
                        .orElseThrow(() -> new NotFoundException("Order not found."));
        requireLocation(context, order.getLocationId(), Permission.SHIPMENT_UPDATE);

        ShipmentStatus current = currentStatus(shipment.getId());
        if (current == null) {
            throw new ShippingRuleException(
                    ErrorCodes.SHIPMENT_NOT_ACTIVE, 409, "This parcel has no status yet.");
        }
        if (!current.isActive()) {
            throw new ShippingRuleException(
                    ErrorCodes.SHIPMENT_NOT_CANCELLABLE,
                    409,
                    "This parcel may not be cancelled any more, because it is already "
                            + current.name().toLowerCase(Locale.ROOT)
                            + ".");
        }
        if (current.getRank() >= ShipmentStatus.PICKED_UP.getRank()) {
            throw new ShippingRuleException(
                    ErrorCodes.SHIPMENT_NOT_CANCELLABLE,
                    409,
                    "This parcel was already picked up, so it may not be cancelled any more.");
        }

        CourierProvider provider = shippingService.provider(shipment.getCourier());
        String courierMessage = null;
        if (provider.supportsCancel()) {
            provider.cancel(shipment.getConsignmentId());
        } else {
            if (!cancelledInCourierPanel) {
                throw new ShippingRuleException(
                        ErrorCodes.SHIPMENT_NOT_CANCELLABLE,
                        409,
                        "This courier cannot cancel a parcel through its API. Cancel the parcel in"
                                + " the courier panel first and confirm it here.");
            }
            if (note == null || note.isBlank()) {
                throw new ValidationException(
                        ErrorCodes.REASON_REQUIRED,
                        "A note is required when confirming cancellation in the courier panel.");
            }
        }

        Instant now = Instant.now(clock);
        eventRepository.save(
                new ShipmentEvent(
                        UUID.randomUUID(),
                        shipment.getId(),
                        ShipmentStatus.CANCELLED,
                        "Cancelled",
                        ShipmentEvent.Source.MANUAL,
                        context.getUserId(),
                        now,
                        now,
                        null,
                        null,
                        "STAFF_CANCELLED",
                        trimToNull(note),
                        false,
                        null));

        auditService.record(
                new AuditEvent.Builder(AuditAction.SHIPMENT_CANCELLED, "shipment")
                        .entityId(shipment.getId())
                        .locationId(order.getLocationId())
                        .actor(context.getUserId(), context.getUsername())
                        .added("orderNumber", order.getOrderNumber())
                        .added("consignmentId", shipment.getConsignmentId())
                        .added("cancelledInCourierPanel", cancelledInCourierPanel)
                        .changed("status", current.name(), ShipmentStatus.CANCELLED.name())
                        .build(),
                request);

        courierMessage =
                cancelledInCourierPanel
                        ? "The parcel was cancelled in the courier panel."
                        : "The parcel was cancelled with the courier.";
        return new ShipmentCancelView(
                toShipmentView(shipment, ShipmentStatus.CANCELLED, "Cancelled"),
                cancelledInCourierPanel,
                courierMessage);
    }

    // -----------------------------------------------------------------------
    // The three transactions of a booking.
    // -----------------------------------------------------------------------

    /**
     * Everything the booking needs, gathered before anything is written.
     *
     * @param order the order, already locked
     * @param courier the courier
     * @param request the request that is sent to the courier
     * @param requestHash the hash of the request, so a reused key with another payload is caught
     * @param idempotencyKey the key that makes the booking repeatable
     * @param existingShipment the parcel of an earlier booking with the same key, or {@code null}
     * @param existingAttempt the attempt of an earlier booking with the same key, or {@code null}
     */
    private record BookingPreparation(
            Order order,
            Courier courier,
            BookingRequest request,
            String requestHash,
            String idempotencyKey,
            ShipmentView existingShipment,
            CourierBookingAttempt startedAttempt) {}

    /**
     * Validates the booking, locks the order, and persists the {@code REQUESTED} attempt inside one
     * short transaction so concurrent booking requests cannot bypass the single-open-attempt rule.
     */
    private BookingPreparation prepareAndStartBooking(
            AccessContext context,
            UUID orderId,
            Courier courier,
            String recipientName,
            String recipientPhone,
            String recipientAddress,
            String cityId,
            String zoneId,
            String areaId,
            String itemSummary,
            BigDecimal weightKg,
            String note,
            String idempotencyKey) {
        Order order = loadOrder(context, orderId, Permission.SHIPMENT_BOOK, true);

        OrderPaymentPosition position = paymentPositionService.computePosition(order);
        Money codAmount = CodAmountPolicy.amountToCollect(position.codUncollected());
        BigDecimal resolvedWeight = weightKg == null ? defaultWeightKg() : weightKg;

        String cleanName =
                recipientName == null || recipientName.isBlank()
                        ? order.getCustomerName()
                        : recipientName.trim();
        String cleanAddress =
                recipientAddress == null || recipientAddress.isBlank()
                        ? order.getAddress()
                        : recipientAddress.trim();
        String cleanPhone;
        if (recipientPhone != null && !recipientPhone.isBlank()) {
            PhoneNumber parsed = PhoneNumber.parse(recipientPhone);
            if (!parsed.isValid()) {
                throw new ValidationException(
                        ErrorCodes.INVALID_PHONE,
                        "Recipient phone must be a valid Bangladeshi mobile number.");
            }
            cleanPhone = parsed.normalized();
        } else if (order.getPhoneNormalized() != null && !order.getPhoneNormalized().isBlank()) {
            cleanPhone = order.getPhoneNormalized();
        } else {
            throw new ValidationException(
                    ErrorCodes.INVALID_PHONE,
                    "Recipient phone must be a valid Bangladeshi mobile number.");
        }

        BookingRequest bookingRequest =
                new BookingRequest(
                        courier,
                        order.getOrderNumber(),
                        cleanName,
                        cleanPhone,
                        cleanAddress,
                        trimToNull(cityId),
                        trimToNull(zoneId),
                        trimToNull(areaId),
                        itemSummary,
                        resolvedWeight,
                        codAmount.amount(),
                        trimToNull(note));
        String requestHash = hashOf(bookingRequest);

        // Idempotency is checked before the active-parcel guard. A successful first request creates
        // an active parcel, but replaying its exact key must return that parcel rather than looking
        // like a second booking attempt.
        Optional<CourierBookingAttempt> sameKey =
                attemptRepository.findByOrderIdAndIdempotencyKey(order.getId(), idempotencyKey);
        if (sameKey.isPresent()) {
            CourierBookingAttempt attempt = sameKey.get();
            if (!requestHash.equals(attempt.getRequestHash())) {
                throw new ConflictException(
                        ErrorCodes.IDEMPOTENCY_CONFLICT,
                        "This idempotency key was already used with a different booking request.");
            }
            if (attempt.getState() == BookingOutcome.SUCCEEDED && attempt.getShipmentId() != null) {
                Shipment shipment =
                        shipmentRepository
                                .findById(attempt.getShipmentId())
                                .orElseThrow(() -> new NotFoundException("Shipment not found."));
                ShipmentEvent latest =
                        eventRepository.findFirstByShipmentIdOrderByRecordedAtDesc(
                                shipment.getId());
                ShipmentStatus status = latest == null ? null : latest.getStatus();
                String rawStatus = latest == null ? null : latest.getRawStatus();
                return new BookingPreparation(
                        order,
                        courier,
                        null,
                        null,
                        idempotencyKey,
                        toShipmentView(shipment, status, rawStatus),
                        null);
            }
            if (attempt.getState() == BookingOutcome.UNKNOWN) {
                throw new ShippingRuleException(
                        ErrorCodes.BOOKING_OUTCOME_UNKNOWN,
                        409,
                        "The outcome of this booking is unknown. Check with the courier before"
                                + " trying again.");
            }
            if (attempt.getState() == BookingOutcome.REQUESTED) {
                throw new ShippingRuleException(
                        ErrorCodes.BOOKING_IN_PROGRESS,
                        409,
                        "A booking for this order is already running with the same key.");
            }
            throw new ShippingRuleException(
                    attempt.getErrorCode() != null
                            ? attempt.getErrorCode()
                            : ErrorCodes.COURIER_REJECTED,
                    422,
                    attempt.getErrorMessage() != null
                            ? attempt.getErrorMessage()
                            : "This booking attempt failed. Retry with a new idempotency key.");
        }

        if (order.getStatus() != OrderStatus.READY_TO_SHIP) {
            throw new ShippingRuleException(
                    ErrorCodes.INVALID_TRANSITION,
                    409,
                    "Only an order that is ready to ship may be booked.");
        }
        if (hasActiveShipment(order.getId())) {
            throw new ShippingRuleException(
                    ErrorCodes.SHIPMENT_EXISTS, 409, "This order already has an active parcel.");
        }

        // The courier has to be there, and it has to be usable.
        if (!shippingService.isConfigured(courier)) {
            throw new ShippingRuleException(
                    ErrorCodes.COURIER_NOT_CONFIGURED,
                    409,
                    "The "
                            + courier.getDisplayName()
                            + " courier is not configured. Use the mock courier or record the"
                            + " consignment by hand.");
        }

        // An attempt that is still running or has an unknown outcome blocks a new booking.
        Optional<CourierBookingAttempt> open =
                attemptRepository.findFirstByOrderIdAndStateIn(order.getId(), OPEN_STATES);
        if (open.isPresent()) {
            BookingOutcome state = open.get().getState();
            if (state == BookingOutcome.UNKNOWN) {
                throw new ShippingRuleException(
                        ErrorCodes.BOOKING_OUTCOME_UNKNOWN,
                        409,
                        "The outcome of the last booking of this order is unknown. Check with the"
                                + " courier before starting another one.");
            }
            throw new ShippingRuleException(
                    ErrorCodes.BOOKING_IN_PROGRESS,
                    409,
                    "A booking for this order is already running.");
        }

        if (courier.needsLocationIds()
                && (cityId == null || cityId.isBlank() || zoneId == null || zoneId.isBlank())) {
            throw new ShippingRuleException(
                    ErrorCodes.COURIER_LOCATION_REQUIRED,
                    422,
                    "The "
                            + courier.getDisplayName()
                            + " courier needs the city and the zone of the recipient.");
        }

        CourierBookingAttempt attempt =
                new CourierBookingAttempt(
                        UUID.randomUUID(),
                        order.getId(),
                        courier,
                        idempotencyKey,
                        requestHash,
                        context.getUserId(),
                        Instant.now(clock));
        try {
            attempt = attemptRepository.saveAndFlush(attempt);
        } catch (DataIntegrityViolationException exception) {
            throw new ShippingRuleException(
                    ErrorCodes.BOOKING_IN_PROGRESS,
                    409,
                    "A booking for this order is already running.");
        }

        return new BookingPreparation(
                order, courier, bookingRequest, requestHash, idempotencyKey, null, attempt);
    }

    /**
     * Calls the courier with the prepared request.
     *
     * @param preparation the prepared booking
     * @return the answer of the courier
     */
    private BookingResult callCourier(BookingPreparation preparation) {
        CourierProvider provider = shippingService.provider(preparation.courier());
        return provider.createShipment(preparation.request());
    }

    /**
     * Writes the result of the booking in a new transaction.
     *
     * @param context the access context of the caller
     * @param preparation the prepared booking
     * @param attempt the attempt that was started
     * @param result the answer of the courier
     * @param request the current request
     * @return the parcel that was booked
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public ShipmentView finishBooking(
            AccessContext context,
            BookingPreparation preparation,
            CourierBookingAttempt attempt,
            BookingResult result,
            HttpServletRequest request) {
        Order order = orderRepository.findById(preparation.order().getId()).orElseThrow();
        Instant now = Instant.now(clock);

        Shipment shipment =
                new Shipment(
                        UUID.randomUUID(),
                        nextShipmentNumber(),
                        order.getId(),
                        preparation.courier(),
                        Shipment.Source.API,
                        result.consignmentId(),
                        result.trackingCode(),
                        preparation.request().merchantRef(),
                        preparation.request().recipientName(),
                        preparation.request().recipientPhone(),
                        preparation.request().recipientAddress(),
                        preparation.request().cityId(),
                        locationName(
                                preparation.courier(),
                                LocationKind.CITY,
                                preparation.request().cityId()),
                        preparation.request().zoneId(),
                        locationName(
                                preparation.courier(),
                                LocationKind.ZONE,
                                preparation.request().zoneId()),
                        preparation.request().areaId(),
                        locationName(
                                preparation.courier(),
                                LocationKind.AREA,
                                preparation.request().areaId()),
                        preparation.request().codAmount(),
                        preparation.request().weightKg(),
                        preparation.request().itemSummary(),
                        preparation.request().note(),
                        context.getUserId(),
                        now,
                        null);
        shipmentRepository.save(shipment);

        ShipmentStatus status = result.status() == null ? ShipmentStatus.BOOKED : result.status();
        eventRepository.save(
                new ShipmentEvent(
                        UUID.randomUUID(),
                        shipment.getId(),
                        status,
                        result.rawStatus(),
                        ShipmentEvent.Source.BOOKING,
                        context.getUserId(),
                        now,
                        now,
                        null,
                        null,
                        null,
                        null,
                        false,
                        null));

        CourierBookingAttempt stored = attemptRepository.findById(attempt.getId()).orElseThrow();
        stored.finish(BookingOutcome.SUCCEEDED, null, null, shipment.getId(), now);
        attemptRepository.save(stored);

        auditService.record(
                new AuditEvent.Builder(AuditAction.SHIPMENT_BOOKED, "shipment")
                        .entityId(shipment.getId())
                        .locationId(order.getLocationId())
                        .actor(context.getUserId(), context.getUsername())
                        .added("orderNumber", order.getOrderNumber())
                        .added("courier", preparation.courier().name())
                        .added("consignmentId", shipment.getConsignmentId())
                        .added("shipmentNumber", shipment.getShipmentNumber())
                        .build(),
                request);

        return toShipmentView(shipment, status, result.rawStatus());
    }

    /**
     * Marks the attempt as failed and records the failure.
     *
     * <p>An unavailable courier leaves the attempt in the state {@code UNKNOWN}, because the
     * courier may have the parcel even though the answer never arrived. A rejected request leaves
     * the attempt in the state {@code FAILED}, because the courier has no parcel.
     */
    private void failAttempt(
            AccessContext context,
            UUID attemptId,
            UUID locationId,
            String orderNumber,
            Courier courier,
            CourierException failure,
            HttpServletRequest request) {
        CourierBookingAttempt attempt = attemptRepository.findById(attemptId).orElse(null);
        if (attempt == null) {
            return;
        }
        BookingOutcome state =
                (failure == null || failure instanceof CourierUnavailableException)
                        ? BookingOutcome.UNKNOWN
                        : BookingOutcome.FAILED;
        String code = failure == null ? ErrorCodes.COURIER_UNAVAILABLE : failure.getErrorCode();
        String message =
                failure == null ? "The courier did not answer." : sanitize(failure.getMessage());
        attempt.finish(state, code, message, null, Instant.now(clock));
        attemptRepository.save(attempt);

        auditService.record(
                new AuditEvent.Builder(AuditAction.SHIPMENT_BOOKING_FAILED, "order")
                        .entityId(attempt.getOrderId())
                        .locationId(locationId)
                        .actor(context.getUserId(), context.getUsername())
                        .added("orderNumber", orderNumber)
                        .added("courier", courier.name())
                        .added("attemptState", state.name())
                        .added("errorCode", code)
                        .build(),
                request);

        if (state == BookingOutcome.UNKNOWN) {
            log.warn(
                    "A courier booking for order {} ended without an answer. The parcel has to be"
                            + " checked with the courier before another one is booked.",
                    attempt.getOrderId());
        }
    }

    /**
     * Finishes a failed booking attempt in the independent transaction that surrounds courier
     * outcome persistence.
     */
    private void failAttemptInOwnTransaction(
            AccessContext context,
            UUID attemptId,
            UUID locationId,
            String orderNumber,
            Courier courier,
            CourierException failure,
            HttpServletRequest request) {
        ownTransaction.executeWithoutResult(
                status ->
                        failAttempt(
                                context,
                                attemptId,
                                locationId,
                                orderNumber,
                                courier,
                                failure,
                                request));
    }

    // -----------------------------------------------------------------------
    // Helpers.
    // -----------------------------------------------------------------------

    /**
     * Loads the order and checks that the caller may work with it.
     *
     * @param context the access context of the caller
     * @param orderId the order
     * @param permission the permission that is needed
     * @param forUpdate whether the row is locked
     * @return the order
     */
    private Order loadOrder(
            AccessContext context, UUID orderId, Permission permission, boolean forUpdate) {
        Order order =
                (forUpdate
                                ? orderRepository.findByIdForUpdate(orderId)
                                : orderRepository.findById(orderId))
                        .orElseThrow(() -> new NotFoundException("Order not found."));
        requireLocation(context, order.getLocationId(), permission);
        return order;
    }

    /**
     * Checks that the caller may work at the warehouse of the order.
     *
     * <p>A record outside the scope is a 404, a missing permission in scope is a 403.
     *
     * @param context the access context of the caller
     * @param locationId the location of the order
     * @param permission the permission that is needed
     */
    private void requireLocation(AccessContext context, UUID locationId, Permission permission) {
        if (context.isOwner()) {
            return;
        }
        context.requireInScope(locationId);
        context.require(permission, locationId);
    }

    /**
     * Whether the order has a parcel that is still on its way.
     *
     * @param orderId the order
     * @return {@code true} when an active parcel exists
     */
    private boolean hasActiveShipment(UUID orderId) {
        for (Shipment shipment : shipmentRepository.findByOrderIdOrderByBookedAtDesc(orderId)) {
            ShipmentStatus status = currentStatus(shipment.getId());
            if (status != null && status.isActive()) {
                return true;
            }
        }
        return false;
    }

    /**
     * The current status of a parcel, derived from its events.
     *
     * @param shipmentId the parcel
     * @return the status, or {@code null} when the parcel has no event yet
     */
    private ShipmentStatus currentStatus(UUID shipmentId) {
        ShipmentEvent latest =
                eventRepository.findFirstByShipmentIdOrderByRecordedAtDesc(shipmentId);
        return latest == null ? null : latest.getStatus();
    }

    /**
     * The lines of the order, as the booking form shows them.
     *
     * @param orderId the order
     * @return the lines
     */
    private List<PrefillLine> prefillLines(UUID orderId) {
        List<PrefillLine> lines = new ArrayList<>();
        for (OrderLine line : orderLineRepository.findByOrderIdOrderByLineIndexAsc(orderId)) {
            String name = line.getProductNameSnapshot();
            if (line.getColorSnapshot() != null || line.getSizeSnapshot() != null) {
                name = name + " (" + joinVariant(line) + ")";
            }
            lines.add(new PrefillLine(name, line.getQuantity()));
        }
        return lines;
    }

    /**
     * The colour and the size of a variant, as one piece of text.
     *
     * @param line the line of the order
     * @return the variant text
     */
    private static String joinVariant(OrderLine line) {
        List<String> parts = new ArrayList<>();
        if (line.getColorSnapshot() != null && !line.getColorSnapshot().isBlank()) {
            parts.add(line.getColorSnapshot());
        }
        if (line.getSizeSnapshot() != null && !line.getSizeSnapshot().isBlank()) {
            parts.add(line.getSizeSnapshot());
        }
        return String.join(" ", parts);
    }

    /**
     * The default weight of a parcel, out of the settings.
     *
     * @return the weight in kilogram
     */
    private BigDecimal defaultWeightKg() {
        return settingService.get(SettingKey.COURIER_DEFAULT_WEIGHT_KG, BigDecimal.class);
    }

    /**
     * The next human readable shipment number.
     *
     * @return the number, for example {@code SHP-000001}
     */
    private String nextShipmentNumber() {
        return "SHP-%06d".formatted(numberService.next(NumberService.SHIPMENT_NUMBER));
    }

    /**
     * The name of a cached location of a courier.
     *
     * @param courier the courier
     * @param kind the kind of the location
     * @param externalId the identifier the courier knows it by
     * @return the name, or {@code null} when the location is unknown
     */
    private String locationName(Courier courier, LocationKind kind, String externalId) {
        if (externalId == null || externalId.isBlank()) {
            return null;
        }
        return locationService.rankedCandidates(courier, null, null, kind).stream()
                .filter(candidate -> externalId.equals(candidate.externalId()))
                .map(LocationCandidate::name)
                .findFirst()
                .orElse(null);
    }

    /**
     * The ranked candidates of one kind, as the booking form shows them.
     *
     * @param ranked the ranked candidates
     * @return the candidates
     */
    private List<LocationCandidateView> candidateViews(List<LocationCandidate> ranked) {
        LocationCandidate best = AddressMatcher.autoSelect(ranked);
        List<LocationCandidateView> views = new ArrayList<>();
        for (LocationCandidate candidate : ranked) {
            boolean selected = best != null && best.externalId().equals(candidate.externalId());
            views.add(
                    new LocationCandidateView(
                            candidate.kind(),
                            candidate.externalId(),
                            candidate.name(),
                            candidate.parentExternalId(),
                            candidate.score(),
                            selected,
                            selected && candidate.score() < 1.0));
        }
        return List.copyOf(views);
    }

    /**
     * Finds the parcel of a lookup, or writes it when the courier has one and Merqo does not.
     *
     * @param context the access context of the caller
     * @param order the order
     * @param result the answer of the courier
     * @return the parcel
     */
    private Shipment findOrCreateShipmentFromLookup(
            AccessContext context, Order order, BookingResult result) {
        Optional<Shipment> existing =
                shipmentRepository.findByCourierAndConsignmentId(
                        result.courier(), result.consignmentId());
        if (existing.isPresent()) {
            return existing.get();
        }
        Instant now = Instant.now(clock);
        Shipment shipment =
                new Shipment(
                        UUID.randomUUID(),
                        nextShipmentNumber(),
                        order.getId(),
                        result.courier(),
                        Shipment.Source.API,
                        result.consignmentId(),
                        result.trackingCode(),
                        result.merchantRef(),
                        order.getCustomerName(),
                        order.getPhoneNormalized(),
                        order.getAddress(),
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        result.codAmount() == null ? BigDecimal.ZERO : result.codAmount(),
                        defaultWeightKg(),
                        null,
                        null,
                        context.getUserId(),
                        now,
                        null);
        shipmentRepository.save(shipment);
        ShipmentStatus adoptedStatus =
                result.status() == null ? ShipmentStatus.BOOKED : result.status();
        eventRepository.save(
                new ShipmentEvent(
                        UUID.randomUUID(),
                        shipment.getId(),
                        adoptedStatus,
                        result.rawStatus(),
                        ShipmentEvent.Source.BOOKING,
                        context.getUserId(),
                        now,
                        now,
                        null,
                        null,
                        "ADOPTED_AFTER_LOOKUP",
                        null,
                        false,
                        null));
        return shipment;
    }

    /**
     * The parcel as the frontend sees it.
     *
     * @param shipment the parcel
     * @param status the current status of the parcel
     * @param rawStatus the status exactly as the courier wrote it
     * @return the view
     */
    private ShipmentView toShipmentView(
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

    /**
     * The hash of a booking request, so a reused key with another payload is caught.
     *
     * @param request the request
     * @return the hash
     */
    private static String hashOf(BookingRequest request) {
        StringBuilder builder = new StringBuilder();
        builder.append(request.courier().name())
                .append('|')
                .append(request.merchantRef())
                .append('|')
                .append(request.recipientName())
                .append('|')
                .append(request.recipientPhone())
                .append('|')
                .append(request.recipientAddress())
                .append('|')
                .append(request.cityId())
                .append('|')
                .append(request.zoneId())
                .append('|')
                .append(request.areaId())
                .append('|')
                .append(request.itemSummary())
                .append('|')
                .append(request.weightKg())
                .append('|')
                .append(request.codAmount());
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of()
                    .formatHex(digest.digest(builder.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is not available.", exception);
        }
    }

    /**
     * The key that makes the booking repeatable.
     *
     * @param idempotencyKey the key the caller sent
     * @return the cleaned key
     */
    private static String requireIdempotencyKey(String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new ValidationException(
                    ErrorCodes.VALIDATION_FAILED, "The idempotency key is required.");
        }
        String key = idempotencyKey.trim();
        if (key.length() > 80) {
            throw new ValidationException(
                    ErrorCodes.VALIDATION_FAILED,
                    "The idempotency key may not be longer than 80 characters.");
        }
        return key;
    }

    /**
     * Removes a text that is empty.
     *
     * @param value the value
     * @return the trimmed value, or {@code null} when it is empty
     */
    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /**
     * Cleans a message of the courier up, so no secret and no body of the courier ever reaches the
     * database or the browser.
     *
     * @param message the message of the courier
     * @return the cleaned message
     */
    private static String sanitize(String message) {
        if (message == null) {
            return null;
        }
        String cleaned = message.replaceAll("[\\r\\n]+", " ").trim();
        if (cleaned.length() > 300) {
            cleaned = cleaned.substring(0, 300);
        }
        return cleaned.isEmpty() ? null : cleaned;
    }
}
