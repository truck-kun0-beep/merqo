package com.merqo.finance.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.merqo.access.AccessContext;
import com.merqo.access.AccountType;
import com.merqo.access.EffectivePermissions;
import com.merqo.access.Permission;
import com.merqo.common.money.Money;

/**
 * Pure unit tests for {@link ProfitCalculator}, {@link PeriodComparison}, {@link ProductProfitRow},
 * {@link BranchRanker}, {@link StockValuation}, {@link ReturnOnStock}, and {@link
 * FinanceVisibility}.
 */
class ProfitAndReportDomainTest {

    @Test
    @DisplayName(
            "ProfitCalculator computes complete worked profit table and returns null margins on zero sales")
    void profitCalculatorWorkedTableAndZeroSales() {
        List<ProfitFacts.CostLine> costs =
                List.of(
                        new ProfitFacts.CostLine(
                                UUID.randomUUID(),
                                "RENT",
                                "Rent",
                                CostKind.FIXED,
                                Money.of(300),
                                false),
                        new ProfitFacts.CostLine(
                                null,
                                "ALLOCATED_CENTRAL",
                                "Allocated central costs",
                                null,
                                Money.of(100),
                                true));
        ProfitFacts.CashMovements cash =
                new ProfitFacts.CashMovements(
                        Money.of(1500), Money.of(600), Money.of(400), Money.of(200), Money.of(50));
        ProfitLines lines =
                ProfitCalculator.calculate(
                        new ProfitFacts(
                                Money.of(2000),
                                Money.of(150),
                                Money.of(900),
                                Money.of(80),
                                Money.of(40),
                                costs,
                                cash));

        assertEquals(Money.of(1100), lines.grossProfit());
        assertEquals(new BigDecimal("55.00"), lines.grossMarginPercent());
        assertEquals(Money.of(300), lines.directCostsTotal());
        assertEquals(Money.of(100), lines.allocatedCentralCosts());
        assertEquals(Money.of(520), lines.operatingExpenses());
        assertEquals(Money.of(730), lines.operatingProfit());
        assertEquals(new BigDecimal("36.50"), lines.operatingMarginPercent());
        assertEquals(Money.of(2250), lines.cashReceived());

        ProfitLines zeroSales =
                ProfitCalculator.calculate(
                        new ProfitFacts(
                                Money.ZERO,
                                Money.ZERO,
                                Money.ZERO,
                                Money.ZERO,
                                Money.ZERO,
                                List.of(),
                                ProfitFacts.CashMovements.ZERO));
        assertNull(zeroSales.grossMarginPercent());
        assertNull(zeroSales.operatingMarginPercent());
    }

    @Test
    @DisplayName("PeriodComparison handles zero previous base and negative-to-positive turnarounds")
    void periodComparisonCases() {
        PeriodComparison zeroPrev = PeriodComparison.of(Money.of(500), Money.ZERO);
        assertEquals(Money.of(500), zeroPrev.delta());
        assertNull(zeroPrev.percentChange());

        PeriodComparison turnaround = PeriodComparison.of(Money.of(50), Money.of(-100));
        assertEquals(Money.of(150), turnaround.delta());
        assertEquals(new BigDecimal("150.00"), turnaround.percentChange());
    }

    @Test
    @DisplayName("ProductProfitRow computes margins, return rates, discount %, and handles zeros")
    void productProfitRowCalculations() {
        ProductProfitRow row =
                ProductProfitRow.of(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        "TS-BLK-M",
                        "T-Shirt",
                        "Black / M",
                        "Tops",
                        "Merqo",
                        8,
                        2,
                        10,
                        Money.of(2000),
                        Money.of(200),
                        Money.of(1600),
                        Money.of(800));
        assertEquals(Money.of(800), row.grossProfit());
        assertEquals(new BigDecimal("50.00"), row.marginPercent());
        assertEquals(new BigDecimal("20.00"), row.returnRatePercent());
        assertEquals(new BigDecimal("10.00"), row.discountPercentOfList());

        ProductProfitRow zero =
                ProductProfitRow.of(
                        UUID.randomUUID(),
                        null,
                        "ZERO",
                        "Empty",
                        null,
                        null,
                        null,
                        0,
                        0,
                        0,
                        Money.ZERO,
                        Money.ZERO,
                        Money.ZERO,
                        Money.ZERO);
        assertNull(zero.marginPercent());
        assertNull(zero.returnRatePercent());
        assertNull(zero.discountPercentOfList());
    }

    @Test
    @DisplayName(
            "BranchRanker ranks with location-id tie-break, employee floor 1, and null cancel rate")
    void branchRankerSortingAndMetrics() {
        UUID id1 = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID id2 = UUID.fromString("00000000-0000-0000-0000-000000000002");

        BranchRanker.BranchRow r2 =
                BranchRanker.BranchRow.create(
                        id2,
                        "MP",
                        "Mirpur",
                        Money.of(1000),
                        Money.of(400),
                        Money.of(200),
                        new BigDecimal("20.00"),
                        0,
                        0,
                        0);
        BranchRanker.BranchRow r1 =
                BranchRanker.BranchRow.create(
                        id1,
                        "DM",
                        "Dhanmondi",
                        Money.of(1000),
                        Money.of(500),
                        Money.of(300),
                        new BigDecimal("30.00"),
                        2,
                        10,
                        2);

        assertEquals(Money.of(1000), r2.salesPerEmployee());
        assertNull(r2.cancellationRatePercent());
        assertEquals(Money.of(500), r1.salesPerEmployee());
        assertEquals(new BigDecimal("20.00"), r1.cancellationRatePercent());

        List<BranchRanker.BranchRow> rankedBySales =
                BranchRanker.rank(List.of(r2, r1), BranchRanker.SortMetric.NET_SALES, true);
        assertEquals(id1, rankedBySales.get(0).locationId());
        assertEquals(id2, rankedBySales.get(1).locationId());
    }

    @Test
    @DisplayName(
            "StockValuation clamps negatives and ReturnOnStock returns null on zero stock value")
    void stockValuationAndReturnOnStock() {
        StockValuation val = StockValuation.of(10, -3, Money.of(100), 4, Money.of(400), -1);
        assertEquals(10, val.onHandUnits());
        assertEquals(0, val.inInspectionUnits());
        assertEquals(Money.of(1000), val.stockValueAtCost());
        assertEquals(0, val.inTransitUnits());
        assertEquals(Money.of(400), val.withCouriersValue());

        assertEquals(
                new BigDecimal("25.00"),
                ReturnOnStock.calculate(Money.of(250), val.stockValueAtCost()));
        assertNull(ReturnOnStock.calculate(Money.of(250), Money.ZERO));
    }

    @Test
    @DisplayName(
            "FinanceVisibility enforces combinations for owner, manager, finance staff, and cashier")
    void financeVisibilityPermissions() {
        UUID dm = UUID.randomUUID();
        UUID mp = UUID.randomUUID();
        UUID ut = UUID.randomUUID();
        Set<UUID> all = Set.of(dm, mp, ut);

        AccessContext owner =
                new AccessContext(
                        UUID.randomUUID(),
                        "owner",
                        AccountType.OWNER,
                        EffectivePermissions.forOwner(),
                        Set.of(),
                        false);
        FinanceVisibility ownerVis = FinanceVisibility.of(owner);
        assertTrue(ownerVis.canSeeCompany());
        assertTrue(ownerVis.canSeeEmployeePay());
        assertTrue(ownerVis.canSeeProfit(ut));
        assertEquals(all, ownerVis.profitLocations(all));

        AccessContext manager =
                new AccessContext(
                        UUID.randomUUID(),
                        "mgr",
                        AccountType.MANAGER,
                        new EffectivePermissions(
                                false,
                                Set.of(),
                                Map.of(
                                        Permission.DASHBOARD_VIEW, Set.of(dm, mp),
                                        Permission.COST_VIEW, Set.of(dm))),
                        Set.of(dm, mp),
                        false);
        FinanceVisibility mgrVis = FinanceVisibility.of(manager);
        assertFalse(mgrVis.canSeeCompany());
        assertFalse(mgrVis.canSeeEmployeePay());
        assertEquals(Set.of(dm, mp), mgrVis.salesLocations(all));
        assertEquals(Set.of(dm), mgrVis.costLocations(all));
        assertEquals(Set.of(dm), mgrVis.profitLocations(all));
        assertTrue(mgrVis.canSeeSales(mp));
        assertFalse(mgrVis.canSeeProfit(mp));

        AccessContext financeStaff =
                new AccessContext(
                        UUID.randomUUID(),
                        "fin",
                        AccountType.STAFF,
                        new EffectivePermissions(
                                false,
                                Set.of(),
                                Map.of(
                                        Permission.FINANCE_REPORT_VIEW, Set.of(dm),
                                        Permission.COST_VIEW, Set.of(dm))),
                        Set.of(dm),
                        false);
        FinanceVisibility finVis = FinanceVisibility.of(financeStaff);
        assertFalse(finVis.canSeeCompany());
        assertFalse(finVis.canSeeEmployeePay());
        assertTrue(finVis.canSeeProfit(dm));
        assertFalse(finVis.canSeeProfit(ut));
        assertEquals(Set.of(dm), finVis.profitLocations(all));

        AccessContext cashier =
                new AccessContext(
                        UUID.randomUUID(),
                        "cashier",
                        AccountType.STAFF,
                        new EffectivePermissions(
                                false, Set.of(), Map.of(Permission.POS_SELL, Set.of(dm))),
                        Set.of(dm),
                        false);
        FinanceVisibility cashierVis = FinanceVisibility.of(cashier);
        assertFalse(cashierVis.canSeeSales(dm));
        assertFalse(cashierVis.canSeeCosts(dm));
        assertFalse(cashierVis.canSeeProfit(dm));
        assertTrue(cashierVis.profitLocations(all).isEmpty());
    }
}
