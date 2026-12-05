package com.merqo.finance.api;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.merqo.access.AccessContext;
import com.merqo.finance.domain.CostKind;
import com.merqo.finance.service.CostCategoryService;
import com.merqo.finance.service.CostCategoryService.CostCategoryView;
import com.merqo.finance.service.CostCategoryService.CreateCategoryInput;
import com.merqo.finance.service.CostCategoryService.UpdateCategoryInput;
import com.merqo.finance.service.CostService;
import com.merqo.finance.service.CostService.CostGridView;
import com.merqo.finance.service.CostService.CostHistoryItemView;
import com.merqo.finance.service.CostService.CostWriteResultView;
import com.merqo.finance.service.CostService.SetEntryInput;
import com.merqo.finance.service.CostService.SetScheduleInput;
import com.merqo.finance.service.FinanceDrilldownService;
import com.merqo.finance.service.FinanceDrilldownService.CostPreviewInput;
import com.merqo.finance.service.FinanceDrilldownService.CostPreviewView;
import com.merqo.user.CurrentUserService;

/** REST endpoints for operating cost categories, monthly grids, entries, schedules, and history. */
@RestController
@RequestMapping("/api/v1/costs")
@Tag(name = "Costs", description = "Monthly operating costs, categories, schedules, and history")
public class CostController {

    private final CostCategoryService categoryService;
    private final CostService costService;
    private final FinanceDrilldownService drilldownService;
    private final CurrentUserService currentUserService;

    public CostController(
            CostCategoryService categoryService,
            CostService costService,
            FinanceDrilldownService drilldownService,
            CurrentUserService currentUserService) {
        this.categoryService = categoryService;
        this.costService = costService;
        this.drilldownService = drilldownService;
        this.currentUserService = currentUserService;
    }

    /** Request payload for non-mutating what-if cost profit impact preview. */
    public record CostPreviewRequest(
            java.time.LocalDate from,
            java.time.LocalDate to,
            String preset,
            UUID locationId,
            @NotNull UUID categoryId,
            UUID employeeId,
            @NotBlank String month,
            @NotNull BigDecimal amount) {}

    /** Request payload to create a cost category. */
    public record CreateCategoryRequest(
            @NotBlank String code,
            @NotBlank String label,
            @NotNull CostKind kind,
            Integer sortOrder) {}

    /** Request payload to update a cost category. */
    public record UpdateCategoryRequest(
            @NotBlank String label, CostKind kind, Boolean active, Integer sortOrder) {}

    /** Request payload to set a monthly cost entry. */
    public record SetCostEntryRequest(
            UUID locationId,
            @NotNull UUID categoryId,
            UUID employeeId,
            @NotBlank String month,
            @NotNull BigDecimal amount,
            String note) {}

    /** Request payload to set a recurring monthly cost schedule. */
    public record SetCostScheduleRequest(
            UUID locationId,
            @NotNull UUID categoryId,
            UUID employeeId,
            @NotBlank String effectiveMonth,
            @NotNull BigDecimal amount,
            String note) {}

    @GetMapping("/categories")
    @Operation(summary = "List operating cost categories")
    public List<CostCategoryView> listCategories(
            @RequestParam(required = false) Boolean activeOnly) {
        AccessContext context = currentUserService.requireAccessContext();
        return categoryService.list(context, activeOnly);
    }

    @PostMapping("/categories")
    @Operation(summary = "Create a custom operating cost category")
    public ResponseEntity<CostCategoryView> createCategory(
            @Valid @RequestBody CreateCategoryRequest request) {
        AccessContext context = currentUserService.requireAccessContext();
        CostCategoryView created =
                categoryService.create(
                        context,
                        new CreateCategoryInput(
                                request.code(),
                                request.label(),
                                request.kind(),
                                request.sortOrder()));
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @PutMapping("/categories/{id}")
    @Operation(summary = "Update an operating cost category")
    public CostCategoryView updateCategory(
            @PathVariable UUID id, @Valid @RequestBody UpdateCategoryRequest request) {
        AccessContext context = currentUserService.requireAccessContext();
        return categoryService.update(
                context,
                id,
                new UpdateCategoryInput(
                        request.label(), request.kind(), request.active(), request.sortOrder()));
    }

    @GetMapping("/grid")
    @Operation(summary = "Resolve the operating cost grid for one month")
    public CostGridView grid(
            @RequestParam(required = false) String month,
            @RequestParam(required = false) UUID locationId,
            @RequestParam(required = false, defaultValue = "false") boolean centralOnly) {
        AccessContext context = currentUserService.requireAccessContext();
        return costService.getGrid(context, month, locationId, centralOnly);
    }

    @PutMapping("/entries")
    @Operation(summary = "Set or confirm an operating cost entry for one month")
    public CostWriteResultView setEntry(@Valid @RequestBody SetCostEntryRequest request) {
        AccessContext context = currentUserService.requireAccessContext();
        return costService.setEntry(
                context,
                new SetEntryInput(
                        request.locationId(),
                        request.categoryId(),
                        request.employeeId(),
                        request.month(),
                        request.amount(),
                        request.note()));
    }

    @PostMapping("/schedules")
    @Operation(summary = "Set a recurring monthly cost schedule effective from a month")
    public ResponseEntity<CostWriteResultView> setSchedule(
            @Valid @RequestBody SetCostScheduleRequest request) {
        AccessContext context = currentUserService.requireAccessContext();
        CostWriteResultView result =
                costService.setSchedule(
                        context,
                        new SetScheduleInput(
                                request.locationId(),
                                request.categoryId(),
                                request.employeeId(),
                                request.effectiveMonth(),
                                request.amount(),
                                request.note()));
        return ResponseEntity.status(HttpStatus.CREATED).body(result);
    }

    @GetMapping("/history")
    @Operation(summary = "View cost entry and schedule version history newest first")
    public List<CostHistoryItemView> history(
            @RequestParam(required = false) UUID locationId,
            @RequestParam(required = false, defaultValue = "false") boolean centralOnly,
            @RequestParam(required = false) UUID categoryId) {
        AccessContext context = currentUserService.requireAccessContext();
        return costService.getHistory(context, locationId, centralOnly, categoryId);
    }

    @PostMapping("/preview")
    @Operation(summary = "Preview what-if profit impact of changing one cost without saving")
    public CostPreviewView preview(@Valid @RequestBody CostPreviewRequest request) {
        AccessContext context = currentUserService.requireAccessContext();
        return drilldownService.previewCostChange(
                context,
                new CostPreviewInput(
                        request.from(),
                        request.to(),
                        request.preset(),
                        request.locationId(),
                        request.categoryId(),
                        request.employeeId(),
                        request.month(),
                        request.amount()));
    }
}
