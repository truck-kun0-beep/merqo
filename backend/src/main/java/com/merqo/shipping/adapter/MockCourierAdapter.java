package com.merqo.shipping.adapter;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.merqo.shipping.domain.BookingRequest;
import com.merqo.shipping.domain.BookingResult;
import com.merqo.shipping.domain.CancelResult;
import com.merqo.shipping.domain.Courier;
import com.merqo.shipping.domain.CourierProvider;
import com.merqo.shipping.domain.CredentialCheck;
import com.merqo.shipping.domain.LocationOption;
import com.merqo.shipping.domain.ShipmentStatus;
import com.merqo.shipping.domain.TrackingResult;
import com.merqo.shipping.persistence.MockCourierState;
import com.merqo.shipping.persistence.MockCourierStateRepository;

/**
 * The simulated courier.
 *
 * <p>Responsibility: behave like a courier without a courier account, so the whole shipping flow
 * can be demonstrated and tested without a merchant account.
 *
 * <p>The adapter writes what it booked into the {@code mock_courier_state} table and reads it back
 * when it is asked for a status. The Demo Console writes the same table, so a simulated status is
 * picked up by the poller and by the refresh exactly like a real status.
 *
 * <p>The consignment number is derived from the merchant reference, so the same order always gets
 * the same parcel. That is what makes the lookup by reference work.
 *
 * <p>OOP concept: <b>Strategy</b> — this class is one implementation of {@link CourierProvider},
 * and the registry chooses it in mock mode.
 */
@Component
@Primary
public class MockCourierAdapter implements CourierProvider {

    /** The status a freshly booked parcel starts with. */
    public static final String INITIAL_RAW_STATUS = "Booked";

    /** The prefix of every simulated tracking code. */
    public static final String TRACKING_CODE_PREFIX = "MOCK";

    private final Courier courier;
    private final MockCourierStateRepository stateRepository;
    private final Clock clock;

    /**
     * Creates the default simulated courier adapter (Pathao).
     *
     * @param stateRepository the simulator state
     * @param clock the clock
     */
    @Autowired
    public MockCourierAdapter(MockCourierStateRepository stateRepository, Clock clock) {
        this(Courier.PATHAO, stateRepository, clock);
    }

    /**
     * Creates a simulated courier adapter for the given courier.
     *
     * @param courier the courier this mock instance represents
     * @param stateRepository the simulator state
     * @param clock the clock
     */
    public MockCourierAdapter(
            Courier courier, MockCourierStateRepository stateRepository, Clock clock) {
        this.courier = java.util.Objects.requireNonNull(courier, "courier is required");
        this.stateRepository = stateRepository;
        this.clock = clock;
    }

    @Override
    public Courier courier() {
        return courier;
    }

    @Override
    public boolean isConfigured() {
        // The simulated courier never needs a credential.
        return true;
    }

    @Override
    public boolean supportsCancel() {
        return false;
    }

    @Override
    @Transactional
    public BookingResult createShipment(BookingRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("A booking request is required.");
        }
        Instant now = Instant.now(clock);
        Courier effectiveCourier = request.courier() == null ? courier : request.courier();
        String consignmentId = consignmentIdFor(effectiveCourier, request.merchantRef());
        String trackingCode = trackingCodeFor(consignmentId);

        MockCourierState state =
                stateRepository
                        .findByConsignmentId(consignmentId)
                        .orElseGet(
                                () ->
                                        new MockCourierState(
                                                UUID.randomUUID(),
                                                request.courier(),
                                                consignmentId,
                                                INITIAL_RAW_STATUS,
                                                null,
                                                null,
                                                now,
                                                request.merchantRef(),
                                                trackingCode,
                                                request.recipientName(),
                                                request.recipientPhone(),
                                                request.recipientAddress(),
                                                amount(request.codAmount()),
                                                now,
                                                null));
        if (state.getRawStatus() == null || state.getRawStatus().isBlank()) {
            state.simulate(INITIAL_RAW_STATUS, null, null, now);
        }
        stateRepository.save(state);

        ShipmentStatus status = new MockStatusMapper(request.courier()).map(state.getRawStatus());
        return new BookingResult(
                request.courier(),
                consignmentId,
                state.getTrackingCode(),
                request.merchantRef(),
                state.getRawStatus(),
                status,
                amount(request.codAmount()));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<BookingResult> findByMerchantRef(String merchantRef) {
        if (merchantRef == null || merchantRef.isBlank()) {
            return Optional.empty();
        }
        return stateRepository
                .findByCourierAndMerchantRef(courier(), merchantRef)
                .map(
                        state ->
                                new BookingResult(
                                        state.getCourier(),
                                        state.getConsignmentId(),
                                        state.getTrackingCode(),
                                        state.getMerchantRef(),
                                        state.getRawStatus(),
                                        new MockStatusMapper(state.getCourier())
                                                .map(state.getRawStatus()),
                                        state.getCodAmount()));
    }

    @Override
    @Transactional(readOnly = true)
    public TrackingResult track(String consignmentId) {
        if (consignmentId == null || consignmentId.isBlank()) {
            throw new IllegalArgumentException("A consignment id is required.");
        }
        MockCourierState state =
                stateRepository
                        .findByConsignmentId(consignmentId)
                        .orElseThrow(
                                () ->
                                        new IllegalStateException(
                                                "The mock courier does not know the parcel "
                                                        + consignmentId
                                                        + "."));
        return new TrackingResult(
                state.getCourier(),
                state.getConsignmentId(),
                state.getRawStatus(),
                new MockStatusMapper(state.getCourier()).map(state.getRawStatus()),
                state.getUpdatedAt(),
                state.getCollectedAmount(),
                state.getDeliveryCharge());
    }

    @Override
    @Transactional
    public CancelResult cancel(String consignmentId) {
        if (consignmentId == null || consignmentId.isBlank()) {
            throw new IllegalArgumentException("A consignment id is required.");
        }
        MockCourierState state =
                stateRepository
                        .findByConsignmentId(consignmentId)
                        .orElseThrow(
                                () ->
                                        new IllegalStateException(
                                                "The mock courier does not know the parcel "
                                                        + consignmentId
                                                        + "."));
        state.simulate(
                "Cancelled",
                state.getCollectedAmount(),
                state.getDeliveryCharge(),
                Instant.now(clock));
        stateRepository.save(state);
        return new CancelResult(
                state.getCourier(),
                state.getConsignmentId(),
                true,
                state.getRawStatus(),
                "The simulated courier cancelled the parcel.");
    }

    @Override
    public List<LocationOption> fetchCities() {
        if (!courier.needsLocationIds()) {
            return List.of();
        }
        return MockLocationDirectory.CITIES;
    }

    @Override
    public List<LocationOption> fetchZones(String cityId) {
        if (!courier.needsLocationIds() || cityId == null || cityId.isBlank()) {
            return List.of();
        }
        String city = cityId.trim();
        List<LocationOption> zones = new java.util.ArrayList<>();
        for (LocationOption option : MockLocationDirectory.DHAKA_ZONES) {
            zones.add(option);
        }
        for (LocationOption option : MockLocationDirectory.OTHER_ZONES) {
            zones.add(option);
        }
        return List.copyOf(
                zones.stream().filter(option -> city.equals(option.parentExternalId())).toList());
    }

    @Override
    public List<LocationOption> fetchAreas(String zoneId) {
        if (!courier.needsLocationIds() || zoneId == null || zoneId.isBlank()) {
            return List.of();
        }
        String zone = zoneId.trim();
        List<LocationOption> areas = new java.util.ArrayList<>();
        areas.addAll(MockLocationDirectory.DHANMONDI_AREAS);
        areas.addAll(MockLocationDirectory.OTHER_AREAS);
        return List.copyOf(
                areas.stream().filter(option -> zone.equals(option.parentExternalId())).toList());
    }

    @Override
    public CredentialCheck checkCredentials() {
        return new CredentialCheck(courier(), true, true, "mock mode");
    }

    /**
     * The consignment number of a simulated Pathao parcel.
     *
     * @param merchantRef the reference Merqo sent
     * @return the consignment number
     */
    public static String consignmentIdFor(String merchantRef) {
        return consignmentIdFor(Courier.PATHAO, merchantRef);
    }

    /**
     * The consignment number of a parcel for the specified courier.
     *
     * <p>The number is derived from the merchant reference, so the same reference always gets the
     * same parcel. That is what makes the lookup by reference find the parcel again after a
     * timeout.
     *
     * @param courier the courier
     * @param merchantRef the reference Merqo sent
     * @return the consignment number
     */
    public static String consignmentIdFor(Courier courier, String merchantRef) {
        String basis = merchantRef == null ? "" : merchantRef.trim();
        String prefix = courier == Courier.STEADFAST ? "MOCK-SF-" : "MOCK-";
        return prefix + Integer.toHexString(basis.hashCode() & 0x7fffffff).toUpperCase();
    }

    /**
     * The tracking code of a parcel.
     *
     * @param consignmentId the consignment number
     * @return the tracking code
     */
    public static String trackingCodeFor(String consignmentId) {
        return TRACKING_CODE_PREFIX + "-" + consignmentId;
    }

    private static BigDecimal amount(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }
}
