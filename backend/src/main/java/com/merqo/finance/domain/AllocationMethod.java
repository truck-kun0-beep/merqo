package com.merqo.finance.domain;

/**
 * Methods for allocating central shared costs across branches and the online fulfillment warehouse.
 *
 * <p>Responsibility: name the three supported central-overhead allocation strategies.
 *
 * <p>OOP concept: <b>Closed Enumeration</b> — drives polymorphic allocation branching cleanly.
 */
public enum AllocationMethod {
    EQUAL,
    BY_SALES,
    CUSTOM_PERCENT
}
