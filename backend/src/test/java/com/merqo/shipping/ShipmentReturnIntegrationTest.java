package com.merqo.shipping;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
import java.util.concurrent.CopyOnWriteArrayList;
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
import org.springframework.test.web.servlet.MvcResult;

import com.merqo.access.AccountType;
import com.merqo.audit.AuditAction;
import com.merqo.audit.AuditLog;
import com.merqo.audit.AuditLogRepository;
import com.merqo.common.error.ErrorCodes;
import com.merqo.common.web.CsrfTestSupport;
import com.merqo.inventory.StockBalance;
import com.merqo.orders.OrderLineRepository;
import com.merqo.pos.PosIntegrationSupport;
import com.merqo.shipping.domain.ShipmentStatus;
import com.merqo.shipping.persistence.ShipmentEvent;
import com.merqo.shipping.service.ShipmentTrackingService;

/**
 * Real-PostgreSQL integration tests for Slice E: return-to-origin receipts into Phase 3 inspection,
 * short-return closures, partial-delivery return completion, refund-due with DELIVERY_REFUSED,
 * phone-risk badge update, and concurrent receive-return.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ShipmentReturnIntegrationTest extends PosIntegrationSupport {

    @Autowired private ObjectMapper json;
    @Autowired private ShipmentTrackingService trackingService;
    @Autowired private OrderLineRepository orderLineRepository;
    @Autowired private AuditLogRepository auditLogRepository;

    @Test
    @DisplayName(
            "refused parcel receives partial then remaining units into Phase 3 inspection, becomes RETURNED, and resolves inspection")
    void refusedParcelReceiveReturnIntoInspectionAndResolve() throws Exception {
        UUID warehouseId = locationId("WH");
        ProductFixture product = createProductFixture("SHPRTN", "500.00", "200.00");
        addOpeningStock(warehouseId, product.variant().getId(), 10);

        Cookie staff =
                createAndSignIn(
                        "shipping.rtn", AccountType.STAFF, "ONLINE_ORDER_STAFF", warehouseId, null);
        Cookie owner = demoLogin("owner");

        BookedParcel parcel =
                bookAndShipOrder(
                        staff, product.variant().getSku(), "01715551111", "COD", "0.00", 3);
        UUID lineId =
                orderLineRepository
                        .findByOrderIdOrderByLineIndexAsc(parcel.orderId())
                        .getFirst()
                        .getId();

        // Parcel delivery fails -> order REFUSED
        trackingService.applyStatus(
                parcel.shipmentId(),
                ShipmentStatus.DELIVERY_FAILED,
                "Delivery Failed",
                ShipmentEvent.Source.COURIER_POLL,
                null,
                "poller",
                Instant.now(),
                null,
                null,
                null,
                null,
                null);

        mockMvc.perform(get("/api/v1/orders/" + parcel.orderId()).cookie(staff))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REFUSED"))
                .andExpect(jsonPath("$.shipmentPosition.returnPending").value(true));

        // Receive 1 of 3 into inspection -> order stays REFUSED, inInspection = 1, onHand = 7
        mockMvc.perform(
                        post("/api/v1/shipments/" + parcel.shipmentId() + "/receive-return")
                                .cookie(staff)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {
                                          "lines":[{"orderLineId":"%s","quantity":1}],
                                          "note":"First box arrived"
                                        }
                                        """
                                                .formatted(lineId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.complete").value(false))
                .andExpect(jsonPath("$.totalReceived").value(1))
                .andExpect(jsonPath("$.totalRemaining").value(2));

        StockBalance midBalance =
                inventoryService.balanceOf(warehouseId, product.variant().getId());
        assertEquals(7, midBalance.getOnHand());
        assertEquals(1, midBalance.getInInspection());

        mockMvc.perform(get("/api/v1/orders/" + parcel.orderId()).cookie(staff))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REFUSED"));

        // Over-receive 3 when only 2 remain -> 422 RETURN_QUANTITY_EXCEEDED
        mockMvc.perform(
                        post("/api/v1/shipments/" + parcel.shipmentId() + "/receive-return")
                                .cookie(staff)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {
                                          "lines":[{"orderLineId":"%s","quantity":3}]
                                        }
                                        """
                                                .formatted(lineId)))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errorCode").value(ErrorCodes.RETURN_QUANTITY_EXCEEDED));

        // Receive remaining 2 -> complete, order becomes RETURNED
        mockMvc.perform(
                        post("/api/v1/shipments/" + parcel.shipmentId() + "/receive-return")
                                .cookie(staff)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {
                                          "lines":[{"orderLineId":"%s","quantity":2}],
                                          "note":"Rest arrived"
                                        }
                                        """
                                                .formatted(lineId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.complete").value(true))
                .andExpect(jsonPath("$.totalReceived").value(3))
                .andExpect(jsonPath("$.totalRemaining").value(0));

        mockMvc.perform(get("/api/v1/orders/" + parcel.orderId()).cookie(staff))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RETURNED"));

        // Inspection appears in Phase 3 inspection list; resolve restocks 2 and writes off 1
        String inspJson =
                mockMvc.perform(
                                get("/api/v1/inventory/inspections")
                                        .param("locationId", warehouseId.toString())
                                        .cookie(owner))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString(StandardCharsets.UTF_8);
        boolean seen = false;
        for (JsonNode row : json.readTree(inspJson)) {
            if (product.variant().getId().toString().equals(row.get("variantId").asString())) {
                assertEquals(3, row.get("inInspection").asInt());
                seen = true;
            }
        }
        assertTrue(seen);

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
                                          "quantity":2,
                                          "outcome":"RESTOCK",
                                          "note":"Passed inspection"
                                        }
                                        """
                                                .formatted(warehouseId, product.variant().getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.onHand").value(9))
                .andExpect(jsonPath("$.inInspection").value(1));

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
                                          "outcome":"WRITE_OFF",
                                          "note":"Damaged in transit"
                                        }
                                        """
                                                .formatted(warehouseId, product.variant().getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.onHand").value(9))
                .andExpect(jsonPath("$.inInspection").value(0));

        List<AuditLog> orderAudits =
                auditLogRepository.findByEntityTypeAndEntityIdOrderByOccurredAtAsc(
                        "order", parcel.orderId().toString());
        assertTrue(
                orderAudits.stream()
                        .anyMatch(a -> AuditAction.ORDER_RETURNED.name().equals(a.getAction())));
    }

    @Test
    @DisplayName(
            "close short requires note, moves to RETURNED; refund due works for REFUSED with DELIVERY_REFUSED; phone risk counts refusal once")
    void closeShortRefundDueAndPhoneRisk() throws Exception {
        UUID warehouseId = locationId("WH");
        ProductFixture product = createProductFixture("SHPSHRT", "1000.00", "400.00");
        addOpeningStock(warehouseId, product.variant().getId(), 10);

        Cookie staff =
                createAndSignIn(
                        "shipping.short",
                        AccountType.STAFF,
                        "ONLINE_ORDER_STAFF",
                        warehouseId,
                        null);
        Cookie owner = demoLogin("owner");
        String customerPhone = "01819" + (100000 + Math.abs(shortId().hashCode()) % 899999);

        // Advance COD order with verified 300 advance
        BookedParcel parcel =
                bookAndShipOrder(
                        staff,
                        product.variant().getSku(),
                        customerPhone,
                        "ADVANCE_COD",
                        "300.00",
                        2);
        UUID lineId =
                orderLineRepository
                        .findByOrderIdOrderByLineIndexAsc(parcel.orderId())
                        .getFirst()
                        .getId();

        // Before refusal, 1 shipped order for this phone is OK
        mockMvc.perform(
                        get("/api/v1/customers/history")
                                .param("phone", customerPhone)
                                .cookie(staff))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.riskTier").value("OK"));

        // Refuse parcel
        trackingService.applyStatus(
                parcel.shipmentId(),
                ShipmentStatus.RETURNING,
                "Return",
                ShipmentEvent.Source.COURIER_POLL,
                null,
                "poller",
                Instant.now(),
                null,
                null,
                null,
                null,
                null);

        // Phone risk badge updated after 1st refusal (refused=1, still OK below threshold 2)
        mockMvc.perform(
                        get("/api/v1/customers/history")
                                .param("phone", customerPhone)
                                .cookie(staff))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.history.refused").value(1))
                .andExpect(jsonPath("$.riskTier").value("OK"));

        // Refund due appears for REFUSED order with verified advance
        mockMvc.perform(get("/api/v1/orders/" + parcel.orderId()).cookie(staff))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paymentPosition.refundDue").value(true));

        String dueJson =
                mockMvc.perform(get("/api/v1/refunds/due").cookie(staff))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString(StandardCharsets.UTF_8);
        boolean foundDue = false;
        for (JsonNode row : json.readTree(dueJson)) {
            if (parcel.orderId().toString().equals(row.get("orderId").asString())) {
                foundDue = true;
            }
        }
        assertTrue(foundDue);

        // Request refund using DELIVERY_REFUSED reason
        mockMvc.perform(
                        post("/api/v1/orders/" + parcel.orderId() + "/refunds")
                                .cookie(staff)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {
                                          "amount":200.00,
                                          "reason":"DELIVERY_REFUSED",
                                          "note":"Retained 100 courier charge"
                                        }
                                        """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.reason").value("DELIVERY_REFUSED"));

        // Receive 1 of 2, then close short without note -> 422 REASON_REQUIRED
        mockMvc.perform(
                        post("/api/v1/shipments/" + parcel.shipmentId() + "/receive-return")
                                .cookie(staff)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {
                                          "lines":[{"orderLineId":"%s","quantity":1}]
                                        }
                                        """
                                                .formatted(lineId)))
                .andExpect(status().isOk());

        mockMvc.perform(
                        post("/api/v1/shipments/" + parcel.shipmentId() + "/close-return-short")
                                .cookie(staff)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"note\":\"\"}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errorCode").value(ErrorCodes.REASON_REQUIRED));

        mockMvc.perform(
                        post("/api/v1/shipments/" + parcel.shipmentId() + "/close-return-short")
                                .cookie(staff)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"note\":\"1 unit lost by rider\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.closedShort").value(true))
                .andExpect(jsonPath("$.complete").value(true));

        mockMvc.perform(get("/api/v1/orders/" + parcel.orderId()).cookie(staff))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RETURNED"));

        // After REFUSED -> RETURNED, phone history still counts that order once (returned=1,
        // refused=0)
        mockMvc.perform(
                        get("/api/v1/customers/history")
                                .param("phone", customerPhone)
                                .cookie(staff))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.history.refused").value(0))
                .andExpect(jsonPath("$.history.returned").value(1))
                .andExpect(jsonPath("$.riskTier").value("OK"));

        // Second refusal on same phone tips refused+returned to 2 -> badge changes to HIGH
        BookedParcel secondRefusal =
                bookAndShipOrder(
                        staff, product.variant().getSku(), customerPhone, "COD", "0.00", 1);
        trackingService.applyStatus(
                secondRefusal.shipmentId(),
                ShipmentStatus.DELIVERY_FAILED,
                "Delivery Failed",
                ShipmentEvent.Source.COURIER_POLL,
                null,
                "poller",
                Instant.now(),
                null,
                null,
                null,
                null,
                null);
        mockMvc.perform(
                        get("/api/v1/customers/history")
                                .param("phone", customerPhone)
                                .cookie(staff))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.history.refused").value(1))
                .andExpect(jsonPath("$.history.returned").value(1))
                .andExpect(jsonPath("$.riskTier").value("HIGH"));

        List<AuditLog> shipAudits =
                auditLogRepository.findByEntityTypeAndEntityIdOrderByOccurredAtAsc(
                        "shipment", parcel.shipmentId().toString());
        assertTrue(
                shipAudits.stream()
                        .anyMatch(
                                a ->
                                        AuditAction.SHIPMENT_RETURN_CLOSED_SHORT
                                                .name()
                                                .equals(a.getAction())));

        // Partial delivery return receipt keeps DELIVERED status
        BookedParcel partial =
                bookAndShipOrder(
                        staff, product.variant().getSku(), "01719998888", "COD", "0.00", 2);
        UUID partialLineId =
                orderLineRepository
                        .findByOrderIdOrderByLineIndexAsc(partial.orderId())
                        .getFirst()
                        .getId();
        trackingService.applyStatus(
                partial.shipmentId(),
                ShipmentStatus.PARTIAL_DELIVERED,
                "Partial Delivery",
                ShipmentEvent.Source.SIMULATOR,
                demoOwner().getId(),
                "owner",
                Instant.now(),
                new BigDecimal("1000.00"),
                null,
                null,
                null,
                null);
        mockMvc.perform(
                        post("/api/v1/shipments/" + partial.shipmentId() + "/resolve-partial")
                                .cookie(owner)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {
                                          "collectedAmount":1000.00,
                                          "returnedLines":[{"orderLineId":"%s","quantity":1}]
                                        }
                                        """
                                                .formatted(partialLineId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.orderStatus").value("DELIVERED"));

        mockMvc.perform(get("/api/v1/orders/" + partial.orderId()).cookie(staff))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.shipmentPosition.returnPending").value(true));

        mockMvc.perform(
                        post("/api/v1/shipments/" + partial.shipmentId() + "/receive-return")
                                .cookie(staff)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {
                                          "lines":[{"orderLineId":"%s","quantity":1}]
                                        }
                                        """
                                                .formatted(partialLineId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.complete").value(true));

        mockMvc.perform(get("/api/v1/orders/" + partial.orderId()).cookie(staff))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DELIVERED"))
                .andExpect(jsonPath("$.shipmentPosition.returnPending").value(false));
    }

    @Test
    @DisplayName(
            "concurrency: two simultaneous receive-return calls for last unit yield one 200 and one RETURN_QUANTITY_EXCEEDED")
    void concurrentReceiveReturnLastUnit() throws Exception {
        UUID warehouseId = locationId("WH");
        ProductFixture product = createProductFixture("SHPRCONC", "400.00", "150.00");
        addOpeningStock(warehouseId, product.variant().getId(), 5);

        Cookie staff =
                createAndSignIn(
                        "shipping.rconc",
                        AccountType.STAFF,
                        "ONLINE_ORDER_STAFF",
                        warehouseId,
                        null);

        BookedParcel parcel =
                bookAndShipOrder(
                        staff, product.variant().getSku(), "01712223333", "COD", "0.00", 1);
        UUID lineId =
                orderLineRepository
                        .findByOrderIdOrderByLineIndexAsc(parcel.orderId())
                        .getFirst()
                        .getId();

        trackingService.applyStatus(
                parcel.shipmentId(),
                ShipmentStatus.DELIVERY_FAILED,
                "Delivery Failed",
                ShipmentEvent.Source.COURIER_POLL,
                null,
                "poller",
                Instant.now(),
                null,
                null,
                null,
                null,
                null);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch gate = new CountDownLatch(1);
            List<Integer> statuses = new CopyOnWriteArrayList<>();
            String payload =
                    """
                    {
                      "lines":[{"orderLineId":"%s","quantity":1}]
                    }
                    """
                            .formatted(lineId);

            Future<?> r1 =
                    pool.submit(
                            () -> {
                                gate.await();
                                MvcResult res =
                                        mockMvc.perform(
                                                        post("/api/v1/shipments/"
                                                                        + parcel.shipmentId()
                                                                        + "/receive-return")
                                                                .cookie(staff)
                                                                .with(CsrfTestSupport.csrf())
                                                                .contentType(
                                                                        MediaType.APPLICATION_JSON)
                                                                .content(payload))
                                                .andReturn();
                                statuses.add(res.getResponse().getStatus());
                                return null;
                            });
            Future<?> r2 =
                    pool.submit(
                            () -> {
                                gate.await();
                                MvcResult res =
                                        mockMvc.perform(
                                                        post("/api/v1/shipments/"
                                                                        + parcel.shipmentId()
                                                                        + "/receive-return")
                                                                .cookie(staff)
                                                                .with(CsrfTestSupport.csrf())
                                                                .contentType(
                                                                        MediaType.APPLICATION_JSON)
                                                                .content(payload))
                                                .andReturn();
                                statuses.add(res.getResponse().getStatus());
                                return null;
                            });
            gate.countDown();
            r1.get(15, TimeUnit.SECONDS);
            r2.get(15, TimeUnit.SECONDS);

            assertEquals(1, statuses.stream().filter(s -> s == 200).count());
            assertEquals(1, statuses.stream().filter(s -> s == 422 || s == 409).count());
            assertEquals(
                    1,
                    inventoryService
                            .balanceOf(warehouseId, product.variant().getId())
                            .getInInspection());
        } finally {
            pool.shutdownNow();
        }
        assertFalse(parcel.shipmentId().toString().isBlank());
    }

    private BookedParcel bookAndShipOrder(
            Cookie staff,
            String sku,
            String phone,
            String paymentMode,
            String advanceAmount,
            int qty)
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
                                                  "customerName":"Return Customer",
                                                  "phone":"%s",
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
                                                                phone,
                                                                sku,
                                                                qty,
                                                                paymentMode,
                                                                advanceAmount)))
                        .andExpect(status().isCreated())
                        .andReturn()
                        .getResponse()
                        .getContentAsString(StandardCharsets.UTF_8);
        UUID orderId = UUID.fromString(json.readTree(orderBody).get("id").asString());

        if ("ADVANCE_COD".equals(paymentMode) || "FULL_PREPAID".equals(paymentMode)) {
            Cookie verifier = demoLogin("owner");
            String payAmt =
                    "ADVANCE_COD".equals(paymentMode)
                            ? advanceAmount
                            : json.readTree(orderBody).get("total").asString();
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
                                                      "reference":"RTN%s"
                                                    }
                                                    """
                                                            .formatted(
                                                                    payAmt,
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
                                                    .formatted(payAmt)))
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
                                                  "courier":"PATHAO",
                                                  "recipientName":"Return Customer",
                                                  "recipientPhone":"%s",
                                                  "recipientAddress":"Dhanmondi 27, Dhaka",
                                                  "cityId":"1",
                                                  "zoneId":"298",
                                                  "weightKg":0.5,
                                                  "idempotencyKey":"rtn-%s"
                                                }
                                                """
                                                        .formatted(phone, shortId())))
                        .andExpect(status().isCreated())
                        .andReturn()
                        .getResponse()
                        .getContentAsString(StandardCharsets.UTF_8);
        UUID shipmentId = UUID.fromString(json.readTree(shipResp).get("shipmentId").asString());

        trackingService.applyStatus(
                shipmentId,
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
                null);
        return new BookedParcel(orderId, shipmentId);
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

    private record BookedParcel(UUID orderId, UUID shipmentId) {}
}
