package com.merqo.finance.service.rules;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.merqo.access.LocationType;
import com.merqo.common.money.Money;
import com.merqo.common.time.BusinessTime;
import com.merqo.finance.domain.PeriodRange;
import com.merqo.finance.domain.ProfitCalculator;
import com.merqo.finance.domain.ProfitFacts;
import com.merqo.finance.domain.ProfitLines;
import com.merqo.finance.domain.policy.Insight;
import com.merqo.finance.domain.policy.InsightContext;
import com.merqo.finance.domain.policy.InsightRule;
import com.merqo.finance.domain.policy.InsightTarget;
import com.merqo.finance.domain.policy.InsightType;
import com.merqo.finance.domain.policy.MarginDropPolicy;
import com.merqo.finance.domain.policy.Severity;
import com.merqo.finance.domain.policy.WeakBranchPolicy;
import com.merqo.finance.service.FinanceCostCalculatorService;
import com.merqo.finance.service.FinanceCostCalculatorService.CostSnapshot;
import com.merqo.finance.service.FinanceCostCalculatorService.LocationCostBreakdown;
import com.merqo.finance.service.FinanceDrilldownRepository;
import com.merqo.finance.service.FinanceDrilldownRepository.ProductFactRow;
import com.merqo.finance.service.FinanceFactRepository;
import com.merqo.finance.service.FinanceFactRepository.LocationFacts;
import com.merqo.location.Location;
import com.merqo.location.LocationRepository;

/** Cost-gated product margin and branch performance Action Center rules. */
public final class ProfitInsightRules {

    private ProfitInsightRules() {}

    @Component
    public static class MarginDroppingRule implements InsightRule {
        private final FinanceDrilldownRepository drilldownRepository;

        public MarginDroppingRule(FinanceDrilldownRepository drilldownRepository) {
            this.drilldownRepository = drilldownRepository;
        }

        @Override
        public InsightType type() {
            return InsightType.MARGIN_DROPPING;
        }

        @Override
        public List<Insight> evaluate(InsightContext context) {
            Set<UUID> profitLocs =
                    context.visibility().profitLocations(context.scopedLocationIds());
            if (profitLocs.isEmpty()) return List.of();

            PeriodRange cur = context.period();
            PeriodRange prev = cur.previous();
            List<ProductFactRow> curRows =
                    drilldownRepository.fetchProductFacts(cur, profitLocs, null, null, null);
            List<ProductFactRow> prevRows =
                    drilldownRepository.fetchProductFacts(prev, profitLocs, null, null, null);

            Map<UUID, ProductFactRow> prevByVariant = new LinkedHashMap<>();
            for (ProductFactRow p : prevRows) {
                prevByVariant.put(p.variantId(), p);
            }

            BigDecimal dropThreshold = context.settings().marginDropPoints();
            int minUnits = context.settings().marginMinUnits();
            Instant now = BusinessTime.now(context.clock());
            List<Insight> out = new ArrayList<>();

            for (ProductFactRow c : curRows) {
                ProductFactRow p = prevByVariant.get(c.variantId());
                if (p == null) continue;
                BigDecimal curMargin =
                        ProfitCalculator.marginPercent(c.netSales().minus(c.cogs()), c.netSales());
                BigDecimal prevMargin =
                        ProfitCalculator.marginPercent(p.netSales().minus(p.cogs()), p.netSales());
                if (!MarginDropPolicy.isMarginDropping(
                        curMargin,
                        prevMargin,
                        c.netUnits(),
                        p.netUnits(),
                        dropThreshold,
                        minUnits)) {
                    continue;
                }
                BigDecimal drop = prevMargin.subtract(curMargin).setScale(2, RoundingMode.HALF_UP);
                Severity sev =
                        drop.compareTo(dropThreshold.multiply(BigDecimal.valueOf(2))) >= 0
                                ? Severity.HIGH
                                : Severity.MEDIUM;
                out.add(
                        new Insight(
                                type(),
                                sev,
                                null,
                                "Margin dropping: " + c.sku(),
                                "%s (%s) gross margin dropped %s percentage points (%s%% -> %s%%)."
                                        .formatted(
                                                c.productName(),
                                                c.sku(),
                                                drop.toPlainString(),
                                                prevMargin.toPlainString(),
                                                curMargin.toPlainString()),
                                now,
                                new InsightTarget("VARIANT", c.variantId().toString())));
            }
            return out;
        }
    }

    @Component
    public static class WeakBranchRule implements InsightRule {
        private final FinanceFactRepository factRepository;
        private final FinanceCostCalculatorService costCalculator;
        private final LocationRepository locationRepository;

        public WeakBranchRule(
                FinanceFactRepository factRepository,
                FinanceCostCalculatorService costCalculator,
                LocationRepository locationRepository) {
            this.factRepository = factRepository;
            this.costCalculator = costCalculator;
            this.locationRepository = locationRepository;
        }

        @Override
        public InsightType type() {
            return InsightType.WEAK_BRANCH;
        }

        @Override
        public List<Insight> evaluate(InsightContext context) {
            // WEAK_BRANCH is an owner / company-wide comparison insight
            if (!context.visibility().canSeeCompany()) {
                return List.of();
            }

            List<Location> activeBranches =
                    locationRepository.findByActiveTrueOrderByCodeAsc().stream()
                            .filter(loc -> loc.getLocationType() == LocationType.BRANCH)
                            .toList();
            if (activeBranches.isEmpty()) return List.of();

            Set<UUID> allBranchIds = new LinkedHashSet<>();
            Map<UUID, Location> branchById = new LinkedHashMap<>();
            for (Location loc : activeBranches) {
                allBranchIds.add(loc.getId());
                branchById.put(loc.getId(), loc);
            }

            PeriodRange cur = context.period();
            PeriodRange prev = cur.previous();
            Map<UUID, LocationFacts> curFacts =
                    factRepository.fetchLocationFacts(cur, allBranchIds);
            Map<UUID, LocationFacts> prevFacts =
                    factRepository.fetchLocationFacts(prev, allBranchIds);

            CostSnapshot snapshot = costCalculator.loadSnapshot(cur.to());
            Map<UUID, LocationCostBreakdown> curCosts =
                    costCalculator.computeCosts(
                            snapshot,
                            cur,
                            allBranchIds,
                            context.visibility().canSeeEmployeePay(),
                            null,
                            null);
            Map<UUID, LocationCostBreakdown> prevCosts =
                    costCalculator.computeCosts(
                            snapshot,
                            prev,
                            allBranchIds,
                            context.visibility().canSeeEmployeePay(),
                            null,
                            null);

            Map<UUID, ProfitLines> curLinesByLoc = new LinkedHashMap<>();
            Map<UUID, ProfitLines> prevLinesByLoc = new LinkedHashMap<>();
            Money sumOpProfit = Money.ZERO;

            for (UUID locId : allBranchIds) {
                LocationFacts cf = curFacts.getOrDefault(locId, LocationFacts.empty(locId));
                LocationFacts pf = prevFacts.getOrDefault(locId, LocationFacts.empty(locId));
                LocationCostBreakdown cb = curCosts.get(locId);
                LocationCostBreakdown pb = prevCosts.get(locId);

                ProfitLines curLines =
                        ProfitCalculator.calculate(
                                new ProfitFacts(
                                        cf.totalNetSales(),
                                        cf.orderDeliveryIncome(),
                                        cf.totalCogs(),
                                        cf.shrinkage(),
                                        cf.courierFees(),
                                        cb != null ? cb.costLines() : List.of(),
                                        cf.cashMovements()));
                ProfitLines prevLines =
                        ProfitCalculator.calculate(
                                new ProfitFacts(
                                        pf.totalNetSales(),
                                        pf.orderDeliveryIncome(),
                                        pf.totalCogs(),
                                        pf.shrinkage(),
                                        pf.courierFees(),
                                        pb != null ? pb.costLines() : List.of(),
                                        pf.cashMovements()));
                curLinesByLoc.put(locId, curLines);
                prevLinesByLoc.put(locId, prevLines);
                sumOpProfit = sumOpProfit.plus(curLines.operatingProfit());
            }

            Money avgBranchOpProfit =
                    Money.of(
                            sumOpProfit
                                    .amount()
                                    .divide(
                                            BigDecimal.valueOf(allBranchIds.size()),
                                            Money.SCALE,
                                            RoundingMode.HALF_UP));

            BigDecimal expGrowthPct = context.settings().expenseGrowthPercent();
            Instant now = BusinessTime.now(context.clock());
            List<Insight> out = new ArrayList<>();

            for (UUID locId : allBranchIds) {
                if (!context.scopedLocationIds().contains(locId)) {
                    continue;
                }
                Location loc = branchById.get(locId);
                ProfitLines curLines = curLinesByLoc.get(locId);
                ProfitLines prevLines = prevLinesByLoc.get(locId);

                if (!WeakBranchPolicy.isWeakBranch(
                        curLines.operatingProfit(),
                        avgBranchOpProfit,
                        curLines.operatingExpenses(),
                        prevLines.operatingExpenses(),
                        curLines.netSales(),
                        prevLines.netSales(),
                        expGrowthPct)) {
                    continue;
                }

                Severity sev =
                        curLines.operatingProfit().isNegative() ? Severity.HIGH : Severity.MEDIUM;
                String detail =
                        curLines.operatingProfit().isNegative()
                                ? "%s posted negative operating profit (৳%s) vs branch average ৳%s."
                                        .formatted(
                                                loc.getName(),
                                                curLines.operatingProfit().amount(),
                                                avgBranchOpProfit.amount())
                                : "%s operating profit (৳%s) is below branch average (৳%s) or expenses outpaced sales."
                                        .formatted(
                                                loc.getName(),
                                                curLines.operatingProfit().amount(),
                                                avgBranchOpProfit.amount());
                out.add(
                        new Insight(
                                type(),
                                sev,
                                locId,
                                "Branch attention: " + loc.getName(),
                                detail,
                                now,
                                new InsightTarget("LOCATION", locId.toString())));
            }
            return out;
        }
    }
}
