package com.merqo.finance.domain.policy;

/**
 * Urgency ranking for derived Action Center insights.
 *
 * <p>Responsibility: provide a closed priority order ({@code HIGH} &gt; {@code MEDIUM} &gt; {@code
 * LOW}) for sorting and badge styling.
 *
 * <p>OOP concept: <b>Closed Enumeration</b> — natural enum order matches highest-to-lowest
 * priority.
 */
public enum Severity {
    HIGH,
    MEDIUM,
    LOW
}
