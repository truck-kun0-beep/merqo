package com.merqo.demo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.util.EnumSet;
import java.util.Set;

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
import com.merqo.common.web.CsrfTestSupport;
import com.merqo.orders.Order;
import com.merqo.orders.OrderRepository;
import com.merqo.orders.domain.OrderStatus;
import com.merqo.pos.PosIntegrationSupport;
import com.merqo.shipping.domain.Courier;
import com.merqo.shipping.domain.ShipmentStatus;
import com.merqo.shipping.persistence.Shipment;
import com.merqo.shipping.persistence.ShipmentEvent;
import com.merqo.shipping.persistence.ShipmentEventRepository;
import com.merqo.shipping.persistence.ShipmentRepository;

/**
 * Verifies {@link DemoShipmentsContributor} idempotency, coverage across both couriers and every
 * shipping state, and {@code POST /api/v1/demo/simulate-courier-status}.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class DemoShipmentsIntegrationTest extends PosIntegrationSupport {

    @Autowired private DemoShipmentsContributor contributor;
    @Autowired private OrderRepository orderRepository;
    @Autowired private ShipmentRepository shipmentRepository;
    @Autowired private ShipmentEventRepository eventRepository;
    @Autowired private ObjectMapper json;

    @Test
    @DisplayName(
            "demo shipments contributor seeds ready orders, 13 shipments across Pathao and"
                    + " Steadfast, and is idempotent")
    void seedsAllShippingStatesIdempotently() throws Exception {
        for (int i = 1; i <= 15; i++) {
            String key = String.format("demo-shp-ord-%02d", i);
            Order order = orderRepository.findByDemoKey(key).orElse(null);
            assertNotNull(order, "Missing demo shipping order: " + key);
        }

        assertEquals(
                OrderStatus.READY_TO_SHIP,
                orderRepository.findByDemoKey("demo-shp-ord-01").orElseThrow().getStatus());
        assertEquals(
                OrderStatus.READY_TO_SHIP,
                orderRepository.findByDemoKey("demo-shp-ord-02").orElseThrow().getStatus());
        assertEquals(
                OrderStatus.READY_TO_SHIP,
                orderRepository.findByDemoKey("demo-shp-ord-03").orElseThrow().getStatus());

        Set<Courier> couriers = EnumSet.noneOf(Courier.class);
        Set<ShipmentStatus> latestStatuses = EnumSet.noneOf(ShipmentStatus.class);
        int demoShipmentCount = 0;
        for (int i = 4; i <= 15; i++) {
            Order order =
                    orderRepository
                            .findByDemoKey(String.format("demo-shp-ord-%02d", i))
                            .orElseThrow();
            for (Shipment s : shipmentRepository.findByOrderIdOrderByBookedAtDesc(order.getId())) {
                demoShipmentCount++;
                couriers.add(s.getCourier());
                ShipmentEvent latest =
                        eventRepository.findByShipmentIdOrderByRecordedAtAsc(s.getId()).getLast();
                latestStatuses.add(latest.getStatus());
            }
        }
        assertEquals(13, demoShipmentCount);
        assertTrue(couriers.contains(Courier.PATHAO));
        assertTrue(couriers.contains(Courier.STEADFAST));
        assertTrue(latestStatuses.contains(ShipmentStatus.BOOKED));
        assertTrue(latestStatuses.contains(ShipmentStatus.IN_TRANSIT));
        assertTrue(latestStatuses.contains(ShipmentStatus.OUT_FOR_DELIVERY));
        assertTrue(latestStatuses.contains(ShipmentStatus.DELIVERED));
        assertTrue(latestStatuses.contains(ShipmentStatus.PARTIAL_DELIVERED));
        assertTrue(latestStatuses.contains(ShipmentStatus.RETURNING));
        assertTrue(latestStatuses.contains(ShipmentStatus.RETURNED_TO_SENDER));
        assertTrue(latestStatuses.contains(ShipmentStatus.CANCELLED));
        assertTrue(latestStatuses.contains(ShipmentStatus.UNKNOWN));

        // Idempotent re-run creates zero additional rows
        long ordersBefore = orderRepository.count();
        long shipmentsBefore = shipmentRepository.count();
        contributor.seed();
        assertEquals(ordersBefore, orderRepository.count());
        assertEquals(shipmentsBefore, shipmentRepository.count());

        Cookie owner = signIn("owner");
        mockMvc.perform(get("/api/v1/auth/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.courierMode").value("mock"));

        // Exceptions feed sees stale, unknown, and partial delivery demo rows
        String exceptionsBody =
                mockMvc.perform(get("/api/v1/shipping/exceptions").cookie(owner))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString(StandardCharsets.UTF_8);
        JsonNode exNode = json.readTree(exceptionsBody);
        assertTrue(exNode.get("staleShipments").size() >= 1);
        assertTrue(exNode.get("unknownStatusShipments").size() >= 1);
        assertTrue(exNode.get("needsReviewShipments").size() >= 1);
        assertTrue(exNode.get("awaitingReturnReceipts").size() >= 1);

        // Delivery-refused demo order 13 has refund-due entry
        mockMvc.perform(get("/api/v1/refunds/due").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(
                        jsonPath("$.length()")
                                .value(org.hamcrest.Matchers.greaterThanOrEqualTo(1)));
    }

    @Test
    @DisplayName(
            "owner can simulate mock courier status in demo mode; staff receives 403; refresh picks"
                    + " it up")
    void ownerCanSimulateCourierStatusAndRefreshPicksItUp() throws Exception {
        Cookie owner = signIn("owner");
        Cookie staff =
                createAndSignIn(
                        "demo.sim.staff",
                        AccountType.STAFF,
                        "ONLINE_ORDER_STAFF",
                        locationId("WH"),
                        null);
        ProductFixture item = createProductFixture("SIMSHP", "450.00", "200.00");
        addOpeningStock(locationId("WH"), item.variant().getId(), 5);

        String orderResp =
                mockMvc.perform(
                                post("/api/v1/orders/manual")
                                        .cookie(staff)
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                                {
                                                  "customerName":"Simulator Parcel Buyer",
                                                  "phone":"01733112233",
                                                  "address":"Banani Road 11, Dhaka",
                                                  "district":"Dhaka",
                                                  "lines":[{"sku":"%s","quantity":1}],
                                                  "deliveryFee":60.00,
                                                  "paymentMode":"COD",
                                                  "confirmNow":true
                                                }
                                                """
                                                        .formatted(item.variant().getSku())))
                        .andExpect(status().isCreated())
                        .andReturn()
                        .getResponse()
                        .getContentAsString(StandardCharsets.UTF_8);
        String orderId = json.readTree(orderResp).get("id").asString();

        mockMvc.perform(
                        post("/api/v1/orders/" + orderId + "/ready")
                                .cookie(staff)
                                .with(CsrfTestSupport.csrf()))
                .andExpect(status().isOk());

        String bookResp =
                mockMvc.perform(
                                post("/api/v1/orders/" + orderId + "/shipments")
                                        .cookie(staff)
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                                {
                                                  "courier":"STEADFAST",
                                                  "recipientName":"Simulator Parcel Buyer",
                                                  "recipientPhone":"01733112233",
                                                  "recipientAddress":"Banani Road 11, Dhaka",
                                                  "idempotencyKey":"sim-stat-%s"
                                                }
                                                """
                                                        .formatted(shortId())))
                        .andExpect(status().isCreated())
                        .andReturn()
                        .getResponse()
                        .getContentAsString(StandardCharsets.UTF_8);
        JsonNode booked = json.readTree(bookResp);
        String shipmentId = booked.get("shipmentId").asString();
        String consignmentId = booked.get("consignmentId").asString();

        mockMvc.perform(
                        post("/api/v1/demo/simulate-courier-status")
                                .cookie(staff)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"consignmentId":"%s","rawStatus":"Picked"}
                                        """
                                                .formatted(consignmentId)))
                .andExpect(status().isForbidden());

        mockMvc.perform(
                        post("/api/v1/demo/simulate-courier-status")
                                .cookie(owner)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"consignmentId":"%s","advanceNext":true}
                                        """
                                                .formatted(consignmentId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rawStatus").value("Assigned"))
                .andExpect(jsonPath("$.mappedStatus").value("PICKUP_PENDING"));

        mockMvc.perform(
                        post("/api/v1/demo/simulate-courier-status")
                                .cookie(owner)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"consignmentId":"%s","advanceNext":true}
                                        """
                                                .formatted(consignmentId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rawStatus").value("Picked"))
                .andExpect(jsonPath("$.mappedStatus").value("PICKED_UP"));

        mockMvc.perform(
                        post("/api/v1/shipments/" + shipmentId + "/refresh")
                                .cookie(owner)
                                .with(CsrfTestSupport.csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PICKED_UP"));
    }
}
