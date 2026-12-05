package com.merqo.finance.domain;

import java.util.List;
import java.util.UUID;

import com.merqo.common.money.Money;

/**
 * Aggregated monetary and cost facts supplied to {@link ProfitCalculator} for a location or
 * company.
 *
 * <p>Responsibility: group all period inputs (sales revenue, delivery income, COGS, shrinkage,
 * courier fees, effective cost lines, and cash movements) into an immutable input carrier.
 *
 * <p>OOP concept: <b>Parameter Object (Record)</b> — keeps the profit calculation signature stable
 * and framework-free.
 *
 * @param netSales product revenue excluding tax and delivery charges, after discounts, minus POS
 *     returns
 * @param deliveryIncome shipping fees from orders recognized as delivered
 * @param cogs cost of goods sold matched to recognized net sales (net of POS return COGS)
 * @param shrinkage net inventory shrinkage cost (positive = loss, negative = gain)
 * @param courierFees courier settlement fees deducted on settlements received in the period
 * @param costLines effective direct category costs and allocated central share for the period
 * @param cashMovements cash-in and cash-out events occurring on dates inside the period
 */
public record ProfitFacts(
        Money netSales,
        Money deliveryIncome,
        Money cogs,
        Money shrinkage,
        Money courierFees,
        List<CostLine> costLines,
        CashMovements cashMovements) {

    public ProfitFacts {
        netSales = zeroIfNull(netSales);
        deliveryIncome = zeroIfNull(deliveryIncome);
        cogs = zeroIfNull(cogs);
        shrinkage = zeroIfNull(shrinkage);
        courierFees = zeroIfNull(courierFees);
        costLines = costLines == null ? List.of() : List.copyOf(costLines);
        cashMovements = cashMovements == null ? CashMovements.ZERO : cashMovements;
    }

    private static Money zeroIfNull(Money value) {
        return value == null ? Money.ZERO : value;
    }

    /**
     * One effective operating cost line included inside operating expenses.
     *
     * @param categoryId cost category id (nullable for aggregated allocated central share line)
     * @param code category code (e.g. {@code RENT} or {@code ALLOCATED_CENTRAL})
     * @param label display label
     * @param kind category kind (nullable for allocated central share)
     * @param amount prorated effective cost amount
     * @param allocatedCentral {@code true} when representing allocated central overhead share
     */
    public record CostLine(
            UUID categoryId,
            String code,
            String label,
            CostKind kind,
            Money amount,
            boolean allocatedCentral) {}

    /**
     * Period cash movement components occurring by event date (distinct from accrual sales and
     * profit).
     *
     * @param posPayments POS sale payments collected
     * @param verifiedOnlinePayments online order payments verified
     * @param courierSettlementsReceived net cash received from courier COD settlements
     * @param posRefunds cash/tender refunded on POS returns
     * @param onlineRefundPayouts completed online refund payouts
     */
    public record CashMovements(
            Money posPayments,
            Money verifiedOnlinePayments,
            Money courierSettlementsReceived,
            Money posRefunds,
            Money onlineRefundPayouts) {

        public static final CashMovements ZERO =
                new CashMovements(Money.ZERO, Money.ZERO, Money.ZERO, Money.ZERO, Money.ZERO);

        public CashMovements {
            posPayments = posPayments == null ? Money.ZERO : posPayments;
            verifiedOnlinePayments =
                    verifiedOnlinePayments == null ? Money.ZERO : verifiedOnlinePayments;
            courierSettlementsReceived =
                    courierSettlementsReceived == null ? Money.ZERO : courierSettlementsReceived;
            posRefunds = posRefunds == null ? Money.ZERO : posRefunds;
            onlineRefundPayouts = onlineRefundPayouts == null ? Money.ZERO : onlineRefundPayouts;
        }

        /**
         * Net cash received: {@code posPayments + verifiedOnlinePayments +
         * courierSettlementsReceived - posRefunds - onlineRefundPayouts}.
         *
         * @return net cash received (never includes un-tracked expense payouts)
         */
        public Money netCashReceived() {
            return posPayments
                    .plus(verifiedOnlinePayments)
                    .plus(courierSettlementsReceived)
                    .minus(posRefunds)
                    .minus(onlineRefundPayouts);
        }
    }
}
