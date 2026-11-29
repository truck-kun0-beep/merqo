package com.merqo.shipping.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Unit tests (no Spring) for the courier identity, the shipment statuses and the status
 * progression.
 */
class ShipmentStatusDomainTest {

    @Nested
    @DisplayName("the courier")
    class CourierIdentity {

        @Test
        @DisplayName("knows its display name and whether it needs location identifiers")
        void courierKnowsItsOwnShape() {
            assertEquals("Pathao", Courier.PATHAO.getDisplayName());
            assertEquals("Steadfast", Courier.STEADFAST.getDisplayName());
            assertTrue(Courier.PATHAO.needsLocationIds());
            assertFalse(Courier.STEADFAST.needsLocationIds());
            assertTrue(Courier.PATHAO.getMaxItemSummaryLength() > 0);
            assertTrue(Courier.STEADFAST.getMaxItemSummaryLength() > 0);
        }

        @Test
        @DisplayName("is parsed case-insensitively and refuses an unknown name")
        void courierParsing() {
            assertEquals(Courier.PATHAO, Courier.fromString("pathao"));
            assertEquals(Courier.STEADFAST, Courier.fromString("  Steadfast "));
            assertEquals(
                    "VALIDATION_FAILED",
                    assertThrows(ShippingRuleException.class, () -> Courier.fromString("redx"))
                            .getErrorCode());
            assertEquals(
                    "VALIDATION_FAILED",
                    assertThrows(ShippingRuleException.class, () -> Courier.fromString(" "))
                            .getErrorCode());
            assertEquals(
                    "VALIDATION_FAILED",
                    assertThrows(ShippingRuleException.class, () -> Courier.fromString(null))
                            .getErrorCode());
        }
    }

    @Nested
    @DisplayName("the shipment status")
    class StatusShape {

        @Test
        @DisplayName("knows whether the parcel is still on its way")
        void activeStatuses() {
            assertTrue(ShipmentStatus.BOOKED.isActive());
            assertTrue(ShipmentStatus.PICKUP_PENDING.isActive());
            assertTrue(ShipmentStatus.PICKED_UP.isActive());
            assertTrue(ShipmentStatus.IN_TRANSIT.isActive());
            assertTrue(ShipmentStatus.OUT_FOR_DELIVERY.isActive());
            assertTrue(ShipmentStatus.ON_HOLD.isActive());
            assertTrue(ShipmentStatus.DELIVERY_FAILED.isActive());
            assertTrue(ShipmentStatus.RETURNING.isActive());
            assertTrue(ShipmentStatus.UNKNOWN.isActive());

            assertFalse(ShipmentStatus.DELIVERED.isActive());
            assertFalse(ShipmentStatus.PARTIAL_DELIVERED.isActive());
            assertFalse(ShipmentStatus.RETURNED_TO_SENDER.isActive());
            assertFalse(ShipmentStatus.CANCELLED.isActive());
        }

        @Test
        @DisplayName("knows when the courier will not report anything else")
        void terminalStatuses() {
            assertTrue(ShipmentStatus.DELIVERED.isTerminalForCourier());
            assertTrue(ShipmentStatus.RETURNED_TO_SENDER.isTerminalForCourier());
            assertTrue(ShipmentStatus.CANCELLED.isTerminalForCourier());
            assertFalse(ShipmentStatus.PARTIAL_DELIVERED.isTerminalForCourier());
            assertFalse(ShipmentStatus.BOOKED.isTerminalForCourier());
        }

        @Test
        @DisplayName("knows whether goods may still come back")
        void returnStatuses() {
            assertTrue(ShipmentStatus.DELIVERY_FAILED.allowsReturn());
            assertTrue(ShipmentStatus.RETURNING.allowsReturn());
            assertTrue(ShipmentStatus.DELIVERED.allowsReturn());
            assertTrue(ShipmentStatus.PARTIAL_DELIVERED.allowsReturn());
            assertFalse(ShipmentStatus.RETURNED_TO_SENDER.allowsReturn());
            assertFalse(ShipmentStatus.CANCELLED.allowsReturn());
        }

        @Test
        @DisplayName("has a progression rank that grows with the journey")
        void ranksGrow() {
            assertTrue(ShipmentStatus.BOOKED.getRank() < ShipmentStatus.PICKED_UP.getRank());
            assertTrue(ShipmentStatus.PICKED_UP.getRank() < ShipmentStatus.IN_TRANSIT.getRank());
            assertTrue(
                    ShipmentStatus.IN_TRANSIT.getRank()
                            < ShipmentStatus.OUT_FOR_DELIVERY.getRank());
            assertTrue(
                    ShipmentStatus.OUT_FOR_DELIVERY.getRank() < ShipmentStatus.DELIVERED.getRank());
            assertTrue(ShipmentStatus.DELIVERED.getRank() < ShipmentStatus.RETURNING.getRank());
            assertTrue(
                    ShipmentStatus.RETURNING.getRank()
                            < ShipmentStatus.RETURNED_TO_SENDER.getRank());
        }
    }

    @Nested
    @DisplayName("the status progression")
    class Progression {

        @Test
        @DisplayName("applies the first status of a shipment")
        void firstStatusIsApplied() {
            assertEquals(
                    ShipmentStatusProgression.Decision.APPLY,
                    ShipmentStatusProgression.decide(null, ShipmentStatus.BOOKED));
        }

        @Test
        @DisplayName("ignores a repeated status without failing")
        void repeatedStatusIsIgnored() {
            for (ShipmentStatus status : ShipmentStatus.values()) {
                assertEquals(
                        ShipmentStatusProgression.Decision.IGNORE,
                        ShipmentStatusProgression.decide(status, status),
                        "A repeated " + status + " must be ignored.");
            }
        }

        @Test
        @DisplayName("ignores a late event that is behind the current status")
        void lateEventIsIgnored() {
            assertEquals(
                    ShipmentStatusProgression.Decision.IGNORE,
                    ShipmentStatusProgression.decide(
                            ShipmentStatus.IN_TRANSIT, ShipmentStatus.PICKED_UP));
            assertEquals(
                    ShipmentStatusProgression.Decision.IGNORE,
                    ShipmentStatusProgression.decide(
                            ShipmentStatus.OUT_FOR_DELIVERY, ShipmentStatus.IN_TRANSIT));
            assertEquals(
                    ShipmentStatusProgression.Decision.IGNORE,
                    ShipmentStatusProgression.decide(
                            ShipmentStatus.RETURNING, ShipmentStatus.OUT_FOR_DELIVERY));
        }

        @Test
        @DisplayName("rejects a regression after a final status")
        void regressionIsRejected() {
            assertEquals(
                    ShipmentStatusProgression.Decision.REJECT,
                    ShipmentStatusProgression.decide(
                            ShipmentStatus.DELIVERED, ShipmentStatus.IN_TRANSIT));
            assertEquals(
                    ShipmentStatusProgression.Decision.REJECT,
                    ShipmentStatusProgression.decide(
                            ShipmentStatus.RETURNED_TO_SENDER, ShipmentStatus.RETURNING));
            assertEquals(
                    ShipmentStatusProgression.Decision.REJECT,
                    ShipmentStatusProgression.decide(
                            ShipmentStatus.CANCELLED, ShipmentStatus.PICKED_UP));
        }

        @Test
        @DisplayName("never lets a hold or an unknown status block the progress")
        void holdAndUnknownNeverBlock() {
            for (ShipmentStatus current : ShipmentStatus.values()) {
                if (current.isTerminalForCourier()) {
                    continue;
                }
                if (current != ShipmentStatus.ON_HOLD) {
                    assertEquals(
                            ShipmentStatusProgression.Decision.APPLY,
                            ShipmentStatusProgression.decide(current, ShipmentStatus.ON_HOLD),
                            "A hold must be applied after " + current + ".");
                }
                if (current != ShipmentStatus.UNKNOWN) {
                    assertEquals(
                            ShipmentStatusProgression.Decision.APPLY,
                            ShipmentStatusProgression.decide(current, ShipmentStatus.UNKNOWN),
                            "An unknown status must be applied after " + current + ".");
                }
            }
            assertEquals(
                    ShipmentStatusProgression.Decision.APPLY,
                    ShipmentStatusProgression.decide(
                            ShipmentStatus.ON_HOLD, ShipmentStatus.IN_TRANSIT));
            assertEquals(
                    ShipmentStatusProgression.Decision.APPLY,
                    ShipmentStatusProgression.decide(
                            ShipmentStatus.UNKNOWN, ShipmentStatus.IN_TRANSIT));
        }

        @Test
        @DisplayName("lets a parcel return from any status that is not final")
        void returningMayFollowEveryOpenStatus() {
            for (ShipmentStatus current : ShipmentStatus.values()) {
                if (current.isTerminalForCourier() || current == ShipmentStatus.RETURNING) {
                    continue;
                }
                assertEquals(
                        ShipmentStatusProgression.Decision.APPLY,
                        ShipmentStatusProgression.decide(current, ShipmentStatus.RETURNING),
                        "A parcel must be able to return after " + current + ".");
            }
        }

        @Test
        @DisplayName("applies every forward step of the journey")
        void forwardStepsAreApplied() {
            assertEquals(
                    ShipmentStatusProgression.Decision.APPLY,
                    ShipmentStatusProgression.decide(
                            ShipmentStatus.BOOKED, ShipmentStatus.PICKUP_PENDING));
            assertEquals(
                    ShipmentStatusProgression.Decision.APPLY,
                    ShipmentStatusProgression.decide(
                            ShipmentStatus.PICKUP_PENDING, ShipmentStatus.PICKED_UP));
            assertEquals(
                    ShipmentStatusProgression.Decision.APPLY,
                    ShipmentStatusProgression.decide(
                            ShipmentStatus.PICKED_UP, ShipmentStatus.IN_TRANSIT));
            assertEquals(
                    ShipmentStatusProgression.Decision.APPLY,
                    ShipmentStatusProgression.decide(
                            ShipmentStatus.IN_TRANSIT, ShipmentStatus.OUT_FOR_DELIVERY));
            assertEquals(
                    ShipmentStatusProgression.Decision.APPLY,
                    ShipmentStatusProgression.decide(
                            ShipmentStatus.OUT_FOR_DELIVERY, ShipmentStatus.DELIVERED));
            assertEquals(
                    ShipmentStatusProgression.Decision.APPLY,
                    ShipmentStatusProgression.decide(
                            ShipmentStatus.OUT_FOR_DELIVERY, ShipmentStatus.DELIVERY_FAILED));
            assertEquals(
                    ShipmentStatusProgression.Decision.APPLY,
                    ShipmentStatusProgression.decide(
                            ShipmentStatus.DELIVERY_FAILED, ShipmentStatus.RETURNING));
            assertEquals(
                    ShipmentStatusProgression.Decision.APPLY,
                    ShipmentStatusProgression.decide(
                            ShipmentStatus.RETURNING, ShipmentStatus.RETURNED_TO_SENDER));
        }

        @Test
        @DisplayName("ignores a missing status instead of failing")
        void nullStatusIsIgnored() {
            assertEquals(
                    ShipmentStatusProgression.Decision.IGNORE,
                    ShipmentStatusProgression.decide(ShipmentStatus.BOOKED, null));
            assertFalse(ShipmentStatusProgression.mayApply(ShipmentStatus.BOOKED, null));
        }
    }

    @Nested
    @DisplayName("the courier status tables")
    class StatusTables {

        @Test
        @DisplayName("maps every documented Pathao status")
        void pathaoTable() {
            PathaoStatusMapper mapper = new PathaoStatusMapper();
            assertEquals(Courier.PATHAO, mapper.courier());
            assertEquals(ShipmentStatus.BOOKED, mapper.map("Pending"));
            assertEquals(ShipmentStatus.PICKUP_PENDING, mapper.map("Assigned"));
            assertEquals(ShipmentStatus.PICKED_UP, mapper.map("Picked"));
            assertEquals(ShipmentStatus.IN_TRANSIT, mapper.map("In Transit"));
            assertEquals(ShipmentStatus.OUT_FOR_DELIVERY, mapper.map("Out for Delivery"));
            assertEquals(ShipmentStatus.ON_HOLD, mapper.map("On Hold"));
            assertEquals(ShipmentStatus.DELIVERED, mapper.map("Delivered"));
            assertEquals(ShipmentStatus.RETURNING, mapper.map("Returning"));
            assertEquals(ShipmentStatus.RETURNED_TO_SENDER, mapper.map("Returned"));
            assertEquals(ShipmentStatus.CANCELLED, mapper.map("Cancelled"));
            assertEquals(ShipmentStatus.DELIVERED, mapper.map("Paid"));
        }

        @Test
        @DisplayName("maps every documented Steadfast status")
        void steadfastTable() {
            SteadfastStatusMapper mapper = new SteadfastStatusMapper();
            assertEquals(Courier.STEADFAST, mapper.courier());
            assertEquals(ShipmentStatus.BOOKED, mapper.map("in_review"));
            assertEquals(ShipmentStatus.IN_TRANSIT, mapper.map("pending"));
            assertEquals(ShipmentStatus.ON_HOLD, mapper.map("hold"));
            assertEquals(ShipmentStatus.DELIVERED, mapper.map("delivered_approval_pending"));
            assertEquals(
                    ShipmentStatus.PARTIAL_DELIVERED,
                    mapper.map("partial_delivered_approval_pending"));
            assertEquals(ShipmentStatus.CANCELLED, mapper.map("cancelled_approval_pending"));
            assertEquals(ShipmentStatus.UNKNOWN, mapper.map("unknown_approval_pending"));
            assertEquals(ShipmentStatus.DELIVERED, mapper.map("delivered"));
            assertEquals(ShipmentStatus.PARTIAL_DELIVERED, mapper.map("partial_delivered"));
            assertEquals(ShipmentStatus.CANCELLED, mapper.map("cancelled"));
            assertEquals(ShipmentStatus.UNKNOWN, mapper.map("unknown"));
        }

        @Test
        @DisplayName("maps an unknown raw status to UNKNOWN and never fails")
        void unknownStatusNeverFails() {
            for (CourierStatusMapper mapper :
                    new CourierStatusMapper[] {
                        new PathaoStatusMapper(), new SteadfastStatusMapper()
                    }) {
                assertEquals(ShipmentStatus.UNKNOWN, mapper.map("something-else"));
                assertEquals(ShipmentStatus.UNKNOWN, mapper.map(""));
                assertEquals(ShipmentStatus.UNKNOWN, mapper.map(null));
                assertNotNull(mapper.map("!!!"));
            }
        }

        @Test
        @DisplayName("does not care about the spelling of the courier")
        void spellingDoesNotMatter() {
            PathaoStatusMapper mapper = new PathaoStatusMapper();
            assertEquals(ShipmentStatus.OUT_FOR_DELIVERY, mapper.map("out_for_delivery"));
            assertEquals(ShipmentStatus.OUT_FOR_DELIVERY, mapper.map("OUT FOR DELIVERY"));
            assertEquals(ShipmentStatus.OUT_FOR_DELIVERY, mapper.map("  Out For Delivery  "));
            assertEquals(ShipmentStatus.IN_TRANSIT, mapper.map("in-transit"));
        }

        @Test
        @DisplayName("normalizes a raw status into a comparable key")
        void normalization() {
            PathaoStatusMapper mapper = new PathaoStatusMapper();
            assertEquals("out for delivery", mapper.normalize("Out_For  Delivery!"));
            assertEquals("", mapper.normalize(null));
            assertEquals("", mapper.normalize("   "));
        }
    }
}
