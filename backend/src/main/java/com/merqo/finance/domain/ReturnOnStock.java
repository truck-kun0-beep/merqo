package com.merqo.finance.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;

import com.merqo.common.money.Money;

/**
 * Computes return on current stock value: {@code grossProfit / currentStockValueAtCost * 100}.
 *
 * <p>Responsibility: evaluate return-on-stock percentage using current stock value at cost (not a
 * period average), returning {@code null} when current stock value is zero.
 *
 * <p>OOP concept: <b>Pure Function</b> — isolates ratio calculation and zero-denominator guard.
 */
public final class ReturnOnStock {

    private static final BigDecimal ONE_HUNDRED = BigDecimal.valueOf(100);

    private ReturnOnStock() {
        // Utility class: not meant to be instantiated.
    }

    /**
     * Computes {@code grossProfit / currentStockValueAtCost * 100} rounded {@code HALF_UP} to 2
     * decimal places.
     *
     * @param grossProfit period gross profit
     * @param currentStockValueAtCost current stock value at cost
     * @return percentage or {@code null} when {@code currentStockValueAtCost} is null or zero
     */
    public static BigDecimal calculate(Money grossProfit, Money currentStockValueAtCost) {
        if (currentStockValueAtCost == null || currentStockValueAtCost.isZero()) {
            return null;
        }
        Money gp = grossProfit == null ? Money.ZERO : grossProfit;
        return gp.amount()
                .multiply(ONE_HUNDRED)
                .divide(currentStockValueAtCost.amount(), Money.SCALE, RoundingMode.HALF_UP);
    }
}
