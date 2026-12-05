package com.merqo.finance.api;

import java.time.LocalDate;
import java.util.UUID;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.merqo.access.AccessContext;
import com.merqo.finance.domain.policy.InsightType;
import com.merqo.finance.domain.policy.Severity;
import com.merqo.finance.service.ActionCenterService;
import com.merqo.finance.service.ActionCenterService.ActionCenterView;
import com.merqo.user.CurrentUserService;

/** REST endpoint for the live, permission-scoped Phase 8 Action Center. */
@RestController
@RequestMapping("/api/v1/action-center")
@Tag(name = "Action Center", description = "Prioritized, derived operational and profit alerts")
public class ActionCenterController {

    private final ActionCenterService actionCenterService;
    private final CurrentUserService currentUserService;

    public ActionCenterController(
            ActionCenterService actionCenterService, CurrentUserService currentUserService) {
        this.actionCenterService = actionCenterService;
        this.currentUserService = currentUserService;
    }

    @GetMapping
    @Operation(summary = "List derived Action Center insights ordered HIGH -> MEDIUM -> LOW")
    public ActionCenterView list(
            @RequestParam(required = false) UUID locationId,
            @RequestParam(required = false) InsightType type,
            @RequestParam(required = false) Severity severity,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
                    LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
                    LocalDate to) {
        AccessContext context = currentUserService.requireAccessContext();
        return actionCenterService.list(context, locationId, type, severity, from, to);
    }
}
