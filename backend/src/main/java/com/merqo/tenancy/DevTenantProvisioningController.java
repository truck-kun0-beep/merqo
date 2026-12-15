package com.merqo.tenancy;

import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.merqo.access.AccessContext;
import com.merqo.common.error.ErrorCodes;
import com.merqo.common.error.ForbiddenException;
import com.merqo.tenancy.TenantProvisioningService.ProvisionedBusiness;
import com.merqo.user.CurrentUserService;

/**
 * Dev- and test-profile-only endpoint to provision additional tenant businesses via the real {@link
 * TenantProvisioningService} transaction path for local smoke verification. Never registered in
 * {@code prod}.
 */
@RestController
@Profile({"dev", "test"})
@RequestMapping("/api/v1/dev/tenancy")
@Tag(
        name = "Dev Tenancy",
        description = "Dev/test-only multi-tenant provisioning hook (inactive in prod)")
public class DevTenantProvisioningController {

    private final TenantProvisioningService provisioningService;
    private final CurrentUserService currentUserService;

    public DevTenantProvisioningController(
            TenantProvisioningService provisioningService, CurrentUserService currentUserService) {
        this.provisioningService = provisioningService;
        this.currentUserService = currentUserService;
    }

    @PostMapping("/businesses")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Provision an isolated business and owner (dev/test profile only)")
    public ProvisionedBusinessResponse provisionBusiness(
            @Valid @RequestBody ProvisionBusinessRequest request) {
        AccessContext caller = currentUserService.requireAccessContext();
        if (!caller.isOwner()) {
            throw new ForbiddenException(
                    ErrorCodes.FORBIDDEN,
                    "Only an owner may provision a business via the dev hook.");
        }
        ProvisionedBusiness provisioned =
                provisioningService.createBusinessWithOwner(
                        request.businessName(),
                        request.slug(),
                        request.ownerUsername(),
                        request.ownerEmail(),
                        request.ownerPassword(),
                        "TRIAL",
                        false,
                        false);
        return new ProvisionedBusinessResponse(
                provisioned.business().getId(),
                provisioned.business().getName(),
                provisioned.business().getSlug(),
                provisioned.business().getPlanCode(),
                provisioned.business().getStatus().name(),
                provisioned.owner().getId(),
                provisioned.owner().getUsername());
    }

    public record ProvisionBusinessRequest(
            @NotBlank String businessName,
            @NotBlank String slug,
            @NotBlank String ownerUsername,
            String ownerEmail,
            @NotBlank String ownerPassword) {}

    public record ProvisionedBusinessResponse(
            UUID businessId,
            String name,
            String slug,
            String planCode,
            String status,
            UUID ownerUserId,
            String ownerUsername) {}
}
