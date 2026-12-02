package com.merqo.procurement.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.merqo.procurement.domain.PurchaseHistoryStats.PurchasePoint;
import com.merqo.procurement.domain.PurchaseHistoryStats.Stats;
import com.merqo.procurement.domain.RestockSuggester.Suggestion;

class ProcurementAnalyticsDomainTest {

    @Test
    @DisplayName(
            "PurchaseHistoryStats computes weighted average vs simple average and handles empty list")
    void purchaseHistoryStats() {
        Stats empty = PurchaseHistoryStats.compute(List.of());
        assertEquals(0, empty.purchaseCount());
        assertEquals(0L, empty.totalQuantity());
        assertNull(empty.lastPurchase());
        assertNull(empty.minUnitCost());
        assertNull(empty.maxUnitCost());
        assertNull(empty.weightedAverageCost());

        UUID supA = UUID.randomUUID();
        UUID supB = UUID.randomUUID();
        // 10 @ 100 + 30 @ 200 => sum = 7000 / 40 = 175.00 (simple average would be 150.00!)
        Stats stats =
                PurchaseHistoryStats.compute(
                        List.of(
                                new PurchasePoint(
                                        Instant.parse("2026-11-01T10:00:00Z"),
                                        supA,
                                        "Supplier A",
                                        10,
                                        new BigDecimal("100.00")),
                                new PurchasePoint(
                                        Instant.parse("2026-11-10T10:00:00Z"),
                                        supB,
                                        "Supplier B",
                                        30,
                                        new BigDecimal("200.00"))));
        assertEquals(2, stats.purchaseCount());
        assertEquals(40L, stats.totalQuantity());
        assertEquals(new BigDecimal("100.00"), stats.minUnitCost().amount());
        assertEquals(new BigDecimal("200.00"), stats.maxUnitCost().amount());
        assertEquals(new BigDecimal("175.00"), stats.weightedAverageCost().amount());
        assertEquals(new BigDecimal("200.00"), stats.lastUnitCost().amount());
        assertEquals(supB, stats.lastPurchase().supplierId());
    }

    @Test
    @DisplayName("PriceChange handles null, zero previous, rise, fall, and rise policy threshold")
    void priceChangeAndPolicy() {
        assertNull(PriceChange.percentChange(new BigDecimal("110"), null));
        assertNull(PriceChange.percentChange(new BigDecimal("110"), BigDecimal.ZERO));

        BigDecimal exactTen =
                PriceChange.percentChange(new BigDecimal("110.00"), new BigDecimal("100.00"));
        assertEquals(new BigDecimal("10.00"), exactTen);
        assertFalse(SupplierPriceRisePolicy.isPriceRise(exactTen, new BigDecimal("10")));

        BigDecimal aboveTen =
                PriceChange.percentChange(new BigDecimal("110.01"), new BigDecimal("100.00"));
        assertEquals(new BigDecimal("10.01"), aboveTen);
        assertTrue(SupplierPriceRisePolicy.isPriceRise(aboveTen, new BigDecimal("10")));

        BigDecimal fall =
                PriceChange.percentChange(new BigDecimal("90.00"), new BigDecimal("100.00"));
        assertEquals(new BigDecimal("-10.00"), fall);
        assertFalse(SupplierPriceRisePolicy.isPriceRise(fall, null));
    }

    @Test
    @DisplayName(
            "RestockSuggester covers not low, exact reorder point, on-order, target fallback, and default setting")
    void restockSuggester() {
        // Not low
        Suggestion notLow = RestockSuggester.evaluate(11, 0, 10, 25, 5);
        assertFalse(notLow.needsRestock());
        assertEquals(0, notLow.suggestedQuantity());

        // Exactly at reorder point -> needs restock: target(25) - 10 = 15
        Suggestion atPoint = RestockSuggester.evaluate(10, 0, 10, 25, 5);
        assertTrue(atPoint.needsRestock());
        assertEquals(15, atPoint.suggestedQuantity());

        // On-order covers the gap (available=6, onOrder=5 -> 11 > 10)
        Suggestion coveredByOnOrder = RestockSuggester.evaluate(6, 5, 10, 25, 5);
        assertFalse(coveredByOnOrder.needsRestock());

        // On-order reduces suggested quantity (available=3, onOrder=4 -> 7 <= 10 -> 25 - 7 = 18)
        Suggestion partialOnOrder = RestockSuggester.evaluate(3, 4, 10, 25, 5);
        assertTrue(partialOnOrder.needsRestock());
        assertEquals(18, partialOnOrder.suggestedQuantity());

        // Target unset fallback -> reorderPoint * 2 = 20; 20 - 8 = 12
        Suggestion targetUnset = RestockSuggester.evaluate(8, 0, 10, null, 5);
        assertTrue(targetUnset.needsRestock());
        assertEquals(20, targetUnset.effectiveTarget());
        assertEquals(12, targetUnset.suggestedQuantity());

        // Default reorder setting when policy row missing (default=6, target=12, available=6 -> 6)
        Suggestion defaultUsed = RestockSuggester.evaluate(6, 0, null, null, 6);
        assertTrue(defaultUsed.needsRestock());
        assertEquals(6, defaultUsed.effectiveReorderPoint());
        assertEquals(12, defaultUsed.effectiveTarget());
        assertEquals(6, defaultUsed.suggestedQuantity());

        // Reorder point 0 disables restock warnings
        Suggestion disabled = RestockSuggester.evaluate(0, 0, 0, 10, 5);
        assertFalse(disabled.needsRestock());
    }
}
