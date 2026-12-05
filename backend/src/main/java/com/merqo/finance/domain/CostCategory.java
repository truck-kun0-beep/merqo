package com.merqo.finance.domain;

import java.util.UUID;

/**
 * Value representation of an operating cost category.
 *
 * <p>Responsibility: model category code, display label, governance kind, and whether
 * employee-level breakdown lines apply.
 *
 * <p>OOP concept: <b>Value Object (Record)</b> — immutable domain projection decoupled from JPA.
 *
 * @param id category id
 * @param code unique uppercase code (for example {@code RENT}, {@code MANAGER_PAY}, {@code
 *     STAFF_PAY})
 * @param label human-readable label
 * @param kind fixed vs variable governance kind
 * @param active whether active
 * @param system whether seeded system category
 * @param sortOrder display order
 */
public record CostCategory(
        UUID id,
        String code,
        String label,
        CostKind kind,
        boolean active,
        boolean system,
        int sortOrder) {

    public static final String CODE_RENT = "RENT";
    public static final String CODE_MANAGER_PAY = "MANAGER_PAY";
    public static final String CODE_STAFF_PAY = "STAFF_PAY";
    public static final String CODE_ELECTRICITY = "ELECTRICITY";
    public static final String CODE_INTERNET = "INTERNET";
    public static final String CODE_WATER = "WATER";
    public static final String CODE_PACKAGING = "PACKAGING";
    public static final String CODE_TRANSPORT = "TRANSPORT";
    public static final String CODE_MARKETING = "MARKETING";
    public static final String CODE_OTHER = "OTHER";

    /**
     * Whether a category code supports per-employee pay lines.
     *
     * @param code category code
     * @return {@code true} for {@code MANAGER_PAY} and {@code STAFF_PAY}
     */
    public static boolean isEmployeePayCode(String code) {
        return CODE_MANAGER_PAY.equals(code) || CODE_STAFF_PAY.equals(code);
    }

    /** Whether this category allows optional per-employee pay lines. */
    public boolean isEmployeePay() {
        return isEmployeePayCode(code);
    }
}
