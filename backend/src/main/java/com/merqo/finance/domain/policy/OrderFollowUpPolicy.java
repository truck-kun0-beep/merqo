package com.merqo.finance.domain.policy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

import com.merqo.orders.domain.OrderStatus;

/**
 * Pure policy detecting online/manual orders awaiting confirmation past threshold or due follow-up.
 *
 * <p>Responsibility: flag orders in {@code PENDING_CONFIRMATION} or {@code FOLLOW_UP} when either
 * their scheduled {@code followUpAt} is reached/passed ({@code followUpAt <= now}) or elapsed time
 * since creation exceeds {@code threshold.unconfirmed_order_hours}.
 *
 * <p>OOP concept: <b>Policy Object &amp; Explicit Clock Dependency</b> — makes hour-threshold and
 * follow-up-due boundaries deterministic in unit tests.
 */
public final class OrderFollowUpPolicy {

    public static final int DEFAULT_UNCONFIRMED_HOURS = 2;

    private OrderFollowUpPolicy() {}

    /**
     * Evaluates whether an order requires follow-up action now.
     *
     * @param status order status
     * @param createdAt order creation instant
     * @param followUpAt scheduled follow-up reminder instant (nullable)
     * @param thresholdHours {@code threshold.unconfirmed_order_hours}
     * @param clock injected clock
     * @return {@code true} when order is pending/follow-up and either due or older than {@code
     *     thresholdHours}
     */
    public static boolean needsFollowUp(
            OrderStatus status,
            Instant createdAt,
            Instant followUpAt,
            int thresholdHours,
            Clock clock) {
        if (clock == null) {
            throw new IllegalArgumentException("clock must not be null.");
        }
        if (status != OrderStatus.PENDING_CONFIRMATION && status != OrderStatus.FOLLOW_UP) {
            return false;
        }
        Instant now = clock.instant();
        if (followUpAt != null && !followUpAt.isAfter(now)) {
            return true;
        }
        if (createdAt == null) {
            return false;
        }
        int hours = thresholdHours < 0 ? DEFAULT_UNCONFIRMED_HOURS : thresholdHours;
        return Duration.between(createdAt, now).compareTo(Duration.ofHours(hours)) > 0;
    }
}
