package com.merqo.shipping.adapter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.merqo.shipping.config.CourierProperties;
import com.merqo.shipping.domain.BookingRequest;
import com.merqo.shipping.domain.BookingResult;
import com.merqo.shipping.domain.Courier;
import com.merqo.shipping.domain.CourierAuthException;
import com.merqo.shipping.domain.CourierRejectedException;
import com.merqo.shipping.domain.CourierUnavailableException;
import com.merqo.shipping.domain.CredentialCheck;
import com.merqo.shipping.domain.LocationCandidate.LocationKind;
import com.merqo.shipping.domain.LocationOption;
import com.merqo.shipping.domain.ShipmentStatus;
import com.merqo.shipping.domain.TrackingResult;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * Contract tests for {@link SteadfastAdapter} and {@link PathaoAdapter} against an embedded local
 * {@link HttpServer} implementing the exact documented endpoints and schemas of {@code
 * docs/COURIERS.md}.
 */
class LiveCourierAdaptersTest {

    private final ObjectMapper json = new ObjectMapper();

    @Nested
    @DisplayName("Steadfast live adapter")
    class SteadfastContract {

        @Test
        @DisplayName(
                "books, looks up by invoice, tracks official statuses, checks balance, and has no locations")
        void booksTracksLooksUpAndChecksCredentials() throws Exception {
            AtomicReference<String> seenHeaders = new AtomicReference<>();
            AtomicReference<String> seenCreateBody = new AtomicReference<>();
            AtomicReference<String> nextStatus = new AtomicReference<>("partial_delivered");

            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext(
                    "/api/v1/get_balance",
                    ex -> {
                        seenHeaders.set(
                                ex.getRequestHeaders().getFirst("api-key")
                                        + "|"
                                        + ex.getRequestHeaders().getFirst("secret-key"));
                        respond(ex, 200, "{\"status\":200,\"current_balance\":4250}");
                    });
            server.createContext(
                    "/api/v1/create_order",
                    ex -> {
                        seenCreateBody.set(readBody(ex));
                        respond(
                                ex,
                                200,
                                """
                                {
                                  "status": 200,
                                  "message": "Consignment has been created successfully.",
                                  "consignment": {
                                    "consignment_id": 131822154,
                                    "invoice": "ORD-000501",
                                    "tracking_code": "7DB724A65D4",
                                    "status": "in_review",
                                    "cod_amount": 750
                                  }
                                }
                                """);
                    });
            server.createContext(
                    "/api/v1/status_by_cid/131822154",
                    ex ->
                            respond(
                                    ex,
                                    200,
                                    "{\"status\":200,\"delivery_status\":\""
                                            + nextStatus.get()
                                            + "\"}"));
            server.createContext(
                    "/api/v1/trackings_by_invoice/ORD-000501",
                    ex ->
                            respond(
                                    ex,
                                    200,
                                    """
                                    {
                                      "status": 200,
                                      "tracking": [
                                        {
                                          "consignment_id": 131822154,
                                          "tracking_type": 1,
                                          "text": "Consignment created by Sender(API)."
                                        }
                                      ]
                                    }
                                    """));
            server.createContext(
                    "/api/v1/trackings_by_invoice/ORD-NONE",
                    ex -> respond(ex, 200, "{\"status\":200,\"tracking\":[]}"));
            server.start();

            try {
                SteadfastAdapter adapter =
                        new SteadfastAdapter(
                                steadfastProps(baseUrl(server), "sf-key-111", "sf-sec-222"), json);
                assertTrue(adapter.isConfigured());
                assertFalse(adapter.supportsCancel());
                assertTrue(adapter.fetchCities().isEmpty());
                assertTrue(adapter.fetchZones("1").isEmpty());
                assertTrue(adapter.fetchAreas("1").isEmpty());

                CredentialCheck check = adapter.checkCredentials();
                assertTrue(check.configured());
                assertTrue(check.reachable());
                assertEquals("sf-key-111|sf-sec-222", seenHeaders.get());

                BookingResult booked =
                        adapter.createShipment(
                                new BookingRequest(
                                        Courier.STEADFAST,
                                        "ORD-000501",
                                        "Nadia Karim",
                                        "01711223344",
                                        "Zindabazar, Sylhet",
                                        null,
                                        null,
                                        null,
                                        "Blue Tee x1",
                                        new BigDecimal("0.5"),
                                        new BigDecimal("750.00"),
                                        "Call first"));
                assertEquals("131822154", booked.consignmentId());
                assertEquals("7DB724A65D4", booked.trackingCode());
                assertEquals(ShipmentStatus.BOOKED, booked.status());
                JsonNode sent = json.readTree(seenCreateBody.get());
                assertEquals("ORD-000501", sent.get("invoice").asString());
                assertEquals("750", sent.get("cod_amount").asString());

                TrackingResult track = adapter.track("131822154");
                assertEquals(ShipmentStatus.PARTIAL_DELIVERED, track.status());

                Optional<BookingResult> found = adapter.findByMerchantRef("ORD-000501");
                assertTrue(found.isPresent());
                assertEquals("131822154", found.get().consignmentId());
                assertEquals(ShipmentStatus.PARTIAL_DELIVERED, found.get().status());

                assertTrue(adapter.findByMerchantRef("ORD-NONE").isEmpty());
            } finally {
                server.stop(0);
            }
        }

        @Test
        @DisplayName("classifies 401, 4xx, and 5xx cleanly without leaking Steadfast secrets")
        void classifiesErrorsWithoutLeakingSecrets() throws Exception {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext(
                    "/api/v1/get_balance",
                    ex -> respond(ex, 401, "{\"message\":\"Unauthorized\"}"));
            server.createContext(
                    "/api/v1/create_order",
                    ex ->
                            respond(
                                    ex,
                                    200,
                                    "{\"status\":422,\"message\":\"THIS_INVOICE_ALREADY_EXISTS\"}"));
            server.createContext(
                    "/api/v1/status_by_cid/999",
                    ex -> respond(ex, 503, "{\"message\":\"Upstream busy\"}"));
            server.start();

            try {
                String key = "sf-top-secret-key-99";
                String secret = "sf-top-secret-val-88";
                SteadfastAdapter adapter =
                        new SteadfastAdapter(steadfastProps(baseUrl(server), key, secret), json);

                CredentialCheck bad = adapter.checkCredentials();
                assertTrue(bad.configured());
                assertFalse(bad.reachable());
                assertFalse(bad.message().contains(key));
                assertFalse(bad.message().contains(secret));

                CourierRejectedException rej =
                        assertThrows(
                                CourierRejectedException.class,
                                () ->
                                        adapter.createShipment(
                                                new BookingRequest(
                                                        Courier.STEADFAST,
                                                        "ORD-DUP",
                                                        "Buyer",
                                                        "01711223344",
                                                        "Dhaka address line",
                                                        null,
                                                        null,
                                                        null,
                                                        "Tee",
                                                        new BigDecimal("0.5"),
                                                        BigDecimal.ZERO,
                                                        null)));
                assertTrue(rej.getMessage().contains("THIS_INVOICE_ALREADY_EXISTS"));
                assertFalse(rej.getMessage().contains(secret));

                CourierUnavailableException unavail =
                        assertThrows(CourierUnavailableException.class, () -> adapter.track("999"));
                assertTrue(unavail.isOutcomeUnknown());
                assertFalse(unavail.getMessage().contains(secret));
            } finally {
                server.stop(0);
            }
        }
    }

    @Nested
    @DisplayName("Pathao live adapter")
    class PathaoContract {

        @Test
        @DisplayName(
                "issues OAuth token, caches it, refreshes on 401, books order, tracks slug, and loads locations")
        void tokenLifecycleBookTrackAndLocations() throws Exception {
            AtomicInteger tokenCalls = new AtomicInteger();
            AtomicInteger orderInfoCalls = new AtomicInteger();
            AtomicReference<String> seenOrderBody = new AtomicReference<>();

            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext(
                    "/aladdin/api/v1/issue-token",
                    ex -> {
                        int n = tokenCalls.incrementAndGet();
                        String body = readBody(ex);
                        assertTrue(body.contains("client_secret"));
                        respond(
                                ex,
                                200,
                                """
                                {
                                  "access_token": "tok-%d",
                                  "refresh_token": "ref-%d",
                                  "token_type": "Bearer",
                                  "expires_in": 3600
                                }
                                """
                                        .formatted(n, n));
                    });
            server.createContext(
                    "/aladdin/api/v1/stores",
                    ex -> respond(ex, 200, "{\"code\":200,\"data\":{\"data\":[]}}"));
            server.createContext(
                    "/aladdin/api/v1/city-list",
                    ex ->
                            respond(
                                    ex,
                                    200,
                                    "{\"code\":200,\"data\":{\"data\":[{\"city_id\":1,\"city_name\":\"Dhaka\"}]}}"));
            server.createContext(
                    "/aladdin/api/v1/cities/1/zone-list",
                    ex ->
                            respond(
                                    ex,
                                    200,
                                    "{\"code\":200,\"data\":{\"data\":[{\"zone_id\":298,\"zone_name\":\"Dhanmondi\"}]}}"));
            server.createContext(
                    "/aladdin/api/v1/zones/298/area-list",
                    ex ->
                            respond(
                                    ex,
                                    200,
                                    "{\"code\":200,\"data\":{\"data\":[{\"area_id\":55,\"area_name\":\"Road 27\"}]}}"));
            server.createContext(
                    "/aladdin/api/v1/orders/PT-999/info",
                    ex -> {
                        int c = orderInfoCalls.incrementAndGet();
                        if (c == 1) {
                            respond(ex, 401, "{\"message\":\"Expired token\"}");
                            return;
                        }
                        respond(
                                ex,
                                200,
                                """
                                {
                                  "code": 200,
                                  "data": {
                                    "consignment_id": "PT-999",
                                    "merchant_order_id": "ORD-000777",
                                    "order_status": "Assigned for Delivery",
                                    "order_status_slug": "Assigned_for_Delivery",
                                    "updated_at": "2026-12-01 12:00:00"
                                  }
                                }
                                """);
                    });
            server.createContext(
                    "/aladdin/api/v1/orders",
                    ex -> {
                        seenOrderBody.set(readBody(ex));
                        respond(
                                ex,
                                200,
                                """
                                {
                                  "message": "Order Created Successfully",
                                  "type": "success",
                                  "code": 200,
                                  "data": {
                                    "consignment_id": "PT-999",
                                    "merchant_order_id": "ORD-000777",
                                    "order_status": "Pending",
                                    "delivery_fee": 70
                                  }
                                }
                                """);
                    });
            server.start();

            try {
                PathaoAdapter adapter =
                        new PathaoAdapter(
                                pathaoProps(
                                        baseUrl(server),
                                        "cid-1",
                                        "csec-secret-999",
                                        "merchant@example.com",
                                        "pw-secret-888",
                                        "123"),
                                json);
                assertTrue(adapter.isConfigured());
                assertFalse(adapter.supportsCancel());

                CredentialCheck cred = adapter.checkCredentials();
                assertTrue(cred.configured());
                assertTrue(cred.reachable());

                List<LocationOption> cities = adapter.fetchCities();
                assertEquals(1, cities.size());
                assertEquals(LocationKind.CITY, cities.getFirst().kind());
                assertEquals("Dhaka", cities.getFirst().name());

                List<LocationOption> zones = adapter.fetchZones("1");
                assertEquals("298", zones.getFirst().externalId());

                List<LocationOption> areas = adapter.fetchAreas("298");
                assertEquals("55", areas.getFirst().externalId());

                // Token was cached across credentials + locations + createShipment -> still 1 token
                // call
                BookingResult booked =
                        adapter.createShipment(
                                new BookingRequest(
                                        Courier.PATHAO,
                                        "ORD-000777",
                                        "Tahmid",
                                        "01711223344",
                                        "House 10, Road 27, Dhanmondi, Dhaka",
                                        "1",
                                        "298",
                                        "55",
                                        "Hoodie x1",
                                        new BigDecimal("0.3"),
                                        new BigDecimal("1250.00"),
                                        "Ring bell"));
                assertEquals("PT-999", booked.consignmentId());
                assertEquals(ShipmentStatus.BOOKED, booked.status());
                assertEquals(1, tokenCalls.get());

                JsonNode payload = json.readTree(seenOrderBody.get());
                assertEquals(123, payload.get("store_id").asInt());
                assertEquals(48, payload.get("delivery_type").asInt());
                assertEquals(2, payload.get("item_type").asInt());
                assertEquals(0.5, payload.get("item_weight").asDouble(), 0.001);
                assertEquals(1250, payload.get("amount_to_collect").asInt());

                // Track returns 401 first, triggers fresh token issue, then succeeds
                TrackingResult tracking = adapter.track("PT-999");
                assertEquals(ShipmentStatus.OUT_FOR_DELIVERY, tracking.status());
                assertEquals(2, tokenCalls.get());
            } finally {
                server.stop(0);
            }
        }

        @Test
        @DisplayName("does not leak Pathao client_secret or password on bad auth or 422")
        void sanitizesErrorsAndFailures() throws Exception {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext(
                    "/aladdin/api/v1/issue-token",
                    ex ->
                            respond(
                                    ex,
                                    400,
                                    "{\"message\":\"The user credentials were incorrect.\"}"));
            server.start();

            try {
                String secret = "pathao-super-secret-555";
                String pw = "pathao-password-777";
                PathaoAdapter adapter =
                        new PathaoAdapter(
                                pathaoProps(baseUrl(server), "cid", secret, "u@b.com", pw, "10"),
                                json);
                CredentialCheck check = adapter.checkCredentials();
                assertTrue(check.configured());
                assertFalse(check.reachable());
                assertFalse(check.message().contains(secret));
                assertFalse(check.message().contains(pw));

                CourierAuthException ex =
                        assertThrows(CourierAuthException.class, adapter::fetchCities);
                assertFalse(ex.getMessage().contains(secret));
                assertFalse(ex.getMessage().contains(pw));
            } finally {
                server.stop(0);
            }
        }
    }

    private static CourierProperties steadfastProps(String baseUrl, String key, String secret) {
        CourierProperties props = new CourierProperties();
        props.setMode("live");
        props.getSteadfast().setBaseUrl(baseUrl);
        props.getSteadfast().setApiKey(key);
        props.getSteadfast().setSecretKey(secret);
        return props;
    }

    private static CourierProperties pathaoProps(
            String baseUrl,
            String clientId,
            String clientSecret,
            String username,
            String password,
            String storeId) {
        CourierProperties props = new CourierProperties();
        props.setMode("live");
        props.getPathao().setBaseUrl(baseUrl);
        props.getPathao().setClientId(clientId);
        props.getPathao().setClientSecret(clientSecret);
        props.getPathao().setUsername(username);
        props.getPathao().setPassword(password);
        props.getPathao().setStoreId(storeId);
        return props;
    }

    private static String baseUrl(HttpServer server) {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private static String readBody(HttpExchange ex) throws IOException {
        return new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
    }

    private static void respond(HttpExchange ex, int status, String jsonBody) throws IOException {
        byte[] bytes = jsonBody.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(bytes);
        }
    }
}
