package com.merqo.finance.domain.policy;

import java.math.BigDecimal;

import com.merqo.common.money.Money;

/**
 * Pure policy identifying underperforming branches (owner-only insight).
 *
 * <p>Responsibility: flag a branch when its operating profit falls strictly below the branch
 * average for the period, OR when its operating expenses grow faster than sales by at least {@code
 * threshold.expense_growth_percent}.
 *
 * <p>OOP concept: <b>Composition &amp; Policy Object</b> — combines relative peer comparison with
 * {@link ExpenseGrowthPolicy}.
 */
public final class WeakBranchPolicy {

    private WeakBranchPolicy() {}

    /**
     * Evaluates whether a branch triggers {@code WEAK_BRANCH}.
     *
     * @param branchOperatingProfit this branch's operating profit for the period
     * @param averageBranchOperatingProfit average operating profit across all evaluated branches
     * @param currentExpenses this branch's operating expenses
     * @param previousExpenses prior equal-period operating expenses
     * @param currentSales this branch's net sales
     * @param previousSales prior equal-period net sales
     * @param expenseGrowthThresholdPercent configured expense-growth threshold
     * @return {@code true} when profit is below average or expense growth outpaces sales
     */
    public static boolean isWeakBranch(
            Money branchOperatingProfit,
            Money averageBranchOperatingProfit,
            Money currentExpenses,
            Money previousExpenses,
            Money currentSales,
            Money previousSales,
            BigDecimal expenseGrowthThresholdPercent) {
        if (branchOperatingProfit != null
                && averageBranchOperatingProfit != null
                && branchOperatingProfit.compareTo(averageBranchOperatingProfit) < 0) {
            return true;
        }
        return ExpenseGrowthPolicy.isExpenseOutpacingSales(
                currentExpenses,
                previousExpenses,
                currentSales,
                previousSales,
                expenseGrowthThresholdPercent);
    }
}
