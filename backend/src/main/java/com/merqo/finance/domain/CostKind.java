package com.merqo.finance.domain;

/**
 * Classifies operating cost categories by edit governance.
 *
 * <p>Responsibility: distinguish fixed structural costs ({@code COST_EDIT_FIXED}, owner) from
 * location variable costs ({@code COST_EDIT_VARIABLE}).
 *
 * <p>OOP concept: <b>Closed Enumeration</b> — replaces boolean flags and raw strings with a
 * type-safe domain distinction.
 */
public enum CostKind {
    FIXED,
    VARIABLE
}
