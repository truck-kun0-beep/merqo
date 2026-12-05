package com.merqo.finance.api;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.merqo.access.AccessContext;
import com.merqo.finance.service.FinanceReportService;
import com.merqo.finance.service.FinanceReportService.DefinitionView;
import com.merqo.finance.service.FinanceReportService.OverviewView;
import com.merqo.finance.service.FinanceReportService.ProfitLossView;
import com.merqo.user.CurrentUserService;

/** REST endpoints for Phase 8 executive overview, P&L statements, and metric definitions. */
@RestController
@RequestMapping("/api/v1/reports")
@Tag(name = "Finance Reports", description = "Overview dashboard, P&L, and metric definitions")
public class ReportController {

    private final FinanceReportService reportService;
    private final CurrentUserService currentUserService;

    public ReportController(
            FinanceReportService reportService, CurrentUserService currentUserService) {
        this.reportService = reportService;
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
}
