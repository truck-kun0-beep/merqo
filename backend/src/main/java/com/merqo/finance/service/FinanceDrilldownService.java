package com.merqo.finance.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.merqo.access.AccessContext;
import com.merqo.access.Permission;
import com.merqo.audit.AuditAction;
import com.merqo.audit.AuditEvent;
import com.merqo.audit.AuditService;
import com.merqo.common.csv.CsvWriter;
import com.merqo.common.error.ErrorCodes;
import com.merqo.common.error.ForbiddenException;
import com.merqo.common.error.NotFoundException;
import com.merqo.common.money.Money;
import com.merqo.common.time.BusinessTime;
import com.merqo.finance.domain.BranchRanker;
import com.merqo.finance.domain.BranchRanker.BranchRow;
import com.merqo.finance.domain.BranchRanker.SortMetric;
import com.merqo.finance.domain.CostCategory;
import com.merqo.finance.domain.CostMonth;
import com.merqo.finance.domain.FinanceRuleException;
import com.merqo.finance.domain.FinanceVisibility;
import com.merqo.finance.domain.PeriodRange;
import com.merqo.finance.domain.ProductProfitRow;
import com.merqo.finance.domain.ProfitCalculator;
import com.merqo.finance.domain.ProfitFacts;
import com.merqo.finance.domain.ProfitFacts.CostLine;
import com.merqo.finance.domain.ProfitLines;
import com.merqo.finance.domain.ReturnOnStock;
import com.merqo.finance.domain.StockValuation;
import com.merqo.finance.domain.policy.DeadStockPolicy;
import com.merqo.finance.domain.policy.OverstockPolicy;
import com.merqo.finance.persistence.CostCategoryEntity;
import com.merqo.finance.persistence.CostCategoryRepository;
import com.merqo.finance.service.CostSupport.CostSlotKey;
import com.merqo.finance.service.FinanceCostCalculatorService.CostSnapshot;
import com.merqo.finance.service.FinanceCostCalculatorService.LocationCostBreakdown;
import com.merqo.finance.service.FinanceDrilldownRepository.BranchOperationalStats;
import com.merqo.finance.service.FinanceDrilldownRepository.CapitalTotals;
import com.merqo.finance.service.FinanceDrilldownRepository.ChannelPerfRow;
import com.merqo.finance.service.FinanceDrilldownRepository.CourierPerfRow;
import com.merqo.finance.service.FinanceDrilldownRepository.CourierReceivableSummary;
import com.merqo.finance.service.FinanceDrilldownRepository.LocationStockRow;
import com.merqo.finance.service.FinanceDrilldownRepository.OrderPaymentPendingSummary;
import com.merqo.finance.service.FinanceDrilldownRepository.OrderPerformanceData;
import com.merqo.finance.service.FinanceDrilldownRepository.ProductFactRow;
import com.merqo.finance.service.FinanceDrilldownRepository.StaffActivityRow;
import com.merqo.finance.service.FinanceDrilldownRepository.SupplierDebtRow;
import com.merqo.finance.service.FinanceDrilldownRepository.VariantStockItemRow;
import com.merqo.finance.service.FinanceFactRepository.LocationFacts;
import com.merqo.finance.service.FinanceReportService.CashMovementsView;
import com.merqo.finance.service.FinanceReportService.ProfitLinesView;
import com.merqo.finance.service.FinanceReportService.RangeView;
import com.merqo.finance.service.FinanceReportService.ResolvedScope;
import com.merqo.finance.service.FinanceReportService.ScopeView;
import com.merqo.location.Location;
import com.merqo.location.LocationRepository;
import com.merqo.settings.SettingKey;
import com.merqo.settings.SettingService;

/**
 * Service implementing Slice D drill-down reports, guarded CSV exports, and cost what-if preview.
 */
@Service
public class FinanceDrilldownService {

    private static final BigDecimal ONE_HUNDRED = BigDecimal.valueOf(100);

    private final FinanceReportService reportService;
    private final FinanceFactRepository factRepository;
    private final FinanceDrilldownRepository drilldownRepository;
    private final FinanceCostCalculatorService costCalculator;
    private final CostCategoryRepository categoryRepository;
    private final LocationRepository locationRepository;
    private final SettingService settingService;
    private final AuditService auditService;
    private final Clock clock;

    public FinanceDrilldownService(
            FinanceReportService reportService,
            FinanceFactRepository factRepository,
            FinanceDrilldownRepository drilldownRepository,
            FinanceCostCalculatorService costCalculator,
            CostCategoryRepository categoryRepository,
            LocationRepository locationRepository,
            SettingService settingService,
            AuditService auditService,
            Clock clock) {
        this.reportService = reportService;
        this.factRepository = factRepository;
        this.drilldownRepository = drilldownRepository;
        this.costCalculator = costCalculator;
        this.categoryRepository = categoryRepository;
        this.locationRepository = locationRepository;
        this.settingService = settingService;
        this.auditService = auditService;
        this.clock = clock;
    }

    /** Sort keys supported by /reports/products. */
    public enum ProductSort {
        NET_SALES,
        UNITS,
        GROSS_PROFIT,
        MARGIN,
        RETURN_RATE,
        DISCOUNT_PERCENT
    }

    /** Ranked branch performance row; cost/profit keys omitted cleanly if !canSeeProfit. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record BranchReportRowView(
            UUID locationId,
            String locationCode,
            String locationName,
            BigDecimal netSales,
            BigDecimal grossProfit,
            BigDecimal operatingProfit,
            BigDecimal operatingMarginPercent,
            int activeEmployees,
            BigDecimal salesPerEmployee,
            long orderCount,
            long cancelledCount,
            BigDecimal cancellationRatePercent) {}

    /** Response for GET /reports/branches. */
    public record BranchReportView(
            RangeView range,
            SortMetric sortMetric,
            boolean ascending,
            boolean canSeeProfit,
            List<BranchReportRowView> branches) {}

    /** Product/variant profitability row; cost/profit keys omitted cleanly if !canSeeProfit. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ProductReportRowView(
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
            BigDecimal discountGiven,
            BigDecimal discountPercentOfList,
            BigDecimal netSales,
            BigDecimal cogs,
            BigDecimal grossProfit,
            BigDecimal marginPercent) {}

    /** Response for GET /reports/products. */
    public record ProductReportView(
            RangeView range,
            ScopeView scope,
            ProductSort sort,
            boolean ascending,
            boolean canSeeProfit,
            int totalMatching,
            List<ProductReportRowView> products) {}

    /** Staff activity & sales row (strictly operational metrics, zero salary exposure). */
    public record StaffReportRowView(
            UUID userId,
            String username,
            String fullName,
            String accountType,
            long posSalesCount,
            BigDecimal posNetSales,
            BigDecimal avgTicket,
            BigDecimal manualDiscountTotal,
            long posReturnsCount,
            BigDecimal posRefundsTotal,
            long receiptReprintsCount,
            long callAttemptsCount,
            long ordersConfirmedCount,
            long ordersDeclinedCount,
            long manualOrdersCreatedCount,
            long shipmentsBookedCount,
            long returnsReceivedCount) {}

    /** Response for GET /reports/staff. */
    public record StaffReportView(
            RangeView range, ScopeView scope, List<StaffReportRowView> staff) {}

    /** Per-location stock valuation row; values omitted cleanly if !canSeeCosts. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record LocationStockView(
            UUID locationId,
            String locationCode,
            String locationName,
            int onHandUnits,
            int inInspectionUnits,
            BigDecimal stockValueAtCost,
            BigDecimal inInspectionValue,
            int unitsWithCouriers,
            BigDecimal withCouriersValue,
            int inTransitUnits,
            BigDecimal inTransitValue) {}

    /** Flagged dead stock or overstock variant item; cost values omitted if !canSeeCosts. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record StockHealthItemView(
            UUID locationId,
            String locationCode,
            UUID variantId,
            String sku,
            String productName,
            String variantLabel,
            int onHand,
            int inInspection,
            int reorderPoint,
            int unitsSoldLast30Days,
            LocalDate lastSoldDate,
            boolean deadStock,
            boolean overstocked,
            BigDecimal unitCost,
            BigDecimal valueAtCost) {}

    /** Response for GET /reports/stock. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record StockReportView(
            ScopeView scope,
            boolean canSeeCosts,
            int onHandUnits,
            int inInspectionUnits,
            int unitsWithCouriers,
            int inTransitUnits,
            BigDecimal stockValueAtCost,
            BigDecimal inInspectionValue,
            BigDecimal withCouriersValue,
            BigDecimal inTransitValue,
            BigDecimal periodGrossProfit,
            BigDecimal returnOnStockPercent,
            int deadStockCount,
            int overstockedCount,
            List<LocationStockView> byLocation,
            List<StockHealthItemView> flaggedItems) {}

    /** Supplier debt row. */
    public record SupplierDebtItemView(
            UUID supplierId,
            String supplierName,
            BigDecimal netBalance,
            boolean payable,
            LocalDate oldestPurchaseDate,
            Integer paymentTermsDays) {}

    /** Gated supplier payables summary. */
    public record SupplierPayablesSection(
            BigDecimal totalPayable,
            BigDecimal totalAdvance,
            long suppliersWithPayableCount,
            List<SupplierDebtItemView> suppliers) {}

    /** Gated courier COD & pending payment verification summary. */
    public record CourierReceivablesSection(
            BigDecimal totalWithCourier,
            long unsettledOrdersCount,
            long unverifiedOnlinePaymentsCount,
            BigDecimal unverifiedOnlinePaymentsAmount,
            List<CourierReceivableSummary> byCourier) {}

    /** Response for GET /reports/debts with section-level Phase 5/7 gating. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record DebtsReportView(
            SupplierPayablesSection supplierPayables,
            CourierReceivablesSection courierReceivables) {}

    /** Response for GET /reports/investment (owner-only). */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record InvestmentReportView(
            RangeView range,
            BigDecimal totalInvested,
            BigDecimal totalWithdrawn,
            BigDecimal netInvestedCapital,
            BigDecimal currentStockValueAtCost,
            BigDecimal courierCodReceivable,
            BigDecimal supplierPayables,
            BigDecimal supplierAdvances,
            BigDecimal estimatedNetBusinessAssets,
            BigDecimal periodOperatingProfit,
            BigDecimal periodReturnOnStockPercent) {}

    /** Response for GET /reports/orders-performance. */
    public record OrdersPerformanceView(
            RangeView range,
            ScopeView scope,
            long totalCreated,
            long pendingConfirmation,
            long followUp,
            long confirmed,
            long declined,
            long cancelled,
            long readyToShip,
            long shipped,
            long delivered,
            long refused,
            long returned,
            BigDecimal confirmationRatePercent,
            BigDecimal cancellationRatePercent,
            BigDecimal deliverySuccessRatePercent,
            BigDecimal refusalRatePercent,
            Double avgConfirmationMinutes,
            Double avgShipMinutes,
            List<ChannelPerfRow> channels,
            List<CourierPerfRow> couriers) {}

    /** Input payload for POST /costs/preview. */
    public record CostPreviewInput(
            LocalDate from,
            LocalDate to,
            String preset,
            UUID locationId,
            UUID categoryId,
            UUID employeeId,
            String month,
            BigDecimal amount) {}

    /** What-if profit simulation result for POST /costs/preview (zero DB writes). */
    public record CostPreviewView(
            RangeView range,
            ScopeView scope,
            String previewMonth,
            BigDecimal previewAmount,
            ProfitLinesView before,
            ProfitLinesView after,
            BigDecimal deltaOperatingExpenses,
            BigDecimal deltaOperatingProfit,
            BigDecimal deltaOperatingMarginPercent) {}

    /** Generated CSV export payload with filename. */
    public record CsvExportResult(String filename, byte[] bytes) {}

    @Transactional(readOnly = true)
    public BranchReportView getBranches(
            AccessContext context,
            LocalDate from,
            LocalDate to,
            String preset,
            SortMetric sortMetric,
            boolean ascending,
            UUID locationId) {
        PeriodRange range = reportService.resolveRange(from, to, preset);
        SortMetric metric = sortMetric != null ? sortMetric : SortMetric.NET_SALES;
        FinanceVisibility visibility = FinanceVisibility.of(context);

        List<Location> allLocs = locationRepository.findByActiveTrueOrderByCodeAsc();
        Map<UUID, Location> byId = new LinkedHashMap<>();
        Set<UUID> allIds = new LinkedHashSet<>();
        for (Location loc : allLocs) {
            byId.put(loc.getId(), loc);
            allIds.add(loc.getId());
        }

        Set<UUID> targetIds;
        if (locationId != null) {
            Location loc = byId.get(locationId);
            if (loc == null || (!context.isOwner() && !context.isInScope(locationId))) {
                throw new NotFoundException(ErrorCodes.NOT_FOUND, "Location not found.");
            }
            if (!visibility.canSeeSales(locationId)) {
                throw new ForbiddenException(
                        ErrorCodes.FORBIDDEN,
                        "You do not have permission to view branch performance.");
            }
            targetIds = Set.of(locationId);
        } else if (visibility.canSeeCompany()) {
            targetIds = allIds;
        } else {
            targetIds = visibility.salesLocations(allIds);
            if (targetIds.isEmpty()) {
                throw new ForbiddenException(
                        ErrorCodes.FORBIDDEN,
                        "You do not have permission to view branch performance.");
            }
        }

        boolean canSeeProfitAll = targetIds.stream().allMatch(visibility::canSeeProfit);
        if (!canSeeProfitAll
                && (metric == SortMetric.GROSS_PROFIT
                        || metric == SortMetric.OPERATING_PROFIT
                        || metric == SortMetric.MARGIN)) {
            throw new ForbiddenException(
                    ErrorCodes.FORBIDDEN, "Sorting by profit or margin requires COST_VIEW.");
        }

        Map<UUID, LocationFacts> facts = factRepository.fetchLocationFacts(range, targetIds);
        Map<UUID, BranchOperationalStats> ops =
                drilldownRepository.fetchBranchOperationalStats(range, targetIds);

        Map<UUID, LocationCostBreakdown> costBreakdowns = Map.of();
        if (canSeeProfitAll) {
            CostSnapshot snapshot = costCalculator.loadSnapshot(range.to());
            costBreakdowns =
                    costCalculator.computeCosts(
                            snapshot, range, targetIds, visibility.canSeeEmployeePay(), null, null);
        }

        List<BranchRow> rows = new ArrayList<>();
        for (UUID id : targetIds) {
            Location loc = byId.get(id);
            LocationFacts f = facts.getOrDefault(id, LocationFacts.empty(id));
            BranchOperationalStats op =
                    ops.getOrDefault(id, new BranchOperationalStats(id, 0, 0L, 0L));

            if (canSeeProfitAll) {
                LocationCostBreakdown bd = costBreakdowns.get(id);
                List<CostLine> lines = bd != null ? bd.costLines() : List.of();
                ProfitLines pl =
                        ProfitCalculator.calculate(
                                new ProfitFacts(
                                        f.totalNetSales(),
                                        f.orderDeliveryIncome(),
                                        f.totalCogs(),
                                        f.shrinkage(),
                                        f.courierFees(),
                                        lines,
                                        f.cashMovements()));
                rows.add(
                        BranchRow.create(
                                id,
                                loc.getCode(),
                                loc.getName(),
                                pl.netSales(),
                                pl.grossProfit(),
                                pl.operatingProfit(),
                                pl.operatingMarginPercent(),
                                op.activeEmployees(),
                                op.orderCount(),
                                op.cancelledCount()));
            } else {
                rows.add(
                        BranchRow.create(
                                id,
                                loc.getCode(),
                                loc.getName(),
                                f.totalNetSales(),
                                Money.ZERO,
                                Money.ZERO,
                                null,
                                op.activeEmployees(),
                                op.orderCount(),
                                op.cancelledCount()));
            }
        }

        List<BranchRow> ranked = BranchRanker.rank(rows, metric, ascending);
        List<BranchReportRowView> views =
                ranked.stream()
                        .map(
                                r ->
                                        new BranchReportRowView(
                                                r.locationId(),
                                                r.locationCode(),
                                                r.locationName(),
                                                r.netSales().amount(),
                                                canSeeProfitAll ? r.grossProfit().amount() : null,
                                                canSeeProfitAll
                                                        ? r.operatingProfit().amount()
                                                        : null,
                                                canSeeProfitAll ? r.operatingMarginPercent() : null,
                                                r.activeEmployees(),
                                                r.salesPerEmployee() != null
                                                        ? r.salesPerEmployee().amount()
                                                        : null,
                                                r.orderCount(),
                                                r.cancelledCount(),
                                                r.cancellationRatePercent()))
                        .toList();

        return new BranchReportView(
                new RangeView(
                        range.from(),
                        range.to(),
                        range.inclusiveDays(),
                        range.previous().from(),
                        range.previous().to(),
                        range.usesWeeklyTrend()),
                metric,
                ascending,
                canSeeProfitAll,
                views);
    }

    @Transactional(readOnly = true)
    public ProductReportView getProducts(
            AccessContext context,
            LocalDate from,
            LocalDate to,
            String preset,
            UUID locationId,
            UUID categoryId,
            UUID brandId,
            String search,
            ProductSort sort,
            boolean ascending,
            Integer limit) {
        PeriodRange range = reportService.resolveRange(from, to, preset);
        ResolvedScope scope = reportService.resolveScope(context, locationId);
        ProductSort effectiveSort = sort != null ? sort : ProductSort.NET_SALES;

        if (!scope.canSeeProfit()
                && (effectiveSort == ProductSort.GROSS_PROFIT
                        || effectiveSort == ProductSort.MARGIN)) {
            throw new ForbiddenException(
                    ErrorCodes.FORBIDDEN,
                    "Sorting products by profit or margin requires COST_VIEW.");
        }

        int cap = limit == null ? 50 : Math.min(200, Math.max(1, limit));
        List<ProductFactRow> facts =
                drilldownRepository.fetchProductFacts(
                        range, scope.targetLocationIds(), categoryId, brandId, search);

        List<ProductProfitRow> computed =
                facts.stream()
                        .map(
                                f ->
                                        ProductProfitRow.of(
                                                f.productId(),
                                                f.variantId(),
                                                f.sku(),
                                                f.productName(),
                                                f.variantLabel(),
                                                f.categoryName(),
                                                f.brandName(),
                                                f.netUnits(),
                                                f.unitsReturned(),
                                                f.grossUnitsDenominator(),
                                                f.listValueBeforeDiscount(),
                                                f.discountGiven(),
                                                f.netSales(),
                                                scope.canSeeProfit() ? f.cogs() : Money.ZERO))
                        .sorted(productComparator(effectiveSort, ascending))
                        .toList();

        int total = computed.size();
        List<ProductReportRowView> views =
                computed.stream()
                        .limit(cap)
                        .map(
                                r ->
                                        new ProductReportRowView(
                                                r.productId(),
                                                r.variantId(),
                                                r.sku(),
                                                r.productName(),
                                                r.variantLabel(),
                                                r.categoryName(),
                                                r.brandName(),
                                                r.units(),
                                                r.unitsReturned(),
                                                r.returnRatePercent(),
                                                r.discountGiven().amount(),
                                                r.discountPercentOfList(),
                                                r.netSales().amount(),
                                                scope.canSeeProfit() ? r.cogs().amount() : null,
                                                scope.canSeeProfit()
                                                        ? r.grossProfit().amount()
                                                        : null,
                                                scope.canSeeProfit() ? r.marginPercent() : null))
                        .toList();

        return new ProductReportView(
                toRangeView(range),
                toScopeView(scope),
                effectiveSort,
                ascending,
                scope.canSeeProfit(),
                total,
                views);
    }

    @Transactional(readOnly = true)
    public StaffReportView getStaff(
            AccessContext context, LocalDate from, LocalDate to, String preset, UUID locationId) {
        PeriodRange range = reportService.resolveRange(from, to, preset);
        ResolvedScope scope = reportService.resolveScope(context, locationId);

        List<StaffActivityRow> rows =
                drilldownRepository.fetchStaffStats(range, scope.targetLocationIds());
        List<StaffReportRowView> views =
                rows.stream()
                        .map(
                                r -> {
                                    BigDecimal avgTicket =
                                            r.posSalesCount() > 0
                                                    ? r.posNetSales()
                                                            .amount()
                                                            .divide(
                                                                    BigDecimal.valueOf(
                                                                            r.posSalesCount()),
                                                                    2,
                                                                    RoundingMode.HALF_UP)
                                                    : BigDecimal.ZERO.setScale(2);
                                    return new StaffReportRowView(
                                            r.userId(),
                                            r.username(),
                                            r.fullName(),
                                            r.accountType(),
                                            r.posSalesCount(),
                                            r.posNetSales().amount(),
                                            avgTicket,
                                            r.manualDiscountTotal().amount(),
                                            r.posReturnsCount(),
                                            r.posRefundsTotal().amount(),
                                            r.receiptReprintsCount(),
                                            r.callAttemptsCount(),
                                            r.ordersConfirmedCount(),
                                            r.ordersDeclinedCount(),
                                            r.manualOrdersCreatedCount(),
                                            r.shipmentsBookedCount(),
                                            r.returnsReceivedCount());
                                })
                        .toList();

        return new StaffReportView(toRangeView(range), toScopeView(scope), views);
    }

    @Transactional(readOnly = true)
    public StockReportView getStock(
            AccessContext context, LocalDate from, LocalDate to, String preset, UUID locationId) {
        PeriodRange range = reportService.resolveRange(from, to, preset);
        ResolvedScope scope = reportService.resolveScope(context, locationId);

        List<LocationStockRow> locRows =
                drilldownRepository.fetchLocationStockRows(scope.targetLocationIds());
        int totalOnHand = 0;
        int totalInInspection = 0;
        int totalWithCourier = 0;
        int totalInTransit = 0;
        Money totalOnHandVal = Money.ZERO;
        Money totalInspVal = Money.ZERO;
        Money totalCourierVal = Money.ZERO;
        Money totalTransitVal = Money.ZERO;

        for (LocationStockRow row : locRows) {
            totalOnHand += row.onHandUnits();
            totalInInspection += row.inInspectionUnits();
            totalWithCourier += row.unitsWithCouriers();
            totalInTransit += row.inTransitUnits();
            totalOnHandVal = totalOnHandVal.plus(row.stockValueAtCost());
            totalInspVal = totalInspVal.plus(row.inInspectionValue());
            totalCourierVal = totalCourierVal.plus(row.withCouriersValue());
            totalTransitVal = totalTransitVal.plus(row.inTransitValue());
        }

        StockValuation valuation =
                StockValuation.of(
                        totalOnHand,
                        totalInInspection,
                        totalOnHandVal,
                        totalWithCourier,
                        totalCourierVal,
                        totalInTransit);

        int deadDays = settingService.get(SettingKey.THRESHOLD_DEAD_STOCK_DAYS, Integer.class);
        int defaultReorder =
                settingService.get(SettingKey.INVENTORY_DEFAULT_REORDER_POINT, Integer.class);
        LocalDate today = BusinessTime.today(clock);

        List<VariantStockItemRow> variantItems =
                drilldownRepository.fetchVariantStockItems(
                        scope.targetLocationIds(), today, defaultReorder);
        int deadCount = 0;
        int overstockCount = 0;
        List<StockHealthItemView> flagged = new ArrayList<>();
        for (VariantStockItemRow item : variantItems) {
            LocalDate lastActivity =
                    item.lastSoldDate() != null ? item.lastSoldDate() : item.oldestMovementDate();
            boolean isDead =
                    DeadStockPolicy.isDeadStock(
                            item.onHand(),
                            lastActivity,
                            item.oldestMovementDate(),
                            deadDays,
                            clock);
            boolean isOver =
                    OverstockPolicy.isOverstocked(
                            item.onHand(), item.reorderPoint(), item.unitsSoldLast30Days());
            if (isDead) {
                deadCount++;
            }
            if (isOver) {
                overstockCount++;
            }
            if (isDead || isOver) {
                BigDecimal val =
                        scope.canSeeCosts() && item.currentUnitCost() != null
                                ? item.currentUnitCost()
                                        .multiply(BigDecimal.valueOf(item.onHand()))
                                        .setScale(2, RoundingMode.HALF_UP)
                                : null;
                flagged.add(
                        new StockHealthItemView(
                                item.locationId(),
                                item.locationCode(),
                                item.variantId(),
                                item.sku(),
                                item.productName(),
                                item.variantLabel(),
                                item.onHand(),
                                item.inInspection(),
                                item.reorderPoint(),
                                item.unitsSoldLast30Days(),
                                item.lastSoldDate(),
                                isDead,
                                isOver,
                                scope.canSeeCosts() ? item.currentUnitCost() : null,
                                val));
            }
        }
        flagged.sort(
                Comparator.comparing(StockHealthItemView::onHand)
                        .reversed()
                        .thenComparing(StockHealthItemView::sku));

        BigDecimal periodGrossProfit = null;
        BigDecimal returnOnStock = null;
        if (scope.canSeeProfit()) {
            Map<UUID, LocationFacts> facts =
                    factRepository.fetchLocationFacts(range, scope.targetLocationIds());
            Money netSales = Money.ZERO;
            Money cogs = Money.ZERO;
            for (LocationFacts f : facts.values()) {
                netSales = netSales.plus(f.totalNetSales());
                cogs = cogs.plus(f.totalCogs());
            }
            Money gp = netSales.minus(cogs);
            periodGrossProfit = gp.amount();
            returnOnStock = ReturnOnStock.calculate(gp, valuation.stockValueAtCost());
        }

        List<LocationStockView> locViews =
                locRows.stream()
                        .map(
                                r ->
                                        new LocationStockView(
                                                r.locationId(),
                                                r.locationCode(),
                                                r.locationName(),
                                                r.onHandUnits(),
                                                r.inInspectionUnits(),
                                                scope.canSeeCosts()
                                                        ? r.stockValueAtCost().amount()
                                                        : null,
                                                scope.canSeeCosts()
                                                        ? r.inInspectionValue().amount()
                                                        : null,
                                                r.unitsWithCouriers(),
                                                scope.canSeeCosts()
                                                        ? r.withCouriersValue().amount()
                                                        : null,
                                                r.inTransitUnits(),
                                                scope.canSeeCosts()
                                                        ? r.inTransitValue().amount()
                                                        : null))
                        .toList();

        return new StockReportView(
                toScopeView(scope),
                scope.canSeeCosts(),
                valuation.onHandUnits(),
                valuation.inInspectionUnits(),
                valuation.unitsWithCouriers(),
                valuation.inTransitUnits(),
                scope.canSeeCosts() ? valuation.stockValueAtCost().amount() : null,
                scope.canSeeCosts() ? totalInspVal.amount() : null,
                scope.canSeeCosts() ? valuation.withCouriersValue().amount() : null,
                scope.canSeeCosts() ? totalTransitVal.amount() : null,
                periodGrossProfit,
                returnOnStock,
                deadCount,
                overstockCount,
                locViews,
                flagged.stream().limit(50).toList());
    }

    @Transactional(readOnly = true)
    public DebtsReportView getDebts(AccessContext context) {
        boolean canSeeSuppliers = context.isOwner() || context.can(Permission.SUPPLIER_VIEW);
        Set<UUID> paymentLocs =
                context.isOwner() || context.can(Permission.COD_SETTLEMENT_MANAGE)
                        ? new LinkedHashSet<>(locationRepository.findAllIds())
                        : context.visibleLocationIds(Permission.PAYMENT_VIEW);
        boolean canSeeCourier =
                context.isOwner()
                        || context.can(Permission.COD_SETTLEMENT_MANAGE)
                        || !paymentLocs.isEmpty();

        if (!canSeeSuppliers && !canSeeCourier) {
            throw new ForbiddenException(
                    ErrorCodes.FORBIDDEN,
                    "Viewing debts requires SUPPLIER_VIEW, PAYMENT_VIEW, or COD_SETTLEMENT_MANAGE.");
        }

        SupplierPayablesSection suppliersSection = null;
        if (canSeeSuppliers) {
            List<SupplierDebtRow> rows = drilldownRepository.fetchSupplierDebts();
            Money totalPayable = Money.ZERO;
            Money totalAdvance = Money.ZERO;
            long payableCount = 0;
            List<SupplierDebtItemView> items = new ArrayList<>();
            for (SupplierDebtRow r : rows) {
                Money bal = Money.of(r.netBalance());
                boolean payable = bal.amount().signum() > 0;
                if (payable) {
                    totalPayable = totalPayable.plus(bal);
                    payableCount++;
                } else if (bal.isNegative()) {
                    totalAdvance = totalAdvance.plus(bal.absolute());
                }
                items.add(
                        new SupplierDebtItemView(
                                r.supplierId(),
                                r.supplierName(),
                                bal.amount(),
                                payable,
                                r.oldestPurchaseDate(),
                                r.paymentTermsDays()));
            }
            suppliersSection =
                    new SupplierPayablesSection(
                            totalPayable.amount(), totalAdvance.amount(), payableCount, items);
        }

        CourierReceivablesSection courierSection = null;
        if (canSeeCourier) {
            List<CourierReceivableSummary> couriers =
                    drilldownRepository.fetchCourierReceivables(paymentLocs);
            OrderPaymentPendingSummary pendingOnline =
                    drilldownRepository.fetchUnverifiedOnlinePayments(paymentLocs);
            Money totalWithCourier = Money.ZERO;
            long unsettledOrders = 0;
            for (CourierReceivableSummary c : couriers) {
                totalWithCourier = totalWithCourier.plus(Money.of(c.balanceWithCourier()));
                unsettledOrders += c.unsettledOrdersCount();
            }
            courierSection =
                    new CourierReceivablesSection(
                            totalWithCourier.amount(),
                            unsettledOrders,
                            pendingOnline.count(),
                            pendingOnline.amount().amount(),
                            couriers);
        }

        return new DebtsReportView(suppliersSection, courierSection);
    }

    @Transactional(readOnly = true)
    public InvestmentReportView getInvestment(
            AccessContext context, LocalDate from, LocalDate to, String preset) {
        if (!context.isOwner()) {
            throw new ForbiddenException(
                    ErrorCodes.FORBIDDEN,
                    "Investment and capital return reports are only available to the business owner.");
        }
        PeriodRange range = reportService.resolveRange(from, to, preset);
        CapitalTotals capital = drilldownRepository.fetchCapitalTotals();
        Money netCapital = capital.invested().minus(capital.withdrawn());

        Set<UUID> allLocIds = new LinkedHashSet<>(locationRepository.findAllIds());
        List<LocationStockRow> locRows = drilldownRepository.fetchLocationStockRows(allLocIds);
        Money totalStockVal = Money.ZERO;
        for (LocationStockRow r : locRows) {
            totalStockVal =
                    totalStockVal
                            .plus(r.stockValueAtCost())
                            .plus(r.inInspectionValue())
                            .plus(r.withCouriersValue())
                            .plus(r.inTransitValue());
        }

        Money codReceivable = Money.ZERO;
        for (CourierReceivableSummary c : drilldownRepository.fetchCourierReceivables(allLocIds)) {
            codReceivable = codReceivable.plus(Money.of(c.balanceWithCourier()));
        }

        Money supplierPayable = Money.ZERO;
        Money supplierAdvance = Money.ZERO;
        for (SupplierDebtRow s : drilldownRepository.fetchSupplierDebts()) {
            Money bal = Money.of(s.netBalance());
            if (bal.amount().signum() > 0) {
                supplierPayable = supplierPayable.plus(bal);
            } else if (bal.isNegative()) {
                supplierAdvance = supplierAdvance.plus(bal.absolute());
            }
        }

        Money estimatedNetAssets =
                totalStockVal.plus(codReceivable).plus(supplierAdvance).minus(supplierPayable);

        FinanceReportService.ProfitLossView pnl =
                reportService.getProfitLoss(context, range.from(), range.to(), null, null);
        Money opProfit = Money.of(pnl.current().operatingProfit());
        Money grossProfit = Money.of(pnl.current().grossProfit());
        BigDecimal ros = ReturnOnStock.calculate(grossProfit, totalStockVal);

        return new InvestmentReportView(
                toRangeView(range),
                capital.invested().amount(),
                capital.withdrawn().amount(),
                netCapital.amount(),
                totalStockVal.amount(),
                codReceivable.amount(),
                supplierPayable.amount(),
                supplierAdvance.amount(),
                estimatedNetAssets.amount(),
                opProfit.amount(),
                ros);
    }

    @Transactional(readOnly = true)
    public OrdersPerformanceView getOrdersPerformance(
            AccessContext context, LocalDate from, LocalDate to, String preset, UUID locationId) {
        PeriodRange range = reportService.resolveRange(from, to, preset);
        ResolvedScope scope = reportService.resolveScope(context, locationId);

        OrderPerformanceData d =
                drilldownRepository.fetchOrderPerformance(range, scope.targetLocationIds());

        long decidedConfirmDenom =
                d.confirmed()
                        + d.declined()
                        + d.readyToShip()
                        + d.shipped()
                        + d.delivered()
                        + d.refused()
                        + d.returned();
        long progressedPastConfirm =
                d.confirmed()
                        + d.readyToShip()
                        + d.shipped()
                        + d.delivered()
                        + d.refused()
                        + d.returned();
        long cancelledOrDeclined = d.cancelled() + d.declined();
        long outcomeDenominator = d.delivered() + d.refused() + d.returned();
        long refusedOrReturned = d.refused() + d.returned();

        return new OrdersPerformanceView(
                toRangeView(range),
                toScopeView(scope),
                d.totalCreated(),
                d.pendingConfirmation(),
                d.followUp(),
                d.confirmed(),
                d.declined(),
                d.cancelled(),
                d.readyToShip(),
                d.shipped(),
                d.delivered(),
                d.refused(),
                d.returned(),
                pct(progressedPastConfirm, decidedConfirmDenom),
                pct(cancelledOrDeclined, d.totalCreated()),
                pct(d.delivered(), outcomeDenominator),
                pct(refusedOrReturned, outcomeDenominator),
                d.avgConfirmationMinutes(),
                d.avgShipMinutes(),
                d.channels(),
                d.couriers());
    }

    @Transactional
    public CsvExportResult exportProfitCsv(
            AccessContext context, LocalDate from, LocalDate to, String preset, UUID locationId) {
        FinanceReportService.ProfitLossView pnl =
                reportService.getProfitLoss(context, from, to, preset, locationId);
        if (!pnl.permissions().canSeeProfit()) {
            throw new ForbiddenException(
                    ErrorCodes.FORBIDDEN, "Exporting profit.csv requires COST_VIEW permission.");
        }

        CsvWriter csv = new CsvWriter();
        csv.row(
                "Section",
                "Location",
                "Line",
                "Kind",
                "Amount",
                "AllocatedCentral",
                "PeriodFrom",
                "PeriodTo");

        String scopeName = pnl.scope().locationName();
        String pFrom = pnl.range().from().toString();
        String pTo = pnl.range().to().toString();
        ProfitLinesView cur = pnl.current();

        csv.row(
                "REVENUE",
                scopeName,
                "Net Sales (ex-tax)",
                "REVENUE",
                cur.netSales(),
                "false",
                pFrom,
                pTo);
        csv.row(
                "REVENUE",
                scopeName,
                "Delivery Income",
                "REVENUE",
                cur.deliveryIncome(),
                "false",
                pFrom,
                pTo);
        csv.row("COGS", scopeName, "Cost of Goods Sold", "COGS", cur.cogs(), "false", pFrom, pTo);
        csv.row(
                "PROFIT",
                scopeName,
                "Gross Profit",
                "SUMMARY",
                cur.grossProfit(),
                "false",
                pFrom,
                pTo);
        csv.row(
                "EXPENSE",
                scopeName,
                "Inventory Shrinkage",
                "EXPENSE",
                cur.shrinkage(),
                "false",
                pFrom,
                pTo);
        csv.row(
                "EXPENSE",
                scopeName,
                "Courier Fees",
                "EXPENSE",
                cur.courierFees(),
                "false",
                pFrom,
                pTo);

        if (pnl.costLines() != null) {
            for (var line : pnl.costLines()) {
                csv.row(
                        "OPERATING_COST",
                        scopeName,
                        line.label(),
                        line.kind().name(),
                        line.amount(),
                        String.valueOf(line.allocatedCentral()),
                        pFrom,
                        pTo);
            }
        }
        csv.row(
                "EXPENSE",
                scopeName,
                "Total Operating Expenses",
                "SUMMARY",
                cur.operatingExpenses(),
                "false",
                pFrom,
                pTo);
        csv.row(
                "PROFIT",
                scopeName,
                "Operating Profit",
                "SUMMARY",
                cur.operatingProfit(),
                "false",
                pFrom,
                pTo);

        auditService.record(
                new AuditEvent(
                        AuditAction.REPORT_EXPORTED,
                        "REPORT",
                        null,
                        locationId,
                        context.getUserId(),
                        context.getUsername(),
                        Map.of(),
                        Map.of("report", "profit.csv", "from", pFrom, "to", pTo),
                        null,
                        null));

        String filename = "merqo-profit-loss-" + pFrom + "-to-" + pTo + ".csv";
        return new CsvExportResult(filename, csv.toUtf8Bytes());
    }

    @Transactional
    public CsvExportResult exportProductsCsv(
            AccessContext context,
            LocalDate from,
            LocalDate to,
            String preset,
            UUID locationId,
            UUID categoryId,
            UUID brandId,
            String search,
            ProductSort sort,
            boolean ascending) {
        ProductReportView report =
                getProducts(
                        context,
                        from,
                        to,
                        preset,
                        locationId,
                        categoryId,
                        brandId,
                        search,
                        sort,
                        ascending,
                        200);

        CsvWriter csv = new CsvWriter();
        if (report.canSeeProfit()) {
            csv.row(
                    "SKU",
                    "Product",
                    "Variant",
                    "Category",
                    "Brand",
                    "Units Sold",
                    "Units Returned",
                    "Return Rate %",
                    "Discount Given",
                    "Net Sales",
                    "COGS",
                    "Gross Profit",
                    "Margin %");
        } else {
            csv.row(
                    "SKU",
                    "Product",
                    "Variant",
                    "Category",
                    "Brand",
                    "Units Sold",
                    "Units Returned",
                    "Return Rate %",
                    "Discount Given",
                    "Net Sales");
        }

        for (ProductReportRowView row : report.products()) {
            if (report.canSeeProfit()) {
                csv.row(
                        row.sku(),
                        row.productName(),
                        row.variantLabel(),
                        row.categoryName(),
                        row.brandName(),
                        row.units(),
                        row.unitsReturned(),
                        row.returnRatePercent(),
                        row.discountGiven(),
                        row.netSales(),
                        row.cogs(),
                        row.grossProfit(),
                        row.marginPercent());
            } else {
                csv.row(
                        row.sku(),
                        row.productName(),
                        row.variantLabel(),
                        row.categoryName(),
                        row.brandName(),
                        row.units(),
                        row.unitsReturned(),
                        row.returnRatePercent(),
                        row.discountGiven(),
                        row.netSales());
            }
        }

        String pFrom = report.range().from().toString();
        String pTo = report.range().to().toString();
        auditService.record(
                new AuditEvent(
                        AuditAction.REPORT_EXPORTED,
                        "REPORT",
                        null,
                        locationId,
                        context.getUserId(),
                        context.getUsername(),
                        Map.of(),
                        Map.of("report", "products.csv", "from", pFrom, "to", pTo),
                        null,
                        null));

        String filename = "merqo-products-" + pFrom + "-to-" + pTo + ".csv";
        return new CsvExportResult(filename, csv.toUtf8Bytes());
    }

    @Transactional(readOnly = true)
    public CostPreviewView previewCostChange(AccessContext context, CostPreviewInput input) {
        if (!context.isOwner()
                && !context.can(Permission.COST_EDIT_FIXED)
                && context.visibleLocationIds(Permission.COST_EDIT_VARIABLE).isEmpty()) {
            throw new ForbiddenException(
                    ErrorCodes.FORBIDDEN, "You do not have permission to preview cost impact.");
        }
        if (input == null || input.categoryId() == null) {
            throw FinanceRuleException.validation(
                    ErrorCodes.COST_CATEGORY_UNKNOWN, "Cost category is required.");
        }
        CostCategoryEntity categoryEntity =
                categoryRepository
                        .findById(input.categoryId())
                        .orElseThrow(
                                () ->
                                        FinanceRuleException.validation(
                                                ErrorCodes.COST_CATEGORY_UNKNOWN,
                                                "Unknown cost category."));
        CostCategory category = categoryEntity.toDomain();
        CostMonth targetMonth = CostMonth.parse(input.month());
        Money previewMoney = CostSupport.parseMoney(input.amount(), "amount");
        if (previewMoney.isNegative()
                || previewMoney
                                .amount()
                                .compareTo(com.merqo.finance.domain.CostEditPolicy.MAX_COST_AMOUNT)
                        > 0) {
            throw FinanceRuleException.validation(
                    ErrorCodes.VALIDATION_FAILED, "Amount must be between 0.00 and 99,999,999.99.");
        }

        if (input.locationId() != null) {
            CostSupport.requireVisibleLocation(context, locationRepository, input.locationId());
        }
        if (!CostSupport.canEditSlot(context, category, input.locationId(), input.employeeId())) {
            throw new ForbiddenException(
                    ErrorCodes.FORBIDDEN,
                    "You do not have permission to preview editing this cost.");
        }

        PeriodRange range = reportService.resolveRange(input.from(), input.to(), input.preset());
        ResolvedScope scope = reportService.resolveScope(context, input.locationId());
        if (!scope.canSeeProfit()) {
            throw new ForbiddenException(
                    ErrorCodes.FORBIDDEN, "Profit visibility is required to preview cost impact.");
        }

        Map<UUID, LocationFacts> facts =
                factRepository.fetchLocationFacts(range, scope.targetLocationIds());
        Money netSales = Money.ZERO;
        Money delivery = Money.ZERO;
        Money cogs = Money.ZERO;
        Money shrinkage = Money.ZERO;
        Money courierFees = Money.ZERO;
        Money posPay = Money.ZERO;
        Money verOnline = Money.ZERO;
        Money settlements = Money.ZERO;
        Money posRef = Money.ZERO;
        Money onlRef = Money.ZERO;
        long posCount = 0;
        long shippedCount = 0;

        for (LocationFacts f : facts.values()) {
            netSales = netSales.plus(f.totalNetSales());
            delivery = delivery.plus(f.orderDeliveryIncome());
            cogs = cogs.plus(f.totalCogs());
            shrinkage = shrinkage.plus(f.shrinkage());
            courierFees = courierFees.plus(f.courierFees());
            posPay = posPay.plus(f.posPayments());
            verOnline = verOnline.plus(f.verifiedOnlinePayments());
            settlements = settlements.plus(f.courierSettlementsReceived());
            posRef = posRef.plus(f.posRefunds());
            onlRef = onlRef.plus(f.onlineRefundPayouts());
            posCount += f.posSalesCount();
            shippedCount += f.onlineOrdersShippedCount();
        }
        ProfitFacts.CashMovements cash =
                new ProfitFacts.CashMovements(posPay, verOnline, settlements, posRef, onlRef);

        CostSnapshot snapshot = costCalculator.loadSnapshot(range.to());
        Map<UUID, LocationCostBreakdown> beforeBreakdowns =
                costCalculator.computeCosts(
                        snapshot,
                        range,
                        scope.targetLocationIds(),
                        scope.canSeeEmployeePay(),
                        null,
                        null);
        ProfitLines beforeLines =
                ProfitCalculator.calculate(
                        new ProfitFacts(
                                netSales,
                                delivery,
                                cogs,
                                shrinkage,
                                courierFees,
                                FinanceCostCalculatorService.combineCostLines(
                                        beforeBreakdowns.values()),
                                cash));

        Map<CostSlotKey, BigDecimal> overrides =
                Map.of(
                        new CostSlotKey(input.locationId(), category.id(), input.employeeId()),
                        previewMoney.amount());
        Map<UUID, LocationCostBreakdown> afterBreakdowns =
                costCalculator.computeCosts(
                        snapshot,
                        range,
                        scope.targetLocationIds(),
                        scope.canSeeEmployeePay(),
                        overrides,
                        targetMonth);
        ProfitLines afterLines =
                ProfitCalculator.calculate(
                        new ProfitFacts(
                                netSales,
                                delivery,
                                cogs,
                                shrinkage,
                                courierFees,
                                FinanceCostCalculatorService.combineCostLines(
                                        afterBreakdowns.values()),
                                cash));

        BigDecimal deltaOpEx =
                afterLines.operatingExpenses().minus(beforeLines.operatingExpenses()).amount();
        BigDecimal deltaOpProfit =
                afterLines.operatingProfit().minus(beforeLines.operatingProfit()).amount();
        BigDecimal deltaMargin =
                (afterLines.operatingMarginPercent() != null
                                && beforeLines.operatingMarginPercent() != null)
                        ? afterLines
                                .operatingMarginPercent()
                                .subtract(beforeLines.operatingMarginPercent())
                        : null;

        return new CostPreviewView(
                toRangeView(range),
                toScopeView(scope),
                targetMonth.toString(),
                previewMoney.amount(),
                toProfitLinesView(beforeLines, cash, posCount, shippedCount),
                toProfitLinesView(afterLines, cash, posCount, shippedCount),
                deltaOpEx,
                deltaOpProfit,
                deltaMargin);
    }

    private static Comparator<ProductProfitRow> productComparator(
            ProductSort sort, boolean ascending) {
        Comparator<ProductProfitRow> cmp =
                switch (sort) {
                    case NET_SALES -> Comparator.comparing(ProductProfitRow::netSales);
                    case UNITS -> Comparator.comparingLong(ProductProfitRow::units);
                    case GROSS_PROFIT -> Comparator.comparing(ProductProfitRow::grossProfit);
                    case MARGIN ->
                            Comparator.comparing(
                                    ProductProfitRow::marginPercent,
                                    Comparator.nullsLast(Comparator.naturalOrder()));
                    case RETURN_RATE ->
                            Comparator.comparing(
                                    ProductProfitRow::returnRatePercent,
                                    Comparator.nullsLast(Comparator.naturalOrder()));
                    case DISCOUNT_PERCENT ->
                            Comparator.comparing(
                                    ProductProfitRow::discountPercentOfList,
                                    Comparator.nullsLast(Comparator.naturalOrder()));
                };
        Comparator<ProductProfitRow> ordered = ascending ? cmp : cmp.reversed();
        return ordered.thenComparing(ProductProfitRow::sku);
    }

    private static BigDecimal pct(long numerator, long denominator) {
        if (denominator <= 0) {
            return null;
        }
        return BigDecimal.valueOf(numerator)
                .multiply(ONE_HUNDRED)
                .divide(BigDecimal.valueOf(denominator), 2, RoundingMode.HALF_UP);
    }

    private static RangeView toRangeView(PeriodRange r) {
        return new RangeView(
                r.from(),
                r.to(),
                r.inclusiveDays(),
                r.previous().from(),
                r.previous().to(),
                r.usesWeeklyTrend());
    }

    private static ScopeView toScopeView(ResolvedScope s) {
        return new ScopeView(
                s.requestedLocationId(),
                s.locationCode(),
                s.locationName(),
                s.companyScope(),
                new ArrayList<>(s.targetLocationIds()));
    }

    private static ProfitLinesView toProfitLinesView(
            ProfitLines lines, ProfitFacts.CashMovements cash, long posCount, long shippedCount) {
        return new ProfitLinesView(
                lines.netSales().amount(),
                lines.deliveryIncome().amount(),
                posCount,
                shippedCount,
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
                CashMovementsView.from(cash));
    }
}
