package com.merqo.shipping.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.merqo.common.money.Money;
import com.merqo.orders.domain.OrderStatus;
import com.merqo.orders.domain.PaymentTerms.PaymentMode;
import com.merqo.payments.domain.ExpectedPrepayment;
import com.merqo.payments.domain.OrderPaymentPosition;
import com.merqo.shipping.domain.BookingPrefillBuilder.PrefillLine;
import com.merqo.shipping.domain.BookingPrefillBuilder.Warning;
import com.merqo.shipping.domain.BookingRetryPolicy.Decision;
import com.merqo.shipping.domain.DeliveryCollectionPolicy.Flag;
import com.merqo.shipping.domain.LocationCandidate.LocationKind;

/**
 * Unit tests (no Spring) for the booking rules, the collection rules, the return rules and the
 * address matching of Phase 6.
 */
class ShippingBookingDomainTest {

    @Nested
    @DisplayName("the order sync")
    class OrderSync {

        @Test
        @DisplayName("moves a ready order to SHIPPED when the parcel moves")
        void pickupShipsTheOrder() {
            for (ShipmentStatus status :
                    List.of(
                            ShipmentStatus.PICKED_UP,
                            ShipmentStatus.IN_TRANSIT,
                            ShipmentStatus.OUT_FOR_DELIVERY)) {
                OrderShipmentSync.SyncDecision decision =
                        OrderShipmentSync.decide(OrderStatus.READY_TO_SHIP, status);
                assertEquals(OrderStatus.SHIPPED, decision.targetOrderStatus());
                assertTrue(decision.changesOrderStatus());
                assertFalse(decision.needsReview());
            }
        }

        @Test
        @DisplayName("delivers a shipped order and refuses a refused one")
        void deliveryAndRefusal() {
            assertEquals(
                    OrderStatus.DELIVERED,
                    OrderShipmentSync.decide(OrderStatus.SHIPPED, ShipmentStatus.DELIVERED)
                            .targetOrderStatus());
            assertEquals(
                    OrderStatus.REFUSED,
                    OrderShipmentSync.decide(OrderStatus.SHIPPED, ShipmentStatus.DELIVERY_FAILED)
                            .targetOrderStatus());
            assertEquals(
                    OrderStatus.REFUSED,
                    OrderShipmentSync.decide(OrderStatus.SHIPPED, ShipmentStatus.RETURNING)
                            .targetOrderStatus());
        }

        @Test
        @DisplayName("raises a review flag for a partial delivery and moves no order")
        void partialDeliveryNeedsReview() {
            OrderShipmentSync.SyncDecision decision =
                    OrderShipmentSync.decide(OrderStatus.SHIPPED, ShipmentStatus.PARTIAL_DELIVERED);
            assertNull(decision.targetOrderStatus());
            assertFalse(decision.changesOrderStatus());
            assertTrue(decision.needsReview());
        }

        @Test
        @DisplayName("moves no order when a parcel is cancelled")
        void cancellationMovesNoOrder() {
            OrderShipmentSync.SyncDecision decision =
                    OrderShipmentSync.decide(OrderStatus.READY_TO_SHIP, ShipmentStatus.CANCELLED);
            assertNull(decision.targetOrderStatus());
            assertFalse(decision.changesOrderStatus());
            assertFalse(decision.needsReview());
        }

        @Test
        @DisplayName("never moves an order that the transition table forbids")
        void forbiddenTransitionsAreNotProposed() {
            assertNull(
                    OrderShipmentSync.decide(OrderStatus.CONFIRMED, ShipmentStatus.DELIVERED)
                            .targetOrderStatus());
            assertNull(
                    OrderShipmentSync.decide(
                                    OrderStatus.PENDING_CONFIRMATION, ShipmentStatus.PICKED_UP)
                            .targetOrderStatus());
            assertNull(
                    OrderShipmentSync.decide(OrderStatus.DELIVERED, ShipmentStatus.IN_TRANSIT)
                            .targetOrderStatus());
            assertNull(
                    OrderShipmentSync.decide(OrderStatus.REFUSED, ShipmentStatus.RETURNING)
                            .targetOrderStatus());
        }

        @Test
        @DisplayName("never proposes the same status twice")
        void sameStatusIsNotProposed() {
            assertEquals(
                    OrderStatus.DELIVERED,
                    OrderShipmentSync.decide(OrderStatus.SHIPPED, ShipmentStatus.DELIVERED)
                            .targetOrderStatus());
            assertNull(
                    OrderShipmentSync.decide(OrderStatus.DELIVERED, ShipmentStatus.DELIVERED)
                            .targetOrderStatus());
        }
    }

    @Nested
    @DisplayName("the COD amount policy")
    class CodAmount {

        @Test
        @DisplayName("collects the cash the order still owes")
        void collectsTheOutstandingCash() {
            assertEquals(Money.of(800), CodAmountPolicy.amountToCollect(Money.of(800)));
            assertEquals(Money.ZERO, CodAmountPolicy.amountToCollect(Money.ZERO));
            assertEquals(Money.ZERO, CodAmountPolicy.amountToCollect(null));
        }

        @Test
        @DisplayName("flags a fraction that a courier cannot be given exactly")
        void flagsAFraction() {
            assertTrue(CodAmountPolicy.isFractional(Money.parse("100.50")));
            assertFalse(CodAmountPolicy.isFractional(Money.parse("100.00")));
            assertFalse(CodAmountPolicy.isFractional(Money.ZERO));
            assertFalse(CodAmountPolicy.isFractional(null));
            assertEquals(Money.of(100), CodAmountPolicy.wholePart(Money.parse("100.75")));
        }
    }

    @Nested
    @DisplayName("the ready for shipment guard")
    class ReadyGuard {

        private OrderPaymentPosition position(boolean satisfied) {
            ExpectedPrepayment expected =
                    ExpectedPrepayment.from(
                            PaymentMode.ADVANCE_COD,
                            Money.of(2000),
                            Money.of(1000),
                            Money.of(1000));
            return OrderPaymentPosition.compute(
                    expected,
                    satisfied ? Money.of(1000) : Money.ZERO,
                    Money.ZERO,
                    Money.ZERO,
                    Money.ZERO,
                    Money.ZERO,
                    Money.ZERO,
                    Money.ZERO,
                    Money.ZERO);
        }

        @Test
        @DisplayName("allows a settled order with a valid phone number")
        void allowsASettledOrder() {
            assertTrue(
                    ReadyForShipmentGuard.isReady(
                            OrderStatus.CONFIRMED, position(true), "01712345678"));
        }

        @Test
        @DisplayName("refuses an order whose payment is not settled")
        void refusesAnUnsettledOrder() {
            assertFalse(
                    ReadyForShipmentGuard.isReady(
                            OrderStatus.CONFIRMED, position(false), "01712345678"));
            assertEquals(
                    "PAYMENT_NOT_READY",
                    assertThrows(
                                    ShippingRuleException.class,
                                    () ->
                                            ReadyForShipmentGuard.requireReady(
                                                    OrderStatus.CONFIRMED,
                                                    position(false),
                                                    "01712345678"))
                            .getErrorCode());
        }

        @Test
        @DisplayName("refuses an order without a valid phone number")
        void refusesAMissingPhoneNumber() {
            assertFalse(ReadyForShipmentGuard.isReady(OrderStatus.CONFIRMED, position(true), null));
            assertFalse(ReadyForShipmentGuard.isReady(OrderStatus.CONFIRMED, position(true), " "));
            assertEquals(
                    "INVALID_PHONE",
                    assertThrows(
                                    ShippingRuleException.class,
                                    () ->
                                            ReadyForShipmentGuard.requireReady(
                                                    OrderStatus.CONFIRMED, position(true), null))
                            .getErrorCode());
        }

        @Test
        @DisplayName("refuses an order that is not confirmed")
        void refusesAnotherStatus() {
            assertFalse(
                    ReadyForShipmentGuard.isReady(
                            OrderStatus.PENDING_CONFIRMATION, position(true), "01712345678"));
            assertFalse(
                    ReadyForShipmentGuard.isReady(
                            OrderStatus.READY_TO_SHIP, position(true), "01712345678"));
        }
    }

    @Nested
    @DisplayName("the prefill builder")
    class Prefill {

        @Test
        @DisplayName("fills in the recipient, the phone number and the summary")
        void fillsTheForm() {
            BookingPrefillBuilder.BookingPrefill prefill =
                    BookingPrefillBuilder.build(
                            Courier.STEADFAST,
                            "Rafiqul Islam",
                            "+8801712345678",
                            "House 12, Road 4, Dhanmondi",
                            List.of(
                                    new PrefillLine("Black Tee (M)", 2),
                                    new PrefillLine("Blue Tee (L)", 1)),
                            0.5,
                            Money.of(1000),
                            true,
                            true,
                            "ORD-000001",
                            "Call before delivery");
            assertEquals("Rafiqul Islam", prefill.recipientName());
            assertEquals("01712345678", prefill.recipientPhone());
            assertEquals("2 x Black Tee (M), 1 x Blue Tee (L)", prefill.itemSummary());
            assertEquals(Money.of(1000), prefill.codAmount());
            assertEquals("ORD-000001", prefill.merchantRef());
            assertEquals(0.5, prefill.weightKg());
            assertTrue(prefill.warnings().isEmpty());
        }

        @Test
        @DisplayName("warns about an invalid phone, an unpaid order and an unmatched location")
        void warnsAboutTheProblems() {
            BookingPrefillBuilder.BookingPrefill prefill =
                    BookingPrefillBuilder.build(
                            Courier.PATHAO,
                            "Rafiqul Islam",
                            "0171-BAD",
                            "House 12",
                            List.of(new PrefillLine("Black Tee (M)", 1)),
                            0.5,
                            Money.of(100),
                            false,
                            false,
                            "ORD-000001",
                            null);
            assertTrue(prefill.warnings().contains(Warning.INVALID_PHONE));
            assertTrue(prefill.warnings().contains(Warning.PAYMENT_NOT_READY));
            assertTrue(prefill.warnings().contains(Warning.UNMATCHED_LOCATION));
            assertEquals("", prefill.recipientPhone());
        }

        @Test
        @DisplayName("does not warn about a location for a courier without a directory")
        void noLocationWarningWithoutDirectory() {
            BookingPrefillBuilder.BookingPrefill prefill =
                    BookingPrefillBuilder.build(
                            Courier.STEADFAST,
                            "Rafiqul Islam",
                            "01712345678",
                            "House 12",
                            List.of(new PrefillLine("Black Tee (M)", 1)),
                            0.5,
                            Money.ZERO,
                            true,
                            false,
                            "ORD-000001",
                            null);
            assertFalse(prefill.warnings().contains(Warning.UNMATCHED_LOCATION));
        }

        @Test
        @DisplayName("shortens a long summary to the limit of the courier")
        void shortensALongSummary() {
            List<PrefillLine> manyLines = new java.util.ArrayList<>();
            for (int index = 1; index <= 12; index++) {
                manyLines.add(new PrefillLine("Product Number " + index, 1));
            }
            String summary = BookingPrefillBuilder.itemSummary(manyLines, Courier.PATHAO);
            assertTrue(
                    summary.length() <= Courier.PATHAO.getMaxItemSummaryLength(),
                    "The summary must fit the limit of the courier.");
            assertTrue(summary.endsWith("..."));
            assertTrue(summary.startsWith("1 x Product Number 1"));
        }

        @Test
        @DisplayName("keeps a short summary as it is")
        void keepsAShortSummary() {
            assertEquals(
                    "1 x Tee",
                    BookingPrefillBuilder.itemSummary(
                            List.of(new PrefillLine("Tee", 1)), Courier.PATHAO));
            assertEquals("", BookingPrefillBuilder.itemSummary(List.of(), Courier.PATHAO));
            assertEquals("", BookingPrefillBuilder.itemSummary(null, Courier.PATHAO));
        }
    }

    @Nested
    @DisplayName("the retry policy")
    class Retry {

        @Test
        @DisplayName("allows a new attempt after a failure")
        void allowsRetryAfterFailure() {
            assertEquals(
                    Decision.RETRY_ALLOWED,
                    BookingRetryPolicy.decide(BookingOutcome.FAILED, false));
            assertTrue(BookingOutcome.FAILED.allowsNewAttempt());
        }

        @Test
        @DisplayName("refuses a new attempt after an unknown outcome")
        void refusesRetryAfterUnknown() {
            assertEquals(
                    Decision.RETRY_REFUSED,
                    BookingRetryPolicy.decide(BookingOutcome.UNKNOWN, false));
            assertTrue(BookingOutcome.UNKNOWN.requiresLookup());
        }

        @Test
        @DisplayName("returns the old result for the same idempotency key")
        void sameKeyReturnsTheOldResult() {
            assertEquals(
                    Decision.RETURN_EXISTING_RESULT,
                    BookingRetryPolicy.decide(BookingOutcome.SUCCEEDED, true));
            assertEquals(
                    Decision.RETURN_EXISTING_RESULT,
                    BookingRetryPolicy.decide(BookingOutcome.FAILED, true));
            assertEquals(
                    Decision.RETURN_EXISTING_RESULT,
                    BookingRetryPolicy.decide(BookingOutcome.UNKNOWN, true));
        }

        @Test
        @DisplayName("keeps a running attempt as it is")
        void runningAttemptIsNotRetried() {
            assertEquals(
                    Decision.RETRY_REFUSED,
                    BookingRetryPolicy.decide(BookingOutcome.REQUESTED, false));
        }

        @Test
        @DisplayName("adopts the parcel after a lookup that found it")
        void lookupAdoptsTheParcel() {
            assertEquals(
                    BookingOutcome.SUCCEEDED,
                    BookingRetryPolicy.stateAfterLookup(BookingOutcome.UNKNOWN, true));
            assertEquals(
                    Decision.RETURN_EXISTING_RESULT,
                    BookingRetryPolicy.decideAfterLookup(BookingOutcome.UNKNOWN, true));
        }

        @Test
        @DisplayName("releases the attempt after a lookup that found nothing")
        void lookupReleasesTheAttempt() {
            assertEquals(
                    BookingOutcome.FAILED,
                    BookingRetryPolicy.stateAfterLookup(BookingOutcome.UNKNOWN, false));
            assertEquals(
                    Decision.RETRY_ALLOWED,
                    BookingRetryPolicy.decideAfterLookup(BookingOutcome.UNKNOWN, false));
        }
    }

    @Nested
    @DisplayName("the delivery collection policy")
    class Collection {

        @Test
        @DisplayName("records the amount the courier reported")
        void recordsTheReportedAmount() {
            DeliveryCollectionPolicy.CollectionDecision decision =
                    DeliveryCollectionPolicy.decide(
                            Money.of(1000), Money.ZERO, Money.of(1000), Money.of(1000));
            assertEquals(Money.of(1000), decision.amountToCollect());
            assertFalse(decision.hasFlag(Flag.COLLECTED_MISMATCH));
        }

        @Test
        @DisplayName("falls back to the amount of the shipment when nothing was reported")
        void fallsBackToTheShipmentAmount() {
            DeliveryCollectionPolicy.CollectionDecision decision =
                    DeliveryCollectionPolicy.decide(
                            Money.of(1000), Money.ZERO, Money.of(1000), null);
            assertEquals(Money.of(1000), decision.amountToCollect());
            assertFalse(decision.hasFlag(Flag.COLLECTED_MISMATCH));
        }

        @Test
        @DisplayName("flags a collected amount that differs from the expected one")
        void flagsAMismatch() {
            DeliveryCollectionPolicy.CollectionDecision decision =
                    DeliveryCollectionPolicy.decide(
                            Money.of(1000), Money.ZERO, Money.of(1000), Money.of(900));
            assertEquals(Money.of(900), decision.amountToCollect());
            assertTrue(decision.hasFlag(Flag.COLLECTED_MISMATCH));
        }

        @Test
        @DisplayName("never collects more than the order still expects")
        void capsTheAmount() {
            DeliveryCollectionPolicy.CollectionDecision decision =
                    DeliveryCollectionPolicy.decide(
                            Money.of(1000), Money.of(400), Money.of(1000), Money.of(1000));
            assertEquals(Money.of(600), decision.amountToCollect());
            assertTrue(decision.hasFlag(Flag.COLLECTED_MISMATCH));
        }

        @Test
        @DisplayName("collects nothing when the order expects nothing")
        void collectsNothingWithoutCod() {
            DeliveryCollectionPolicy.CollectionDecision decision =
                    DeliveryCollectionPolicy.decide(
                            Money.ZERO, Money.ZERO, Money.ZERO, Money.of(500));
            assertEquals(Money.ZERO, decision.amountToCollect());
            assertFalse(decision.hasFlag(Flag.COLLECTED_MISMATCH));
        }
    }

    @Nested
    @DisplayName("the return rules")
    class Returns {

        @Test
        @DisplayName("knows how many pieces may still come back")
        void knowsTheOutstandingQuantity() {
            ShipmentReturnRules.ReturnPosition position =
                    ShipmentReturnRules.position(Map.of(1L, 3, 2L, 1), Map.of(1L, 1), false);
            assertEquals(2, position.lines()[0].receivableQuantity());
            assertEquals(1, position.lines()[1].receivableQuantity());
            assertEquals(3, position.outstandingQuantity());
            assertFalse(position.isComplete());
        }

        @Test
        @DisplayName("is complete when everything came back")
        void completeWhenEverythingCameBack() {
            ShipmentReturnRules.ReturnPosition position =
                    ShipmentReturnRules.position(Map.of(1L, 2), Map.of(1L, 2), false);
            assertTrue(position.isComplete());
            assertEquals(0, position.outstandingQuantity());
        }

        @Test
        @DisplayName("is complete when the return was closed short")
        void completeWhenClosedShort() {
            ShipmentReturnRules.ReturnPosition position =
                    ShipmentReturnRules.position(Map.of(1L, 2), Map.of(1L, 0), true);
            assertTrue(position.isComplete());
        }

        @Test
        @DisplayName("refuses a quantity of zero or less")
        void refusesANonPositiveQuantity() {
            ShipmentReturnRules.ReturnLine line = new ShipmentReturnRules.ReturnLine(1L, 2, 0);
            assertEquals(
                    "VALIDATION_FAILED",
                    assertThrows(
                                    ShippingRuleException.class,
                                    () -> ShipmentReturnRules.requireReceivable(line, 0))
                            .getErrorCode());
            assertEquals(
                    "VALIDATION_FAILED",
                    assertThrows(
                                    ShippingRuleException.class,
                                    () -> ShipmentReturnRules.requireReceivable(line, -1))
                            .getErrorCode());
        }

        @Test
        @DisplayName("refuses a quantity above the outstanding one")
        void refusesTooMuch() {
            ShipmentReturnRules.ReturnLine line = new ShipmentReturnRules.ReturnLine(1L, 2, 1);
            assertEquals(
                    "RETURN_QUANTITY_EXCEEDED",
                    assertThrows(
                                    ShippingRuleException.class,
                                    () -> ShipmentReturnRules.requireReceivable(line, 2))
                            .getErrorCode());
            ShipmentReturnRules.requireReceivable(line, 1);
        }
    }

    @Nested
    @DisplayName("the address matcher")
    class Matching {

        private List<LocationCandidate> candidates() {
            return List.of(
                    new LocationCandidate(LocationKind.CITY, "1", "Dhaka", null, 0),
                    new LocationCandidate(LocationKind.ZONE, "1070", "Abdullahpur Uttara", "1", 0),
                    new LocationCandidate(LocationKind.ZONE, "298", "Dhanmondi", "1", 0));
        }

        @Test
        @DisplayName("scores an exact name as a clear match")
        void scoresAnExactName() {
            assertEquals(1.0, AddressMatcher.score("Dhanmondi", "dhanmondi"));
            assertEquals(0.9, AddressMatcher.score("Dhanmondi", "house 12 dhanmondi dhaka"));
        }

        @Test
        @DisplayName("catches a misspelling")
        void catchesAMisspelling() {
            double score = AddressMatcher.score("Dhanmondi", "Dhanmondy");
            assertTrue(score > 0.5, "A misspelling must still score, but was " + score);
        }

        @Test
        @DisplayName("scores a name that shares nothing as zero")
        void scoresNothingAsZero() {
            assertEquals(0.0, AddressMatcher.score("Dhanmondi", "Sylhet zindabazar"));
        }

        @Test
        @DisplayName("ranks the candidates with the best one first")
        void ranksTheCandidates() {
            List<LocationCandidate> ranked =
                    AddressMatcher.rankKind(
                            "Dhaka",
                            "House 12, Road 4, Dhanmondi",
                            candidates(),
                            LocationKind.ZONE);
            assertEquals("Dhanmondi", ranked.getFirst().name());
            assertTrue(ranked.getFirst().score() > ranked.get(1).score());
        }

        @Test
        @DisplayName("keeps the kinds apart, because the dropdowns are apart")
        void keepsTheKindsApart() {
            List<LocationCandidate> ranked =
                    AddressMatcher.rank("Dhaka", "House 12, Road 4, Dhanmondi", candidates());
            assertEquals(LocationKind.CITY, ranked.getFirst().kind());
            assertEquals("Dhaka", ranked.getFirst().name());
        }

        @Test
        @DisplayName("chooses the best candidate only when it is clearly better")
        void choosesOnlyAClearBest() {
            List<LocationCandidate> ranked =
                    AddressMatcher.rankKind(
                            "Dhaka",
                            "House 12, Road 4, Dhanmondi",
                            candidates(),
                            LocationKind.ZONE);
            assertNotNull(AddressMatcher.autoSelect(ranked));
            assertNull(AddressMatcher.autoSelect(List.of()));
            assertNull(AddressMatcher.autoSelect(null));
        }

        @Test
        @DisplayName("does not choose when two candidates are equally good")
        void doesNotChooseBetweenEquals() {
            List<LocationCandidate> ambiguous =
                    List.of(
                            new LocationCandidate(LocationKind.ZONE, "1", "Dhanmondi", "1", 0.9),
                            new LocationCandidate(LocationKind.ZONE, "2", "Dhanmondi", "1", 0.9));
            List<LocationCandidate> ranked =
                    AddressMatcher.rankKind("Dhanmondi", "Dhanmondi", ambiguous, LocationKind.ZONE);
            assertNull(AddressMatcher.autoSelect(ranked));
        }

        @Test
        @DisplayName("does not choose when the best score is too low")
        void doesNotChooseALowScore() {
            List<LocationCandidate> weak =
                    List.of(
                            new LocationCandidate(LocationKind.ZONE, "1", "Uttara", "1", 0.6),
                            new LocationCandidate(LocationKind.ZONE, "2", "Mirpur", "1", 0.4));
            List<LocationCandidate> ranked =
                    AddressMatcher.rankKind("Dhanmondi", "Dhanmondi", weak, LocationKind.ZONE);
            assertNull(AddressMatcher.autoSelect(ranked));
        }
    }

    @Nested
    @DisplayName("the registry")
    class Registry {

        @Test
        @DisplayName("hands out the provider of the courier and never fails")
        void handsOutTheProvider() {
            CourierProvider pathao =
                    new CourierProvider() {
                        @Override
                        public Courier courier() {
                            return Courier.PATHAO;
                        }

                        @Override
                        public boolean isConfigured() {
                            return false;
                        }

                        @Override
                        public boolean supportsCancel() {
                            return true;
                        }

                        @Override
                        public BookingResult createShipment(BookingRequest request) {
                            throw new CourierUnavailableException("not used");
                        }

                        @Override
                        public java.util.Optional<BookingResult> findByMerchantRef(String ref) {
                            return java.util.Optional.empty();
                        }

                        @Override
                        public TrackingResult track(String consignmentId) {
                            throw new CourierUnavailableException("not used");
                        }

                        @Override
                        public CancelResult cancel(String consignmentId) {
                            throw new CourierUnavailableException("not used");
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
                                    Courier.PATHAO, false, false, "no credentials");
                        }
                    };
            CourierProviderRegistry registry = new CourierProviderRegistry(pathao);
            assertNotNull(registry.provider(Courier.PATHAO));
            assertNull(registry.provider(Courier.STEADFAST));
            assertFalse(registry.isConfigured(Courier.PATHAO));
            assertFalse(registry.isConfigured(Courier.STEADFAST));
        }
    }

    @Nested
    @DisplayName("the courier failures")
    class Failures {

        @Test
        @DisplayName("carry the right code and status")
        void failureCodes() {
            CourierUnavailableException unavailable = new CourierUnavailableException("down");
            assertEquals("COURIER_UNAVAILABLE", unavailable.getErrorCode());
            assertEquals(503, unavailable.getHttpStatus());
            assertTrue(unavailable.isOutcomeUnknown());

            CourierRejectedException rejected = new CourierRejectedException("bad address");
            assertEquals("COURIER_REJECTED", rejected.getErrorCode());
            assertEquals(422, rejected.getHttpStatus());
            assertFalse(rejected.isRetryable());

            CourierAuthException auth = new CourierAuthException("bad key");
            assertEquals("COURIER_AUTH_FAILED", auth.getErrorCode());
            assertEquals(502, auth.getHttpStatus());
        }

        @Test
        @DisplayName("are all a courier failure")
        void shareTheBaseType() {
            assertTrue(new CourierUnavailableException("x") instanceof CourierException);
            assertTrue(new CourierRejectedException("x") instanceof CourierException);
            assertTrue(new CourierAuthException("x") instanceof CourierException);
        }
    }

    @Nested
    @DisplayName("the booking request")
    class Request {

        @Test
        @DisplayName("knows whether it carries the location identifiers")
        void knowsItsLocationIds() {
            BookingRequest request =
                    new BookingRequest(
                            Courier.PATHAO,
                            "ORD-1",
                            "Rafiq",
                            "01712345678",
                            "Dhanmondi",
                            "1",
                            "298",
                            "37",
                            "1 x Tee",
                            new BigDecimal("0.5"),
                            new BigDecimal("1000"),
                            null);
            assertTrue(request.hasLocationIds());

            BookingRequest withoutZone =
                    new BookingRequest(
                            Courier.PATHAO,
                            "ORD-1",
                            "Rafiq",
                            "01712345678",
                            "Dhanmondi",
                            "1",
                            null,
                            null,
                            "1 x Tee",
                            new BigDecimal("0.5"),
                            new BigDecimal("1000"),
                            null);
            assertFalse(withoutZone.hasLocationIds());
        }
    }
}
