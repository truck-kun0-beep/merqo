package com.merqo.finance.domain;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.UUID;

import com.merqo.access.AccessContext;
import com.merqo.access.Permission;
import com.merqo.common.error.ErrorCodes;
import com.merqo.common.money.Money;
import com.merqo.common.time.BusinessTime;

/**
 * Enforces permission, scope, historical edit, range, and explanatory-note rules for cost writes.
 *
 * <p>Responsibility: validate every proposed cost entry, cost schedule, category edit, and
 * allocation rule mutation before persistence.
 *
 * <p>Note policy constants: a note is required when editing a month older than the previous Dhaka
 * calendar month or when changing an existing non-zero effective amount strictly more than {@code
 * 50%} ({@code |new - existing| * 2 > existing}). Keeping this 50% guard as an explicit domain
 * constant keeps cost-entry audits meaningful without requiring an extra database setting.
 *
 * <p>OOP concept: <b>Policy Object &amp; Fail-Fast Guard</b> — centralizes authorization and
 * governance invariants in framework-free Java.
 */
public final class CostEditPolicy {

    /** Maximum permitted monthly cost amount per cell (99,999,999.99 BDT). */
    public static final BigDecimal MAX_COST_AMOUNT = new BigDecimal("99999999.99");

    /** Multiplier used for exact >50% deviation check without division rounding ambiguity. */
    private static final BigDecimal TWO = BigDecimal.valueOf(2);

    private CostEditPolicy() {
        // Utility class: not meant to be instantiated.
    }

    /**
     * Authorizes and validates a cost entry or schedule write.
     *
     * @param context caller access context
     * @param category target cost category (nullable if lookup failed)
     * @param locationId target location ({@code null} means central cost)
     * @param employeeId optional employee id (allowed only for manager/staff pay categories)
     * @param targetMonth month (or effectiveMonth for schedule)
     * @param newAmount proposed monthly amount
     * @param existingEffectiveAmount current effective amount for that month ({@code Money.ZERO} or
     *     {@code null} when unset)
     * @param note explanatory note (nullable)
     * @param clock injected clock for Dhaka current/previous month evaluation
     */
    public static void validateCostWrite(
            AccessContext context,
            CostCategory category,
            UUID locationId,
            UUID employeeId,
            CostMonth targetMonth,
            Money newAmount,
            Money existingEffectiveAmount,
            String note,
            Clock clock) {
        if (context == null) {
            throw new IllegalArgumentException("context must not be null.");
        }
        if (category == null) {
            throw FinanceRuleException.validation(
                    ErrorCodes.COST_CATEGORY_UNKNOWN, "Unknown cost category.");
        }
        if (!category.active()) {
            throw FinanceRuleException.validation(
                    ErrorCodes.COST_CATEGORY_UNKNOWN,
                    "Cost category " + category.label() + " is inactive.");
        }
        if (employeeId != null && !category.isEmployeePay()) {
            throw FinanceRuleException.validation(
                    ErrorCodes.VALIDATION_FAILED,
                    "Employee lines are only supported for Manager Pay and Staff Pay categories.");
        }
        if (locationId != null) {
            context.requireInScope(locationId);
        }

        // Fixed categories, central costs, and employee pay lines require COST_EDIT_FIXED (owner).
        boolean needsFixedPermission =
                locationId == null || category.kind() == CostKind.FIXED || employeeId != null;
        if (needsFixedPermission) {
            if (!context.isOwner() && !context.can(Permission.COST_EDIT_FIXED)) {
                throw FinanceRuleException.forbidden(
                        "Editing fixed, central, or employee pay costs requires COST_EDIT_FIXED.");
            }
        } else {
            if (!context.isOwner() && !context.can(Permission.COST_EDIT_VARIABLE, locationId)) {
                throw FinanceRuleException.forbidden(
                        "Editing variable costs at this location requires COST_EDIT_VARIABLE.");
            }
        }

        if (newAmount == null
                || newAmount.isNegative()
                || newAmount.amount().compareTo(MAX_COST_AMOUNT) > 0) {
            throw FinanceRuleException.validation(
                    ErrorCodes.VALIDATION_FAILED,
                    "Cost amount must be between 0.00 and " + MAX_COST_AMOUNT + ".");
        }

        boolean hasNote = note != null && !note.isBlank();
        CostMonth currentMonth = CostMonth.of(BusinessTime.today(clock));
        CostMonth previousMonth = currentMonth.minusMonths(1);

        if (targetMonth.isBefore(previousMonth)) {
            if (!context.isOwner() && !context.can(Permission.COST_EDIT_FIXED)) {
                throw FinanceRuleException.forbidden(
                        "Editing months older than last month requires COST_EDIT_FIXED.");
            }
            if (!hasNote) {
                throw FinanceRuleException.validation(
                        ErrorCodes.COST_NOTE_REQUIRED,
                        "A note is required when changing costs older than last month.");
            }
        }

        if (existingEffectiveAmount != null
                && existingEffectiveAmount.amount().signum() > 0
                && !hasNote) {
            Money diff = newAmount.minus(existingEffectiveAmount).absolute();
            if (diff.amount().multiply(TWO).compareTo(existingEffectiveAmount.amount()) > 0) {
                throw FinanceRuleException.validation(
                        ErrorCodes.COST_NOTE_REQUIRED,
                        "A note is required when changing a non-zero cost by more than 50%.");
            }
        }
    }

    /**
     * Authorizes creating/updating cost categories or allocation rules ({@code COST_EDIT_FIXED}).
     *
     * @param context caller access context
     */
    public static void requireFixedEdit(AccessContext context) {
        if (!context.isOwner() && !context.can(Permission.COST_EDIT_FIXED)) {
            throw FinanceRuleException.forbidden(
                    "Managing cost categories or allocation rules requires COST_EDIT_FIXED.");
        }
    }
}
