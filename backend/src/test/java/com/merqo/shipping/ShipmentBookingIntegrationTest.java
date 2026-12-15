package com.merqo.shipping;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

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
import com.merqo.access.AssignmentType;
import com.merqo.access.LocationAssignment;
import com.merqo.access.Permission;
import com.merqo.access.PermissionResolver;
import com.merqo.access.PermissionTemplate;
import com.merqo.access.UserPermissionOverride;
import com.merqo.audit.AuditAction;
import com.merqo.audit.AuditLog;
import com.merqo.audit.AuditLogRepository;
import com.merqo.common.error.ErrorCodes;
import com.merqo.common.web.CsrfTestSupport;
import com.merqo.pos.PosIntegrationSupport;
import com.merqo.shipping.domain.ShipmentStatus;
import com.merqo.shipping.persistence.ShipmentEvent;
import com.merqo.shipping.persistence.ShipmentEventRepository;
import com.merqo.user.AppUser;
import com.merqo.user.UserTemplateAssignment;

/**
 * Real-PostgreSQL coverage of Slice C staff shipping workflows: readiness, prefill, Pathao mock
 * booking, idempotency, guards, manual consignment entry, shipment cancellation, order detail
 * shipping summary, audit rows, and scope/permission enforcement.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ShipmentBookingIntegrationTest extends PosIntegrationSupport {

    @Autowired private ObjectMapper json;
    @Autowired private AuditLogRepository auditLogRepository;
    @Autowired private ShipmentEventRepository shipmentEventRepository;

    @Test
    @DisplayName(
            "ready then Pathao mock booking is idempotent, keeps server COD, updates order detail, and records audit")
    void readyThenPathaoMockBookingIsIdempotentAndKeepsServerCod() throws Exception {
        UUID warehouseId = locationId("WH");
        ProductFixture product = createProductFixture("SHPBOOK", "500.00", "200.00");
        addOpeningStock(warehouseId, product.variant().getId(), 10);

        Cookie staff =
                createAndSignIn(
                        "shipping.book",
                        AccountType.STAFF,
                        "ONLINE_ORDER_STAFF",
                        warehouseId,
                        null);
        UUID orderId = createManualOrder(staff, product.variant().getSku(), "COD", "0.00");

        mockMvc.perform(
                        post("/api/v1/orders/" + orderId + "/confirm")
                                .cookie(staff)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONFIRMED"));

        mockMvc.perform(
                        post("/api/v1/orders/" + orderId + "/ready")
                                .cookie(staff)
                                .with(CsrfTestSupport.csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").value("READY_TO_SHIP"));

        mockMvc.perform(
                        get("/api/v1/orders/" + orderId + "/shipping/prefill")
                                .param("courier", "PATHAO")
                                .cookie(staff))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.codAmount").value(500.00))
                .andExpect(jsonPath("$.codAmountIsServerSet").value(true))
                .andExpect(jsonPath("$.paymentReady").value(true))
                .andExpect(jsonPath("$.cities").isArray())
                .andExpect(jsonPath("$.cities[0].name").value("Dhaka"));

        String booking =
                """
                {
                  "courier":"PATHAO",
                  "recipientName":"Shipping Customer",
                  "recipientPhone":"01712345678",
                  "recipientAddress":"Dhanmondi 27, Dhaka",
                  "cityId":"1",
                  "zoneId":"298",
                  "itemSummary":"Tampered client item",
                  "weightKg":0.5,
                  "note":"Leave at reception",
                  "idempotencyKey":"ship-book-%s",
                  "codAmount":1.00
                }
                """
                        .formatted(shortId());
        String first =
                mockMvc.perform(
                                post("/api/v1/orders/" + orderId + "/shipments")
                                        .cookie(staff)
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(booking))
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.courier").value("PATHAO"))
                        .andExpect(jsonPath("$.status").value("BOOKED"))
                        .andExpect(jsonPath("$.codAmount").value(500.00))
                        .andReturn()
                        .getResponse()
                        .getContentAsString(StandardCharsets.UTF_8);
        JsonNode firstNode = json.readTree(first);
        String shipmentId = firstNode.get("shipmentId").asString();
        assertNotNull(shipmentId);

        String second =
                mockMvc.perform(
                                post("/api/v1/orders/" + orderId + "/shipments")
                                        .cookie(staff)
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(booking))
                        .andExpect(status().isCreated())
                        .andReturn()
                        .getResponse()
                        .getContentAsString(StandardCharsets.UTF_8);
        assertEquals(shipmentId, json.readTree(second).get("shipmentId").asString());

        // Order detail carries activeShipment and shipmentPosition
        mockMvc.perform(get("/api/v1/orders/" + orderId).cookie(staff))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("READY_TO_SHIP"))
                .andExpect(jsonPath("$.activeShipment.shipmentId").value(shipmentId))
                .andExpect(jsonPath("$.shipmentPosition.hasActiveShipment").value(true))
                .andExpect(jsonPath("$.shipmentPosition.shipmentCount").value(1))
                .andExpect(jsonPath("$.shipmentPosition.latestAttemptState").value("SUCCEEDED"));

        mockMvc.perform(get("/api/v1/orders/" + orderId + "/shipments").cookie(staff))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].shipmentId").value(shipmentId));

        List<AuditLog> orderAudits =
                auditLogRepository.findByEntityTypeAndEntityIdOrderByOccurredAtAsc(
                        "order", orderId.toString());
        assertTrue(
                orderAudits.stream()
                        .anyMatch(
                                a -> AuditAction.ORDER_MARKED_READY.name().equals(a.getAction())));
        List<AuditLog> shipmentAudits =
                auditLogRepository.findByEntityTypeAndEntityIdOrderByOccurredAtAsc(
                        "shipment", shipmentId);
        assertTrue(
                shipmentAudits.stream()
                        .anyMatch(a -> AuditAction.SHIPMENT_BOOKED.name().equals(a.getAction())));
    }

    @Test
    @DisplayName(
            "guards enforce verified payment, valid phone, location ids, configured courier, duplicate booking, and cancel flow")
    void guardsBlockUnreadyPaymentInvalidPhoneDuplicateBookingAndActiveCancel() throws Exception {
        UUID warehouseId = locationId("WH");
        ProductFixture product = createProductFixture("SHPGRD", "800.00", "300.00");
        addOpeningStock(warehouseId, product.variant().getId(), 10);

        Cookie staff =
                createAndSignIn(
                        "shipping.guard",
                        AccountType.STAFF,
                        "ONLINE_ORDER_STAFF",
                        warehouseId,
                        null);
        Cookie verifier =
                createAndSignIn(
                        "shipping.verifier",
                        AccountType.STAFF,
                        "ONLINE_ORDER_STAFF",
                        warehouseId,
                        null);

        // 1. ADVANCE_COD order without verified payment cannot be marked ready
        UUID advOrderId =
                createManualOrder(staff, product.variant().getSku(), "ADVANCE_COD", "200.00");
        mockMvc.perform(
                        post("/api/v1/orders/" + advOrderId + "/confirm")
                                .cookie(staff)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{}"))
                .andExpect(status().isOk());

        mockMvc.perform(
                        post("/api/v1/orders/" + advOrderId + "/ready")
                                .cookie(staff)
                                .with(CsrfTestSupport.csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value(ErrorCodes.PAYMENT_NOT_READY));

        // Record and verify advance -> now ready succeeds
        String payResp =
                mockMvc.perform(
                                post("/api/v1/orders/" + advOrderId + "/payments")
                                        .cookie(staff)
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                                {
                                                  "method":"BKASH",
                                                  "amount":200.00,
                                                  "reference":"TRX%s"
                                                }
                                                """
                                                        .formatted(shortId().toUpperCase())))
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
                                          "confirmedAmount":200.00,
                                          "evidence":"Checked bKash merchant statement"
                                        }
                                        """))
                .andExpect(status().isOk());

        mockMvc.perform(
                        post("/api/v1/orders/" + advOrderId + "/ready")
                                .cookie(staff)
                                .with(CsrfTestSupport.csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").value("READY_TO_SHIP"));

        // 2. Invalid phone blocks ready
        UUID badPhoneOrderId = createManualOrder(staff, product.variant().getSku(), "COD", "0.00");
        mockMvc.perform(
                        post("/api/v1/orders/" + badPhoneOrderId + "/confirm")
                                .cookie(staff)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{}"))
                .andExpect(status().isOk());
        jdbcTemplate.update(
                "UPDATE orders SET phone_normalized = NULL WHERE id = ?", badPhoneOrderId);
        mockMvc.perform(
                        post("/api/v1/orders/" + badPhoneOrderId + "/ready")
                                .cookie(staff)
                                .with(CsrfTestSupport.csrf()))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errorCode").value(ErrorCodes.INVALID_PHONE));

        // 3. Pathao without location ids refused; Steadfast in mock mode books without location ids
        mockMvc.perform(
                        post("/api/v1/orders/" + advOrderId + "/shipments")
                                .cookie(staff)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {
                                          "courier":"PATHAO",
                                          "recipientName":"Shipping Customer",
                                          "recipientPhone":"01712345678",
                                          "recipientAddress":"Dhanmondi 27, Dhaka",
                                          "idempotencyKey":"no-loc-%s"
                                        }
                                        """
                                                .formatted(shortId())))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errorCode").value(ErrorCodes.COURIER_LOCATION_REQUIRED));

        UUID sfOrderId = createManualOrder(staff, product.variant().getSku(), "COD", "0.00");
        mockMvc.perform(
                        post("/api/v1/orders/" + sfOrderId + "/confirm")
                                .cookie(staff)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{}"))
                .andExpect(status().isOk());
        mockMvc.perform(
                        post("/api/v1/orders/" + sfOrderId + "/ready")
                                .cookie(staff)
                                .with(CsrfTestSupport.csrf()))
                .andExpect(status().isOk());
        mockMvc.perform(
                        post("/api/v1/orders/" + sfOrderId + "/shipments")
                                .cookie(staff)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {
                                          "courier":"STEADFAST",
                                          "recipientName":"Shipping Customer",
                                          "recipientPhone":"01712345678",
                                          "recipientAddress":"Dhanmondi 27, Dhaka",
                                          "idempotencyKey":"sf-ok-%s"
                                        }
                                        """
                                                .formatted(shortId())))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.courier").value("STEADFAST"))
                .andExpect(jsonPath("$.status").value("BOOKED"));

        // 4. Book Pathao -> second booking, unmark, and order cancel all blocked while active
        String booked =
                mockMvc.perform(
                                post("/api/v1/orders/" + advOrderId + "/shipments")
                                        .cookie(staff)
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                                {
                                                  "courier":"PATHAO",
                                                  "recipientName":"Shipping Customer",
                                                  "recipientPhone":"01712345678",
                                                  "recipientAddress":"Dhanmondi 27, Dhaka",
                                                  "cityId":"1",
                                                  "zoneId":"298",
                                                  "idempotencyKey":"ok-loc-%s"
                                                }
                                                """
                                                        .formatted(shortId())))
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.codAmount").value(600.00))
                        .andReturn()
                        .getResponse()
                        .getContentAsString(StandardCharsets.UTF_8);
        UUID shipmentId = UUID.fromString(json.readTree(booked).get("shipmentId").asString());

        mockMvc.perform(
                        post("/api/v1/orders/" + advOrderId + "/shipments")
                                .cookie(staff)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {
                                          "courier":"PATHAO",
                                          "recipientName":"Shipping Customer",
                                          "recipientPhone":"01712345678",
                                          "recipientAddress":"Dhanmondi 27, Dhaka",
                                          "cityId":"1",
                                          "zoneId":"298",
                                          "idempotencyKey":"second-%s"
                                        }
                                        """
                                                .formatted(shortId())))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value(ErrorCodes.SHIPMENT_EXISTS));

        mockMvc.perform(
                        post("/api/v1/orders/" + advOrderId + "/unready")
                                .cookie(staff)
                                .with(CsrfTestSupport.csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value(ErrorCodes.SHIPMENT_ACTIVE));

        mockMvc.perform(
                        post("/api/v1/orders/" + advOrderId + "/cancel")
                                .cookie(staff)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"reason\":\"CUSTOMER_REQUESTED\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value(ErrorCodes.SHIPMENT_ACTIVE));

        // 5. Cancel shipment requires cancelledInCourierPanel + note when supportsCancel() is false
        mockMvc.perform(
                        post("/api/v1/shipments/" + shipmentId + "/cancel")
                                .cookie(staff)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"cancelledInCourierPanel\":false,\"note\":\"nope\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value(ErrorCodes.SHIPMENT_NOT_CANCELLABLE));

        mockMvc.perform(
                        post("/api/v1/shipments/" + shipmentId + "/cancel")
                                .cookie(staff)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"cancelledInCourierPanel\":true,\"note\":\"\"}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errorCode").value(ErrorCodes.REASON_REQUIRED));

        mockMvc.perform(
                        post("/api/v1/shipments/" + shipmentId + "/cancel")
                                .cookie(staff)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"cancelledInCourierPanel\":true,\"note\":\"Cancelled in Pathao panel\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.shipment.status").value("CANCELLED"))
                .andExpect(jsonPath("$.cancelledInCourierPanel").value(true));

        // After cancellation, unmarkReady and order cancel are allowed
        mockMvc.perform(
                        post("/api/v1/orders/" + advOrderId + "/unready")
                                .cookie(staff)
                                .with(CsrfTestSupport.csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").value("CONFIRMED"));

        mockMvc.perform(
                        post("/api/v1/orders/" + advOrderId + "/ready")
                                .cookie(staff)
                                .with(CsrfTestSupport.csrf()))
                .andExpect(status().isOk());

        mockMvc.perform(
                        post("/api/v1/orders/" + advOrderId + "/cancel")
                                .cookie(staff)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"reason\":\"CUSTOMER_REQUESTED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.order.status").value("CANCELLED"))
                .andExpect(jsonPath("$.releasedReservation").value(true));

        List<AuditLog> shipmentAudits =
                auditLogRepository.findByEntityTypeAndEntityIdOrderByOccurredAtAsc(
                        "shipment", shipmentId.toString());
        assertTrue(
                shipmentAudits.stream()
                        .anyMatch(
                                a -> AuditAction.SHIPMENT_CANCELLED.name().equals(a.getAction())));
        List<AuditLog> orderAudits =
                auditLogRepository.findByEntityTypeAndEntityIdOrderByOccurredAtAsc(
                        "order", advOrderId.toString());
        assertTrue(
                orderAudits.stream()
                        .anyMatch(
                                a ->
                                        AuditAction.ORDER_UNMARKED_READY
                                                .name()
                                                .equals(a.getAction())));

        // 6. Cannot cancel a shipment once picked up
        UUID pickedOrderId = createManualOrder(staff, product.variant().getSku(), "COD", "0.00");
        mockMvc.perform(
                        post("/api/v1/orders/" + pickedOrderId + "/confirm")
                                .cookie(staff)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{}"))
                .andExpect(status().isOk());
        mockMvc.perform(
                        post("/api/v1/orders/" + pickedOrderId + "/ready")
                                .cookie(staff)
                                .with(CsrfTestSupport.csrf()))
                .andExpect(status().isOk());
        String pickedBooked =
                mockMvc.perform(
                                post("/api/v1/orders/" + pickedOrderId + "/shipments")
                                        .cookie(staff)
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                                {
                                                  "courier":"PATHAO",
                                                  "recipientName":"Shipping Customer",
                                                  "recipientPhone":"01712345678",
                                                  "recipientAddress":"Dhanmondi 27, Dhaka",
                                                  "cityId":"1",
                                                  "zoneId":"298",
                                                  "idempotencyKey":"picked-%s"
                                                }
                                                """
                                                        .formatted(shortId())))
                        .andExpect(status().isCreated())
                        .andReturn()
                        .getResponse()
                        .getContentAsString(StandardCharsets.UTF_8);
        UUID pickedShipmentId =
                UUID.fromString(json.readTree(pickedBooked).get("shipmentId").asString());
        shipmentEventRepository.save(
                new ShipmentEvent(
                        UUID.randomUUID(),
                        pickedShipmentId,
                        ShipmentStatus.PICKED_UP,
                        "Picked",
                        ShipmentEvent.Source.SIMULATOR,
                        demoOwner().getId(),
                        Instant.now().plusSeconds(1),
                        Instant.now().plusSeconds(1),
                        null,
                        null,
                        null,
                        null,
                        false,
                        null));
        mockMvc.perform(
                        post("/api/v1/shipments/" + pickedShipmentId + "/cancel")
                                .cookie(staff)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"cancelledInCourierPanel\":true,\"note\":\"Too late\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value(ErrorCodes.SHIPMENT_NOT_CANCELLABLE));
    }

    @Test
    @DisplayName("manual consignment entry rejects duplicates and enforces scope and permissions")
    void manualConsignmentEntryRejectsDuplicatesAndChecksPermissions() throws Exception {
        UUID warehouseId = locationId("WH");
        UUID dhanmondiId = locationId("DM");
        ProductFixture product = createProductFixture("SHPMAN", "450.00", "180.00");
        addOpeningStock(warehouseId, product.variant().getId(), 10);

        Cookie staff =
                createAndSignIn(
                        "shipping.manual",
                        AccountType.STAFF,
                        "ONLINE_ORDER_STAFF",
                        warehouseId,
                        null);
        Cookie managerDm = demoLogin("manager-dm");
        Cookie cashier =
                createAndSignIn(
                        "shipping.cashier", AccountType.STAFF, "CASHIER", warehouseId, null);
        Cookie viewOnly = createViewOnlyWarehouseUser(warehouseId);

        UUID order1 = createManualOrder(staff, product.variant().getSku(), "COD", "0.00");
        UUID order2 = createManualOrder(staff, product.variant().getSku(), "COD", "0.00");
        for (UUID oid : List.of(order1, order2)) {
            mockMvc.perform(
                            post("/api/v1/orders/" + oid + "/confirm")
                                    .cookie(staff)
                                    .with(CsrfTestSupport.csrf())
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{}"))
                    .andExpect(status().isOk());
            mockMvc.perform(
                            post("/api/v1/orders/" + oid + "/ready")
                                    .cookie(staff)
                                    .with(CsrfTestSupport.csrf()))
                    .andExpect(status().isOk());
        }

        String consignment = "SF-MAN-" + shortId();
        String created =
                mockMvc.perform(
                                post("/api/v1/orders/" + order1 + "/shipments/manual")
                                        .cookie(staff)
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                                {
                                                  "courier":"STEADFAST",
                                                  "consignmentId":"%s",
                                                  "trackingCode":"TRK-MAN-1",
                                                  "deliveryCharge":120.00,
                                                  "note":"Booked via Steadfast portal"
                                                }
                                                """
                                                        .formatted(consignment)))
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.source").value("MANUAL"))
                        .andExpect(jsonPath("$.consignmentId").value(consignment))
                        .andReturn()
                        .getResponse()
                        .getContentAsString(StandardCharsets.UTF_8);
        String shipmentId = json.readTree(created).get("shipmentId").asString();

        // Duplicate (courier, consignmentId) rejected
        mockMvc.perform(
                        post("/api/v1/orders/" + order2 + "/shipments/manual")
                                .cookie(staff)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {
                                          "courier":"STEADFAST",
                                          "consignmentId":"%s"
                                        }
                                        """
                                                .formatted(consignment)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value(ErrorCodes.DUPLICATE_REFERENCE));

        List<AuditLog> manualAudits =
                auditLogRepository.findByEntityTypeAndEntityIdOrderByOccurredAtAsc(
                        "shipment", shipmentId);
        assertTrue(
                manualAudits.stream()
                        .anyMatch(
                                a ->
                                        AuditAction.SHIPMENT_MANUAL_RECORDED
                                                .name()
                                                .equals(a.getAction())));

        // Scope & permissions:
        // Sessionless -> 401
        mockMvc.perform(get("/api/v1/orders/" + order1 + "/shipments"))
                .andExpect(status().isUnauthorized());

        // Dhanmondi manager -> 404 on warehouse orders & shipments
        mockMvc.perform(
                        get("/api/v1/orders/" + order2 + "/shipping/prefill")
                                .param("courier", "PATHAO")
                                .cookie(managerDm))
                .andExpect(status().isNotFound());
        mockMvc.perform(
                        post("/api/v1/orders/" + order2 + "/ready")
                                .cookie(managerDm)
                                .with(CsrfTestSupport.csrf()))
                .andExpect(status().isNotFound());
        mockMvc.perform(
                        post("/api/v1/shipments/" + shipmentId + "/cancel")
                                .cookie(managerDm)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"cancelledInCourierPanel\":true,\"note\":\"x\"}"))
                .andExpect(status().isNotFound());

        // Cashier (no shipping perms at warehouse) -> 403
        mockMvc.perform(get("/api/v1/orders/" + order1 + "/shipments").cookie(cashier))
                .andExpect(status().isForbidden());
        mockMvc.perform(
                        post("/api/v1/orders/" + order2 + "/ready")
                                .cookie(cashier)
                                .with(CsrfTestSupport.csrf()))
                .andExpect(status().isForbidden());

        // View-only user -> 200 on list, 403 on prefill/ready/book/manual/cancel
        mockMvc.perform(get("/api/v1/orders/" + order1 + "/shipments").cookie(viewOnly))
                .andExpect(status().isOk());
        mockMvc.perform(
                        get("/api/v1/orders/" + order2 + "/shipping/prefill")
                                .param("courier", "PATHAO")
                                .cookie(viewOnly))
                .andExpect(status().isForbidden());
        mockMvc.perform(
                        post("/api/v1/orders/" + order2 + "/ready")
                                .cookie(viewOnly)
                                .with(CsrfTestSupport.csrf()))
                .andExpect(status().isForbidden());
        mockMvc.perform(
                        post("/api/v1/orders/" + order2 + "/shipments/manual")
                                .cookie(viewOnly)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"courier\":\"PATHAO\",\"consignmentId\":\"X-1\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(
                        post("/api/v1/shipments/" + shipmentId + "/cancel")
                                .cookie(viewOnly)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"cancelledInCourierPanel\":true,\"note\":\"x\"}"))
                .andExpect(status().isForbidden());
        assertFalse(shipmentId.isBlank());
    }

    private Cookie createViewOnlyWarehouseUser(UUID warehouseId) throws Exception {
        String username = "shipping.viewer." + shortId();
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
        user = userRepository.saveAndFlush(user);
        loginDirectoryService.register(user, user.getBusinessId(), user.getCreatedAt());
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
        String res =
                mockMvc.perform(
                                post("/api/v1/auth/login")
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                "{\"identifier\":\""
                                                        + username
                                                        + "\",\"password\":\""
                                                        + rawPassword
                                                        + "\"}"))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getCookie("MERQO_SESSION")
                        .getValue();
        return new Cookie("MERQO_SESSION", res);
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

    private UUID createManualOrder(
            Cookie staff, String sku, String paymentMode, String advanceAmount) throws Exception {
        String body =
                mockMvc.perform(
                                post("/api/v1/orders/manual")
                                        .cookie(staff)
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                                {
                                                  "customerName":"Shipping Customer",
                                                  "phone":"01712345678",
                                                  "address":"Dhanmondi 27, Dhaka",
                                                  "lines":[{"sku":"%s","quantity":1}],
                                                  "shippingFee":"0.00",
                                                  "discountTotal":"0.00",
                                                  "paymentMode":"%s",
                                                  "advanceAmount":"%s",
                                                  "confirmNow":false
                                                }
                                                """
                                                        .formatted(
                                                                sku, paymentMode, advanceAmount)))
                        .andExpect(status().isCreated())
                        .andReturn()
                        .getResponse()
                        .getContentAsString(StandardCharsets.UTF_8);
        return UUID.fromString(json.readTree(body).get("id").asString());
    }
}
