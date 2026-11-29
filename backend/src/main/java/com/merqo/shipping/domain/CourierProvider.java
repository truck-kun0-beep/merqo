package com.merqo.shipping.domain;

import java.util.List;
import java.util.Optional;

/**
 * The one door through which Merqo talks to a courier.
 *
 * <p>Responsibility: name every operation Merqo needs from a courier, so the shipping service never
 * knows which courier it is talking to and a new courier only adds an implementation.
 *
 * <p>The operations are:
 *
 * <ul>
 *   <li>{@link #isConfigured()} — does this courier have credentials at all.
 *   <li>{@link #supportsCancel()} — may a parcel be cancelled through the API. A courier without a
 *       cancel call needs a staff confirmation instead.
 *   <li>{@link #createShipment(BookingRequest)} — book a parcel.
 *   <li>{@link #findByMerchantRef(String)} — look a parcel up by the reference Merqo sent. This is
 *       the way out of an unknown booking attempt.
 *   <li>{@link #track(String)} — ask for the current status of a parcel.
 *   <li>{@link #cancel(String)} — cancel a parcel.
 *   <li>{@link #fetchCities()}, {@link #fetchZones(String)}, {@link #fetchAreas(String)} — read the
 *       location directory. A courier without a directory returns an empty list.
 *   <li>{@link #checkCredentials()} — a read only check that never creates a parcel.
 * </ul>
 *
 * <p>OOP concept: <b>Interface / Strategy</b> — the registry picks the implementation, the shipping
 * service only knows this interface.
 */
public interface CourierProvider {

    /**
     * The courier this provider serves.
     *
     * @return the courier
     */
    Courier courier();

    /**
     * Whether the credentials of this courier are present.
     *
     * @return {@code true} when the courier may be used
     */
    boolean isConfigured();

    /**
     * Whether the courier has a location directory.
     *
     * @return {@code true} when city, zone and area identifiers are required for a booking
     */
    default boolean needsLocationIds() {
        return courier().needsLocationIds();
    }

    /**
     * Whether a parcel may be cancelled through the API.
     *
     * @return {@code true} when the courier has a cancel call
     */
    boolean supportsCancel();

    /**
     * Books one parcel.
     *
     * @param request the parcel to book
     * @return the answer of the courier
     * @throws CourierUnavailableException when the courier could not be reached
     * @throws CourierRejectedException when the courier refused the request
     * @throws CourierAuthException when the credentials were refused
     */
    BookingResult createShipment(BookingRequest request);

    /**
     * Looks a parcel up by the reference Merqo sent to the courier.
     *
     * @param merchantRef the reference, which is the order number
     * @return the parcel, or empty when the courier definitely has none
     */
    Optional<BookingResult> findByMerchantRef(String merchantRef);

    /**
     * Asks the courier for the current status of a parcel.
     *
     * @param consignmentId the identifier of the parcel
     * @return the status of the parcel
     */
    TrackingResult track(String consignmentId);

    /**
     * Cancels a parcel.
     *
     * @param consignmentId the identifier of the parcel
     * @return the answer of the courier
     */
    CancelResult cancel(String consignmentId);

    /**
     * Reads the cities of the courier.
     *
     * @return the cities, or an empty list when the courier has no directory
     */
    List<LocationOption> fetchCities();

    /**
     * Reads the zones of one city.
     *
     * @param cityId the identifier of the city
     * @return the zones, or an empty list when the courier has no directory
     */
    List<LocationOption> fetchZones(String cityId);

    /**
     * Reads the areas of one zone.
     *
     * @param zoneId the identifier of the zone
     * @return the areas, or an empty list when the courier has no directory
     */
    List<LocationOption> fetchAreas(String zoneId);

    /**
     * Runs a read only check of the credentials.
     *
     * <p>The check never creates a parcel and never prints a secret.
     *
     * @return the result of the check
     */
    CredentialCheck checkCredentials();
}
