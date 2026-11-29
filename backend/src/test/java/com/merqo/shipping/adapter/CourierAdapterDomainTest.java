package com.merqo.shipping.adapter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.merqo.shipping.domain.BookingRequest;
import com.merqo.shipping.domain.BookingResult;
import com.merqo.shipping.domain.Courier;
import com.merqo.shipping.domain.CourierNotConfiguredException;
import com.merqo.shipping.domain.CredentialCheck;
import com.merqo.shipping.domain.LocationOption;
import com.merqo.shipping.domain.ShipmentStatus;
import com.merqo.shipping.domain.TrackingResult;

/**
 * Unit tests (no Spring) for the courier adapters of Phase 6 slice B1.
 *
 * <p>Every test names the rule it proves, so a failure says what broke.
 */
class CourierAdapterDomainTest {

    /** A request that every test may book with the simulated courier. */
    private static BookingRequest request(String merchantRef) {
        return new BookingRequest(
                Courier.PATHAO,
                merchantRef,
                "Rafiqul Islam",
                "01712345678",
                "House 12, Road 4, Dhanmondi",
                "1",
                "298",
                "38",
                "1 x Black Tee (M)",
                new BigDecimal("0.5"),
                new BigDecimal("1000.00"),
                "Call before delivery");
    }

    @Nested
    @DisplayName("the mock status mapper")
    class MockStatus {

        @Test
        @DisplayName("maps every status the simulator uses")
        void mapsEverySimulatedStatus() {
            MockStatusMapper mapper = new MockStatusMapper(Courier.PATHAO);
            assertEquals(ShipmentStatus.BOOKED, mapper.map("Booked"));
            assertEquals(ShipmentStatus.PICKUP_PENDING, mapper.map("Assigned"));
            assertEquals(ShipmentStatus.PICKED_UP, mapper.map("Picked"));
            assertEquals(ShipmentStatus.IN_TRANSIT, mapper.map("In Transit"));
            assertEquals(ShipmentStatus.OUT_FOR_DELIVERY, mapper.map("Out for Delivery"));
            assertEquals(ShipmentStatus.ON_HOLD, mapper.map("On Hold"));
            assertEquals(ShipmentStatus.DELIVERED, mapper.map("Delivered"));
            assertEquals(ShipmentStatus.PARTIAL_DELIVERED, mapper.map("Partial Delivered"));
            assertEquals(ShipmentStatus.DELIVERY_FAILED, mapper.map("Delivery Failed"));
            assertEquals(ShipmentStatus.RETURNING, mapper.map("Returning"));
            assertEquals(ShipmentStatus.RETURNED_TO_SENDER, mapper.map("Returned"));
            assertEquals(ShipmentStatus.CANCELLED, mapper.map("Cancelled"));
        }

        @Test
        @DisplayName("maps an unknown raw status to UNKNOWN and never fails")
        void unknownStatusNeverFails() {
            MockStatusMapper mapper = new MockStatusMapper(Courier.STEADFAST);
            assertEquals(ShipmentStatus.UNKNOWN, mapper.map("something-else"));
            assertEquals(ShipmentStatus.UNKNOWN, mapper.map(""));
            assertEquals(ShipmentStatus.UNKNOWN, mapper.map(null));
        }

        @Test
        @DisplayName("does not care about the spelling of the simulator")
        void spellingDoesNotMatter() {
            MockStatusMapper mapper = new MockStatusMapper(Courier.PATHAO);
            assertEquals(ShipmentStatus.OUT_FOR_DELIVERY, mapper.map("out_for_delivery"));
            assertEquals(ShipmentStatus.IN_TRANSIT, mapper.map("IN TRANSIT"));
            assertEquals(ShipmentStatus.DELIVERED, mapper.map("  Delivered  "));
        }
    }

    @Nested
    @DisplayName("the stub adapter of a courier that is not written yet")
    class Stub {

        @Test
        @DisplayName("never says that it is configured, so a booking is refused")
        void isNeverConfigured() {
            StubCourierAdapter adapter = new StubCourierAdapter(Courier.PATHAO);
            assertFalse(adapter.isConfigured());
            assertFalse(adapter.supportsCancel());
            assertEquals(Courier.PATHAO, adapter.courier());
        }

        @Test
        @DisplayName("refuses a booking with the clear not configured code")
        void refusesABooking() {
            StubCourierAdapter adapter = new StubCourierAdapter(Courier.STEADFAST);
            CourierNotConfiguredException failure =
                    assertThrows(
                            CourierNotConfiguredException.class,
                            () -> adapter.createShipment(request("ORD-1")));
            assertEquals("COURIER_NOT_CONFIGURED", failure.getErrorCode());
            assertEquals(409, failure.getHttpStatus());
        }

        @Test
        @DisplayName("refuses a tracking call and a lookup as well")
        void refusesTrackingAndLookup() {
            StubCourierAdapter adapter = new StubCourierAdapter(Courier.PATHAO);
            assertThrows(CourierNotConfiguredException.class, () -> adapter.track("MOCK-1"));
            assertThrows(
                    CourierNotConfiguredException.class, () -> adapter.findByMerchantRef("ORD-1"));
        }

        @Test
        @DisplayName("has no location directory and answers with an empty list")
        void hasNoLocationDirectory() {
            StubCourierAdapter adapter = new StubCourierAdapter(Courier.PATHAO);
            assertTrue(adapter.fetchCities().isEmpty());
            assertTrue(adapter.fetchZones("1").isEmpty());
            assertTrue(adapter.fetchAreas("298").isEmpty());
        }

        @Test
        @DisplayName("explains itself without naming a secret")
        void explainsItself() {
            StubCourierAdapter adapter = new StubCourierAdapter(Courier.PATHAO);
            CredentialCheck check = adapter.checkCredentials();
            assertFalse(check.configured());
            assertFalse(check.reachable());
            assertFalse(check.isUsable());
            assertNotNull(check.message());
            assertTrue(
                    check.message().toLowerCase(java.util.Locale.ROOT).contains("not implemented"),
                    "The message must say that the adapter is not written yet: " + check.message());
        }
    }

    @Nested
    @DisplayName("the simulated directory")
    class Directory {

        @Test
        @DisplayName("holds cities, zones and areas that belong together")
        void holdsADirectoryThatBelongsTogether() {
            List<LocationOption> cities = MockLocationDirectory.CITIES;
            List<LocationOption> zones = MockLocationDirectory.all();

            assertFalse(cities.isEmpty(), "The seeded directory must hold cities.");
            assertTrue(
                    cities.stream().allMatch(option -> option.parentExternalId() == null),
                    "A city has no parent.");
            assertTrue(
                    zones.stream().anyMatch(option -> option.kind().name().equals("ZONE")),
                    "The seeded directory must hold zones.");
            assertTrue(
                    zones.stream().anyMatch(option -> option.kind().name().equals("AREA")),
                    "The seeded directory must hold areas.");
        }

        @Test
        @DisplayName("gives every zone a city that exists")
        void everyZoneHasAKnownCity() {
            List<String> cityIds =
                    MockLocationDirectory.CITIES.stream().map(LocationOption::externalId).toList();
            for (LocationOption zone :
                    java.util.stream.Stream.concat(
                                    MockLocationDirectory.DHAKA_ZONES.stream(),
                                    MockLocationDirectory.OTHER_ZONES.stream())
                            .toList()) {
                assertTrue(
                        cityIds.contains(zone.parentExternalId()),
                        "The zone " + zone.name() + " has a city that does not exist.");
            }
        }
    }

    @Nested
    @DisplayName("the consignment number of the simulated courier")
    class Consignment {

        @Test
        @DisplayName("is the same for the same reference, so the lookup finds the parcel again")
        void isStableForTheSameReference() {
            assertEquals(
                    MockCourierAdapter.consignmentIdFor("ORD-000001"),
                    MockCourierAdapter.consignmentIdFor("ORD-000001"));
        }

        @Test
        @DisplayName("is different for another reference")
        void differsForAnotherReference() {
            assertFalse(
                    MockCourierAdapter.consignmentIdFor("ORD-000001")
                            .equals(MockCourierAdapter.consignmentIdFor("ORD-000002")));
        }

        @Test
        @DisplayName("never carries the reference in clear, so a log line stays safe")
        void isSafeToLog() {
            String consignment = MockCourierAdapter.consignmentIdFor("ORD-000001");
            assertFalse(consignment.contains("ORD-000001"));
            assertTrue(consignment.startsWith("MOCK-"));
        }

        @Test
        @DisplayName("gives every parcel a tracking code")
        void hasATrackingCode() {
            String tracking = MockCourierAdapter.trackingCodeFor("MOCK-ABC");
            assertTrue(tracking.startsWith("MOCK-"));
            assertTrue(tracking.contains("MOCK-ABC"));
        }
    }

    @Nested
    @DisplayName("the booking result of the simulated courier")
    class Booking {

        @Test
        @DisplayName("carries the consignment number, the reference and the COD amount")
        void carriesTheFacts() {
            BookingResult result =
                    new BookingResult(
                            Courier.PATHAO,
                            "MOCK-ABC",
                            "MOCK-MOCK-ABC",
                            "ORD-000001",
                            "Booked",
                            ShipmentStatus.BOOKED,
                            new BigDecimal("1000.00"));
            assertEquals("MOCK-ABC", result.consignmentId());
            assertEquals("ORD-000001", result.merchantRef());
            assertEquals(ShipmentStatus.BOOKED, result.status());
            assertEquals(0, new BigDecimal("1000.00").compareTo(result.codAmount()));
        }

        @Test
        @DisplayName("has a tracking result that carries the courier and the status")
        void trackingCarriesTheFacts() {
            TrackingResult result =
                    new TrackingResult(
                            Courier.PATHAO,
                            "MOCK-ABC",
                            "Delivered",
                            ShipmentStatus.DELIVERED,
                            null,
                            new BigDecimal("1000.00"),
                            null);
            assertEquals(ShipmentStatus.DELIVERED, result.status());
            assertNull(result.deliveryCharge());
        }
    }
}
