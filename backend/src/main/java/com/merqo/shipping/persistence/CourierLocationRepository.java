package com.merqo.shipping.persistence;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.merqo.shipping.domain.Courier;
import com.merqo.shipping.domain.LocationCandidate.LocationKind;

/**
 * The database access for the cached courier location directory.
 *
 * <p>Responsibility: read and write the {@code courier_locations} cache.
 *
 * <p>OOP concept: the interface is the contract the service depends on.
 */
public interface CourierLocationRepository extends JpaRepository<CourierLocation, UUID> {

    /**
     * Every cached city of one courier.
     *
     * @param courier the courier
     * @return the cities, ordered by name
     */
    List<CourierLocation> findByCourierAndKindOrderByNameAsc(Courier courier, LocationKind kind);

    /**
     * Every cached zone of one city.
     *
     * @param courier the courier
     * @param parentExternalId the identifier of the city
     * @return the zones, ordered by name
     */
    List<CourierLocation> findByCourierAndKindAndParentExternalIdOrderByNameAsc(
            Courier courier, LocationKind kind, String parentExternalId);

    /**
     * One cached location by the identifier the courier knows it by.
     *
     * @param courier the courier
     * @param kind the kind of the location
     * @param externalId the identifier of the courier
     * @return the location, if it is cached
     */
    Optional<CourierLocation> findByCourierAndKindAndExternalId(
            Courier courier, LocationKind kind, String externalId);

    /**
     * Every cached location of one courier.
     *
     * @param courier the courier
     * @return the locations
     */
    List<CourierLocation> findByCourier(Courier courier);
}
