package com.merqo.finance.domain;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

import com.merqo.access.AccessContext;
import com.merqo.access.Permission;

/**
 * Single authority deciding which financial figures and scopes a signed-in user may see.
 *
 * <p>Responsibility: translate {@link AccessContext} permissions into exact sales, cost, profit,
 * employee-pay, and company-wide visibility checks across locations without leaking restricted
 * fields.
 *
 * <p>Rules:
 *
 * <ul>
 *   <li>{@code canSeeSales(loc)}: {@code DASHBOARD_VIEW} or {@code FINANCE_REPORT_VIEW} at {@code
 *       loc}, or owner.
 *   <li>{@code canSeeCosts(loc)}: {@code COST_VIEW} at {@code loc}, or owner.
 *   <li>{@code canSeeProfit(loc)}: {@code COST_VIEW} AND ({@code DASHBOARD_VIEW} or {@code
 *       FINANCE_REPORT_VIEW}) at {@code loc}, or owner.
 *   <li>{@code canSeeEmployeePay()}: {@code COST_EDIT_FIXED} or owner.
 *   <li>{@code canSeeCompany()}: {@code DASHBOARD_COMPANY_VIEW} or owner.
 * </ul>
 *
 * <p>OOP concept: <b>Security Facade &amp; Encapsulation</b> — every cost, report, and insight
 * endpoint queries this object rather than duplicating permission checks.
 */
public final class FinanceVisibility {

    private final AccessContext context;

    private FinanceVisibility(AccessContext context) {
        if (context == null) {
            throw new IllegalArgumentException("context must not be null.");
        }
        this.context = context;
    }

    /**
     * Wraps an {@link AccessContext} in a {@link FinanceVisibility} evaluator.
     *
     * @param context caller access context
     * @return visibility evaluator
     */
    public static FinanceVisibility of(AccessContext context) {
        return new FinanceVisibility(context);
    }

    /** Whether caller can view sales figures at {@code locationId}. */
    public boolean canSeeSales(UUID locationId) {
        if (context.isOwner()) {
            return true;
        }
        if (locationId == null) {
            return false;
        }
        return context.can(Permission.DASHBOARD_VIEW, locationId)
                || context.can(Permission.FINANCE_REPORT_VIEW, locationId);
    }

    /** Whether caller can view cost figures at {@code locationId}. */
    public boolean canSeeCosts(UUID locationId) {
        if (context.isOwner()) {
            return true;
        }
        if (locationId == null) {
            return false;
        }
        return context.can(Permission.COST_VIEW, locationId);
    }

    /**
     * Whether caller can view profit/margin/stock-value figures at {@code locationId} ({@code
     * COST_VIEW} AND ({@code DASHBOARD_VIEW} or {@code FINANCE_REPORT_VIEW})).
     */
    public boolean canSeeProfit(UUID locationId) {
        if (context.isOwner()) {
            return true;
        }
        return canSeeCosts(locationId) && canSeeSales(locationId);
    }

    /** Whether caller can view per-employee pay lines ({@code COST_EDIT_FIXED} or owner). */
    public boolean canSeeEmployeePay() {
        return context.isOwner() || context.can(Permission.COST_EDIT_FIXED);
    }

    /**
     * Whether caller can view company-wide totals, central costs, capital, and cross-branch
     * rankings ({@code DASHBOARD_COMPANY_VIEW} or owner).
     */
    public boolean canSeeCompany() {
        return context.isOwner() || context.can(Permission.DASHBOARD_COMPANY_VIEW);
    }

    /** All active location ids where caller can view sales. */
    public Set<UUID> salesLocations(Set<UUID> allLocationIds) {
        if (allLocationIds == null || allLocationIds.isEmpty()) {
            return Set.of();
        }
        Set<UUID> visible = new LinkedHashSet<>();
        for (UUID locationId : allLocationIds) {
            if (canSeeSales(locationId)) {
                visible.add(locationId);
            }
        }
        return Set.copyOf(visible);
    }

    /** All active location ids where caller can view costs. */
    public Set<UUID> costLocations(Set<UUID> allLocationIds) {
        if (allLocationIds == null || allLocationIds.isEmpty()) {
            return Set.of();
        }
        Set<UUID> visible = new LinkedHashSet<>();
        for (UUID locationId : allLocationIds) {
            if (canSeeCosts(locationId)) {
                visible.add(locationId);
            }
        }
        return Set.copyOf(visible);
    }

    /**
     * All active location ids where caller can view profit (intersection of sales and cost scope).
     */
    public Set<UUID> profitLocations(Set<UUID> allLocationIds) {
        if (allLocationIds == null || allLocationIds.isEmpty()) {
            return Set.of();
        }
        Set<UUID> visible = new LinkedHashSet<>();
        for (UUID locationId : allLocationIds) {
            if (canSeeProfit(locationId)) {
                visible.add(locationId);
            }
        }
        return Set.copyOf(visible);
    }
}
