package com.merqo.shipping;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import jakarta.servlet.http.Cookie;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataAccessException;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

import com.merqo.access.AccountType;
import com.merqo.access.AssignmentType;
import com.merqo.access.LocationAssignment;
import com.merqo.access.Permission;
import com.merqo.access.PermissionResolver;
import com.merqo.access.PermissionTemplate;
import com.merqo.access.UserPermissionOverride;
import com.merqo.audit.AuditLog;
import com.merqo.audit.AuditLogRepository;
import com.merqo.common.time.BusinessTime;
import com.merqo.common.web.CsrfTestSupport;
import com.merqo.inventory.StockBalance;
import com.merqo.inventory.StockMovementRepository;
import com.merqo.orders.Order;
import com.merqo.orders.OrderLineRepository;
import com.merqo.orders.OrderRepository;
import com.merqo.orders.domain.OrderStatus;
import com.merqo.payments.OrderPaymentPositionService;
import com.merqo.payments.domain.OrderPaymentPosition;
import com.merqo.pos.PosIntegrationSupport;
import com.merqo.shipping.domain.BookingOutcome;
import com.merqo.shipping.domain.Courier;
import com.merqo.shipping.domain.ShipmentStatus;
import com.merqo.shipping.persistence.CourierBookingAttempt;
import com.merqo.shipping.persistence.CourierBookingAttemptRepository;
import com.merqo.shipping.persistence.MockCourierStateRepository;
import com.merqo.shipping.persistence.ShipmentEvent;
import com.merqo.shipping.persistence.ShipmentEventRepository;
import com.merqo.shipping.persistence.ShipmentPartialReturnRepository;
import com.merqo.shipping.persistence.ShipmentRepository;
import com.merqo.shipping.persistence.ShipmentReturnClosureRepository;
import com.merqo.shipping.persistence.ShipmentReturnReceiptRepository;
import com.merqo.shipping.service.ShipmentTrackingService;
import com.merqo.user.AppUser;
import com.merqo.user.UserTemplateAssignment;

/**
 * Slice F hardening tests on real PostgreSQL: listing/filtering/summary/exceptions, scope and
 * permission isolation, cost privacy, secrets/PII log and audit scanning, append-only DB triggers,
 * repository immutability, and inventory/COD invariants.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(
        properties = {
            "PATHAO_CLIENT_SECRET=sec-pathao-client-999",
            "PATHAO_PASSWORD=sec-pathao-pass-999",
            "STEADFAST_API_KEY=sec-sf-key-999",
            "STEADFAST_SECRET_KEY=sec-sf-sec-999"
        })
class ShippingHardeningIntegrationTest extends PosIntegrationSupport {

    private static final List<String> CONFIGURED_SECRETS =
            List.of(
                    "sec-pathao-client-999",
                    "sec-pathao-pass-999",
                    "sec-sf-key-999",
                    "sec-sf-sec-999");

    @Autowired private ObjectMapper json;
    @Autowired private ShipmentTrackingService trackingService;
    @Autowired private ShipmentRepository shipmentRepository;
    @Autowired private ShipmentEventRepository eventRepository;
    @Autowired private ShipmentReturnReceiptRepository receiptRepository;
    @Autowired private ShipmentReturnClosureRepository closureRepository;
    @Autowired private ShipmentPartialReturnRepository partialReturnRepository;
    @Autowired private CourierBookingAttemptRepository attemptRepository;
    @Autowired private MockCourierStateRepository mockStateRepository;
    @Autowired private OrderRepository orderRepository;
    @Autowired private OrderLineRepository orderLineRepository;
    @Autowired private StockMovementRepository stockMovementRepository;
    @Autowired private OrderPaymentPositionService paymentPositionService;
    @Autowired private AuditLogRepository auditLogRepository;

    @Test
    @DisplayName(
            "listing, filtering, detail, summary, exceptions, cost privacy, secrets, and PII log hygiene")
    void listingSummaryExceptionsPrivacyAndSecrets() throws Exception {
        UUID warehouseId = locationId("WH");
        ProductFixture product = createProductFixture("SHPFHARD", "550.00", "210.00");
        addOpeningStock(warehouseId, product.variant().getId(), 30);

        Cookie staff =
                createAndSignIn(
                        "shipping.hard",
                        AccountType.STAFF,
                        "ONLINE_ORDER_STAFF",
                        warehouseId,
                        null);
        Cookie owner = demoLogin("owner");

        Logger merqoLogger = (Logger) LoggerFactory.getLogger("com.merqo");
        ListAppender<ILoggingEvent> logAppender = new ListAppender<>();
        logAppender.start();
        merqoLogger.addAppender(logAppender);

        String sensitivePhone = "01799887766";
        String sensitiveAddress = "SecretStreet-42-Banani-Dhaka";
        try {
            // 1. Stale shipment (event back-dated 6 days)
            BookedParcel staleParcel =
                    bookOrder(
                            staff, product.variant().getSku(), sensitivePhone, sensitiveAddress, 1);
            UUID staleEventId = UUID.randomUUID();
            Instant sevenDaysAgo = Instant.now().minus(7, ChronoUnit.DAYS);
            jdbcTemplate.update(
                    """
                    INSERT INTO shipment_events
                      (id, shipment_id, status, raw_status, source, actor_id, occurred_at, recorded_at, needs_review)
                    VALUES (?, ?, 'IN_TRANSIT', 'In Transit', 'COURIER_POLL', ?, ?, ?, false)
                    """,
                    staleEventId,
                    staleParcel.shipmentId(),
                    demoOwner().getId(),
                    Timestamp.from(sevenDaysAgo),
                    Timestamp.from(sevenDaysAgo));
            // Make sure initial BOOKED event is also older so latest is 7 days ago
            jdbcTemplate.update(
                    "UPDATE orders SET status = 'SHIPPED' WHERE id = ?", staleParcel.orderId());
            // Delete/override? Trigger rejects UPDATE on shipment_events! Wait - our initial
            // BOOKED event has recorded_at = now(), so findFirstOrderByRecordedAtDesc would pick
            // BOOKED unless we insert a shipment whose ONLY event is 7 days ago!
            // Instead let's insert a dedicated stale shipment + single old event via SQL:
            UUID staleOrderId =
                    createConfirmedOrder(
                            staff, product.variant().getSku(), sensitivePhone, sensitiveAddress, 1);
            mockMvc.perform(
                            post("/api/v1/orders/" + staleOrderId + "/ready")
                                    .cookie(staff)
                                    .with(CsrfTestSupport.csrf()))
                    .andExpect(status().isOk());
            UUID dedicatedStaleShipId = UUID.randomUUID();
            String staleNumber = "SHP-STALE-" + shortId();
            jdbcTemplate.update(
                    """
                    INSERT INTO shipments
                      (id, shipment_number, order_id, courier, source, consignment_id, merchant_ref,
                       recipient_name, recipient_phone, recipient_address, cod_amount, weight_kg, booked_by, booked_at)
                    VALUES (?, ?, ?, 'PATHAO', 'API', ?, ?, 'Stale User', ?, ?, 550.00, 0.50, ?, ?)
                    """,
                    dedicatedStaleShipId,
                    staleNumber,
                    staleOrderId,
                    "CN-STALE-" + shortId(),
                    "ORD-STALE-" + shortId(),
                    sensitivePhone,
                    sensitiveAddress,
                    demoOwner().getId(),
                    Timestamp.from(sevenDaysAgo));
            jdbcTemplate.update(
                    """
                    INSERT INTO shipment_events
                      (id, shipment_id, status, raw_status, source, actor_id, occurred_at, recorded_at, needs_review)
                    VALUES (?, ?, 'IN_TRANSIT', 'In Transit', 'COURIER_POLL', ?, ?, ?, false)
                    """,
                    UUID.randomUUID(),
                    dedicatedStaleShipId,
                    demoOwner().getId(),
                    Timestamp.from(sevenDaysAgo),
                    Timestamp.from(sevenDaysAgo));

            // 2. UNKNOWN status shipment
            BookedParcel unknownParcel =
                    bookOrder(
                            staff,
                            product.variant().getSku(),
                            "01711223344",
                            "Gulshan 1, Dhaka",
                            1);
            trackingService.applyStatus(
                    unknownParcel.shipmentId(),
                    ShipmentStatus.UNKNOWN,
                    "MysteryStatus",
                    ShipmentEvent.Source.COURIER_POLL,
                    null,
                    "poller",
                    Instant.now(),
                    null,
                    null,
                    null,
                    null,
                    null);

            // 3. DELIVERED with COLLECTED_MISMATCH
            BookedParcel mismatchParcel =
                    bookOrder(
                            staff,
                            product.variant().getSku(),
                            "01711223345",
                            "Uttara 11, Dhaka",
                            1);
            trackingService.applyStatus(
                    mismatchParcel.shipmentId(),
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
            trackingService.applyStatus(
                    mismatchParcel.shipmentId(),
                    ShipmentStatus.DELIVERED,
                    "Delivered",
                    ShipmentEvent.Source.SIMULATOR,
                    demoOwner().getId(),
                    "owner",
                    Instant.now(),
                    new BigDecimal("400.00"),
                    null,
                    null,
                    null,
                    null);

            // 4. PARTIAL_DELIVERED (needs review)
            BookedParcel partialParcel =
                    bookOrder(
                            staff,
                            product.variant().getSku(),
                            "01711223346",
                            "Mirpur 10, Dhaka",
                            2);
            trackingService.applyStatus(
                    partialParcel.shipmentId(),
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
            trackingService.applyStatus(
                    partialParcel.shipmentId(),
                    ShipmentStatus.PARTIAL_DELIVERED,
                    "Partial",
                    ShipmentEvent.Source.SIMULATOR,
                    demoOwner().getId(),
                    "owner",
                    Instant.now(),
                    new BigDecimal("550.00"),
                    null,
                    null,
                    null,
                    null);

            // 5. REFUSED awaiting return receipt
            BookedParcel refusedParcel =
                    bookOrder(
                            staff,
                            product.variant().getSku(),
                            "01711223347",
                            "Mohakhali, Dhaka",
                            1);
            trackingService.applyStatus(
                    refusedParcel.shipmentId(),
                    ShipmentStatus.DELIVERY_FAILED,
                    "Failed",
                    ShipmentEvent.Source.SIMULATOR,
                    demoOwner().getId(),
                    "owner",
                    Instant.now(),
                    null,
                    null,
                    null,
                    null,
                    null);

            // 6. UNKNOWN booking attempt on a ready order
            UUID unkAttemptOrder =
                    createConfirmedOrder(
                            staff, product.variant().getSku(), "01711223348", "Banani, Dhaka", 1);
            mockMvc.perform(
                            post("/api/v1/orders/" + unkAttemptOrder + "/ready")
                                    .cookie(staff)
                                    .with(CsrfTestSupport.csrf()))
                    .andExpect(status().isOk());
            CourierBookingAttempt unkAttempt =
                    new CourierBookingAttempt(
                            UUID.randomUUID(),
                            unkAttemptOrder,
                            Courier.PATHAO,
                            "unk-exc-" + shortId(),
                            "hash",
                            demoOwner().getId(),
                            Instant.now());
            unkAttempt.finish(
                    BookingOutcome.UNKNOWN, "COURIER_UNAVAILABLE", "Timeout", null, Instant.now());
            attemptRepository.saveAndFlush(unkAttempt);

            // Check GET /shipments with filters
            LocalDate todayDhaka = BusinessTime.today(java.time.Clock.systemUTC());
            String listBody =
                    mockMvc.perform(
                                    get("/api/v1/shipments")
                                            .param("courier", "PATHAO")
                                            .param("fromDate", todayDhaka.minusDays(10).toString())
                                            .param("toDate", todayDhaka.toString())
                                            .param("page", "0")
                                            .param("size", "2")
                                            .cookie(staff))
                            .andExpect(status().isOk())
                            .andExpect(jsonPath("$.size").value(2))
                            .andReturn()
                            .getResponse()
                            .getContentAsString(StandardCharsets.UTF_8);
            assertNoCostOrSecret(listBody, "GET /shipments");

            String staleBody =
                    mockMvc.perform(
                                    get("/api/v1/shipments")
                                            .param("staleOnly", "true")
                                            .cookie(staff))
                            .andExpect(status().isOk())
                            .andReturn()
                            .getResponse()
                            .getContentAsString(StandardCharsets.UTF_8);
            assertTrue(staleBody.contains(dedicatedStaleShipId.toString()));

            String phoneFilterBody =
                    mockMvc.perform(
                                    get("/api/v1/shipments")
                                            .param("phone", sensitivePhone)
                                            .cookie(staff))
                            .andExpect(status().isOk())
                            .andReturn()
                            .getResponse()
                            .getContentAsString(StandardCharsets.UTF_8);
            assertTrue(phoneFilterBody.contains(staleParcel.shipmentId().toString()));

            String deliveredFilterBody =
                    mockMvc.perform(
                                    get("/api/v1/shipments")
                                            .param("group", "delivered")
                                            .cookie(staff))
                            .andExpect(status().isOk())
                            .andReturn()
                            .getResponse()
                            .getContentAsString(StandardCharsets.UTF_8);
            assertTrue(deliveredFilterBody.contains(mismatchParcel.shipmentId().toString()));

            String returnsFilterBody =
                    mockMvc.perform(
                                    get("/api/v1/shipments")
                                            .param("group", "returns")
                                            .cookie(staff))
                            .andExpect(status().isOk())
                            .andReturn()
                            .getResponse()
                            .getContentAsString(StandardCharsets.UTF_8);
            assertTrue(returnsFilterBody.contains(refusedParcel.shipmentId().toString()));

            // Check GET /shipments/{id}
            String detailBody =
                    mockMvc.perform(
                                    get("/api/v1/shipments/" + mismatchParcel.shipmentId())
                                            .cookie(staff))
                            .andExpect(status().isOk())
                            .andExpect(jsonPath("$.collectedMismatch").value(true))
                            .andExpect(jsonPath("$.packingLines").isArray())
                            .andExpect(jsonPath("$.events").isArray())
                            .andReturn()
                            .getResponse()
                            .getContentAsString(StandardCharsets.UTF_8);
            assertNoCostOrSecret(detailBody, "GET /shipments/{id}");

            // Check GET /shipping/summary
            String summaryBody =
                    mockMvc.perform(get("/api/v1/shipping/summary").cookie(staff))
                            .andExpect(status().isOk())
                            .andReturn()
                            .getResponse()
                            .getContentAsString(StandardCharsets.UTF_8);
            assertNoCostOrSecret(summaryBody, "GET /shipping/summary");
            JsonNode sumNode = json.readTree(summaryBody);
            assertTrue(sumNode.get("staleCount").asLong() >= 1);
            assertTrue(sumNode.get("exceptionsCount").asLong() >= 5);

            // Check GET /shipping/exceptions
            String excBody =
                    mockMvc.perform(get("/api/v1/shipping/exceptions").cookie(staff))
                            .andExpect(status().isOk())
                            .andReturn()
                            .getResponse()
                            .getContentAsString(StandardCharsets.UTF_8);
            assertNoCostOrSecret(excBody, "GET /shipping/exceptions");
            JsonNode excNode = json.readTree(excBody);
            assertTrue(
                    excNode.get("failedOrUnknownBookings").toString().contains("BOOKING_UNKNOWN"));
            assertTrue(
                    excNode.get("staleShipments")
                            .toString()
                            .contains(dedicatedStaleShipId.toString()));
            assertTrue(
                    excNode.get("unknownStatusShipments")
                            .toString()
                            .contains(unknownParcel.shipmentId().toString()));
            assertTrue(
                    excNode.get("collectedMismatchShipments")
                            .toString()
                            .contains(mismatchParcel.shipmentId().toString()));
            assertTrue(
                    excNode.get("needsReviewShipments")
                            .toString()
                            .contains(partialParcel.shipmentId().toString()));
            assertTrue(
                    excNode.get("awaitingReturnReceipts")
                            .toString()
                            .contains(refusedParcel.shipmentId().toString()));

            // Also scan couriers, credentials, prefill, suggest for cost/secrets
            String couriersBody =
                    mockMvc.perform(get("/api/v1/shipping/couriers").cookie(owner))
                            .andExpect(status().isOk())
                            .andReturn()
                            .getResponse()
                            .getContentAsString(StandardCharsets.UTF_8);
            assertNoCostOrSecret(couriersBody, "GET /shipping/couriers");

            String suggestBody =
                    mockMvc.perform(
                                    get("/api/v1/cod/settlements/suggest")
                                            .param("courier", "PATHAO")
                                            .cookie(owner))
                            .andExpect(status().isOk())
                            .andReturn()
                            .getResponse()
                            .getContentAsString(StandardCharsets.UTF_8);
            assertNoCostOrSecret(suggestBody, "GET /cod/settlements/suggest");

            // Scan every audit row created during this test for secrets
            for (AuditLog row : auditLogRepository.findAll()) {
                String combined = row.getOldValues() + " " + row.getNewValues();
                for (String secret : CONFIGURED_SECRETS) {
                    assertFalse(combined.contains(secret), "Secret leaked in audit_logs");
                }
            }

            // Scan every captured log message for secrets, phone, and address
            for (ILoggingEvent event : logAppender.list) {
                String msg = event.getFormattedMessage();
                for (String secret : CONFIGURED_SECRETS) {
                    assertFalse(msg.contains(secret), "Secret leaked in logs: " + msg);
                }
                assertFalse(msg.contains(sensitivePhone), "Phone leaked in logs: " + msg);
                assertFalse(msg.contains(sensitiveAddress), "Address leaked in logs: " + msg);
            }
        } finally {
            merqoLogger.detachAppender(logAppender);
        }
    }

    @Test
    @DisplayName(
            "scope and tampering: Dhanmondi manager and cashier get 404; WH cashier gets 403; view-only gets 403 on mutations; swapped ids get 404")
    void scopeAndPermissionMatrixForShippingEndpoints() throws Exception {
        UUID warehouseId = locationId("WH");
        UUID dhanmondiId = locationId("DM");
        ProductFixture product = createProductFixture("SHPSCP", "450.00", "150.00");
        addOpeningStock(warehouseId, product.variant().getId(), 10);

        Cookie staff =
                createAndSignIn(
                        "shipping.scp", AccountType.STAFF, "ONLINE_ORDER_STAFF", warehouseId, null);
        Cookie managerDm = demoLogin("manager-dm");
        Cookie cashierDm =
                createAndSignIn("shipping.cdm", AccountType.STAFF, "CASHIER", dhanmondiId, null);
        Cookie cashierWh =
                createAndSignIn("shipping.cwh", AccountType.STAFF, "CASHIER", warehouseId, null);
        Cookie viewOnlyWh = createViewOnlyWarehouseUser(warehouseId);

        BookedParcel parcel =
                bookOrder(staff, product.variant().getSku(), "01712345678", "Dhaka", 1);

        // Session-less -> 401
        mockMvc.perform(get("/api/v1/shipments")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/shipping/summary")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/shipping/exceptions")).andExpect(status().isUnauthorized());

        // Dhanmondi manager and Dhanmondi cashier -> 404 everywhere on warehouse shipping
        for (Cookie outsider : List.of(managerDm, cashierDm)) {
            mockMvc.perform(get("/api/v1/shipments").cookie(outsider))
                    .andExpect(status().isNotFound());
            mockMvc.perform(get("/api/v1/shipments/" + parcel.shipmentId()).cookie(outsider))
                    .andExpect(status().isNotFound());
            mockMvc.perform(get("/api/v1/shipping/summary").cookie(outsider))
                    .andExpect(status().isNotFound());
            mockMvc.perform(get("/api/v1/shipping/exceptions").cookie(outsider))
                    .andExpect(status().isNotFound());
            mockMvc.perform(
                            post("/api/v1/shipments/" + parcel.shipmentId() + "/refresh")
                                    .cookie(outsider)
                                    .with(CsrfTestSupport.csrf()))
                    .andExpect(status().isNotFound());
            mockMvc.perform(
                            post("/api/v1/shipments/" + parcel.shipmentId() + "/status")
                                    .cookie(outsider)
                                    .with(CsrfTestSupport.csrf())
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"status\":\"PICKED_UP\",\"reason\":\"x\"}"))
                    .andExpect(status().isNotFound());
        }
        // Verify receive-return with valid non-empty body also gives 404 to outsiders
        UUID lineId =
                orderLineRepository
                        .findByOrderIdOrderByLineIndexAsc(parcel.orderId())
                        .getFirst()
                        .getId();
        for (Cookie outsider : List.of(managerDm, cashierDm)) {
            mockMvc.perform(
                            post("/api/v1/shipments/" + parcel.shipmentId() + "/receive-return")
                                    .cookie(outsider)
                                    .with(CsrfTestSupport.csrf())
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(
                                            "{\"lines\":[{\"orderLineId\":\""
                                                    + lineId
                                                    + "\",\"quantity\":1}]}"))
                    .andExpect(status().isNotFound());
        }

        // Warehouse cashier (in WH scope without SHIPMENT_VIEW) -> 403
        mockMvc.perform(get("/api/v1/shipments").cookie(cashierWh))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/shipments/" + parcel.shipmentId()).cookie(cashierWh))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/shipping/summary").cookie(cashierWh))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/shipping/exceptions").cookie(cashierWh))
                .andExpect(status().isForbidden());

        // View-only WH user -> 200 on reads, 403 on mutations
        mockMvc.perform(get("/api/v1/shipments").cookie(viewOnlyWh)).andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/shipments/" + parcel.shipmentId()).cookie(viewOnlyWh))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/shipping/summary").cookie(viewOnlyWh))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/shipping/exceptions").cookie(viewOnlyWh))
                .andExpect(status().isOk());

        mockMvc.perform(
                        post("/api/v1/shipments/" + parcel.shipmentId() + "/refresh")
                                .cookie(viewOnlyWh)
                                .with(CsrfTestSupport.csrf()))
                .andExpect(status().isForbidden());
        mockMvc.perform(
                        post("/api/v1/shipments/" + parcel.shipmentId() + "/status")
                                .cookie(viewOnlyWh)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"status\":\"PICKED_UP\",\"reason\":\"x\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(
                        post("/api/v1/shipments/" + parcel.shipmentId() + "/receive-return")
                                .cookie(viewOnlyWh)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"lines\":[{\"orderLineId\":\""
                                                + lineId
                                                + "\",\"quantity\":1}]}"))
                .andExpect(status().isForbidden());

        // Swapped/unknown UUID -> 404
        mockMvc.perform(get("/api/v1/shipments/" + UUID.randomUUID()).cookie(staff))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName(
            "append-only triggers refuse UPDATE and DELETE on Phase 6 tables and repositories expose none")
    void appendOnlyTriggersAndRepositoryContracts() throws Exception {
        UUID warehouseId = locationId("WH");
        ProductFixture product = createProductFixture("SHPAPP", "300.00", "100.00");
        addOpeningStock(warehouseId, product.variant().getId(), 5);
        Cookie staff =
                createAndSignIn(
                        "shipping.app", AccountType.STAFF, "ONLINE_ORDER_STAFF", warehouseId, null);

        BookedParcel parcel =
                bookOrder(staff, product.variant().getSku(), "01712345678", "Dhaka", 1);
        UUID lineId =
                orderLineRepository
                        .findByOrderIdOrderByLineIndexAsc(parcel.orderId())
                        .getFirst()
                        .getId();
        trackingService.applyStatus(
                parcel.shipmentId(),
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
        trackingService.applyStatus(
                parcel.shipmentId(),
                ShipmentStatus.DELIVERY_FAILED,
                "Failed",
                ShipmentEvent.Source.SIMULATOR,
                demoOwner().getId(),
                "owner",
                Instant.now(),
                null,
                null,
                null,
                null,
                null);
        mockMvc.perform(
                        post("/api/v1/shipments/" + parcel.shipmentId() + "/receive-return")
                                .cookie(staff)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"lines\":[{\"orderLineId\":\""
                                                + lineId
                                                + "\",\"quantity\":1}]}"))
                .andExpect(status().isOk());

        // Also test closure table trigger with a second parcel
        BookedParcel shortParcel =
                bookOrder(staff, product.variant().getSku(), "01712345678", "Dhaka", 1);
        trackingService.applyStatus(
                shortParcel.shipmentId(),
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
        trackingService.applyStatus(
                shortParcel.shipmentId(),
                ShipmentStatus.DELIVERY_FAILED,
                "Failed",
                ShipmentEvent.Source.SIMULATOR,
                demoOwner().getId(),
                "owner",
                Instant.now(),
                null,
                null,
                null,
                null,
                null);
        mockMvc.perform(
                        post("/api/v1/shipments/"
                                        + shortParcel.shipmentId()
                                        + "/close-return-short")
                                .cookie(staff)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"note\":\"Missing\"}"))
                .andExpect(status().isOk());

        assertThrows(
                DataAccessException.class,
                () ->
                        jdbcTemplate.update(
                                "UPDATE shipments SET note = 'tamper' WHERE id = ?",
                                parcel.shipmentId()));
        assertThrows(
                DataAccessException.class,
                () ->
                        jdbcTemplate.update(
                                "DELETE FROM shipments WHERE id = ?", parcel.shipmentId()));

        assertThrows(
                DataAccessException.class,
                () ->
                        jdbcTemplate.update(
                                "UPDATE shipment_events SET note = 'tamper' WHERE shipment_id = ?",
                                parcel.shipmentId()));
        assertThrows(
                DataAccessException.class,
                () ->
                        jdbcTemplate.update(
                                "DELETE FROM shipment_events WHERE shipment_id = ?",
                                parcel.shipmentId()));

        assertThrows(
                DataAccessException.class,
                () ->
                        jdbcTemplate.update(
                                "UPDATE shipment_return_receipts SET quantity = 99 WHERE shipment_id = ?",
                                parcel.shipmentId()));
        assertThrows(
                DataAccessException.class,
                () ->
                        jdbcTemplate.update(
                                "DELETE FROM shipment_return_receipts WHERE shipment_id = ?",
                                parcel.shipmentId()));

        assertThrows(
                DataAccessException.class,
                () ->
                        jdbcTemplate.update(
                                "UPDATE shipment_return_closures SET note = 'tamper' WHERE shipment_id = ?",
                                shortParcel.shipmentId()));
        assertThrows(
                DataAccessException.class,
                () ->
                        jdbcTemplate.update(
                                "DELETE FROM shipment_return_closures WHERE shipment_id = ?",
                                shortParcel.shipmentId()));

        // Verify repositories declare no update or delete methods
        for (Class<?> repo :
                List.of(
                        ShipmentRepository.class,
                        ShipmentEventRepository.class,
                        ShipmentReturnReceiptRepository.class,
                        ShipmentReturnClosureRepository.class,
                        ShipmentPartialReturnRepository.class)) {
            for (Method m : repo.getDeclaredMethods()) {
                String name = m.getName().toLowerCase();
                assertFalse(
                        name.startsWith("update") || name.startsWith("delete"),
                        "Append-only repo " + repo.getSimpleName() + " declares " + m.getName());
            }
        }
    }

    @Test
    @DisplayName(
            "invariants: warehouse_reserved == sum(CONFIRMED+READY_TO_SHIP), reserved <= on_hand, sum(movement_deltas) == on_hand, in_inspection == received - resolved, codSettledGross <= codCollected <= codExpected")
    void invariantsHoldAfterMixedShipDeliverRefuseReturnPartialAndCancel() throws Exception {
        UUID warehouseId = locationId("WH");
        ProductFixture product = createProductFixture("SHPINV", "500.00", "200.00");
        addOpeningStock(warehouseId, product.variant().getId(), 20);

        Cookie staff =
                createAndSignIn(
                        "shipping.inv", AccountType.STAFF, "ONLINE_ORDER_STAFF", warehouseId, null);
        Cookie owner = demoLogin("owner");

        // Order A (qty 2): CONFIRMED (reserved +2)
        UUID orderA =
                createConfirmedOrder(staff, product.variant().getSku(), "01715000001", "Dhaka", 2);

        // Order B (qty 3): READY_TO_SHIP (reserved +3)
        UUID orderB =
                createConfirmedOrder(staff, product.variant().getSku(), "01715000002", "Dhaka", 3);
        mockMvc.perform(
                        post("/api/v1/orders/" + orderB + "/ready")
                                .cookie(staff)
                                .with(CsrfTestSupport.csrf()))
                .andExpect(status().isOk());

        // Order C (qty 4): SHIPPED -> DELIVERED (on_hand -4, COD 2000 collected + settled 1500)
        BookedParcel orderC =
                bookOrder(staff, product.variant().getSku(), "01715000003", "Dhaka", 4);
        trackingService.applyStatus(
                orderC.shipmentId(),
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
        trackingService.applyStatus(
                orderC.shipmentId(),
                ShipmentStatus.DELIVERED,
                "Delivered",
                ShipmentEvent.Source.SIMULATOR,
                demoOwner().getId(),
                "owner",
                Instant.now(),
                new BigDecimal("2000.00"),
                null,
                null,
                null,
                null);
        mockMvc.perform(
                        post("/api/v1/cod/settlements")
                                .cookie(owner)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {
                                          "courier":"PATHAO",
                                          "reference":"INVSTL%s",
                                          "receiveMethod":"BANK",
                                          "amountReceived":1900.00,
                                          "lines":[{"orderId":"%s","codCollectedAmount":2000.00,"fee":100.00}]
                                        }
                                        """
                                                .formatted(
                                                        shortId().toUpperCase(), orderC.orderId())))
                .andExpect(status().isCreated());

        // Order D (qty 3): SHIPPED -> REFUSED -> receive 2 -> close short -> restock 1, write off 1
        BookedParcel orderD =
                bookOrder(staff, product.variant().getSku(), "01715000004", "Dhaka", 3);
        UUID lineD =
                orderLineRepository
                        .findByOrderIdOrderByLineIndexAsc(orderD.orderId())
                        .getFirst()
                        .getId();
        trackingService.applyStatus(
                orderD.shipmentId(),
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
        trackingService.applyStatus(
                orderD.shipmentId(),
                ShipmentStatus.DELIVERY_FAILED,
                "Failed",
                ShipmentEvent.Source.SIMULATOR,
                demoOwner().getId(),
                "owner",
                Instant.now(),
                null,
                null,
                null,
                null,
                null);
        mockMvc.perform(
                        post("/api/v1/shipments/" + orderD.shipmentId() + "/receive-return")
                                .cookie(staff)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"lines\":[{\"orderLineId\":\""
                                                + lineD
                                                + "\",\"quantity\":2}]}"))
                .andExpect(status().isOk());
        mockMvc.perform(
                        post("/api/v1/shipments/" + orderD.shipmentId() + "/close-return-short")
                                .cookie(staff)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"note\":\"1 unit lost\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(
                        post("/api/v1/inventory/inspections/resolve")
                                .cookie(owner)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {
                                          "locationId":"%s",
                                          "variantId":"%s",
                                          "quantity":1,
                                          "outcome":"RESTOCK",
                                          "note":"Good"
                                        }
                                        """
                                                .formatted(warehouseId, product.variant().getId())))
                .andExpect(status().isOk());
        // Leave 1 unit in inspection to verify in_inspection == received(2) - resolved(1) == 1

        // Order E (qty 2): CONFIRMED -> READY_TO_SHIP -> CANCELLED (reservation released)
        UUID orderE =
                createConfirmedOrder(staff, product.variant().getSku(), "01715000005", "Dhaka", 2);
        mockMvc.perform(
                        post("/api/v1/orders/" + orderE + "/ready")
                                .cookie(staff)
                                .with(CsrfTestSupport.csrf()))
                .andExpect(status().isOk());
        mockMvc.perform(
                        post("/api/v1/orders/" + orderE + "/cancel")
                                .cookie(staff)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"reason\":\"CUSTOMER_REQUESTED\"}"))
                .andExpect(status().isOk());

        // Check all 5 invariants for this variant & orders
        StockBalance balance = inventoryService.balanceOf(warehouseId, product.variant().getId());
        // Expected: onHand = 20 - 4(C) - 3(D) + 1(restock) = 14
        // Expected: reserved = 2(A) + 3(B) = 5
        // Expected: inInspection = 2(received) - 1(resolved) = 1
        assertEquals(14, balance.getOnHand());
        assertEquals(5, balance.getReserved());
        assertEquals(1, balance.getInInspection());
        assertTrue(balance.getReserved() <= balance.getOnHand());

        int expectedReserved =
                jdbcTemplate.queryForObject(
                        """
                        SELECT COALESCE(SUM(ol.quantity), 0)
                        FROM order_lines ol
                        JOIN orders o ON o.id = ol.order_id
                        WHERE o.location_id = ? AND ol.variant_id = ?
                          AND o.status IN ('CONFIRMED', 'READY_TO_SHIP')
                        """,
                        Integer.class,
                        warehouseId,
                        product.variant().getId());
        assertEquals(expectedReserved, balance.getReserved());

        long movementSum = stockMovementRepository.sumDelta(warehouseId, product.variant().getId());
        assertEquals(balance.getOnHand(), movementSum);

        for (UUID oid : List.of(orderA, orderB, orderC.orderId(), orderD.orderId(), orderE)) {
            Order o = orderRepository.findById(oid).orElseThrow();
            OrderPaymentPosition pos = paymentPositionService.computePosition(o);
            assertTrue(
                    pos.codSettledGross().compareTo(pos.codCollected()) <= 0,
                    "codSettledGross <= codCollected violated for " + oid);
            assertTrue(
                    pos.codCollected().compareTo(pos.codExpected()) <= 0,
                    "codCollected <= codExpected violated for " + oid);
        }
        assertEquals(Set.of(OrderStatus.CONFIRMED, OrderStatus.READY_TO_SHIP).size(), 2);
    }

    private void assertNoCostOrSecret(String body, String label) throws Exception {
        for (String secret : CONFIGURED_SECRETS) {
            assertFalse(body.contains(secret), "Secret leaked in " + label);
        }
        com.fasterxml.jackson.databind.JsonNode legacyNode = MAPPER.readTree(body);
        assertNoForbiddenCostKeys(legacyNode, label);
    }

    private Cookie createViewOnlyWarehouseUser(UUID warehouseId) throws Exception {
        String username = "shipping.fview." + shortId();
        String rawPassword = "Pass#1234";
        Instant now = Instant.now();
        AppUser user =
                new AppUser(
                        UUID.randomUUID(),
                        username,
                        null,
                        "Viewer " + username,
                        passwordEncoder.encode(rawPassword),
                        AccountType.STAFF,
                        now);
        userRepository.saveAndFlush(user);
        assignmentRepository.saveAndFlush(
                new LocationAssignment(
                        UUID.randomUUID(),
                        user.getId(),
                        warehouseId,
                        AssignmentType.STAFF,
                        null,
                        now));
        PermissionTemplate template = templateRepository.findByCode("CASHIER").orElseThrow();
        userTemplateRepository.saveAndFlush(
                new UserTemplateAssignment(user.getId(), template.getId(), null, now));
        overrideRepository.saveAndFlush(
                new UserPermissionOverride(
                        UUID.randomUUID(),
                        user.getId(),
                        Permission.SHIPMENT_VIEW.name(),
                        PermissionResolver.OverrideEffect.ALLOW,
                        warehouseId,
                        null,
                        now));
        return login(username, rawPassword);
    }

    private Cookie login(String username, String password) throws Exception {
        String val =
                mockMvc.perform(
                                post("/api/v1/auth/login")
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                "{\"identifier\":\""
                                                        + username
                                                        + "\",\"password\":\""
                                                        + password
                                                        + "\"}"))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getCookie("MERQO_SESSION")
                        .getValue();
        return new Cookie("MERQO_SESSION", val);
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

    private UUID createConfirmedOrder(
            Cookie staff, String sku, String phone, String address, int qty) throws Exception {
        String body =
                mockMvc.perform(
                                post("/api/v1/orders/manual")
                                        .cookie(staff)
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                                {
                                                  "customerName":"Hardening Customer",
                                                  "phone":"%s",
                                                  "address":"%s",
                                                  "lines":[{"sku":"%s","quantity":%d}],
                                                  "shippingFee":"0.00",
                                                  "discountTotal":"0.00",
                                                  "paymentMode":"COD",
                                                  "confirmNow":true
                                                }
                                                """
                                                        .formatted(phone, address, sku, qty)))
                        .andExpect(status().isCreated())
                        .andReturn()
                        .getResponse()
                        .getContentAsString(StandardCharsets.UTF_8);
        return UUID.fromString(json.readTree(body).get("id").asString());
    }

    private BookedParcel bookOrder(Cookie staff, String sku, String phone, String address, int qty)
            throws Exception {
        UUID orderId = createConfirmedOrder(staff, sku, phone, address, qty);
        mockMvc.perform(
                        post("/api/v1/orders/" + orderId + "/ready")
                                .cookie(staff)
                                .with(CsrfTestSupport.csrf()))
                .andExpect(status().isOk());
        String resp =
                mockMvc.perform(
                                post("/api/v1/orders/" + orderId + "/shipments")
                                        .cookie(staff)
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                                {
                                                  "courier":"PATHAO",
                                                  "recipientName":"Hardening Customer",
                                                  "recipientPhone":"%s",
                                                  "recipientAddress":"%s",
                                                  "cityId":"1",
                                                  "zoneId":"298",
                                                  "weightKg":0.5,
                                                  "idempotencyKey":"hard-%s"
                                                }
                                                """
                                                        .formatted(phone, address, shortId())))
                        .andExpect(status().isCreated())
                        .andReturn()
                        .getResponse()
                        .getContentAsString(StandardCharsets.UTF_8);
        return new BookedParcel(
                orderId, UUID.fromString(json.readTree(resp).get("shipmentId").asString()));
    }

    private record BookedParcel(UUID orderId, UUID shipmentId) {}
}
