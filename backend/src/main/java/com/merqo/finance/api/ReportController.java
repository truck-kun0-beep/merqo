package com.merqo.finance.api;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.merqo.access.AccessContext;
import com.merqo.finance.domain.BranchRanker.SortMetric;
import com.merqo.finance.service.FinanceDrilldownService;
import com.merqo.finance.service.FinanceDrilldownService.BranchReportView;
import com.merqo.finance.service.FinanceDrilldownService.CsvExportResult;
import com.merqo.finance.service.FinanceDrilldownService.DebtsReportView;
import com.merqo.finance.service.FinanceDrilldownService.InvestmentReportView;
import com.merqo.finance.service.FinanceDrilldownService.OrdersPerformanceView;
import com.merqo.finance.service.FinanceDrilldownService.ProductReportView;
import com.merqo.finance.service.FinanceDrilldownService.ProductSort;
import com.merqo.finance.service.FinanceDrilldownService.StaffReportView;
import com.merqo.finance.service.FinanceDrilldownService.StockReportView;
import com.merqo.finance.service.FinanceReportService;
import com.merqo.finance.service.FinanceReportService.DefinitionView;
import com.merqo.finance.service.FinanceReportService.OverviewView;
import com.merqo.finance.service.FinanceReportService.ProfitLossView;
import com.merqo.user.CurrentUserService;

/**
 * REST endpoints for Phase 8 executive overview, drill-down reports, CSV exports, and definitions.
 */
@RestController
@RequestMapping("/api/v1/reports")
@Tag(
        name = "Finance Reports",
        description = "Overview dashboard, P&L, drill-downs, CSV, and metric definitions")
public class ReportController {

    private final FinanceReportService reportService;
    private final FinanceDrilldownService drilldownService;
    private final CurrentUserService currentUserService;

    public ReportController(
            FinanceReportService reportService,
            FinanceDrilldownService drilldownService,
            CurrentUserService currentUserService) {
        this.reportService = reportService;
        this.drilldownService = drilldownService;
        this.currentUserService = currentUserService;
    }

    @GetMapping("/overview")
    @Operation(summary = "Executive overview KPIs and sales/profit trend")
    public OverviewView overview(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
                    LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
                    LocalDate to,
            @RequestParam(required = false) String preset,
            @RequestParam(required = false) UUID locationId) {
        AccessContext context = currentUserService.requireAccessContext();
        return reportService.getOverview(context, from, to, preset, locationId);
    }

    @GetMapping("/profit-loss")
    @Operation(summary = "Profit & Loss statement with period comparison and cost breakdown")
    public ProfitLossView profitLoss(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
                    LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
                    LocalDate to,
            @RequestParam(required = false) String preset,
            @RequestParam(required = false) UUID locationId) {
        AccessContext context = currentUserService.requireAccessContext();
        return reportService.getProfitLoss(context, from, to, preset, locationId);
    }

    @GetMapping("/definitions")
    @Operation(summary = "Formulas and recognition rules for all dashboard and P&L metrics")
    public List<DefinitionView> definitions() {
        AccessContext context = currentUserService.requireAccessContext();
        return reportService.getDefinitions(context);
    }

    @GetMapping("/branches")
    @Operation(summary = "Ranked branch & online warehouse performance comparison")
    public BranchReportView branches(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
                    LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
                    LocalDate to,
            @RequestParam(required = false) String preset,
            @RequestParam(required = false) SortMetric sort,
            @RequestParam(required = false, defaultValue = "false") boolean asc,
            @RequestParam(required = false) UUID locationId) {
        AccessContext context = currentUserService.requireAccessContext();
        return drilldownService.getBranches(context, from, to, preset, sort, asc, locationId);
    }

    @GetMapping("/products")
    @Operation(summary = "Product/variant sales, return rate, discounts, and profitability")
    public ProductReportView products(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
                    LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
                    LocalDate to,
            @RequestParam(required = false) String preset,
            @RequestParam(required = false) UUID locationId,
            @RequestParam(required = false) UUID categoryId,
            @RequestParam(required = false) UUID brandId,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) ProductSort sort,
            @RequestParam(required = false, defaultValue = "false") boolean asc,
            @RequestParam(required = false) Integer limit) {
        AccessContext context = currentUserService.requireAccessContext();
        return drilldownService.getProducts(
                context, from, to, preset, locationId, categoryId, brandId, q, sort, asc, limit);
    }

    @GetMapping("/staff")
    @Operation(summary = "Staff operational & sales activity breakdown (zero salary exposure)")
    public StaffReportView staff(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
                    LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
                    LocalDate to,
            @RequestParam(required = false) String preset,
            @RequestParam(required = false) UUID locationId) {
        AccessContext context = currentUserService.requireAccessContext();
        return drilldownService.getStaff(context, from, to, preset, locationId);
    }

    @GetMapping("/stock")
    @Operation(
            summary = "Live stock valuation, in-transit/courier buckets, and dead/overstock health")
    public StockReportView stock(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
                    LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
                    LocalDate to,
            @RequestParam(required = false) String preset,
            @RequestParam(required = false) UUID locationId) {
        AccessContext context = currentUserService.requireAccessContext();
        return drilldownService.getStock(context, from, to, preset, locationId);
    }

    @GetMapping("/debts")
    @Operation(summary = "Supplier payables/advances and courier COD receivables")
    public DebtsReportView debts() {
        AccessContext context = currentUserService.requireAccessContext();
        return drilldownService.getDebts(context);
    }

    @GetMapping("/investment")
    @Operation(summary = "Owner-only invested capital, business net assets, and return on stock")
    public InvestmentReportView investment(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
                    LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
                    LocalDate to,
            @RequestParam(required = false) String preset) {
        AccessContext context = currentUserService.requireAccessContext();
        return drilldownService.getInvestment(context, from, to, preset);
    }

    @GetMapping("/orders-performance")
    @Operation(
            summary = "Online/manual order confirmation, cancellation, and courier delivery rates")
    public OrdersPerformanceView ordersPerformance(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
                    LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
                    LocalDate to,
            @RequestParam(required = false) String preset,
            @RequestParam(required = false) UUID locationId) {
        AccessContext context = currentUserService.requireAccessContext();
        return drilldownService.getOrdersPerformance(context, from, to, preset, locationId);
    }

    @GetMapping("/profit.csv")
    @Operation(summary = "Download Profit & Loss statement as formula-safe UTF-8 CSV")
    public ResponseEntity<byte[]> exportProfitCsv(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
                    LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
                    LocalDate to,
            @RequestParam(required = false) String preset,
            @RequestParam(required = false) UUID locationId) {
        AccessContext context = currentUserService.requireAccessContext();
        CsvExportResult result =
                drilldownService.exportProfitCsv(context, from, to, preset, locationId);
        return csvResponse(result);
    }

    @GetMapping("/products.csv")
    @Operation(summary = "Download Product Profitability report as formula-safe UTF-8 CSV")
    public ResponseEntity<byte[]> exportProductsCsv(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
                    LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
                    LocalDate to,
            @RequestParam(required = false) String preset,
            @RequestParam(required = false) UUID locationId,
            @RequestParam(required = false) UUID categoryId,
            @RequestParam(required = false) UUID brandId,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) ProductSort sort,
            @RequestParam(required = false, defaultValue = "false") boolean asc) {
        AccessContext context = currentUserService.requireAccessContext();
        CsvExportResult result =
                drilldownService.exportProductsCsv(
                        context, from, to, preset, locationId, categoryId, brandId, q, sort, asc);
        return csvResponse(result);
    }

    private static ResponseEntity<byte[]> csvResponse(CsvExportResult result) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(new MediaType("text", "csv", StandardCharsets.UTF_8));
        headers.setContentDisposition(
                ContentDisposition.attachment().filename(result.filename()).build());
        return ResponseEntity.ok().headers(headers).body(result.bytes());
    }
}
