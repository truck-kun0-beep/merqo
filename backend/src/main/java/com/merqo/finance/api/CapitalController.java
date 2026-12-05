package com.merqo.finance.api;

import java.math.BigDecimal;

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
import org.springframework.web.bind.annotation.RestController;

import com.merqo.access.AccessContext;
import com.merqo.finance.persistence.CapitalEntryType;
import com.merqo.finance.service.CapitalService;
import com.merqo.finance.service.CapitalService.CapitalEntryView;
import com.merqo.finance.service.CapitalService.CapitalOverviewView;
import com.merqo.finance.service.CapitalService.RecordCapitalInput;
import com.merqo.user.CurrentUserService;

/** REST endpoints for owner-only business capital investment and withdrawal tracking. */
@RestController
@RequestMapping("/api/v1/capital")
@Tag(name = "Capital", description = "Owner-only capital investments and withdrawals")
public class CapitalController {

    private final CapitalService capitalService;
    private final CurrentUserService currentUserService;

    public CapitalController(CapitalService capitalService, CurrentUserService currentUserService) {
        this.capitalService = capitalService;
        this.currentUserService = currentUserService;
    }

    /** Request payload to record a capital investment or withdrawal. */
    public record RecordCapitalRequest(
            @NotNull CapitalEntryType entryType,
            @NotNull BigDecimal amount,
            @NotBlank String note) {}

    @GetMapping
    @Operation(summary = "List owner capital entries and net invested capital")
    public CapitalOverviewView list() {
        AccessContext context = currentUserService.requireAccessContext();
        return capitalService.list(context);
    }

    @PostMapping
    @Operation(summary = "Record a business capital investment or withdrawal")
    public ResponseEntity<CapitalEntryView> record(
            @Valid @RequestBody RecordCapitalRequest request) {
        AccessContext context = currentUserService.requireAccessContext();
        CapitalEntryView created =
                capitalService.record(
                        context,
                        new RecordCapitalInput(
                                request.entryType(), request.amount(), request.note()));
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }
}
