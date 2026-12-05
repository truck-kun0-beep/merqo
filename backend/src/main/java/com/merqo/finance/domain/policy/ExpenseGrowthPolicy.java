package com.merqo.finance.domain.policy;

import java.math.BigDecimal;
import java.math.RoundingMode;

import com.merqo.common.money.Money;

/**
 * Pure policy detecting operating expenses growing faster than sales and meeting a threshold.
 *
 * <p>Responsibility: flag a branch whose operating expenses increased by at least {@code
 * threshold.expense_growth_percent} against the previous equal-length period while outpacing the
 * branch's sales growth rate.
 *
 * <p>OOP concept: <b>Policy Object &amp; Pure Function</b> — separates expense-surge detection from
 * report aggregation.
 */
public final class ExpenseGrowthPolicy {

    private static final BigDecimal ONE_HUNDRED = BigDecimal.valueOf(100);

    private ExpenseGrowthPolicy() {}

    /**
     * Evaluates whether expenses grew by at least {@code thresholdGrowthPercent} and strictly
     * faster than net sales growth.
     *
     * @param currentExpenses current period operating expenses
     * @param previousExpenses previous period operating expenses
     * @param currentSales current period net sales
     * @param previousSales previous period net sales
     * @param thresholdGrowthPercent configured {@code threshold.expense_growth_percent}
     * @return {@code true} when expense growth meets threshold and exceeds sales growth
     */
    public static boolean isExpenseOutpacingSales(
            Money currentExpenses,
            Money previousExpenses,
            Money currentSales,
            Money previousSales,
            BigDecimal thresholdGrowthPercent) {
        if (currentExpenses == null || previousExpenses == null || thresholdGrowthPercent == null) {
            return false;
        }
        Money safeCurrentSales = currentSales == null ? Money.ZERO : currentSales;
        Money safePreviousSales = previousSales == null ? Money.ZERO : previousSales;

        if (previousExpenses.amount().signum() <= 0) {
            // No positive baseline expenses in the prior period to compute a growth percentage.
            return false;
        }
        Money expenseDelta = currentExpenses.minus(previousExpenses);
        if (expenseDelta.amount().signum() <= 0) {
            return false;
        }
        BigDecimal expenseGrowthPct =
                expenseDelta
                        .amount()
                        .multiply(ONE_HUNDRED)
                        .divide(previousExpenses.amount(), 4, RoundingMode.HALF_UP);
        if (expenseGrowthPct.compareTo(thresholdGrowthPercent) < 0) {
            return false;
        }

        if (safePreviousSales.amount().signum() <= 0) {
            // Prior sales were 0: if sales stayed <= 0 then 0% sales growth is outpaced by
            // expenses;
            // if sales grew from 0 to > 0, sales growth outpaces expense percentage.
            return safeCurrentSales.amount().signum() <= 0;
        }

        BigDecimal salesGrowthPct =
                safeCurrentSales
                        .minus(safePreviousSales)
                        .amount()
                        .multiply(ONE_HUNDRED)
                        .divide(safePreviousSales.amount(), 4, RoundingMode.HALF_UP);
        return expenseGrowthPct.compareTo(salesGrowthPct) > 0;
    }
}
