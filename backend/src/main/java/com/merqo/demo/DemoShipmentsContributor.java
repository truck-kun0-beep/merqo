package com.merqo.demo;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.merqo.access.AccessContext;
import com.merqo.access.PermissionService;
import com.merqo.catalog.ProductVariant;
import com.merqo.catalog.ProductVariantRepository;
import com.merqo.common.config.MerqoModeProperties;
import com.merqo.inventory.InspectionService;
import com.merqo.inventory.InspectionService.ResolutionOutcome;
import com.merqo.inventory.InventoryCommand;
import com.merqo.inventory.InventoryService;
import com.merqo.inventory.StockBalance;
import com.merqo.inventory.domain.MovementType;
import com.merqo.location.Location;
import com.merqo.location.LocationRepository;
import com.merqo.orders.ManualOrderService;
import com.merqo.orders.ManualOrderService.CreateManualOrderRequest;
import com.merqo.orders.ManualOrderService.ManualOrderLineRequest;
import com.merqo.orders.Order;
import com.merqo.orders.OrderLine;
import com.merqo.orders.OrderLineRepository;
import com.merqo.orders.OrderRepository;
import com.merqo.orders.OrderStatusHistory;
import com.merqo.orders.OrderStatusHistoryRepository;
import com.merqo.orders.domain.OrderStatus;
import com.merqo.orders.domain.PaymentTerms.ClaimedAdvanceMethod;
import com.merqo.orders.domain.PaymentTerms.PaymentMode;
import com.merqo.payments.OrderPaymentService;
import com.merqo.shipping.ShippingDtos.ReceiveReturnRequest;
import com.merqo.shipping.ShippingDtos.ReturnLineReceiptInput;
import com.merqo.shipping.ShippingDtos.ShipmentView;
import com.merqo.shipping.adapter.MockCourierAdapter;
import com.merqo.shipping.domain.Courier;
import com.merqo.shipping.domain.ShipmentStatus;
import com.merqo.shipping.persistence.MockCourierState;
import com.merqo.shipping.persistence.MockCourierStateRepository;
import com.merqo.shipping.persistence.Shipment;
import com.merqo.shipping.persistence.ShipmentEvent;
import com.merqo.shipping.persistence.ShipmentEventRepository;
import com.merqo.shipping.persistence.ShipmentRepository;
import com.merqo.shipping.service.CourierLocationService;
import com.merqo.shipping.service.ShipmentBookingService;
import com.merqo.shipping.service.ShipmentReturnService;
import com.merqo.shipping.service.ShipmentTrackingService;
import com.merqo.user.AppUser;
import com.merqo.user.AppUserRepository;

/**
 * Seeds Phase 6 shipping, tracking, COD automation, partial-delivery, and return-to-origin demo
 * data across Pathao and Steadfast when {@code DEMO_MODE=true}.
 */
@Component
@ConditionalOnProperty(name = "merqo.demo-mode", havingValue = "true")
public class DemoShipmentsContributor implements DemoDataContributor {

    private final LocationRepository locationRepository;
    private final AppUserRepository userRepository;
    private final PermissionService permissionService;
    private final ProductVariantRepository variantRepository;
    private final InventoryService inventoryService;
    private final InspectionService inspectionService;
    private final ManualOrderService manualOrderService;
    private final OrderPaymentService orderPaymentService;
    private final OrderRepository orderRepository;
    private final OrderLineRepository orderLineRepository;
    private final OrderStatusHistoryRepository statusHistoryRepository;
    private final CourierLocationService courierLocationService;
    private final ShipmentBookingService shipmentBookingService;
    private final ShipmentTrackingService shipmentTrackingService;
    private final ShipmentReturnService shipmentReturnService;
    private final ShipmentRepository shipmentRepository;
    private final ShipmentEventRepository shipmentEventRepository;
    private final MockCourierStateRepository mockCourierStateRepository;
    private final MerqoModeProperties modeProperties;
    private final Clock clock;

    public DemoShipmentsContributor(
            LocationRepository locationRepository,
            AppUserRepository userRepository,
            PermissionService permissionService,
            ProductVariantRepository variantRepository,
            InventoryService inventoryService,
            InspectionService inspectionService,
            ManualOrderService manualOrderService,
            OrderPaymentService orderPaymentService,
            OrderRepository orderRepository,
            OrderLineRepository orderLineRepository,
            OrderStatusHistoryRepository statusHistoryRepository,
            CourierLocationService courierLocationService,
            ShipmentBookingService shipmentBookingService,
            ShipmentTrackingService shipmentTrackingService,
            ShipmentReturnService shipmentReturnService,
            ShipmentRepository shipmentRepository,
            ShipmentEventRepository shipmentEventRepository,
            MockCourierStateRepository mockCourierStateRepository,
            MerqoModeProperties modeProperties,
            Clock clock) {
        this.locationRepository = locationRepository;
        this.userRepository = userRepository;
        this.permissionService = permissionService;
        this.variantRepository = variantRepository;
        this.inventoryService = inventoryService;
        this.inspectionService = inspectionService;
        this.manualOrderService = manualOrderService;
        this.orderPaymentService = orderPaymentService;
        this.orderRepository = orderRepository;
        this.orderLineRepository = orderLineRepository;
        this.statusHistoryRepository = statusHistoryRepository;
        this.courierLocationService = courierLocationService;
        this.shipmentBookingService = shipmentBookingService;
        this.shipmentTrackingService = shipmentTrackingService;
        this.shipmentReturnService = shipmentReturnService;
        this.shipmentRepository = shipmentRepository;
        this.shipmentEventRepository = shipmentEventRepository;
        this.mockCourierStateRepository = mockCourierStateRepository;
        this.modeProperties = modeProperties;
        this.clock = clock;
    }

    @Override
    public int order() {
        return 70;
    }

    @Override
    public void seed() {
        String courierMode = modeProperties.getCourierMode();
        if (courierMode != null
                && !courierMode.isBlank()
                && !"mock".equalsIgnoreCase(courierMode.trim())) {
            return;
        }
        Location wh = locationRepository.findByCodeIgnoreCase("WH").orElse(null);
        AppUser owner = userRepository.findByUsernameIgnoreCase("owner").orElse(null);
        if (wh == null || owner == null) {
            return;
        }
        AppUser ordersStaff = userRepository.findByUsernameIgnoreCase("staff-orders").orElse(owner);

        AccessContext ownerCtx = permissionService.buildContext(owner);
        AccessContext ordersCtx = permissionService.buildContext(ordersStaff);

        List<ProductVariant> demoVariants = variantRepository.findByDemoKeyNotNull();
        if (demoVariants.isEmpty()) {
            return;
        }
        ensureWarehouseStock(wh, demoVariants, owner.getId());
        courierLocationService.seedMockDirectory(Courier.PATHAO);

        ProductVariant teeBlack = findVariant("var-tee-black", demoVariants);
        ProductVariant teeWhite = findVariant("var-tee-white", demoVariants);
        ProductVariant teeBlue = findVariant("var-tee-blue", demoVariants);
        ProductVariant hoodieM = findVariant("var-hoodie-m", demoVariants);
        ProductVariant jeans32 = findVariant("var-jeans-32", demoVariants);
        ProductVariant sneaker42 = findVariant("var-sneaker-42", demoVariants);

        // 1-3: Unbooked READY_TO_SHIP orders (COD, verified ADVANCE_COD, verified FULL_PREPAID)
        seedReadyOrder(
                ordersCtx,
                ownerCtx,
                "demo-shp-ord-01",
                "Sadia Rahman",
                "01722100001",
                "Road 27, Dhanmondi, Dhaka",
                "Dhaka",
                teeBlue,
                1,
                PaymentMode.COD,
                BigDecimal.ZERO,
                null,
                null);
        seedReadyOrder(
                ordersCtx,
                ownerCtx,
                "demo-shp-ord-02",
                "Imran Hossain",
                "01722100002",
                "Section 10, Mirpur, Dhaka",
                "Dhaka",
                hoodieM,
                1,
                PaymentMode.ADVANCE_COD,
                new BigDecimal("500.00"),
                ClaimedAdvanceMethod.BKASH,
                "BKSSHP02");
        seedReadyOrder(
                ordersCtx,
                ownerCtx,
                "demo-shp-ord-03",
                "MalihaChowdhury",
                "01722100003",
                "Agrabad C/A, Chattogram",
                "Chattogram",
                jeans32,
                1,
                PaymentMode.FULL_PREPAID,
                null,
                ClaimedAdvanceMethod.NAGAD,
                "NGDSHP03");

        // 4: BOOKED (Pathao)
        seedBooked(
                ordersCtx,
                ownerCtx,
                "demo-shp-ord-04",
                Courier.PATHAO,
                "Tahmid Karim",
                "01722100004",
                "House 18, Road 9A, Dhanmondi, Dhaka",
                "Dhaka",
                teeBlack,
                1,
                PaymentMode.COD,
                BigDecimal.ZERO,
                null,
                null,
                "1",
                "298",
                "1",
                "Fragile apparel package");

        // 5: IN_TRANSIT (Steadfast COD)
        ShipmentView s5 =
                seedBooked(
                        ordersCtx,
                        ownerCtx,
                        "demo-shp-ord-05",
                        Courier.STEADFAST,
                        "Farhana Yasmin",
                        "01722100005",
                        "Zindabazar Main Road, Sylhet",
                        "Sylhet",
                        teeWhite,
                        1,
                        PaymentMode.COD,
                        BigDecimal.ZERO,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null);
        advanceStatus(s5, "In Transit", null);

        // 6: OUT_FOR_DELIVERY (Pathao ADVANCE_COD)
        ShipmentView s6 =
                seedBooked(
                        ordersCtx,
                        ownerCtx,
                        "demo-shp-ord-06",
                        Courier.PATHAO,
                        "Nafis Uddin",
                        "01722100006",
                        "Road 71, Gulshan 2, Dhaka",
                        "Dhaka",
                        sneaker42,
                        1,
                        PaymentMode.ADVANCE_COD,
                        new BigDecimal("300.00"),
                        ClaimedAdvanceMethod.BKASH,
                        "BKSSHP06",
                        "1",
                        "299",
                        null,
                        "Call on arrival");
        advanceStatus(s6, "Out for Delivery", null);

        // 8: UNKNOWN courier status (Steadfast)
        ShipmentView s8 =
                seedBooked(
                        ordersCtx,
                        ownerCtx,
                        "demo-shp-ord-08",
                        Courier.STEADFAST,
                        "Tariqul Alam",
                        "01722100008",
                        "Station Road, Bogura",
                        "Bogura",
                        teeBlue,
                        1,
                        PaymentMode.COD,
                        BigDecimal.ZERO,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null);
        advanceStatus(s8, "In Transit", null);
        advanceStatus(s8, "Awaiting sorting hub", null);

        // 9: DELIVERED with AUTO_DELIVERY COD collection (Pathao - ready for settlement suggest)
        ShipmentView s9 =
                seedBooked(
                        ordersCtx,
                        ownerCtx,
                        "demo-shp-ord-09",
                        Courier.PATHAO,
                        "Samira Zaman",
                        "01722100009",
                        "Block C, Bashundhara, Dhaka",
                        "Dhaka",
                        jeans32,
                        1,
                        PaymentMode.COD,
                        BigDecimal.ZERO,
                        null,
                        null,
                        "1",
                        "298",
                        null,
                        null);
        if (s9 != null) {
            advanceStatus(s9, "Picked", null);
            advanceStatus(s9, "Delivered", s9.codAmount());
        }

        // 10: DELIVERED with AUTO_DELIVERY COD collection (Steadfast ADVANCE_COD - ready for
        // settlement suggest)
        ShipmentView s10 =
                seedBooked(
                        ordersCtx,
                        ownerCtx,
                        "demo-shp-ord-10",
                        Courier.STEADFAST,
                        "Rashed Mahmud",
                        "01722100010",
                        "Kandirpar, Cumilla",
                        "Cumilla",
                        sneaker42,
                        1,
                        PaymentMode.ADVANCE_COD,
                        new BigDecimal("200.00"),
                        ClaimedAdvanceMethod.NAGAD,
                        "NGDSHP10",
                        null,
                        null,
                        null,
                        null);
        if (s10 != null) {
            advanceStatus(s10, "Picked", null);
            advanceStatus(s10, "Delivered", s10.codAmount());
        }

        // 11: DELIVERED FULL_PREPAID (Pathao, zero COD)
        ShipmentView s11 =
                seedBooked(
                        ordersCtx,
                        ownerCtx,
                        "demo-shp-ord-11",
                        Courier.PATHAO,
                        "Tasnim Akter",
                        "01722100011",
                        "Road 12, Uttara Sector 7, Dhaka",
                        "Dhaka",
                        teeBlack,
                        1,
                        PaymentMode.FULL_PREPAID,
                        null,
                        ClaimedAdvanceMethod.BKASH,
                        "BKSSHP11",
                        "1",
                        "298",
                        null,
                        null);
        advanceStatus(s11, "Picked", null);
        advanceStatus(s11, "Delivered", BigDecimal.ZERO);

        // 12: PARTIAL_DELIVERED needing staff review (Steadfast, qty 2)
        ShipmentView s12 =
                seedBooked(
                        ordersCtx,
                        ownerCtx,
                        "demo-shp-ord-12",
                        Courier.STEADFAST,
                        "Adnan Siddiqui",
                        "01722100012",
                        "Sonadanga Residential Area, Khulna",
                        "Khulna",
                        teeWhite,
                        2,
                        PaymentMode.COD,
                        BigDecimal.ZERO,
                        null,
                        null,
                        null,
                        null,
                        null,
                        "Customer wanted option of 1 or 2 sizes");
        advanceStatus(s12, "Picked", null);
        advanceStatus(s12, "Partial Delivered", new BigDecimal("610.00"));

        // 13: REFUSED awaiting return receipt + DELIVERY_REFUSED refund due (Pathao ADVANCE_COD)
        ShipmentView s13 =
                seedBooked(
                        ordersCtx,
                        ownerCtx,
                        "demo-shp-ord-13",
                        Courier.PATHAO,
                        "Rubaida Islam",
                        "01722100099",
                        "Shaheb Bazar, Rajshahi",
                        "Rajshahi",
                        hoodieM,
                        1,
                        PaymentMode.ADVANCE_COD,
                        new BigDecimal("400.00"),
                        ClaimedAdvanceMethod.BKASH,
                        "BKSSHP13",
                        "3",
                        "502",
                        null,
                        null);
        advanceStatus(s13, "Picked", null);
        advanceStatus(s13, "Returning", null);

        // 14: RETURNED completed return with Phase 3 inspection (Steadfast, qty 2 -> 1 RESTOCK, 1
        // in
        // inspection; shares phone 01722100099 so phone risk shows HIGH after 2 refusals)
        ShipmentView s14 =
                seedBooked(
                        ordersCtx,
                        ownerCtx,
                        "demo-shp-ord-14",
                        Courier.STEADFAST,
                        "Rubaida Islam",
                        "01722100099",
                        "Shaheb Bazar, Rajshahi",
                        "Rajshahi",
                        jeans32,
                        2,
                        PaymentMode.COD,
                        BigDecimal.ZERO,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null);
        if (s14 != null) {
            advanceStatus(s14, "Picked", null);
            advanceStatus(s14, "Returning", null);
            List<OrderLine> lines =
                    orderLineRepository.findByOrderIdOrderByLineIndexAsc(s14.orderId());
            if (!lines.isEmpty()) {
                shipmentReturnService.receiveReturn(
                        ordersCtx,
                        s14.shipmentId(),
                        new ReceiveReturnRequest(
                                List.of(new ReturnLineReceiptInput(lines.getFirst().getId(), 2)),
                                "Both units returned by Steadfast"),
                        null);
                inspectionService.resolve(
                        ownerCtx,
                        wh.getId(),
                        jeans32.getId(),
                        1,
                        ResolutionOutcome.RESTOCK,
                        "Resealable unit returned to sellable WH stock");
            }
        }

        // 15: CANCELLED first parcel (Pathao) + rebooked replacement BOOKED (Steadfast)
        ShipmentView s15First =
                seedBooked(
                        ordersCtx,
                        ownerCtx,
                        "demo-shp-ord-15",
                        Courier.PATHAO,
                        "Jannatul Ferdous",
                        "01722100015",
                        "House 5, Road 3, Dhanmondi, Dhaka",
                        "Dhaka",
                        teeBlue,
                        1,
                        PaymentMode.COD,
                        BigDecimal.ZERO,
                        null,
                        null,
                        "1",
                        "298",
                        null,
                        "Initial Pathao attempt");
        if (s15First != null) {
            shipmentBookingService.cancelShipment(
                    ordersCtx,
                    s15First.shipmentId(),
                    true,
                    "Cancelled in Pathao panel at customer courier preference",
                    null);
            shipmentBookingService.book(
                    ordersCtx,
                    s15First.orderId(),
                    Courier.STEADFAST,
                    "Jannatul Ferdous",
                    "01722100015",
                    "House 5, Road 3, Dhanmondi, Dhaka",
                    null,
                    null,
                    null,
                    null,
                    null,
                    "Rebooked via Steadfast",
                    "demo-rebook-15",
                    null);
        }

        // 7: Stale IN_TRANSIT > 5 days (Pathao, backdated at insert time LAST so poller never runs)
        seedBackdatedStaleInTransit(ordersCtx, wh, owner, hoodieM);
    }

    private void ensureWarehouseStock(
            Location wh, List<ProductVariant> variants, UUID actorUserId) {
        for (ProductVariant v : variants) {
            StockBalance bal = inventoryService.balanceOf(wh.getId(), v.getId());
            int avail = bal == null ? 0 : bal.getAvailable();
            if (avail < 25) {
                inventoryService.receive(
                        new InventoryCommand(
                                wh.getId(),
                                v.getId(),
                                40 - avail,
                                MovementType.OPENING_BALANCE,
                                null,
                                null,
                                "Phase 6 demo warehouse stock",
                                null,
                                null,
                                actorUserId,
                                null));
            }
        }
    }

    private UUID seedReadyOrder(
            AccessContext ordersCtx,
            AccessContext ownerCtx,
            String demoKey,
            String customerName,
            String phone,
            String address,
            String district,
            ProductVariant variant,
            int quantity,
            PaymentMode paymentMode,
            BigDecimal advanceAmount,
            ClaimedAdvanceMethod method,
            String reference) {
        if (orderRepository.findByDemoKey(demoKey).isPresent()) {
            return null;
        }
        UUID orderId =
                manualOrderService
                        .create(
                                ordersCtx,
                                new CreateManualOrderRequest(
                                        customerName,
                                        phone,
                                        address,
                                        district,
                                        "Demo Phase 6 order",
                                        List.of(
                                                new ManualOrderLineRequest(
                                                        variant.getId(), null, quantity)),
                                        new BigDecimal("60.00"),
                                        BigDecimal.ZERO,
                                        paymentMode,
                                        advanceAmount,
                                        method,
                                        reference,
                                        true),
                                null)
                        .id();
        Order order = orderRepository.findById(orderId).orElseThrow();
        order.setDemoKey(demoKey);
        orderRepository.save(order);

        if (paymentMode == PaymentMode.ADVANCE_COD || paymentMode == PaymentMode.FULL_PREPAID) {
            BigDecimal payAmount =
                    paymentMode == PaymentMode.FULL_PREPAID ? order.getTotal() : advanceAmount;
            String payMethod = method == null ? "BKASH" : method.name();
            UUID paymentId =
                    orderPaymentService
                            .recordPayment(
                                    ordersCtx,
                                    orderId,
                                    payMethod,
                                    payAmount,
                                    reference,
                                    customerName,
                                    false,
                                    null)
                            .id();
            orderPaymentService.verifyPayment(
                    ownerCtx,
                    paymentId,
                    "VERIFIED",
                    payAmount,
                    "Verified in Phase 6 demo dataset",
                    null);
        }

        shipmentBookingService.markReady(ordersCtx, orderId, null);
        return orderId;
    }

    private ShipmentView seedBooked(
            AccessContext ordersCtx,
            AccessContext ownerCtx,
            String orderDemoKey,
            Courier courier,
            String customerName,
            String phone,
            String address,
            String district,
            ProductVariant variant,
            int quantity,
            PaymentMode paymentMode,
            BigDecimal advanceAmount,
            ClaimedAdvanceMethod method,
            String reference,
            String cityId,
            String zoneId,
            String areaId,
            String note) {
        UUID orderId =
                seedReadyOrder(
                        ordersCtx,
                        ownerCtx,
                        orderDemoKey,
                        customerName,
                        phone,
                        address,
                        district,
                        variant,
                        quantity,
                        paymentMode,
                        advanceAmount,
                        method,
                        reference);
        if (orderId == null) {
            return null;
        }
        return shipmentBookingService.book(
                ordersCtx,
                orderId,
                courier,
                customerName,
                phone,
                address,
                cityId,
                zoneId,
                areaId,
                null,
                null,
                note,
                "demo-book-" + orderDemoKey,
                null);
    }

    private void advanceStatus(
            ShipmentView shipment, String rawStatus, BigDecimal collectedAmount) {
        if (shipment == null) {
            return;
        }
        MockCourierState state =
                mockCourierStateRepository
                        .findByConsignmentId(shipment.consignmentId())
                        .orElseThrow();
        state.simulate(rawStatus, collectedAmount, new BigDecimal("70.00"), Instant.now(clock));
        mockCourierStateRepository.save(state);
        shipmentTrackingService.pollBatch();
    }

    @Transactional
    protected void seedBackdatedStaleInTransit(
            AccessContext ordersCtx, Location wh, AppUser actor, ProductVariant variant) {
        String demoKey = "demo-shp-ord-07";
        if (orderRepository.findByDemoKey(demoKey).isPresent()) {
            return;
        }
        Instant now = Instant.now(clock);
        Instant bookedAt = now.minus(7, ChronoUnit.DAYS);
        Instant lastEventAt = now.minus(6, ChronoUnit.DAYS);

        UUID orderId =
                manualOrderService
                        .create(
                                ordersCtx,
                                new CreateManualOrderRequest(
                                        "Kamrul Hasan",
                                        "01722100007",
                                        "Upashahar Block B, Rajshahi",
                                        "Rajshahi",
                                        "Demo stale courier parcel",
                                        List.of(
                                                new ManualOrderLineRequest(
                                                        variant.getId(), null, 1)),
                                        new BigDecimal("60.00"),
                                        BigDecimal.ZERO,
                                        PaymentMode.COD,
                                        BigDecimal.ZERO,
                                        null,
                                        null,
                                        true),
                                null)
                        .id();
        Order order = orderRepository.findById(orderId).orElseThrow();
        order.setDemoKey(demoKey);
        order.setStatus(OrderStatus.SHIPPED);
        orderRepository.save(order);

        statusHistoryRepository.save(
                new OrderStatusHistory(
                        UUID.randomUUID(),
                        orderId,
                        OrderStatus.CONFIRMED,
                        OrderStatus.READY_TO_SHIP,
                        actor.getId(),
                        actor.getUsername(),
                        "DEMO_SHIPMENT",
                        "Marked ready in demo dataset",
                        bookedAt));
        statusHistoryRepository.save(
                new OrderStatusHistory(
                        UUID.randomUUID(),
                        orderId,
                        OrderStatus.READY_TO_SHIP,
                        OrderStatus.SHIPPED,
                        actor.getId(),
                        actor.getUsername(),
                        "COURIER_STATUS",
                        "Handed over to Pathao (stale demo)",
                        lastEventAt));

        inventoryService.fulfillReservation(
                new InventoryCommand(
                        wh.getId(),
                        variant.getId(),
                        1,
                        MovementType.ONLINE_SHIPMENT,
                        "ORDER",
                        order.getId(),
                        order.getOrderNumber(),
                        "Demo stale online shipment fulfillment",
                        null,
                        actor.getId(),
                        null));

        String shipmentNumber =
                String.format("SHP-%06d", shipmentRepository.nextShipmentSequence());
        String consignmentId =
                MockCourierAdapter.consignmentIdFor(Courier.PATHAO, order.getOrderNumber());
        String trackingCode = MockCourierAdapter.trackingCodeFor(consignmentId);
        UUID shipmentId = UUID.randomUUID();
        shipmentRepository.save(
                new Shipment(
                        shipmentId,
                        shipmentNumber,
                        order.getId(),
                        Courier.PATHAO,
                        Shipment.Source.API,
                        consignmentId,
                        trackingCode,
                        order.getOrderNumber(),
                        order.getCustomerName(),
                        order.getPhoneNormalized(),
                        order.getAddress(),
                        "3",
                        "Rajshahi",
                        "501",
                        "Boalia",
                        null,
                        null,
                        order.getTotal(),
                        new BigDecimal("0.50"),
                        "Hoodie x1",
                        "Stale demo parcel (>5 days silent)",
                        actor.getId(),
                        bookedAt,
                        "demo-shp-04"));
        shipmentEventRepository.save(
                new ShipmentEvent(
                        UUID.randomUUID(),
                        shipmentId,
                        ShipmentStatus.BOOKED,
                        "Booked",
                        ShipmentEvent.Source.BOOKING,
                        actor.getId(),
                        bookedAt,
                        bookedAt,
                        null,
                        null,
                        null,
                        null,
                        false,
                        "demo-shp-04-ev1"));
        shipmentEventRepository.save(
                new ShipmentEvent(
                        UUID.randomUUID(),
                        shipmentId,
                        ShipmentStatus.IN_TRANSIT,
                        "In Transit",
                        ShipmentEvent.Source.COURIER_POLL,
                        null,
                        lastEventAt,
                        lastEventAt,
                        null,
                        new BigDecimal("70.00"),
                        null,
                        null,
                        false,
                        "demo-shp-04-ev2"));
        mockCourierStateRepository.save(
                new MockCourierState(
                        UUID.randomUUID(),
                        Courier.PATHAO,
                        consignmentId,
                        "In Transit",
                        null,
                        new BigDecimal("70.00"),
                        lastEventAt,
                        order.getOrderNumber(),
                        trackingCode,
                        order.getCustomerName(),
                        order.getPhoneNormalized(),
                        order.getAddress(),
                        order.getTotal(),
                        bookedAt,
                        "demo-shp-04"));
    }

    private static ProductVariant findVariant(String demoKey, List<ProductVariant> fallback) {
        return fallback.stream()
                .filter(v -> demoKey.equals(v.getDemoKey()))
                .findFirst()
                .orElse(fallback.getFirst());
    }
}
