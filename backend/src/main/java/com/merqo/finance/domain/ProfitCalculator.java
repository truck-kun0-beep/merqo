package com.merqo.finance.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;

import com.merqo.common.money.Money;

/**
 * Pure Java profitability calculation engine operating strictly on {@link Money} and aggregated
 * {@link ProfitFacts}.
 *
 * <p>Responsibility: compute gross profit, gross margin %, operating expenses, operating profit,
 * operating margin %, and net cash received deterministically without database or Spring access.
 *
 * <p>OOP concept: <b>Pure Function &amp; Single Responsibility</b> — isolates financial formulas
 * from persistence and security concerns.
 */
public final class ProfitCalculator {

    private static final BigDecimal ONE_HUNDRED = BigDecimal.valueOf(100);

    private ProfitCalculator() {
        // Utility class: not meant to be instantiated.
    }

    /**
     * Computes {@link ProfitLines} from aggregated {@link ProfitFacts}.
     *
     * @param facts period inputs
     * @return computed profitability lines
     */
    public static ProfitLines calculate(ProfitFacts facts) {
        if (facts == null) {
            throw new IllegalArgumentException("facts must not be null.");
        }
        Money grossProfit = facts.netSales().minus(facts.cogs());
        BigDecimal grossMarginPercent = marginPercent(grossProfit, facts.netSales());

        Money directCosts = Money.ZERO;
        Money allocatedCentral = Money.ZERO;
        for (ProfitFacts.CostLine line : facts.costLines()) {
            Money lineAmount = line.amount() == null ? Money.ZERO : line.amount();
            if (line.allocatedCentral()) {
                allocatedCentral = allocatedCentral.plus(lineAmount);
            } else {
                directCosts = directCosts.plus(lineAmount);
            }
        }

        Money operatingExpenses =
                directCosts
                        .plus(allocatedCentral)
                        .plus(facts.shrinkage())
                        .plus(facts.courierFees());
        Money operatingProfit = grossProfit.plus(facts.deliveryIncome()).minus(operatingExpenses);
        BigDecimal operatingMarginPercent = marginPercent(operatingProfit, facts.netSales());
        Money cashReceived = facts.cashMovements().netCashReceived();

        return new ProfitLines(
                facts.netSales(),
                facts.deliveryIncome(),
                facts.cogs(),
                grossProfit,
                grossMarginPercent,
                facts.shrinkage(),
                facts.courierFees(),
                directCosts,
                allocatedCentral,
                operatingExpenses,
                operatingProfit,
                operatingMarginPercent,
                cashReceived,
                facts.costLines());
    }

    /**
     * Computes percentage margin {@code numerator / sales * 100} rounded {@code HALF_UP} to 2
     * decimals, returning {@code null} when {@code sales} is zero.
     *
     * @param numerator profit amount
     * @param sales net sales denominator
     * @return margin percentage or {@code null}
     */
    public static BigDecimal marginPercent(Money numerator, Money sales) {
        if (sales == null || sales.isZero()) {
            return null;
        }
        return numerator
                .amount()
                .multiply(ONE_HUNDRED)
                .divide(sales.amount(), Money.SCALE, RoundingMode.HALF_UP);
    }
}
