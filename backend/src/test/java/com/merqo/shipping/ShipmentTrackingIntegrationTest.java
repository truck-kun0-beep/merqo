package com.merqo.shipping;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import jakarta.servlet.http.Cookie;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;

import com.merqo.access.AccountType;
import com.merqo.audit.AuditAction;
import com.merqo.audit.AuditLog;
import com.merqo.audit.AuditLogRepository;
import com.merqo.common.error.ErrorCodes;
import com.merqo.common.web.CsrfTestSupport;
import com.merqo.inventory.StockBalance;
import com.merqo.inventory.StockMovement;
import com.merqo.inventory.StockMovementRepository;
import com.merqo.inventory.domain.MovementType;
import com.merqo.orders.OrderLineRepository;
import com.merqo.payments.CodCollection;
import com.merqo.payments.CodCollectionRepository;
import com.merqo.pos.PosIntegrationSupport;
import com.merqo.shipping.domain.Courier;
import com.merqo.shipping.domain.ShipmentStatus;
import com.merqo.shipping.persistence.MockCourierState;
import com.merqo.shipping.persistence.MockCourierStateRepository;
import com.merqo.shipping.persistence.ShipmentEvent;
import com.merqo.shipping.persistence.ShipmentEventRepository;
import com.merqo.shipping.service.ShipmentStatusPoller;
import com.merqo.shipping.service.ShipmentTrackingService;

/**
 * Real-PostgreSQL integration tests for Slice D: tracking, poller, refresh rate limit, manual
 * override, stock fulfilment at SHIPPED, automatic COD collection on DELIVERED, settlement
 * suggestions, and tracking concurrency.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ShipmentTrackingIntegrationTest extends PosIntegrationSupport {

    @Autowired private ObjectMapper json;
    @Autowired private ShipmentStatusPoller poller;
    @Autowired private ShipmentTrackingService trackingService;
    @Autowired private MockCourierStateRepository mockStateRepository;
    @Autowired private ShipmentEventRepository eventRepository;
    @Autowired private CodCollectionRepository codCollectionRepository;
    @Autowired private StockMovementRepository stockMovementRepository;
    @Autowired private OrderLineRepository orderLineRepository;
    @Autowired private AuditLogRepository auditLogRepository;

    @Test
    @DisplayName(
            "happy path: poll PICKED_UP fulfills warehouse stock once; DELIVERED creates one AUTO_DELIVERY COD collection; prepaid creates none")
    void happyPathFulfillOnShippedAndAutoCodOnDelivered() throws Exception {
        UUID warehouseId = locationId("WH");
        ProductFixture product = createProductFixture("SHPTRK", "650.00", "250.00");
        addOpeningStock(warehouseId, product.variant().getId(), 10);

        Cookie staff =
                createAndSignIn(
                        "shipping.track",
                        AccountType.STAFF,
                        "ONLINE_ORDER_STAFF",
                        warehouseId,
                        null);
        Cookie owner = demoLogin("owner");

        // 1. COD order
        BookedParcel codParcel =
                bookReadyOrder(staff, product.variant().getSku(), "COD", "0.00", 2);
        StockBalance afterConfirm =
                inventoryService.balanceOf(warehouseId, product.variant().getId());
        assertEquals(10, afterConfirm.getOnHand());
        assertEquals(2, afterConfirm.getReserved());

        // Simulate Picked and poll
        MockCourierState state =
                mockStateRepository.findByConsignmentId(codParcel.consignmentId()).orElseThrow();
        state.simulate("Picked", null, null, Instant.now());
        mockStateRepository.saveAndFlush(state);

        poller.pollOnce();

        mockMvc.perform(get("/api/v1/orders/" + codParcel.orderId()).cookie(staff))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SHIPPED"));

        StockBalance afterShip = inventoryService.balanceOf(warehouseId, product.variant().getId());
        assertEquals(8, afterShip.getOnHand());
        assertEquals(0, afterShip.getReserved());

        List<StockMovement> movements =
                stockMovementRepository.findByLocationIdAndVariantIdOrderByCreatedAtDesc(
                        warehouseId, product.variant().getId());
        assertEquals(
                1,
                movements.stream()
                        .filter(
                                m ->
                                        codParcel.orderId().equals(m.getReferenceId())
                                                && m.getMovementType()
                                                        == MovementType.ONLINE_SHIPMENT)
                        .count());

        // Second poll with same status adds no event
        int beforeEvents =
                eventRepository.findByShipmentIdOrderByRecordedAtAsc(codParcel.shipmentId()).size();
        poller.pollOnce();
        assertEquals(
                beforeEvents,
                eventRepository
                        .findByShipmentIdOrderByRecordedAtAsc(codParcel.shipmentId())
                        .size());

        // Out-of-order PICKUP_PENDING ignored
        trackingService.applyStatus(
                codParcel.shipmentId(),
                ShipmentStatus.PICKUP_PENDING,
                "Pickup Requested",
                ShipmentEvent.Source.COURIER_POLL,
                null,
                "poller",
                Instant.now(),
                null,
                null,
                null,
                null,
                null);
        assertEquals(
                beforeEvents,
                eventRepository
                        .findByShipmentIdOrderByRecordedAtAsc(codParcel.shipmentId())
                        .size());

        // Unknown raw status becomes UNKNOWN with needsReview = true
        state.simulate("MysteryCourierStateXYZ", null, null, Instant.now());
        mockStateRepository.saveAndFlush(state);
        poller.pollOnce();
        ShipmentEvent unknownEvent =
                eventRepository.findFirstByShipmentIdOrderByRecordedAtDesc(codParcel.shipmentId());
        assertEquals(ShipmentStatus.UNKNOWN, unknownEvent.getStatus());
        assertTrue(unknownEvent.isNeedsReview());

        // Simulate Delivered and refresh -> DELIVERED + 1 AUTO_DELIVERY COD collection
        state.simulate(
                "Delivered", new BigDecimal("1300.00"), new BigDecimal("80.00"), Instant.now());
        mockStateRepository.saveAndFlush(state);

        mockMvc.perform(
                        post("/api/v1/shipments/" + codParcel.shipmentId() + "/refresh")
                                .cookie(staff)
                                .with(CsrfTestSupport.csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DELIVERED"));

        // Second immediate refresh hits 429 REFRESH_TOO_SOON
        mockMvc.perform(
                        post("/api/v1/shipments/" + codParcel.shipmentId() + "/refresh")
                                .cookie(staff)
                                .with(CsrfTestSupport.csrf()))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.errorCode").value(ErrorCodes.REFRESH_TOO_SOON));

        mockMvc.perform(get("/api/v1/orders/" + codParcel.orderId()).cookie(staff))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DELIVERED"));

        List<CodCollection> collections =
                codCollectionRepository.findByOrderIdOrderByCollectedOnAscRecordedAtAsc(
                        codParcel.orderId());
        assertEquals(1, collections.size());
        assertEquals(CodCollection.Source.AUTO_DELIVERY, collections.getFirst().getSource());
        assertEquals(codParcel.shipmentId(), collections.getFirst().getShipmentId());
        assertEquals(0, new BigDecimal("1300.00").compareTo(collections.getFirst().getAmount()));

        // Suggest settlements returns this parcel for owner, 403 for staff without permission
        mockMvc.perform(
                        get("/api/v1/cod/settlements/suggest")
                                .param("courier", "PATHAO")
                                .cookie(staff))
                .andExpect(status().isForbidden());

        String suggestJson =
                mockMvc.perform(
                                get("/api/v1/cod/settlements/suggest")
                                        .param("courier", "PATHAO")
                                        .cookie(owner))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString(StandardCharsets.UTF_8);
        JsonNode suggestArr = json.readTree(suggestJson);
        boolean foundInSuggest = false;
        for (JsonNode n : suggestArr) {
            if (codParcel.shipmentId().toString().equals(n.get("shipmentId").asString())) {
                foundInSuggest = true;
                assertEquals(
                        0,
                        new BigDecimal("1300.00")
                                .compareTo(new BigDecimal(n.get("codWithCourier").asString())));
            }
        }
        assertTrue(foundInSuggest);

        // 2. FULL_PREPAID order writes zero COD collections on DELIVERED
        BookedParcel prepaid =
                bookReadyOrder(staff, product.variant().getSku(), "FULL_PREPAID", "0.00", 1);
        MockCourierState prepaidState =
                mockStateRepository.findByConsignmentId(prepaid.consignmentId()).orElseThrow();
        prepaidState.simulate("Delivered", null, null, Instant.now());
        mockStateRepository.saveAndFlush(prepaidState);

        mockMvc.perform(
                        post("/api/v1/shipments/" + prepaid.shipmentId() + "/refresh")
                                .cookie(staff)
                                .with(CsrfTestSupport.csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DELIVERED"));

        assertTrue(
                codCollectionRepository
                        .findByOrderIdOrderByCollectedOnAscRecordedAtAsc(prepaid.orderId())
                        .isEmpty());

        List<AuditLog> orderAudits =
                auditLogRepository.findByEntityTypeAndEntityIdOrderByOccurredAtAsc(
                        "order", codParcel.orderId().toString());
        assertTrue(
                orderAudits.stream()
                        .anyMatch(a -> AuditAction.ORDER_SHIPPED.name().equals(a.getAction())));
        assertTrue(
                orderAudits.stream()
                        .anyMatch(a -> AuditAction.ORDER_DELIVERED.name().equals(a.getAction())));
    }

    @Test
    @DisplayName(
            "manual override requires reason and collected amount for COD; regression rejected; courier partial string becomes UNKNOWN in exceptions and resolves via manual override")
    void manualOverrideAndUnknownCourierExceptionResolution() throws Exception {
        UUID warehouseId = locationId("WH");
        ProductFixture product = createProductFixture("SHPOVR", "500.00", "200.00");
        addOpeningStock(warehouseId, product.variant().getId(), 10);

        Cookie staff =
                createAndSignIn(
                        "shipping.ovr", AccountType.STAFF, "ONLINE_ORDER_STAFF", warehouseId, null);

        BookedParcel p1 = bookReadyOrder(staff, product.variant().getSku(), "COD", "0.00", 1);

        // Missing reason -> 422 REASON_REQUIRED
        mockMvc.perform(
                        post("/api/v1/shipments/" + p1.shipmentId() + "/status")
                                .cookie(staff)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"status\":\"PICKED_UP\",\"reason\":\"\"}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errorCode").value(ErrorCodes.REASON_REQUIRED));

        // Override PICKED_UP -> SHIPPED
        mockMvc.perform(
                        post("/api/v1/shipments/" + p1.shipmentId() + "/status")
                                .cookie(staff)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"status\":\"PICKED_UP\",\"reason\":\"Rider picked up manually\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PICKED_UP"));

        // DELIVERED on COD without collectedAmount -> 422 VALIDATION_FAILED
        mockMvc.perform(
                        post("/api/v1/shipments/" + p1.shipmentId() + "/status")
                                .cookie(staff)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"status\":\"DELIVERED\",\"reason\":\"Delivered per rider\"}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errorCode").value(ErrorCodes.VALIDATION_FAILED));

        // DELIVERED with collectedAmount = 400 (mismatch vs 500) -> flags COLLECTED_MISMATCH
        mockMvc.perform(
                        post("/api/v1/shipments/" + p1.shipmentId() + "/status")
                                .cookie(staff)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"status\":\"DELIVERED\",\"reason\":\"Short collected\",\"collectedAmount\":400.00}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DELIVERED"));

        ShipmentEvent delEvent =
                eventRepository.findFirstByShipmentIdOrderByRecordedAtDesc(p1.shipmentId());
        assertTrue(delEvent.isNeedsReview());
        assertEquals("Short collected", delEvent.getReason());
        assertEquals(0, new BigDecimal("400.00").compareTo(delEvent.getReportedCollected()));

        // Regression IN_TRANSIT after DELIVERED -> 409 STATUS_NOT_ALLOWED
        mockMvc.perform(
                        post("/api/v1/shipments/" + p1.shipmentId() + "/status")
                                .cookie(staff)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"status\":\"IN_TRANSIT\",\"reason\":\"Wrong regression\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value(ErrorCodes.STATUS_NOT_ALLOWED));

        List<AuditLog> shipAudits =
                auditLogRepository.findByEntityTypeAndEntityIdOrderByOccurredAtAsc(
                        "shipment", p1.shipmentId().toString());
        assertTrue(
                shipAudits.stream()
                        .anyMatch(
                                a ->
                                        AuditAction.SHIPMENT_STATUS_OVERRIDDEN
                                                .name()
                                                .equals(a.getAction())));

        // Courier string for partial handover maps to UNKNOWN, appears in exceptions, and can be
        // overridden manually to DELIVERED
        BookedParcel unkParcel =
                bookReadyOrder(staff, product.variant().getSku(), "COD", "0.00", 2);
        trackingService.applyStatus(
                unkParcel.shipmentId(),
                ShipmentStatus.PICKED_UP,
                "Picked",
                ShipmentEvent.Source.SIMULATOR,
                demoOwner().getId(),
                "owner",
                Instant.now(),
                null,
                null,
                null,
                null,
                null);
        ShipmentStatus mapped =
                new com.merqo.shipping.adapter.MockStatusMapper(Courier.STEADFAST)
                        .map("Partial Delivered");
        assertEquals(ShipmentStatus.UNKNOWN, mapped);
        trackingService.applyStatus(
                unkParcel.shipmentId(),
                mapped,
                "Partial Delivered",
                ShipmentEvent.Source.COURIER_POLL,
                null,
                "poller",
                Instant.now(),
                null,
                null,
                null,
                null,
                null);
        ShipmentEvent unkEv =
                eventRepository.findFirstByShipmentIdOrderByRecordedAtDesc(unkParcel.shipmentId());
        assertEquals(ShipmentStatus.UNKNOWN, unkEv.getStatus());
        assertTrue(unkEv.isNeedsReview());

        String excJson =
                mockMvc.perform(get("/api/v1/shipping/exceptions").cookie(staff))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString(StandardCharsets.UTF_8);
        JsonNode excTree = json.readTree(excJson);
        assertTrue(
                excTree.get("unknownStatusShipments")
                        .toString()
                        .contains(unkParcel.shipmentId().toString()));

        mockMvc.perform(
                        post("/api/v1/shipments/" + unkParcel.shipmentId() + "/status")
                                .cookie(staff)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {
                                          "status":"DELIVERED",
                                          "reason":"Confirmed delivered with courier support",
                                          "collectedAmount":1000.00
                                        }
                                        """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DELIVERED"));

        assertEquals(
                1,
                codCollectionRepository
                        .findByOrderIdOrderByCollectedOnAscRecordedAtAsc(unkParcel.orderId())
                        .size());
    }

    @Test
    @DisplayName(
            "concurrency: simultaneous DELIVERED and simultaneous SHIPPED triggers apply stock and COD once")
    void concurrencyTrackingShippedAndDeliveredOnce() throws Exception {
        UUID warehouseId = locationId("WH");
        ProductFixture product = createProductFixture("SHPTCONC", "400.00", "150.00");
        addOpeningStock(warehouseId, product.variant().getId(), 10);

        Cookie staff =
                createAndSignIn(
                        "shipping.tconc",
                        AccountType.STAFF,
                        "ONLINE_ORDER_STAFF",
                        warehouseId,
                        null);

        BookedParcel p1 = bookReadyOrder(staff, product.variant().getSku(), "COD", "0.00", 2);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            // Simultaneous PICKED_UP and IN_TRANSIT -> stock fulfilled ONCE
            java.util.UUID tenantId = com.merqo.tenancy.TenantContext.require();
            CountDownLatch gate1 = new CountDownLatch(1);
            Future<?> s1 =
                    pool.submit(
                            () -> {
                                gate1.await();
                                com.merqo.tenancy.TenantContext.runWith(
                                        tenantId,
                                        () ->
                                                trackingService.applyStatus(
                                                        p1.shipmentId(),
                                                        ShipmentStatus.PICKED_UP,
                                                        "Picked",
                                                        ShipmentEvent.Source.COURIER_POLL,
                                                        null,
                                                        "poller",
                                                        Instant.now(),
                                                        null,
                                                        null,
                                                        null,
                                                        null,
                                                        null));
                                return null;
                            });
            Future<?> s2 =
                    pool.submit(
                            () -> {
                                gate1.await();
                                com.merqo.tenancy.TenantContext.runWith(
                                        tenantId,
                                        () ->
                                                trackingService.applyStatus(
                                                        p1.shipmentId(),
                                                        ShipmentStatus.IN_TRANSIT,
                                                        "In Transit",
                                                        ShipmentEvent.Source.COURIER_REFRESH,
                                                        demoOwner().getId(),
                                                        "owner",
                                                        Instant.now(),
                                                        null,
                                                        null,
                                                        null,
                                                        null,
                                                        null));
                                return null;
                            });
            gate1.countDown();
            s1.get(15, TimeUnit.SECONDS);
            s2.get(15, TimeUnit.SECONDS);

            StockBalance afterShip =
                    inventoryService.balanceOf(warehouseId, product.variant().getId());
            assertEquals(8, afterShip.getOnHand());
            assertEquals(0, afterShip.getReserved());
            assertEquals(
                    1,
                    stockMovementRepository
                            .findByLocationIdAndVariantIdOrderByCreatedAtDesc(
                                    warehouseId, product.variant().getId())
                            .stream()
                            .filter(
                                    m ->
                                            p1.orderId().equals(m.getReferenceId())
                                                    && m.getMovementType()
                                                            == MovementType.ONLINE_SHIPMENT)
                            .count());

            // Simultaneous DELIVERED -> 1 DELIVERED event, 1 AUTO_DELIVERY COD collection
            CountDownLatch gate2 = new CountDownLatch(1);
            Future<?> d1 =
                    pool.submit(
                            () -> {
                                gate2.await();
                                com.merqo.tenancy.TenantContext.runWith(
                                        tenantId,
                                        () ->
                                                trackingService.applyStatus(
                                                        p1.shipmentId(),
                                                        ShipmentStatus.DELIVERED,
                                                        "Delivered",
                                                        ShipmentEvent.Source.COURIER_POLL,
                                                        null,
                                                        "poller",
                                                        Instant.now(),
                                                        new BigDecimal("800.00"),
                                                        null,
                                                        null,
                                                        null,
                                                        null));
                                return null;
                            });
            Future<?> d2 =
                    pool.submit(
                            () -> {
                                gate2.await();
                                com.merqo.tenancy.TenantContext.runWith(
                                        tenantId,
                                        () ->
                                                trackingService.applyStatus(
                                                        p1.shipmentId(),
                                                        ShipmentStatus.DELIVERED,
                                                        "Delivered",
                                                        ShipmentEvent.Source.COURIER_REFRESH,
                                                        demoOwner().getId(),
                                                        "owner",
                                                        Instant.now(),
                                                        new BigDecimal("800.00"),
                                                        null,
                                                        null,
                                                        null,
                                                        null));
                                return null;
                            });
            gate2.countDown();
            d1.get(15, TimeUnit.SECONDS);
            d2.get(15, TimeUnit.SECONDS);

            long deliveredEvents =
                    eventRepository.findByShipmentIdOrderByRecordedAtAsc(p1.shipmentId()).stream()
                            .filter(e -> e.getStatus() == ShipmentStatus.DELIVERED)
                            .count();
            assertEquals(1, deliveredEvents);
            assertEquals(
                    1,
                    codCollectionRepository
                            .findByOrderIdOrderByCollectedOnAscRecordedAtAsc(p1.orderId())
                            .size());
        } finally {
            pool.shutdownNow();
        }
    }

    private BookedParcel bookReadyOrder(
            Cookie staff, String sku, String paymentMode, String advanceAmount, int qty)
            throws Exception {
        String orderBody =
                mockMvc.perform(
                                post("/api/v1/orders/manual")
                                        .cookie(staff)
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                                {
                                                  "customerName":"Tracking Customer",
                                                  "phone":"01712345678",
                                                  "address":"Dhanmondi 27, Dhaka",
                                                  "lines":[{"sku":"%s","quantity":%d}],
                                                  "shippingFee":"0.00",
                                                  "discountTotal":"0.00",
                                                  "paymentMode":"%s",
                                                  "advanceAmount":"%s",
                                                  "confirmNow":true
                                                }
                                                """
                                                        .formatted(
                                                                sku,
                                                                qty,
                                                                paymentMode,
                                                                advanceAmount)))
                        .andExpect(status().isCreated())
                        .andReturn()
                        .getResponse()
                        .getContentAsString(StandardCharsets.UTF_8);
        UUID orderId = UUID.fromString(json.readTree(orderBody).get("id").asString());

        if ("FULL_PREPAID".equals(paymentMode)) {
            Cookie verifier = demoLogin("owner");
            String total = json.readTree(orderBody).get("total").asString();
            String payResp =
                    mockMvc.perform(
                                    post("/api/v1/orders/" + orderId + "/payments")
                                            .cookie(staff)
                                            .with(CsrfTestSupport.csrf())
                                            .contentType(MediaType.APPLICATION_JSON)
                                            .content(
                                                    """
                                                    {
                                                      "method":"BKASH",
                                                      "amount":%s,
                                                      "reference":"PRE%s"
                                                    }
                                                    """
                                                            .formatted(
                                                                    total,
                                                                    shortId().toUpperCase())))
                            .andExpect(status().isCreated())
                            .andReturn()
                            .getResponse()
                            .getContentAsString(StandardCharsets.UTF_8);
            String paymentId = json.readTree(payResp).get("id").asString();
            mockMvc.perform(
                            post("/api/v1/payments/" + paymentId + "/verify")
                                    .cookie(verifier)
                                    .with(CsrfTestSupport.csrf())
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(
                                            """
                                            {
                                              "decision":"VERIFIED",
                                              "confirmedAmount":%s,
                                              "evidence":"Verified bKash"
                                            }
                                            """
                                                    .formatted(total)))
                    .andExpect(status().isOk());
        }

        mockMvc.perform(
                        post("/api/v1/orders/" + orderId + "/ready")
                                .cookie(staff)
                                .with(CsrfTestSupport.csrf()))
                .andExpect(status().isOk());

        String shipResp =
                mockMvc.perform(
                                post("/api/v1/orders/" + orderId + "/shipments")
                                        .cookie(staff)
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                                {
                                                  "courier":"%s",
                                                  "recipientName":"Tracking Customer",
                                                  "recipientPhone":"01712345678",
                                                  "recipientAddress":"Dhanmondi 27, Dhaka",
                                                  "cityId":"1",
                                                  "zoneId":"298",
                                                  "weightKg":0.5,
                                                  "idempotencyKey":"trk-%s"
                                                }
                                                """
                                                        .formatted(
                                                                Courier.PATHAO.name(), shortId())))
                        .andExpect(status().isCreated())
                        .andReturn()
                        .getResponse()
                        .getContentAsString(StandardCharsets.UTF_8);
        JsonNode sNode = json.readTree(shipResp);
        return new BookedParcel(
                orderId,
                UUID.fromString(sNode.get("shipmentId").asString()),
                sNode.get("consignmentId").asString());
    }

    private Cookie demoLogin(String accountKey) throws Exception {
        String value =
                mockMvc.perform(
                                post("/api/v1/demo/login")
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content("{\"accountKey\":\"" + accountKey + "\"}"))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getCookie("MERQO_SESSION")
                        .getValue();
        return new Cookie("MERQO_SESSION", value);
    }

    private record BookedParcel(UUID orderId, UUID shipmentId, String consignmentId) {}
}
