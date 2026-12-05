package com.merqo.finance.domain;

import java.math.BigDecimal;
import java.util.List;

import com.merqo.common.money.Money;

/**
 * Computed profitability summary lines derived purely from {@link ProfitFacts}.
 *
 * <p>Responsibility: hold all derived sales, margin, expense, operating profit, and cash-received
 * lines matching Merqo's accounting definitions.
 *
 * <p>OOP concept: <b>Value Object (Record)</b> — immutable computed output never persisted to the
 * database.
 *
 * @param netSales net product revenue excluding tax and delivery charges
 * @param deliveryIncome shipping fees on delivered orders
 * @param cogs cost of goods sold
 * @param grossProfit {@code netSales - cogs}
 * @param grossMarginPercent {@code grossProfit / netSales * 100}, or {@code null} when net sales is
 *     zero
 * @param shrinkage inventory shrinkage cost (positive = loss)
 * @param courierFees courier settlement fees
 * @param directCostsTotal sum of direct non-central operating cost lines
 * @param allocatedCentralCosts sum of allocated central overhead shares
 * @param operatingExpenses {@code directCostsTotal + allocatedCentralCosts + shrinkage +
 *     courierFees}
 * @param operatingProfit {@code grossProfit + deliveryIncome - operatingExpenses}
 * @param operatingMarginPercent {@code operatingProfit / netSales * 100}, or {@code null} when net
 *     sales is zero
 * @param cashReceived net cash received from customer/courier money events
 * @param costLines itemized cost lines included in expenses
 */
public record ProfitLines(
        Money netSales,
        Money deliveryIncome,
        Money cogs,
        Money grossProfit,
        BigDecimal grossMarginPercent,
        Money shrinkage,
        Money courierFees,
        Money directCostsTotal,
        Money allocatedCentralCosts,
        Money operatingExpenses,
        Money operatingProfit,
        BigDecimal operatingMarginPercent,
        Money cashReceived,
        List<ProfitFacts.CostLine> costLines) {}
