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
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.merqo.access.AccessContext;
import com.merqo.finance.domain.AllocationMethod;
import com.merqo.finance.service.AllocationService;
import com.merqo.finance.service.AllocationService.AllocationOverviewView;
import com.merqo.finance.service.AllocationService.AllocationPreviewView;
import com.merqo.finance.service.AllocationService.AllocationRuleView;
import com.merqo.finance.service.AllocationService.SaveRuleInput;
import com.merqo.finance.service.AllocationService.SaveShareInput;
import com.merqo.user.CurrentUserService;

/** REST endpoints for central overhead allocation rules and previews. */
@RestController
@RequestMapping("/api/v1/costs/allocation")
@Tag(name = "Cost Allocation", description = "Central overhead allocation rules and previews")
public class AllocationController {

    private final AllocationService allocationService;
    private final CurrentUserService currentUserService;

    public AllocationController(
            AllocationService allocationService, CurrentUserService currentUserService) {
        this.allocationService = allocationService;
        this.currentUserService = currentUserService;
    }

    /** Custom percentage share request item. */
    public record ShareRequest(@NotNull UUID locationId, @NotNull BigDecimal percent) {}

    /** Request payload to record a versioned allocation rule. */
    public record SaveAllocationRuleRequest(
            @NotBlank String effectiveMonth,
            @NotNull AllocationMethod method,
            List<@Valid ShareRequest> shares,
            String note) {}

    @GetMapping
    @Operation(summary = "Get current central cost allocation rule, history, and eligible targets")
    public AllocationOverviewView overview() {
        AccessContext context = currentUserService.requireAccessContext();
        return allocationService.getOverview(context);
    }

    @PostMapping
    @Operation(summary = "Set a versioned central cost allocation rule")
    public ResponseEntity<AllocationRuleView> save(
            @Valid @RequestBody SaveAllocationRuleRequest request) {
        AccessContext context = currentUserService.requireAccessContext();
        List<SaveShareInput> shareInputs =
                request.shares() == null
                        ? List.of()
                        : request.shares().stream()
                                .map(s -> new SaveShareInput(s.locationId(), s.percent()))
                                .toList();
        AllocationRuleView created =
                allocationService.saveRule(
                        context,
                        new SaveRuleInput(
                                request.effectiveMonth(),
                                request.method(),
                                shareInputs,
                                request.note()));
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @GetMapping("/preview")
    @Operation(summary = "Preview central cost allocation across locations for a month")
    public AllocationPreviewView preview(@RequestParam(required = false) String month) {
        AccessContext context = currentUserService.requireAccessContext();
        return allocationService.previewMonth(context, month);
    }
}
