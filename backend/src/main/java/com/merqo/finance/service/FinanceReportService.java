package com.merqo.finance.service;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.merqo.access.AccessContext;
import com.merqo.common.error.ErrorCodes;
import com.merqo.common.error.ForbiddenException;
import com.merqo.common.error.NotFoundException;
import com.merqo.common.money.Money;
import com.merqo.common.time.BusinessTime;
import com.merqo.finance.domain.CostKind;
import com.merqo.finance.domain.CostMonth;
import com.merqo.finance.domain.FinanceRuleException;
import com.merqo.finance.domain.FinanceVisibility;
import com.merqo.finance.domain.PeriodComparison;
import com.merqo.finance.domain.PeriodRange;
import com.merqo.finance.domain.ProfitCalculator;
import com.merqo.finance.domain.ProfitFacts;
import com.merqo.finance.domain.ProfitFacts.CashMovements;
import com.merqo.finance.domain.ProfitFacts.CostLine;
import com.merqo.finance.domain.ProfitLines;
import com.merqo.finance.service.FinanceCostCalculatorService.CostSnapshot;
import com.merqo.finance.service.FinanceCostCalculatorService.LocationCostBreakdown;
import com.merqo.finance.service.FinanceFactRepository.DailyTrendFact;
import com.merqo.finance.service.FinanceFactRepository.LocationFacts;
import com.merqo.location.Location;
import com.merqo.location.LocationRepository;

/**
 * Orchestrates Phase 8 financial reports: Overview, Profit & Loss, and Definitions.
 *
 * <p>Every profit calculation delegates directly to {@link ProfitCalculator} over aggregated SQL
 * facts and prorated versioned costs. Cost, COGS, shrinkage, expense, and profit fields are omitted
 * completely from serialized JSON unless the caller holds profit visibility for the scope.
 */
@Service
public class FinanceReportService {

    private final FinanceFactRepository factRepository;
    private final FinanceCostCalculatorService costCalculator;
    private final LocationRepository locationRepository;
    private final Clock clock;

    public FinanceReportService(
            FinanceFactRepository factRepository,
            FinanceCostCalculatorService costCalculator,
            LocationRepository locationRepository,
            Clock clock) {
        this.factRepository = factRepository;
        this.costCalculator = costCalculator;
        this.locationRepository = locationRepository;
        this.clock = clock;
    }

    /** Resolved date window metadata. */
    public record RangeView(
            LocalDate from,
            LocalDate to,
            long days,
            LocalDate previousFrom,
            LocalDate previousTo,
            boolean weeklyTrend) {}

    /** Scope metadata describing which locations contributed to a report. */
    public record ScopeView(
            UUID locationId,
            String locationCode,
            String locationName,
            boolean companyScope,
            List<UUID> visibleLocationIds) {}

    /** Visibility flags returned to help the UI hide unauthorized sections cleanly. */
    public record PermissionsView(
            boolean canSeeSales,
            boolean canSeeCosts,
            boolean canSeeProfit,
            boolean canSeeCompany,
            boolean canSeeEmployeePay) {}

    /** Period-over-period comparison card values. */
    public record ComparisonView(
            BigDecimal current, BigDecimal previous, BigDecimal delta, BigDecimal percentChange) {
        public static ComparisonView from(PeriodComparison c) {
            return new ComparisonView(
                    c.current().amount(),
                    c.previous().amount(),
                    c.delta().amount(),
                    c.percentChange());
        }
    }

    /** Cash receipt & payout summary. */
    public record CashMovementsView(
            BigDecimal posPayments,
            BigDecimal verifiedOnlinePayments,
            BigDecimal courierSettlementsReceived,
            BigDecimal posRefunds,
            BigDecimal onlineRefundPayouts,
            BigDecimal netCashReceived) {
        public static CashMovementsView from(CashMovements c) {
            return new CashMovementsView(
                    c.posPayments().amount(),
                    c.verifiedOnlinePayments().amount(),
                    c.courierSettlementsReceived().amount(),
                    c.posRefunds().amount(),
                    c.onlineRefundPayouts().amount(),
                    c.netCashReceived().amount());
        }
    }

    /** Overview KPI cards; cost/profit fields omitted cleanly when caller lacks COST_VIEW. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record OverviewKpisView(
            ComparisonView netSales,
            long posSalesCount,
            long onlineOrdersShippedCount,
            ComparisonView grossProfit,
            BigDecimal grossMarginPercent,
            ComparisonView operatingProfit,
            BigDecimal operatingMarginPercent,
            ComparisonView operatingExpenses,
            ComparisonView cashReceived) {}

    /** One category row in P&L operating expenses. */
    public record CostLineView(
            UUID categoryId,
            String code,
            String label,
            CostKind kind,
            BigDecimal amount,
            boolean allocatedCentral) {}

    /** Full profit summary block; omitted entirely on Overview when !includeProfit. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ProfitLinesView(
            BigDecimal netSales,
            BigDecimal deliveryIncome,
            long posSalesCount,
            long onlineOrdersShippedCount,
            BigDecimal cogs,
            BigDecimal grossProfit,
            BigDecimal grossMarginPercent,
            BigDecimal shrinkage,
            BigDecimal courierFees,
            BigDecimal directCostsTotal,
            BigDecimal allocatedCentralCosts,
            BigDecimal operatingExpenses,
            BigDecimal operatingProfit,
            BigDecimal operatingMarginPercent,
            CashMovementsView cashMovements) {}

    /** One day or week point in the Overview trend chart. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record TrendPointView(
            LocalDate date,
            BigDecimal netSales,
            BigDecimal cogs,
            BigDecimal grossProfit,
            BigDecimal operatingProfit) {}

    /** Executive Overview response. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record OverviewView(
            RangeView range,
            ScopeView scope,
            PermissionsView permissions,
            Boolean unconfirmedCostsPresent,
            Boolean employeePayExcluded,
            OverviewKpisView kpis,
            ProfitLinesView profitSummary,
            List<TrendPointView> trend) {}

    /** Profit & Loss response. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ProfitLossView(
            RangeView range,
            ScopeView scope,
            PermissionsView permissions,
            Boolean unconfirmedCostsPresent,
            Boolean employeePayExcluded,
            ProfitLinesView current,
            ProfitLinesView previous,
            ComparisonView netSalesComparison,
            ComparisonView grossProfitComparison,
            ComparisonView operatingExpensesComparison,
            ComparisonView operatingProfitComparison,
            List<CostLineView> costLines) {}

    /** Formula definition item for /reports/definitions and UI info popovers. */
    public record DefinitionView(
            String id, String term, String formula, String recognitionTiming, String scopeNote) {}

    /** Parsed scope resolution across active locations and caller visibility. */
    public record ResolvedScope(
            UUID requestedLocationId,
            String locationCode,
            String locationName,
            boolean companyScope,
            Set<UUID> targetLocationIds,
            boolean canSeeCosts,
            boolean canSeeProfit,
            boolean canSeeCompany,
            boolean canSeeEmployeePay) {}

    /** Resolves date query parameters using Dhaka calendar dates. */
    public PeriodRange resolveRange(LocalDate from, LocalDate to, String preset) {
        if (from != null && to != null) {
            return new PeriodRange(from, to);
        }
        if (from != null || to != null) {
            throw FinanceRuleException.validation(
                    ErrorCodes.INVALID_RANGE,
                    "Both 'from' and 'to' dates must be provided together.");
        }
        LocalDate today = BusinessTime.today(clock);
        if (preset == null || preset.isBlank()) {
            return PeriodRange.currentMonthToDate(clock);
        }
        return switch (preset.trim().toUpperCase(Locale.ROOT)) {
            case "TODAY" -> new PeriodRange(today, today);
            case "LAST_7_DAYS" -> new PeriodRange(today.minusDays(6), today);
            case "LAST_30_DAYS" -> new PeriodRange(today.minusDays(29), today);
            case "THIS_MONTH" -> PeriodRange.currentMonthToDate(clock);
            case "LAST_MONTH" -> {
                CostMonth prev = CostMonth.of(today).minusMonths(1);
                yield new PeriodRange(prev.firstDay(), prev.lastDay());
            }
            default ->
                    throw FinanceRuleException.validation(
                            ErrorCodes.INVALID_RANGE, "Unknown period preset: " + preset);
        };
    }

    /** Resolves caller scope & visibility, enforcing 404 on out-of-scope locationId. */
    public ResolvedScope resolveScope(AccessContext context, UUID locationId) {
        FinanceVisibility visibility = FinanceVisibility.of(context);
        List<Location> allLocations = locationRepository.findAllByOrderByCodeAsc();
        Map<UUID, Location> byId = new LinkedHashMap<>();
        Set<UUID> allIds = new LinkedHashSet<>();
        for (Location loc : allLocations) {
            byId.put(loc.getId(), loc);
            allIds.add(loc.getId());
        }

        if (locationId != null) {
            Location loc = byId.get(locationId);
            if (loc == null || (!context.isOwner() && !context.isInScope(locationId))) {
                throw new NotFoundException(ErrorCodes.NOT_FOUND, "Location not found.");
            }
            if (!visibility.canSeeSales(locationId)) {
                throw new ForbiddenException(
                        ErrorCodes.FORBIDDEN,
                        "You do not have permission to view reports at this location.");
            }
            boolean costs = visibility.canSeeCosts(locationId);
            boolean profit = visibility.canSeeProfit(locationId);
            return new ResolvedScope(
                    loc.getId(),
                    loc.getCode(),
                    loc.getName(),
                    false,
                    Set.of(loc.getId()),
                    costs,
                    profit,
                    visibility.canSeeCompany(),
                    visibility.canSeeEmployeePay());
        }

        if (visibility.canSeeCompany()) {
            return new ResolvedScope(
                    null,
                    "COMPANY",
                    "All locations (Company)",
                    true,
                    allIds,
                    true,
                    true,
                    true,
                    visibility.canSeeEmployeePay());
        }

        Set<UUID> visibleSalesLocs = visibility.salesLocations(allIds);
        if (visibleSalesLocs.isEmpty()) {
            throw new ForbiddenException(
                    ErrorCodes.FORBIDDEN, "You do not have permission to view finance reports.");
        }
        boolean canSeeCosts = visibleSalesLocs.stream().allMatch(visibility::canSeeCosts);
        boolean canSeeProfit = visibleSalesLocs.stream().allMatch(visibility::canSeeProfit);
        String code =
                visibleSalesLocs.size() == 1
                        ? byId.get(visibleSalesLocs.iterator().next()).getCode()
                        : "SCOPED";
        String name =
                visibleSalesLocs.size() == 1
                        ? byId.get(visibleSalesLocs.iterator().next()).getName()
                        : "My assigned locations";
        return new ResolvedScope(
                null,
                code,
                name,
                false,
                visibleSalesLocs,
                canSeeCosts,
                canSeeProfit,
                false,
                visibility.canSeeEmployeePay());
    }

    @Transactional(readOnly = true)
    public OverviewView getOverview(
            AccessContext context, LocalDate from, LocalDate to, String preset, UUID locationId) {
        PeriodRange range = resolveRange(from, to, preset);
        PeriodRange previous = range.previous();
        ResolvedScope scope = resolveScope(context, locationId);

        Map<UUID, LocationFacts> curFacts =
                factRepository.fetchLocationFacts(range, scope.targetLocationIds());
        Map<UUID, LocationFacts> prevFacts =
                factRepository.fetchLocationFacts(previous, scope.targetLocationIds());

        PeriodProfitBundle curBundle = computeBundle(range, scope, curFacts, null);
        PeriodProfitBundle prevBundle =
                computeBundle(previous, scope, prevFacts, curBundle.snapshot);

        Map<LocalDate, DailyTrendFact> dailyFacts =
                factRepository.fetchDailyTrendFacts(range, scope.targetLocationIds());
        List<TrendPointView> trend = buildTrend(range, dailyFacts, curBundle, scope.canSeeProfit());

        RangeView rangeView = toRangeView(range, previous);
        ScopeView scopeView = toScopeView(scope);
        PermissionsView permsView = toPermissionsView(scope);

        OverviewKpisView kpis;
        ProfitLinesView profitSummary = null;
        Boolean unconfirmedCostsPresent = null;
        Boolean employeePayExcluded = null;

        if (scope.canSeeProfit()) {
            ProfitLines curLines = curBundle.profitLines;
            ProfitLines prevLines = prevBundle.profitLines;
            kpis =
                    new OverviewKpisView(
                            ComparisonView.from(
                                    PeriodComparison.of(curLines.netSales(), prevLines.netSales())),
                            curBundle.posSalesCount,
                            curBundle.onlineOrdersShippedCount,
                            ComparisonView.from(
                                    PeriodComparison.of(
                                            curLines.grossProfit(), prevLines.grossProfit())),
                            curLines.grossMarginPercent(),
                            ComparisonView.from(
                                    PeriodComparison.of(
                                            curLines.operatingProfit(),
                                            prevLines.operatingProfit())),
                            curLines.operatingMarginPercent(),
                            ComparisonView.from(
                                    PeriodComparison.of(
                                            curLines.operatingExpenses(),
                                            prevLines.operatingExpenses())),
                            ComparisonView.from(
                                    PeriodComparison.of(
                                            curLines.cashReceived(), prevLines.cashReceived())));
            profitSummary =
                    toProfitLinesView(
                            curLines,
                            curBundle.cashMovements,
                            curBundle.posSalesCount,
                            curBundle.onlineOrdersShippedCount,
                            true);
            unconfirmedCostsPresent = curBundle.unconfirmedCostsPresent;
            employeePayExcluded = !scope.canSeeEmployeePay();
        } else {
            Money curSales = sumNetSales(curFacts.values());
            Money prevSales = sumNetSales(prevFacts.values());
            Money curCash = sumCashMovements(curFacts.values()).netCashReceived();
            Money prevCash = sumCashMovements(prevFacts.values()).netCashReceived();
            kpis =
                    new OverviewKpisView(
                            ComparisonView.from(PeriodComparison.of(curSales, prevSales)),
                            curBundle.posSalesCount,
                            curBundle.onlineOrdersShippedCount,
                            null,
                            null,
                            null,
                            null,
                            null,
                            ComparisonView.from(PeriodComparison.of(curCash, prevCash)));
        }

        return new OverviewView(
                rangeView,
                scopeView,
                permsView,
                unconfirmedCostsPresent,
                employeePayExcluded,
                kpis,
                profitSummary,
                trend);
    }

    @Transactional(readOnly = true)
    public ProfitLossView getProfitLoss(
            AccessContext context, LocalDate from, LocalDate to, String preset, UUID locationId) {
        PeriodRange range = resolveRange(from, to, preset);
        PeriodRange previous = range.previous();
        ResolvedScope scope = resolveScope(context, locationId);

        Map<UUID, LocationFacts> curFacts =
                factRepository.fetchLocationFacts(range, scope.targetLocationIds());
        Map<UUID, LocationFacts> prevFacts =
                factRepository.fetchLocationFacts(previous, scope.targetLocationIds());

        PeriodProfitBundle curBundle = computeBundle(range, scope, curFacts, null);
        PeriodProfitBundle prevBundle =
                computeBundle(previous, scope, prevFacts, curBundle.snapshot);

        RangeView rangeView = toRangeView(range, previous);
        ScopeView scopeView = toScopeView(scope);
        PermissionsView permsView = toPermissionsView(scope);

        ProfitLines curLines = curBundle.profitLines;
        ProfitLines prevLines = prevBundle.profitLines;

        ComparisonView netSalesComp =
                ComparisonView.from(PeriodComparison.of(curLines.netSales(), prevLines.netSales()));

        if (!scope.canSeeProfit()) {
            return new ProfitLossView(
                    rangeView,
                    scopeView,
                    permsView,
                    null,
                    null,
                    toProfitLinesView(
                            curLines,
                            curBundle.cashMovements,
                            curBundle.posSalesCount,
                            curBundle.onlineOrdersShippedCount,
                            false),
                    toProfitLinesView(
                            prevLines,
                            prevBundle.cashMovements,
                            prevBundle.posSalesCount,
                            prevBundle.onlineOrdersShippedCount,
                            false),
                    netSalesComp,
                    null,
                    null,
                    null,
                    null);
        }

        List<CostLineView> costLineViews =
                curLines.costLines().stream()
                        .map(
                                cl ->
                                        new CostLineView(
                                                cl.categoryId(),
                                                cl.code(),
                                                cl.label(),
                                                cl.kind(),
                                                cl.amount().amount(),
                                                cl.allocatedCentral()))
                        .toList();

        return new ProfitLossView(
                rangeView,
                scopeView,
                permsView,
                curBundle.unconfirmedCostsPresent,
                !scope.canSeeEmployeePay(),
                toProfitLinesView(
                        curLines,
                        curBundle.cashMovements,
                        curBundle.posSalesCount,
                        curBundle.onlineOrdersShippedCount,
                        true),
                toProfitLinesView(
                        prevLines,
                        prevBundle.cashMovements,
                        prevBundle.posSalesCount,
                        prevBundle.onlineOrdersShippedCount,
                        true),
                netSalesComp,
                ComparisonView.from(
                        PeriodComparison.of(curLines.grossProfit(), prevLines.grossProfit())),
                ComparisonView.from(
                        PeriodComparison.of(
                                curLines.operatingExpenses(), prevLines.operatingExpenses())),
                ComparisonView.from(
                        PeriodComparison.of(
                                curLines.operatingProfit(), prevLines.operatingProfit())),
                costLineViews);
    }

    @Transactional(readOnly = true)
    public List<DefinitionView> getDefinitions(AccessContext context) {
        if (context == null) {
            throw new ForbiddenException(ErrorCodes.FORBIDDEN, "Authentication required.");
        }
        return List.of(
                new DefinitionView(
                        "net_sales",
                        "Net Sales",
                        "POS sales ex-tax minus POS returns ex-tax, plus shipped/delivered order goods value minus order discounts and partial-delivery returns (full refused/returned orders = 0).",
                        "POS: sale timestamp in Asia/Dhaka. Online/Manual orders: first SHIPPED timestamp in Asia/Dhaka.",
                        "Excludes tax and excludes delivery fees (reported separately under Delivery Income)."),
                new DefinitionView(
                        "delivery_income",
                        "Delivery Income",
                        "Sum of shipping fees charged on recognized shipped/delivered orders (zero for full refused/returned orders).",
                        "First SHIPPED timestamp in Asia/Dhaka.",
                        "Tracked separately from courier charges paid to courier partners."),
                new DefinitionView(
                        "cogs",
                        "Cost of Goods Sold (COGS)",
                        "Sum of quantity * unit_cost_snapshot on POS sales (less returned POS units) plus shipped order units * order_lines.unit_cost_snapshot (less partial/full order returns).",
                        "Matches revenue recognition timing (POS sale date / first SHIPPED date).",
                        "Requires COST_VIEW permission; hidden from unauthorized roles."),
                new DefinitionView(
                        "gross_profit",
                        "Gross Profit",
                        "Net Sales + Delivery Income - COGS.",
                        "Derived dynamically from period facts.",
                        "Requires COST_VIEW + sales/report permission."),
                new DefinitionView(
                        "gross_margin_percent",
                        "Gross Margin %",
                        "(Gross Profit / (Net Sales + Delivery Income)) * 100 (0.00 when total revenue <= 0).",
                        "Derived dynamically.",
                        "Percentage rounded to 2 decimal places."),
                new DefinitionView(
                        "shrinkage",
                        "Inventory Shrinkage",
                        "Cost value of stock written off in inspection (INSPECTION_WRITE_OFF), negative adjustments (ADJUSTMENT_OUT), and count shortages (negative COUNT_CORRECTION).",
                        "Stock movement created_at in Asia/Dhaka.",
                        "Included inside Operating Expenses; never double-counted with COGS."),
                new DefinitionView(
                        "courier_fees",
                        "Courier Fees",
                        "Sum of settlement line fees deducted by courier partners on COD settlements.",
                        "Settlement received_on business date.",
                        "Attributed per order to the fulfilling branch or warehouse."),
                new DefinitionView(
                        "direct_costs",
                        "Direct Operating Costs",
                        "Effective monthly operating costs entered/scheduled directly at each location, prorated by overlapped calendar days in the selected range.",
                        "Calendar days in period / days in month per overlapped month.",
                        "Monthly entries confirm/override schedules; employee pay lines require owner / COST_EDIT_FIXED."),
                new DefinitionView(
                        "allocated_central_costs",
                        "Allocated Central Overhead",
                        "Central (company-wide) effective monthly costs prorated by days in range and split across active branches and online warehouse using the active Allocation Rule (EQUAL, BY_SALES, or CUSTOM_PERCENT).",
                        "Calendar days in period / days in month per overlapped month.",
                        "Uses Largest-Remainder paisa split so target shares sum identically to company central total."),
                new DefinitionView(
                        "operating_expenses",
                        "Operating Expenses",
                        "Direct Operating Costs + Allocated Central Overhead + Inventory Shrinkage + Courier Fees.",
                        "Derived dynamically from period facts and prorated monthly costs.",
                        "Requires COST_VIEW permission."),
                new DefinitionView(
                        "operating_profit",
                        "Operating Profit",
                        "Gross Profit - Operating Expenses.",
                        "Derived dynamically.",
                        "Requires COST_VIEW + sales/report permission."),
                new DefinitionView(
                        "cash_received",
                        "Net Cash Received",
                        "POS Payments + Verified Online Order Payments + Net Courier COD Settlements Received - POS Cash/Card Refunds - Paid Online Refund Payouts.",
                        "Cash-basis timestamps (POS payment, verification decision, settlement received_on, return/refund payout).",
                        "Separate from accrual Net Sales and Operating Profit."),
                new DefinitionView(
                        "stock_value",
                        "Stock Value at Cost",
                        "Sum of on_hand * current variant cost across visible locations.",
                        "Live point-in-time inventory valuation.",
                        "Supplier purchases capitalize into inventory here rather than hitting P&L immediately as operating expense."));
    }

    /** Internal helper bundle holding computed ProfitLines + snapshot reuse for prev period. */
    public record PeriodProfitBundle(
            ProfitLines profitLines,
            CashMovements cashMovements,
            CostSnapshot snapshot,
            Money proratedFixedAndVariablePeriodTotal,
            boolean unconfirmedCostsPresent,
            long posSalesCount,
            long onlineOrdersShippedCount) {}

    private PeriodProfitBundle computeBundle(
            PeriodRange range,
            ResolvedScope scope,
            Map<UUID, LocationFacts> factsByLoc,
            CostSnapshot reusableSnapshot) {
        Money posNet = Money.ZERO;
        Money posRet = Money.ZERO;
        Money posGrossCogs = Money.ZERO;
        Money posRetCogs = Money.ZERO;
        Money orderNet = Money.ZERO;
        Money orderDelivery = Money.ZERO;
        Money orderCogs = Money.ZERO;
        Money shrinkage = Money.ZERO;
        Money courierFees = Money.ZERO;
        long posCount = 0;
        long orderShippedCount = 0;

        for (LocationFacts f : factsByLoc.values()) {
            posNet = posNet.plus(f.posNetSales());
            posRet = posRet.plus(f.posReturnsNet());
            posGrossCogs = posGrossCogs.plus(f.posGrossCogs());
            posRetCogs = posRetCogs.plus(f.posReturnCogs());
            orderNet = orderNet.plus(f.orderGoodsNetSales());
            orderDelivery = orderDelivery.plus(f.orderDeliveryIncome());
            orderCogs = orderCogs.plus(f.orderCogs());
            shrinkage = shrinkage.plus(f.shrinkage());
            courierFees = courierFees.plus(f.courierFees());
            posCount += f.posSalesCount();
            orderShippedCount += f.onlineOrdersShippedCount();
        }

        Money netSales = posNet.minus(posRet).plus(orderNet);
        Money totalCogs = posGrossCogs.minus(posRetCogs).plus(orderCogs);
        CashMovements cash = sumCashMovements(factsByLoc.values());

        if (!scope.canSeeProfit()) {
            ProfitLines salesOnly =
                    ProfitCalculator.calculate(
                            new ProfitFacts(
                                    netSales,
                                    orderDelivery,
                                    Money.ZERO,
                                    Money.ZERO,
                                    Money.ZERO,
                                    List.of(),
                                    cash));
            return new PeriodProfitBundle(
                    salesOnly, cash, null, Money.ZERO, false, posCount, orderShippedCount);
        }

        CostSnapshot snapshot =
                reusableSnapshot != null
                        ? reusableSnapshot
                        : costCalculator.loadSnapshot(range.to());
        Map<UUID, LocationCostBreakdown> breakdowns =
                costCalculator.computeCosts(
                        snapshot,
                        range,
                        scope.targetLocationIds(),
                        scope.canSeeEmployeePay(),
                        null,
                        null);

        List<CostLine> combinedLines =
                FinanceCostCalculatorService.combineCostLines(breakdowns.values());
        boolean anyUnconfirmed =
                breakdowns.values().stream()
                        .anyMatch(LocationCostBreakdown::unconfirmedCostsPresent);

        ProfitLines calculated =
                ProfitCalculator.calculate(
                        new ProfitFacts(
                                netSales,
                                orderDelivery,
                                totalCogs,
                                shrinkage,
                                courierFees,
                                combinedLines,
                                cash));
        Money overheadPeriod =
                calculated.directCostsTotal().plus(calculated.allocatedCentralCosts());
        return new PeriodProfitBundle(
                calculated,
                cash,
                snapshot,
                overheadPeriod,
                anyUnconfirmed,
                posCount,
                orderShippedCount);
    }

    private List<TrendPointView> buildTrend(
            PeriodRange range,
            Map<LocalDate, DailyTrendFact> dailyFacts,
            PeriodProfitBundle curBundle,
            boolean includeProfit) {
        Map<LocalDate, Money> dailyOverhead = new LinkedHashMap<>();
        long days = range.inclusiveDays();
        if (includeProfit && days > 0) {
            List<LocalDate> dates = new ArrayList<>();
            for (LocalDate d = range.from(); !d.isAfter(range.to()); d = d.plusDays(1)) {
                dates.add(d);
            }
            List<Money> split =
                    com.merqo.common.money.LargestRemainder.allocateByWeights(
                            curBundle.proratedFixedAndVariablePeriodTotal(),
                            java.util.Collections.nCopies(dates.size(), BigDecimal.ONE),
                            Integer::compare);
            for (int i = 0; i < dates.size(); i++) {
                dailyOverhead.put(dates.get(i), split.get(i));
            }
        }

        boolean weekly = range.usesWeeklyTrend();
        Map<LocalDate, TrendBucket> buckets = new LinkedHashMap<>();
        for (LocalDate d = range.from(); !d.isAfter(range.to()); d = d.plusDays(1)) {
            LocalDate bucketKey =
                    weekly
                            ? maxDate(
                                    range.from(),
                                    d.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)))
                            : d;
            TrendBucket b = buckets.computeIfAbsent(bucketKey, k -> new TrendBucket(k));
            DailyTrendFact df = dailyFacts.get(d);
            if (df != null) {
                b.netSales = b.netSales.plus(df.netSales());
                b.deliveryIncome = b.deliveryIncome.plus(df.deliveryIncome());
                b.cogs = b.cogs.plus(df.cogs());
                b.shrinkage = b.shrinkage.plus(df.shrinkage());
                b.courierFees = b.courierFees.plus(df.courierFees());
            }
            if (includeProfit) {
                b.overhead = b.overhead.plus(dailyOverhead.getOrDefault(d, Money.ZERO));
            }
        }

        List<TrendPointView> out = new ArrayList<>();
        for (TrendBucket b : buckets.values()) {
            if (includeProfit) {
                Money gross = b.netSales.minus(b.cogs);
                Money opProfit =
                        gross.plus(b.deliveryIncome)
                                .minus(b.shrinkage)
                                .minus(b.courierFees)
                                .minus(b.overhead);
                out.add(
                        new TrendPointView(
                                b.date,
                                b.netSales.amount(),
                                b.cogs.amount(),
                                gross.amount(),
                                opProfit.amount()));
            } else {
                out.add(new TrendPointView(b.date, b.netSales.amount(), null, null, null));
            }
        }
        return out;
    }

    private static LocalDate maxDate(LocalDate a, LocalDate b) {
        return a.isAfter(b) ? a : b;
    }

    private static Money sumNetSales(Collection<LocationFacts> list) {
        Money sum = Money.ZERO;
        for (LocationFacts f : list) {
            sum = sum.plus(f.totalNetSales());
        }
        return sum;
    }

    private static CashMovements sumCashMovements(Collection<LocationFacts> list) {
        Money posPay = Money.ZERO;
        Money verifiedOnline = Money.ZERO;
        Money settlements = Money.ZERO;
        Money posRef = Money.ZERO;
        Money onlineRef = Money.ZERO;
        for (LocationFacts f : list) {
            posPay = posPay.plus(f.posPayments());
            verifiedOnline = verifiedOnline.plus(f.verifiedOnlinePayments());
            settlements = settlements.plus(f.courierSettlementsReceived());
            posRef = posRef.plus(f.posRefunds());
            onlineRef = onlineRef.plus(f.onlineRefundPayouts());
        }
        return new CashMovements(posPay, verifiedOnline, settlements, posRef, onlineRef);
    }

    private static RangeView toRangeView(PeriodRange current, PeriodRange previous) {
        return new RangeView(
                current.from(),
                current.to(),
                current.inclusiveDays(),
                previous.from(),
                previous.to(),
                current.usesWeeklyTrend());
    }

    private static ScopeView toScopeView(ResolvedScope scope) {
        return new ScopeView(
                scope.requestedLocationId(),
                scope.locationCode(),
                scope.locationName(),
                scope.companyScope(),
                new ArrayList<>(scope.targetLocationIds()));
    }

    private static PermissionsView toPermissionsView(ResolvedScope scope) {
        return new PermissionsView(
                true,
                scope.canSeeCosts(),
                scope.canSeeProfit(),
                scope.canSeeCompany(),
                scope.canSeeEmployeePay());
    }

    private static ProfitLinesView toProfitLinesView(
            ProfitLines lines,
            CashMovements cash,
            long posCount,
            long onlineShippedCount,
            boolean includeProfit) {
        CashMovementsView cashView = CashMovementsView.from(cash);
        if (!includeProfit) {
            return new ProfitLinesView(
                    lines.netSales().amount(),
                    lines.deliveryIncome().amount(),
                    posCount,
                    onlineShippedCount,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    cashView);
        }
        return new ProfitLinesView(
                lines.netSales().amount(),
                lines.deliveryIncome().amount(),
                posCount,
                onlineShippedCount,
                lines.cogs().amount(),
                lines.grossProfit().amount(),
                lines.grossMarginPercent(),
                lines.shrinkage().amount(),
                lines.courierFees().amount(),
                lines.directCostsTotal().amount(),
                lines.allocatedCentralCosts().amount(),
                lines.operatingExpenses().amount(),
                lines.operatingProfit().amount(),
                lines.operatingMarginPercent(),
                cashView);
    }

    private static final class TrendBucket {
        final LocalDate date;
        Money netSales = Money.ZERO;
        Money deliveryIncome = Money.ZERO;
        Money cogs = Money.ZERO;
        Money shrinkage = Money.ZERO;
        Money courierFees = Money.ZERO;
        Money overhead = Money.ZERO;

        TrendBucket(LocalDate date) {
            this.date = date;
        }
    }
}
