package com.merqo.shipping.adapter;

import java.util.List;
import java.util.Optional;

import com.merqo.shipping.domain.BookingRequest;
import com.merqo.shipping.domain.BookingResult;
import com.merqo.shipping.domain.CancelResult;
import com.merqo.shipping.domain.Courier;
import com.merqo.shipping.domain.CourierNotConfiguredException;
import com.merqo.shipping.domain.CourierProvider;
import com.merqo.shipping.domain.CredentialCheck;
import com.merqo.shipping.domain.LocationOption;
import com.merqo.shipping.domain.TrackingResult;

/**
 * A courier adapter that has no implementation yet.
 *
 * <p>Responsibility: hold the place of a real courier until its adapter is written, without ever
 * breaking the application.
 *
 * <p>The stub answers every call with a clear "not implemented" failure. It never throws at
 * startup, so a deployment that names a courier without credentials still starts and still shows
 * the staff what is missing.
 *
 * <p>OOP concept: <b>Null Object</b> — instead of a {@code null} provider, the registry always has
 * a provider, and the provider explains itself.
 */
public final class StubCourierAdapter implements CourierProvider {

    private final Courier courier;

    /**
     * Creates the stub of one courier.
     *
     * @param courier the courier
     */
    public StubCourierAdapter(Courier courier) {
        this.courier = courier;
    }

    @Override
    public Courier courier() {
        return courier;
    }

    @Override
    public boolean isConfigured() {
        // The live adapter is not written yet, so the courier may never be used.
        return false;
    }

    @Override
    public boolean supportsCancel() {
        return false;
    }

    @Override
    public BookingResult createShipment(BookingRequest request) {
        throw notConfigured();
    }

    @Override
    public Optional<BookingResult> findByMerchantRef(String merchantRef) {
        throw notConfigured();
    }

    @Override
    public TrackingResult track(String consignmentId) {
        throw notConfigured();
    }

    @Override
    public CancelResult cancel(String consignmentId) {
        throw notConfigured();
    }

    @Override
    public List<LocationOption> fetchCities() {
        return List.of();
    }

    @Override
    public List<LocationOption> fetchZones(String cityId) {
        return List.of();
    }

    @Override
    public List<LocationOption> fetchAreas(String zoneId) {
        return List.of();
    }

    @Override
    public CredentialCheck checkCredentials() {
        return new CredentialCheck(
                courier,
                false,
                false,
                "The live adapter of "
                        + courier.getDisplayName()
                        + " is not implemented yet. Use the mock courier or record the consignment by"
                        + " hand.");
    }

    private CourierNotConfiguredException notConfigured() {
        return new CourierNotConfiguredException(
                "The "
                        + courier.getDisplayName()
                        + " adapter is not available yet. Use the mock courier or record the"
                        + " consignment by hand.");
    }
}
