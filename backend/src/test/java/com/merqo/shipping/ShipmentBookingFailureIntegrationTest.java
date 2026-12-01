package com.merqo.shipping;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import jakarta.servlet.http.Cookie;

import tools.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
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
import com.merqo.orders.domain.OrderStatus;
import com.merqo.pos.PosIntegrationSupport;
import com.merqo.shipping.adapter.MockCourierAdapter;
import com.merqo.shipping.domain.BookingOutcome;
import com.merqo.shipping.domain.BookingRequest;
import com.merqo.shipping.domain.BookingResult;
import com.merqo.shipping.domain.CancelResult;
import com.merqo.shipping.domain.Courier;
import com.merqo.shipping.domain.CourierProvider;
import com.merqo.shipping.domain.CourierProviderRegistry;
import com.merqo.shipping.domain.CourierRejectedException;
import com.merqo.shipping.domain.CourierUnavailableException;
import com.merqo.shipping.domain.CredentialCheck;
import com.merqo.shipping.domain.LocationOption;
import com.merqo.shipping.domain.ShipmentStatus;
import com.merqo.shipping.domain.TrackingResult;
import com.merqo.shipping.persistence.CourierBookingAttempt;
import com.merqo.shipping.persistence.CourierBookingAttemptRepository;
import com.merqo.shipping.persistence.Shipment;
import com.merqo.shipping.persistence.ShipmentRepository;

/**
 * Real-PostgreSQL failure, retry, adoption, cancellation, and concurrency tests for booking using a
 * controllable {@link CourierProvider} bean.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ShipmentBookingFailureIntegrationTest extends PosIntegrationSupport {

    enum Mode {
        SUCCESS,
        REJECT,
        TIMEOUT_WITH_PARCEL,
        TIMEOUT_WITHOUT_PARCEL
    }

    @TestConfiguration
    static class ControllableCourierConfig {

        @Bean
        ControllableProvider controllablePathao(MockCourierAdapter mockCourierAdapter) {
            return new ControllableProvider(Courier.PATHAO, mockCourierAdapter);
        }

        @Bean
        @Primary
        CourierProviderRegistry testCourierProviderRegistry(
                ControllableProvider controllablePathao) {
            return new CourierProviderRegistry(controllablePathao);
        }
    }

    static class ControllableProvider implements CourierProvider {

        private final Courier courier;
        private final MockCourierAdapter delegate;
        final AtomicReference<Mode> mode = new AtomicReference<>(Mode.SUCCESS);
        final AtomicBoolean supportsCancel = new AtomicBoolean(false);
        final AtomicInteger createCalls = new AtomicInteger(0);
        final AtomicInteger cancelCalls = new AtomicInteger(0);
        final AtomicInteger artificialDelayMs = new AtomicInteger(0);

        ControllableProvider(Courier courier, MockCourierAdapter delegate) {
            this.courier = courier;
            this.delegate = delegate;
        }

        void reset() {
            mode.set(Mode.SUCCESS);
            supportsCancel.set(false);
            createCalls.set(0);
            cancelCalls.set(0);
            artificialDelayMs.set(0);
        }

        @Override
        public Courier courier() {
            return courier;
        }

        @Override
        public boolean isConfigured() {
            return true;
        }

        @Override
        public boolean supportsCancel() {
            return supportsCancel.get();
        }

        @Override
        public BookingResult createShipment(BookingRequest request) {
            createCalls.incrementAndGet();
            int delay = artificialDelayMs.get();
            if (delay > 0) {
                try {
                    Thread.sleep(delay);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            }
            return switch (mode.get()) {
                case SUCCESS -> delegate.createShipment(request);
                case REJECT ->
                        throw new CourierRejectedException("Recipient address rejected by courier");
                case TIMEOUT_WITH_PARCEL -> {
                    delegate.createShipment(request);
                    throw new CourierUnavailableException("Read timed out after parcel creation");
                }
                case TIMEOUT_WITHOUT_PARCEL ->
                        throw new CourierUnavailableException(
                                "Connection timed out before creation");
            };
        }

        @Override
        public Optional<BookingResult> findByMerchantRef(String merchantRef) {
            return delegate.findByMerchantRef(merchantRef);
        }

        @Override
        public TrackingResult track(String consignmentId) {
            return delegate.track(consignmentId);
        }

        @Override
        public CancelResult cancel(String consignmentId) {
            cancelCalls.incrementAndGet();
            return delegate.cancel(consignmentId);
        }

        @Override
        public List<LocationOption> fetchCities() {
            return delegate.fetchCities();
        }

        @Override
        public List<LocationOption> fetchZones(String cityId) {
            return delegate.fetchZones(cityId);
        }

        @Override
        public List<LocationOption> fetchAreas(String zoneId) {
            return delegate.fetchAreas(zoneId);
        }

        @Override
        public CredentialCheck checkCredentials() {
            return delegate.checkCredentials();
        }
    }

    @Autowired private ObjectMapper json;
    @Autowired private ControllableProvider controllableProvider;
    @Autowired private CourierBookingAttemptRepository attemptRepository;
    @Autowired private ShipmentRepository shipmentRepository;
    @Autowired private AuditLogRepository auditLogRepository;

    @BeforeEach
    void resetProvider() {
        controllableProvider.reset();
    }

    @Test
    @DisplayName(
            "rejected booking leaves FAILED attempt and allows retry; timeout leaves UNKNOWN and check-booking adopts or releases")
    void failureAndUnknownBookingRecovery() throws Exception {
        UUID warehouseId = locationId("WH");
        ProductFixture product = createProductFixture("SHPFAIL", "600.00", "250.00");
        addOpeningStock(warehouseId, product.variant().getId(), 10);

        Cookie staff =
                createAndSignIn(
                        "shipping.fail",
                        AccountType.STAFF,
                        "ONLINE_ORDER_STAFF",
                        warehouseId,
                        null);

        // 1. Rejected booking -> 422 COURIER_REJECTED, FAILED attempt, no shipment, retry succeeds
        UUID order1 = createReadyOrder(staff, product.variant().getSku());
        controllableProvider.mode.set(Mode.REJECT);
        String rejectKey = "reject-" + shortId();
        mockMvc.perform(
                        post("/api/v1/orders/" + order1 + "/shipments")
                                .cookie(staff)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(bookingJson(rejectKey)))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errorCode").value(ErrorCodes.COURIER_REJECTED));

        assertEquals(0, shipmentRepository.findByOrderIdOrderByBookedAtDesc(order1).size());
        CourierBookingAttempt failedAttempt =
                attemptRepository.findByOrderIdAndIdempotencyKey(order1, rejectKey).orElseThrow();
        assertEquals(BookingOutcome.FAILED, failedAttempt.getState());

        List<AuditLog> failAudits =
                auditLogRepository.findByEntityTypeAndEntityIdOrderByOccurredAtAsc(
                        "order", order1.toString());
        assertTrue(
                failAudits.stream()
                        .anyMatch(
                                a ->
                                        AuditAction.SHIPMENT_BOOKING_FAILED
                                                .name()
                                                .equals(a.getAction())));

        // Retry with a new key succeeds
        controllableProvider.mode.set(Mode.SUCCESS);
        mockMvc.perform(
                        post("/api/v1/orders/" + order1 + "/shipments")
                                .cookie(staff)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(bookingJson("retry-" + shortId())))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("BOOKED"));

        // 2. Timeout WITH parcel at courier -> 503 COURIER_UNAVAILABLE, UNKNOWN blocks new key,
        // check-booking adopts parcel
        UUID order2 = createReadyOrder(staff, product.variant().getSku());
        controllableProvider.mode.set(Mode.TIMEOUT_WITH_PARCEL);
        String unknownKey = "unk-adopt-" + shortId();
        mockMvc.perform(
                        post("/api/v1/orders/" + order2 + "/shipments")
                                .cookie(staff)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(bookingJson(unknownKey)))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.errorCode").value(ErrorCodes.COURIER_UNAVAILABLE));

        mockMvc.perform(
                        post("/api/v1/orders/" + order2 + "/shipments")
                                .cookie(staff)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(bookingJson("other-" + shortId())))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value(ErrorCodes.BOOKING_OUTCOME_UNKNOWN));

        controllableProvider.mode.set(Mode.SUCCESS);
        mockMvc.perform(
                        post("/api/v1/orders/" + order2 + "/shipments/check-booking")
                                .cookie(staff)
                                .with(CsrfTestSupport.csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.attemptState").value("SUCCEEDED"))
                .andExpect(jsonPath("$.resolved").value(true))
                .andExpect(jsonPath("$.shipment.status").value("BOOKED"));

        List<Shipment> adopted = shipmentRepository.findByOrderIdOrderByBookedAtDesc(order2);
        assertEquals(1, adopted.size());

        // Supports cancel API path calls provider.cancel without requiring courier panel flag
        controllableProvider.supportsCancel.set(true);
        mockMvc.perform(
                        post("/api/v1/shipments/" + adopted.getFirst().getId() + "/cancel")
                                .cookie(staff)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"cancelledInCourierPanel\":false,\"note\":\"\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.shipment.status").value(ShipmentStatus.CANCELLED.name()));
        assertEquals(1, controllableProvider.cancelCalls.get());

        // 3. Timeout WITHOUT parcel at courier -> check-booking clears UNKNOWN to FAILED -> retry
        // succeeds
        UUID order3 = createReadyOrder(staff, product.variant().getSku());
        controllableProvider.mode.set(Mode.TIMEOUT_WITHOUT_PARCEL);
        mockMvc.perform(
                        post("/api/v1/orders/" + order3 + "/shipments")
                                .cookie(staff)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(bookingJson("unk-clear-" + shortId())))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.errorCode").value(ErrorCodes.COURIER_UNAVAILABLE));

        controllableProvider.mode.set(Mode.SUCCESS);
        mockMvc.perform(
                        post("/api/v1/orders/" + order3 + "/shipments/check-booking")
                                .cookie(staff)
                                .with(CsrfTestSupport.csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.attemptState").value("FAILED"))
                .andExpect(jsonPath("$.resolved").value(true));

        mockMvc.perform(
                        post("/api/v1/orders/" + order3 + "/shipments")
                                .cookie(staff)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(bookingJson("after-clear-" + shortId())))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("BOOKED"));
    }

    @Test
    @DisplayName(
            "concurrency: two bookings with different keys create one parcel; same key creates one; ready vs cancel stays consistent")
    void concurrentBookingsAndReadyCancelRace() throws Exception {
        UUID warehouseId = locationId("WH");
        ProductFixture product = createProductFixture("SHPCONC", "700.00", "250.00");
        addOpeningStock(warehouseId, product.variant().getId(), 20);

        Cookie staff =
                createAndSignIn(
                        "shipping.conc",
                        AccountType.STAFF,
                        "ONLINE_ORDER_STAFF",
                        warehouseId,
                        null);

        // 1. Two simultaneous bookings for one order with different keys -> 1 shipment, 1 courier
        // call
        UUID order1 = createReadyOrder(staff, product.variant().getSku());
        controllableProvider.artificialDelayMs.set(100);
        controllableProvider.createCalls.set(0);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch gate1 = new CountDownLatch(1);
            List<Integer> statuses1 = new CopyOnWriteArrayList<>();
            Future<?> f1 =
                    pool.submit(
                            () -> {
                                gate1.await();
                                MvcResult r =
                                        mockMvc.perform(
                                                        post("/api/v1/orders/"
                                                                        + order1
                                                                        + "/shipments")
                                                                .cookie(staff)
                                                                .with(CsrfTestSupport.csrf())
                                                                .contentType(
                                                                        MediaType.APPLICATION_JSON)
                                                                .content(
                                                                        bookingJson(
                                                                                "conc-a-"
                                                                                        + shortId())))
                                                .andReturn();
                                statuses1.add(r.getResponse().getStatus());
                                return null;
                            });
            Future<?> f2 =
                    pool.submit(
                            () -> {
                                gate1.await();
                                MvcResult r =
                                        mockMvc.perform(
                                                        post("/api/v1/orders/"
                                                                        + order1
                                                                        + "/shipments")
                                                                .cookie(staff)
                                                                .with(CsrfTestSupport.csrf())
                                                                .contentType(
                                                                        MediaType.APPLICATION_JSON)
                                                                .content(
                                                                        bookingJson(
                                                                                "conc-b-"
                                                                                        + shortId())))
                                                .andReturn();
                                statuses1.add(r.getResponse().getStatus());
                                return null;
                            });
            gate1.countDown();
            f1.get(15, TimeUnit.SECONDS);
            f2.get(15, TimeUnit.SECONDS);

            assertEquals(1, statuses1.stream().filter(s -> s == 201).count());
            assertEquals(1, statuses1.stream().filter(s -> s == 409).count());
            assertEquals(1, controllableProvider.createCalls.get());
            assertEquals(1, shipmentRepository.findByOrderIdOrderByBookedAtDesc(order1).size());

            // 2. Same idempotency key submitted twice at once -> 1 shipment, 1 courier call
            UUID order2 = createReadyOrder(staff, product.variant().getSku());
            controllableProvider.createCalls.set(0);
            String sharedPayload = bookingJson("same-key-" + shortId());
            CountDownLatch gate2 = new CountDownLatch(1);
            List<Integer> statuses2 = new CopyOnWriteArrayList<>();
            Future<?> g1 =
                    pool.submit(
                            () -> {
                                gate2.await();
                                MvcResult r =
                                        mockMvc.perform(
                                                        post("/api/v1/orders/"
                                                                        + order2
                                                                        + "/shipments")
                                                                .cookie(staff)
                                                                .with(CsrfTestSupport.csrf())
                                                                .contentType(
                                                                        MediaType.APPLICATION_JSON)
                                                                .content(sharedPayload))
                                                .andReturn();
                                statuses2.add(r.getResponse().getStatus());
                                return null;
                            });
            Future<?> g2 =
                    pool.submit(
                            () -> {
                                gate2.await();
                                MvcResult r =
                                        mockMvc.perform(
                                                        post("/api/v1/orders/"
                                                                        + order2
                                                                        + "/shipments")
                                                                .cookie(staff)
                                                                .with(CsrfTestSupport.csrf())
                                                                .contentType(
                                                                        MediaType.APPLICATION_JSON)
                                                                .content(sharedPayload))
                                                .andReturn();
                                statuses2.add(r.getResponse().getStatus());
                                return null;
                            });
            gate2.countDown();
            g1.get(15, TimeUnit.SECONDS);
            g2.get(15, TimeUnit.SECONDS);

            assertTrue(statuses2.stream().anyMatch(s -> s == 201));
            assertEquals(1, controllableProvider.createCalls.get());
            assertEquals(1, shipmentRepository.findByOrderIdOrderByBookedAtDesc(order2).size());

            // 3. Mark ready and cancel racing on a confirmed order -> consistent reservation
            UUID order3 = createConfirmedOrder(staff, product.variant().getSku());
            int reservedBefore =
                    inventoryService
                            .balanceOf(warehouseId, product.variant().getId())
                            .getReserved();
            CountDownLatch gate3 = new CountDownLatch(1);
            Future<?> h1 =
                    pool.submit(
                            () -> {
                                gate3.await();
                                mockMvc.perform(
                                        post("/api/v1/orders/" + order3 + "/ready")
                                                .cookie(staff)
                                                .with(CsrfTestSupport.csrf()));
                                return null;
                            });
            Future<?> h2 =
                    pool.submit(
                            () -> {
                                gate3.await();
                                mockMvc.perform(
                                        post("/api/v1/orders/" + order3 + "/cancel")
                                                .cookie(staff)
                                                .with(CsrfTestSupport.csrf())
                                                .contentType(MediaType.APPLICATION_JSON)
                                                .content("{\"reason\":\"CUSTOMER_REQUESTED\"}"));
                                return null;
                            });
            gate3.countDown();
            h1.get(15, TimeUnit.SECONDS);
            h2.get(15, TimeUnit.SECONDS);

            String detailJson =
                    mockMvc.perform(
                                    org.springframework.test.web.servlet.request
                                            .MockMvcRequestBuilders.get("/api/v1/orders/" + order3)
                                            .cookie(staff))
                            .andExpect(status().isOk())
                            .andReturn()
                            .getResponse()
                            .getContentAsString(StandardCharsets.UTF_8);
            OrderStatus finalStatus =
                    OrderStatus.valueOf(json.readTree(detailJson).get("status").asString());
            StockBalance after = inventoryService.balanceOf(warehouseId, product.variant().getId());
            if (finalStatus == OrderStatus.CANCELLED) {
                assertEquals(reservedBefore - 1, after.getReserved());
            } else {
                assertEquals(OrderStatus.READY_TO_SHIP, finalStatus);
                assertEquals(reservedBefore, after.getReserved());
            }
        } finally {
            pool.shutdownNow();
        }
    }

    private UUID createConfirmedOrder(Cookie staff, String sku) throws Exception {
        String body =
                mockMvc.perform(
                                post("/api/v1/orders/manual")
                                        .cookie(staff)
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                                {
                                                  "customerName":"Failure Test Customer",
                                                  "phone":"01712345678",
                                                  "address":"Dhanmondi 27, Dhaka",
                                                  "lines":[{"sku":"%s","quantity":1}],
                                                  "shippingFee":"0.00",
                                                  "discountTotal":"0.00",
                                                  "paymentMode":"COD",
                                                  "confirmNow":true
                                                }
                                                """
                                                        .formatted(sku)))
                        .andExpect(status().isCreated())
                        .andReturn()
                        .getResponse()
                        .getContentAsString(StandardCharsets.UTF_8);
        return UUID.fromString(json.readTree(body).get("id").asString());
    }

    private UUID createReadyOrder(Cookie staff, String sku) throws Exception {
        UUID orderId = createConfirmedOrder(staff, sku);
        mockMvc.perform(
                        post("/api/v1/orders/" + orderId + "/ready")
                                .cookie(staff)
                                .with(CsrfTestSupport.csrf()))
                .andExpect(status().isOk());
        return orderId;
    }

    private static String bookingJson(String idempotencyKey) {
        return """
                {
                  "courier":"PATHAO",
                  "recipientName":"Failure Test Customer",
                  "recipientPhone":"01712345678",
                  "recipientAddress":"Dhanmondi 27, Dhaka",
                  "cityId":"1",
                  "zoneId":"298",
                  "weightKg":0.5,
                  "idempotencyKey":"%s"
                }
                """
                .formatted(idempotencyKey);
    }
}
