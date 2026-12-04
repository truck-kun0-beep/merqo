package com.merqo.orders.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.merqo.orders.domain.OnlineAvailabilityCalculator.LocationPool;

class OnlineAvailabilityCalculatorTest {

    @Test
    @DisplayName(
            "DESK_ONLY subtracts reserved, soft holds, and safety stock and never goes negative")
    void deskOnlyModeAndEdgeCases() {
        assertEquals(7, OnlineAvailabilityCalculator.available(15, 3, 2, 3));
        assertEquals(0, OnlineAvailabilityCalculator.available(5, 3, 2, 3));
        assertEquals(0, OnlineAvailabilityCalculator.available(0, 0, 1, 2));
        // Negative soft holds or safety treated as zero
        assertEquals(10, OnlineAvailabilityCalculator.available(12, 2, -5, -1));
    }

    @Test
    @DisplayName("ALL_FLAGGED sums per-location non-negative pools then subtracts soft holds once")
    void allFlaggedModeSumsFlaggedPoolsThenSubtractsSoftHolds() {
        List<LocationPool> pools =
                List.of(
                        new LocationPool(10, 2, 3), // max(0, 10 - 2 - 3) = 5
                        new LocationPool(4, 1, 5), // max(0, 4 - 1 - 5) = 0 (not negative!)
                        new LocationPool(8, 3, 1)); // max(0, 8 - 3 - 1) = 4
        // Sum = 9; minus 2 soft holds = 7
        assertEquals(7, OnlineAvailabilityCalculator.availableAllFlagged(pools, 2));
        // Soft holds >= sum clamps cleanly at 0
        assertEquals(0, OnlineAvailabilityCalculator.availableAllFlagged(pools, 12));
        // Empty or null pools -> 0
        assertEquals(0, OnlineAvailabilityCalculator.availableAllFlagged(List.of(), 3));
        assertEquals(0, OnlineAvailabilityCalculator.availableAllFlagged(null, 0));
    }

    @Test
    @DisplayName("availableAtLocation ignores soft holds and clamps at 0")
    void perLocationAvailabilityIgnoresSoftHolds() {
        assertEquals(6, OnlineAvailabilityCalculator.availableAtLocation(10, 4));
        assertEquals(0, OnlineAvailabilityCalculator.availableAtLocation(3, 5));
    }
}
