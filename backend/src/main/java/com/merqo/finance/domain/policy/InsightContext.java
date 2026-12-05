package com.merqo.finance.domain.policy;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.Set;
import java.util.UUID;

import com.merqo.access.AccessContext;
import com.merqo.finance.domain.FinanceVisibility;
import com.merqo.finance.domain.PeriodRange;

/**
 * Scoped runtime inputs passed into every {@link InsightRule}.
 *
 * <p>Responsibility: provide caller permissions ({@link AccessContext} and {@link
 * FinanceVisibility}), target locations, reporting range, threshold settings, clock, and narrow
 * read-only data port ({@link InsightReadPort}).
 *
 * <p>OOP concept: <b>Dependency Inversion &amp; Context Object</b> — pure domain rules depend on
 * the {@link InsightReadPort} abstraction rather than Spring Data repositories.
 *
 * @param accessContext caller access context
 * @param visibility resolved finance visibility
 * @param scopedLocationIds active location ids requested by caller within scope
 * @param period reporting period (typically current month-to-date or caller-selected range)
 * @param clock injected clock
 * @param settings business threshold values read from settings
 * @param readPort narrow read-only query gateway
 */
public record InsightContext(
        AccessContext accessContext,
        FinanceVisibility visibility,
        Set<UUID> scopedLocationIds,
        PeriodRange period,
        Clock clock,
        InsightSettings settings,
        InsightReadPort readPort) {

    /**
     * Snapshot of configurable Action Center thresholds from settings.
     *
     * @param defaultReorderPoint default variant reorder point
     * @param deadStockDays inactive sale days before flagging dead stock
     * @param marginDropPoints minimum gross margin drop in percentage points
     * @param marginMinUnits minimum units in both current and previous periods
     * @param supplierPriceRisePercent supplier cost increase % threshold
     * @param expenseGrowthPercent minimum expense growth % threshold
     * @param unconfirmedOrderHours hours before flagging unconfirmed orders
     * @param codGapDays days before flagging unsettled courier COD
     * @param paymentVerificationOverdueHours hours before flagging unverified payments
     */
    public record InsightSettings(
            int defaultReorderPoint,
            int deadStockDays,
            BigDecimal marginDropPoints,
            int marginMinUnits,
            BigDecimal supplierPriceRisePercent,
            BigDecimal expenseGrowthPercent,
            int unconfirmedOrderHours,
            int codGapDays,
            int paymentVerificationOverdueHours) {

        /** Standard Merqo defaults for pure-Java tests. */
        public static InsightSettings defaults() {
            return new InsightSettings(
                    5,
                    60,
                    new BigDecimal("5"),
                    5,
                    new BigDecimal("10"),
                    new BigDecimal("10"),
                    2,
                    7,
                    24);
        }
    }

    /**
     * Narrow read-only data port used by {@link InsightRule} implementations (expanded in Slice E).
     */
    public interface InsightReadPort {}
}
