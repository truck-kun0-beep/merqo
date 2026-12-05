package com.merqo.finance.domain.policy;

import java.time.Instant;
import java.util.UUID;

/**
 * Derived operational or financial action recommendation produced by an {@link InsightRule}.
 *
 * <p>Responsibility: hold severity, rule type, optional location scope, human-readable text, event
 * timestamp for recency sorting, and navigation target. Never persisted.
 *
 * <p>OOP concept: <b>Value Object (Record)</b> — immutable derived output.
 *
 * @param type triggering rule category
 * @param severity urgency level
 * @param locationId location scope of the insight ({@code null} for company-level insights)
 * @param title short headline
 * @param detail explanatory detail
 * @param occurredAt event timestamp used for recency sorting
 * @param target navigation target for UI linking
 */
public record Insight(
        InsightType type,
        Severity severity,
        UUID locationId,
        String title,
        String detail,
        Instant occurredAt,
        InsightTarget target) {}
