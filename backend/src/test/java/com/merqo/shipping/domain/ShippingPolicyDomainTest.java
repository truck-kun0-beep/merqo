package com.merqo.shipping.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.merqo.orders.domain.OrderStatus;

/**
 * Unit tests (no Spring) for the policies that decide how old a parcel may get, how the order moves
 * with the parcel, and how much cash the courier collects.
 *
 * <p>Every test names the formula it proves, so a failure says what broke.
 */
class ShippingPolicyDomainTest {

    @Nested
    @DisplayName("the stale shipment policy")
    class Stale {

        private Clock clockAt(Instant instant) {
            return Clock.fixed(instant, ZoneOffset.UTC);
        }

        @Test
        @DisplayName("a parcel seen on the twentieth is not stale on the twenty first")
        void oneDayOldIsNotStale() {
            Clock clock = clockAt(Instant.parse("2026-11-20T18:00:00Z"));

            assertFalse(
                    StaleShipmentPolicy.isStale(
                            ShipmentStatus.IN_TRANSIT,
                            Instant.parse("2026-11-19T18:00:00Z"),
                            2,
                            clock),
                    "A parcel that was seen yesterday is not stale yet.");
        }

        @Test
        @DisplayName("the Asia/Dhaka day boundary decides, so 17:59:59 UTC is still the old day")
        void dhakaDayBoundaryDecides() {
            Clock clock = clockAt(Instant.parse("2026-11-20T18:00:00Z"));

            assertTrue(
                    StaleShipmentPolicy.isStale(
                            ShipmentStatus.IN_TRANSIT,
                            Instant.parse("2026-11-19T17:59:59Z"),
                            2,
                            clock),
                    "At 17:59:59 UTC the event is still on the nineteenth in Dhaka, so it is stale.");
            assertFalse(
                    StaleShipmentPolicy.isStale(
                            ShipmentStatus.IN_TRANSIT,
                            Instant.parse("2026-11-19T18:00:00Z"),
                            2,
                            clock),
                    "At 18:00:00 UTC the event belongs to the twentieth in Dhaka, so it is not stale.");
        }

        @Test
        @DisplayName("a finished parcel is never stale")
        void aFinishedParcelIsNeverStale() {
            Clock clock = clockAt(Instant.parse("2026-12-01T18:00:00Z"));

            assertFalse(
                    StaleShipmentPolicy.isStale(
                            ShipmentStatus.DELIVERED,
                            Instant.parse("2026-11-01T18:00:00Z"),
                            1,
                            clock),
                    "A delivered parcel is not waiting for anything.");
        }

        @Test
        @DisplayName("a parcel without any event is stale at once")
        void aParcelWithoutAnEventIsStale() {
            Clock clock = clockAt(Instant.parse("2026-11-20T18:00:00Z"));

            assertTrue(
                    StaleShipmentPolicy.isStale(ShipmentStatus.BOOKED, null, 5, clock),
                    "A parcel nobody heard of is stale.");
        }

        @Test
        @DisplayName("falls back to five days when the setting is not a number of days")
        void fallsBackToTheDefault() {
            Clock clock = clockAt(Instant.parse("2026-11-20T18:00:00Z"));

            assertFalse(
                    StaleShipmentPolicy.isStale(
                            ShipmentStatus.IN_TRANSIT,
                            Instant.parse("2026-11-18T18:00:00Z"),
                            0,
                            clock),
                    "Two days is less than the default of five days.");
        }
    }

    @Nested
    @DisplayName("the order sync")
    class OrderSync {

        @Test
        @DisplayName("the order moves exactly when the transition table allows it")
        void movesOnlyWhenAllowed() {
            for (OrderStatus orderStatus : OrderStatus.values()) {
                for (ShipmentStatus shipmentStatus : ShipmentStatus.values()) {
                    OrderShipmentSync.SyncDecision decision =
                            OrderShipmentSync.decide(orderStatus, shipmentStatus);
                    if (decision.targetOrderStatus() == null) {
                        continue;
                    }
                    assertTrue(
                            com.merqo.orders.domain.OrderTransitions.canTransition(
                                    orderStatus, decision.targetOrderStatus()),
                            orderStatus
                                    + " -> "
                                    + decision.targetOrderStatus()
                                    + " must be allowed");
                    assertFalse(
                            decision.targetOrderStatus() == orderStatus,
                            "The order must never be moved to the status it already has.");
                }
            }
        }

        @Test
        @DisplayName("the first three moving statuses ship the order, and nothing else does")
        void onlyTheMovingStatusesShipTheOrder() {
            for (ShipmentStatus shipmentStatus : ShipmentStatus.values()) {
                OrderShipmentSync.SyncDecision decision =
                        OrderShipmentSync.decide(OrderStatus.READY_TO_SHIP, shipmentStatus);
                boolean shipping =
                        shipmentStatus == ShipmentStatus.PICKED_UP
                                || shipmentStatus == ShipmentStatus.IN_TRANSIT
                                || shipmentStatus == ShipmentStatus.OUT_FOR_DELIVERY;
                assertEquals(
                        shipping ? OrderStatus.SHIPPED : null,
                        decision.targetOrderStatus(),
                        shipmentStatus
                                + " must "
                                + (shipping ? "ship" : "not ship")
                                + " the order.");
            }
        }

        @Test
        @DisplayName("only a partial delivery asks for a review")
        void onlyAPartialDeliveryNeedsAReview() {
            for (ShipmentStatus shipmentStatus : ShipmentStatus.values()) {
                OrderShipmentSync.SyncDecision decision =
                        OrderShipmentSync.decide(OrderStatus.SHIPPED, shipmentStatus);
                assertEquals(
                        shipmentStatus == ShipmentStatus.PARTIAL_DELIVERED,
                        decision.needsReview(),
                        shipmentStatus
                                + " must "
                                + (shipmentStatus == ShipmentStatus.PARTIAL_DELIVERED
                                        ? "ask for a review"
                                        : "not ask for a review"));
            }
        }

        @Test
        @DisplayName("a missing order status or shipment status proposes nothing")
        void nothingWithoutBoth() {
            assertNull(
                    OrderShipmentSync.decide(null, ShipmentStatus.DELIVERED).targetOrderStatus());
            assertNull(OrderShipmentSync.decide(OrderStatus.SHIPPED, null).targetOrderStatus());
        }
    }

    @Nested
    @DisplayName("the COD amount policy")
    class CodAmount {

        @Test
        @DisplayName("a prepaid order collects nothing")
        void prepaidCollectsNothing() {
            assertEquals(
                    com.merqo.common.money.Money.ZERO,
                    CodAmountPolicy.amountToCollect(com.merqo.common.money.Money.ZERO));
        }

        @Test
        @DisplayName("a cash on delivery order collects what it owes")
        void codCollectsWhatItOwes() {
            assertEquals(
                    com.merqo.common.money.Money.of(1500),
                    CodAmountPolicy.amountToCollect(com.merqo.common.money.Money.of(1500)));
        }

        @Test
        @DisplayName("a fraction is flagged, because a courier takes whole taka")
        void aFractionIsFlagged() {
            assertTrue(CodAmountPolicy.isFractional(com.merqo.common.money.Money.parse("1500.75")));
            assertEquals(
                    com.merqo.common.money.Money.of(1500),
                    CodAmountPolicy.wholePart(com.merqo.common.money.Money.parse("1500.75")));
        }
    }

    @Nested
    @DisplayName("the courier identity")
    class CourierIdentity {

        @Test
        @DisplayName("only Pathao needs the location identifiers")
        void onlyPathaoNeedsLocations() {
            assertTrue(Courier.PATHAO.needsLocationIds());
            assertFalse(Courier.STEADFAST.needsLocationIds());
            assertEquals("Pathao", Courier.PATHAO.getDisplayName());
            assertEquals("Steadfast", Courier.STEADFAST.getDisplayName());
        }

        @Test
        @DisplayName("an unknown courier is refused with a clear message")
        void anUnknownCourierIsRefused() {
            assertEquals(
                    "VALIDATION_FAILED",
                    org.junit.jupiter.api.Assertions.assertThrows(
                                    ShippingRuleException.class,
                                    () -> Courier.fromString("Sundarban"))
                            .getErrorCode());
            assertEquals(Courier.STEADFAST, Courier.fromString("steadfast"));
        }
    }

    @Nested
    @DisplayName("the booking prefill")
    class Prefill {

        @Test
        @DisplayName("a long summary is shortened and marked with an ellipsis")
        void aLongSummaryIsShortened() {
            List<BookingPrefillBuilder.PrefillLine> lines = new java.util.ArrayList<>();
            for (int index = 1; index <= 30; index++) {
                lines.add(
                        new BookingPrefillBuilder.PrefillLine(
                                "A very long product name " + index, 2));
            }
            String summary = BookingPrefillBuilder.itemSummary(lines, Courier.STEADFAST);

            assertTrue(summary.length() <= Courier.STEADFAST.getMaxItemSummaryLength());
            assertTrue(summary.endsWith("..."));
        }

        @Test
        @DisplayName("the summary reads like a shopping list")
        void theSummaryReadsLikeAShoppingList() {
            assertEquals(
                    "2 x Black Tee (M), 1 x Blue Tee (L)",
                    BookingPrefillBuilder.itemSummary(
                            List.of(
                                    new BookingPrefillBuilder.PrefillLine("Black Tee (M)", 2),
                                    new BookingPrefillBuilder.PrefillLine("Blue Tee (L)", 1)),
                            Courier.STEADFAST));
        }

        @Test
        @DisplayName("an invalid phone number becomes a warning, never an exception")
        void anInvalidPhoneBecomesAWarning() {
            BookingPrefillBuilder.BookingPrefill prefill =
                    BookingPrefillBuilder.build(
                            Courier.STEADFAST,
                            "Rafiqul Islam",
                            "0171-BAD",
                            "House 12",
                            List.of(new BookingPrefillBuilder.PrefillLine("Black Tee (M)", 1)),
                            0.5,
                            com.merqo.common.money.Money.of(100),
                            true,
                            true,
                            "ORD-000001",
                            null);

            assertTrue(prefill.warnings().contains(BookingPrefillBuilder.Warning.INVALID_PHONE));
            assertEquals("", prefill.recipientPhone());
        }
    }

    @Nested
    @DisplayName("the credential check")
    class Credentials {

        @Test
        @DisplayName("a courier is usable only when it is configured and answered")
        void usableNeedsBoth() {
            assertTrue(new CredentialCheck(Courier.PATHAO, true, true, null).isUsable());
            assertFalse(new CredentialCheck(Courier.PATHAO, true, false, "down").isUsable());
            assertFalse(new CredentialCheck(Courier.PATHAO, false, true, null).isUsable());
        }
    }

    @Nested
    @DisplayName("the shipment flags")
    class Flags {

        @Test
        @DisplayName("a difference between the expected and the collected amount is a mismatch")
        void aDifferenceIsAMismatch() {
            assertTrue(
                    ShipmentFlags.isCollectedMismatch(
                            com.merqo.common.money.Money.of(1000),
                            com.merqo.common.money.Money.of(900)));
            assertFalse(
                    ShipmentFlags.isCollectedMismatch(
                            com.merqo.common.money.Money.of(1000),
                            com.merqo.common.money.Money.of(1000)));
            assertFalse(ShipmentFlags.isCollectedMismatch(null, null));
        }
    }

    @Nested
    @DisplayName("the shipment status")
    class Status {

        @Test
        @DisplayName("a parcel that is still on its way is active")
        void aParcelOnItsWayIsActive() {
            assertTrue(ShipmentStatus.BOOKED.isActive());
            assertTrue(ShipmentStatus.IN_TRANSIT.isActive());
            assertTrue(ShipmentStatus.RETURNING.isActive());
            assertFalse(ShipmentStatus.DELIVERED.isActive());
            assertFalse(ShipmentStatus.CANCELLED.isActive());
        }

        @Test
        @DisplayName("the rank grows with the journey")
        void theRankGrowsWithTheJourney() {
            assertTrue(ShipmentStatus.BOOKED.getRank() < ShipmentStatus.PICKED_UP.getRank());
            assertTrue(ShipmentStatus.PICKED_UP.getRank() < ShipmentStatus.IN_TRANSIT.getRank());
            assertTrue(
                    ShipmentStatus.IN_TRANSIT.getRank()
                            < ShipmentStatus.OUT_FOR_DELIVERY.getRank());
        }

        @Test
        @DisplayName("the delivery and the return are final for the courier")
        void theFinalOnesAreFinal() {
            assertTrue(ShipmentStatus.DELIVERED.isTerminalForCourier());
            assertTrue(ShipmentStatus.RETURNED_TO_SENDER.isTerminalForCourier());
            assertTrue(ShipmentStatus.CANCELLED.isTerminalForCourier());
            assertFalse(ShipmentStatus.PARTIAL_DELIVERED.isTerminalForCourier());
        }
    }

    @Nested
    @DisplayName("the location option")
    class Locations {

        @Test
        @DisplayName("an option becomes a candidate without a score")
        void anOptionBecomesACandidate() {
            LocationOption option =
                    new LocationOption(
                            LocationCandidate.LocationKind.ZONE, "298", "Dhanmondi", "1");
            LocationCandidate candidate = option.toCandidate();

            assertEquals(LocationCandidate.LocationKind.ZONE, candidate.kind());
            assertEquals("298", candidate.externalId());
            assertEquals(0.0, candidate.score());
            assertNotNull(candidate);
        }
    }
}
