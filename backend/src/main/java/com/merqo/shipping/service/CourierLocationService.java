package com.merqo.shipping.service;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.merqo.shipping.adapter.MockLocationDirectory;
import com.merqo.shipping.domain.AddressMatcher;
import com.merqo.shipping.domain.Courier;
import com.merqo.shipping.domain.CourierProvider;
import com.merqo.shipping.domain.LocationCandidate;
import com.merqo.shipping.domain.LocationCandidate.LocationKind;
import com.merqo.shipping.domain.LocationOption;
import com.merqo.shipping.persistence.CourierLocation;
import com.merqo.shipping.persistence.CourierLocationRepository;

/**
 * The cached location directory of the couriers.
 *
 * <p>Responsibility: keep the cities, zones and areas of a courier in the database, serve the
 * dropdowns of the booking form from that cache, and refresh the cache from the courier.
 *
 * <p>The cache is a cache and nothing more. The current status of a shipment is never stored, and
 * neither is the active shipment of an order, because both are derived from the append-only rows.
 *
 * <p>A miss on an empty cache triggers one fetch, so the first booking of a fresh deployment fills
 * the cache by itself.
 *
 * <p>OOP concepts demonstrated:
 *
 * <ul>
 *   <li><b>Facade</b> - the controller asks for cities and gets locations, never rows.
 *   <li><b>Strategy</b> - the source of the directory is chosen by the courier mode.
 * </ul>
 */
@Service
public class CourierLocationService {

    private final CourierLocationRepository locationRepository;
    private final ShippingService shippingService;
    private final Clock clock;

    /**
     * Creates the service.
     *
     * @param locationRepository the cache
     * @param shippingService the courier registry
     * @param clock the clock
     */
    public CourierLocationService(
            CourierLocationRepository locationRepository,
            ShippingService shippingService,
            Clock clock) {
        this.locationRepository = locationRepository;
        this.shippingService = shippingService;
        this.clock = clock;
    }

    /**
     * The cached cities of a courier.
     *
     * <p>When the cache is empty, one fetch is triggered, so the dropdown is never empty for a
     * courier that has a directory.
     *
     * @param courier the courier
     * @return the cities
     */
    @Transactional
    public List<LocationOption> cities(Courier courier) {
        if (!hasCities(courier)) {
            refresh(courier);
        }
        return toOptions(
                locationRepository.findByCourierAndKindOrderByNameAsc(courier, LocationKind.CITY));
    }

    /**
     * The cached zones of a city.
     *
     * @param courier the courier
     * @param cityId the identifier of the city
     * @return the zones
     */
    @Transactional(readOnly = true)
    public List<LocationOption> zones(Courier courier, String cityId) {
        if (cityId == null || cityId.isBlank()) {
            return List.of();
        }
        return toOptions(
                locationRepository.findByCourierAndKindAndParentExternalIdOrderByNameAsc(
                        courier, LocationKind.ZONE, cityId.trim()));
    }

    /**
     * The cached areas of a zone.
     *
     * @param courier the courier
     * @param zoneId the identifier of the zone
     * @return the areas
     */
    @Transactional(readOnly = true)
    public List<LocationOption> areas(Courier courier, String zoneId) {
        if (zoneId == null || zoneId.isBlank()) {
            return List.of();
        }
        return toOptions(
                locationRepository.findByCourierAndKindAndParentExternalIdOrderByNameAsc(
                        courier, LocationKind.AREA, zoneId.trim()));
    }

    /**
     * The cached locations of one kind, ranked against the address of an order.
     *
     * @param courier the courier
     * @param district the district of the order, may be {@code null}
     * @param address the address of the order, may be {@code null}
     * @param kind the kind of the location
     * @return the ranked candidates
     */
    @Transactional(readOnly = true)
    public List<LocationCandidate> rankedCandidates(
            Courier courier, String district, String address, LocationKind kind) {
        List<LocationCandidate> candidates = new ArrayList<>();
        for (CourierLocation location : locationRepository.findByCourier(courier)) {
            if (location.getKind() == kind) {
                candidates.add(location.toCandidate());
            }
        }
        return AddressMatcher.rankKind(district, address, candidates, kind);
    }

    /**
     * Whether the cache of a courier holds any city.
     *
     * @param courier the courier
     * @return {@code true} when the cache is not empty
     */
    @Transactional(readOnly = true)
    public boolean hasCities(Courier courier) {
        return !locationRepository
                .findByCourierAndKindOrderByNameAsc(courier, LocationKind.CITY)
                .isEmpty();
    }

    /**
     * Fills the cache of a courier with its directory.
     *
     * <p>In mock mode the seeded directory of the simulated courier is written. In live mode the
     * directory is read from the courier through its adapter.
     *
     * @param courier the courier
     * @return the number of rows that were written
     */
    @Transactional
    public int refresh(Courier courier) {
        CourierProvider provider = shippingService.provider(courier);
        Instant now = Instant.now(clock);

        List<LocationOption> cities = provider.fetchCities();
        if (cities.isEmpty() && courier == MockLocationDirectory.courier()) {
            return seedMockDirectory(courier, now);
        }

        int written = 0;
        for (LocationOption option : cities) {
            written += store(courier, option, now);
        }
        for (LocationOption city : cities) {
            for (LocationOption zone : provider.fetchZones(city.externalId())) {
                written += store(courier, zone, now);
            }
        }
        for (LocationOption city : cities) {
            for (LocationOption zone : provider.fetchZones(city.externalId())) {
                for (LocationOption area : provider.fetchAreas(zone.externalId())) {
                    written += store(courier, area, now);
                }
            }
        }
        return written;
    }

    /**
     * Writes the seeded directory of the simulated courier into the cache.
     *
     * <p>The seed is idempotent: a row that is already there is left alone, so the numbers of a
     * refresh stay the number of new rows.
     *
     * @param courier the courier
     * @return the number of rows that were written
     */
    @Transactional
    public int seedMockDirectory(Courier courier) {
        return seedMockDirectory(courier, Instant.now(clock));
    }

    private int seedMockDirectory(Courier courier, Instant now) {
        int written = 0;
        for (LocationOption option : MockLocationDirectory.all()) {
            written += store(courier, option, now);
        }
        return written;
    }

    /**
     * Writes one location into the cache, or touches the row that is already there.
     *
     * @param courier the courier
     * @param option the location
     * @param now the moment of the refresh
     * @return 1 when a new row was written, 0 when the row was already there
     */
    private int store(Courier courier, LocationOption option, Instant now) {
        return locationRepository
                .findByCourierAndKindAndExternalId(courier, option.kind(), option.externalId())
                .map(
                        existing -> {
                            existing.setRefreshedAt(now);
                            return 0;
                        })
                .orElseGet(
                        () -> {
                            locationRepository.save(
                                    new CourierLocation(
                                            UUID.randomUUID(),
                                            courier,
                                            option.kind(),
                                            option.externalId(),
                                            option.name(),
                                            option.parentExternalId(),
                                            now));
                            return 1;
                        });
    }

    private static List<LocationOption> toOptions(List<CourierLocation> rows) {
        List<LocationOption> options = new ArrayList<>();
        for (CourierLocation row : rows) {
            options.add(
                    new LocationOption(
                            row.getKind(),
                            row.getExternalId(),
                            row.getName(),
                            row.getParentExternalId()));
        }
        return List.copyOf(options);
    }
}
