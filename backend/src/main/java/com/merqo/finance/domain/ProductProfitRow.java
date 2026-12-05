package com.merqo.finance.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.UUID;

import com.merqo.common.money.Money;

/**
 * Derived product-level or variant-level profitability and return-rate row.
 *
 * <p>Responsibility: compute gross profit, margin %, return rate %, and discount % of list from
 * aggregated sales and return facts while safely handling zero-sales and zero-units denominators.
 *
 * <p>OOP concept: <b>Value Object (Record)</b> — encapsulates per-item margin/return metrics.
 */
public record ProductProfitRow(
        UUID productId,
        UUID variantId,
        String sku,
        String productName,
        String variantLabel,
        String categoryName,
        String brandName,
        long units,
        long unitsReturned,
        BigDecimal returnRatePercent,
        Money discountGiven,
        BigDecimal discountPercentOfList,
        Money netSales,
        Money cogs,
        Money grossProfit,
        BigDecimal marginPercent) {

    private static final BigDecimal ONE_HUNDRED = BigDecimal.valueOf(100);

    /**
     * Computes a {@link ProductProfitRow} from aggregated product/variant quantities and money
     * totals.
     *
     * @param productId product id
     * @param variantId variant id (null when aggregated at product level)
     * @param sku SKU (variant level) or primary product code
     * @param productName product name
     * @param variantLabel color/size description (nullable)
     * @param categoryName category name (nullable)
     * @param brandName brand name (nullable)
     * @param netUnits net sold units (after returns)
     * @param unitsReturned returned/restocked units
     * @param grossUnitsDenominator total gross sold units used as return-rate denominator
     * @param listValueBeforeDiscount list price value before discounts
     * @param discountGiven total discounts granted
     * @param netSales net sales revenue
     * @param cogs cost of goods sold
     * @return computed row
     */
    public static ProductProfitRow of(
            UUID productId,
            UUID variantId,
            String sku,
            String productName,
            String variantLabel,
            String categoryName,
            String brandName,
            long netUnits,
            long unitsReturned,
            long grossUnitsDenominator,
            Money listValueBeforeDiscount,
            Money discountGiven,
            Money netSales,
            Money cogs) {
        Money safeNetSales = netSales == null ? Money.ZERO : netSales;
        Money safeCogs = cogs == null ? Money.ZERO : cogs;
        Money safeDiscount = discountGiven == null ? Money.ZERO : discountGiven;

        Money grossProfit = safeNetSales.minus(safeCogs);
        BigDecimal marginPercent = ProfitCalculator.marginPercent(grossProfit, safeNetSales);

        BigDecimal returnRatePercent =
                grossUnitsDenominator <= 0
                        ? null
                        : BigDecimal.valueOf(unitsReturned)
                                .multiply(ONE_HUNDRED)
                                .divide(
                                        BigDecimal.valueOf(grossUnitsDenominator),
                                        Money.SCALE,
                                        RoundingMode.HALF_UP);

        BigDecimal discountPercentOfList =
                (listValueBeforeDiscount == null || listValueBeforeDiscount.isZero())
                        ? null
                        : safeDiscount
                                .amount()
                                .multiply(ONE_HUNDRED)
                                .divide(
                                        listValueBeforeDiscount.amount(),
                                        Money.SCALE,
                                        RoundingMode.HALF_UP);

        return new ProductProfitRow(
                productId,
                variantId,
                sku,
                productName,
                variantLabel,
                categoryName,
                brandName,
                netUnits,
                unitsReturned,
                returnRatePercent,
                safeDiscount,
                discountPercentOfList,
                safeNetSales,
                safeCogs,
                grossProfit,
                marginPercent);
    }
}
