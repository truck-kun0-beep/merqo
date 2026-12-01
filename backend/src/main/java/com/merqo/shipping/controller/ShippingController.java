package com.merqo.shipping.controller;

import java.util.List;

import jakarta.servlet.http.HttpServletRequest;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.merqo.access.AccessContext;
import com.merqo.access.Permission;
import com.merqo.audit.AuditAction;
import com.merqo.audit.AuditEvent;
import com.merqo.audit.AuditService;
import com.merqo.common.error.ErrorCodes;
import com.merqo.common.error.ForbiddenException;
import com.merqo.shipping.ShippingDtos.ShippingExceptionsView;
import com.merqo.shipping.ShippingDtos.ShippingSummaryView;
import com.merqo.shipping.domain.Courier;
import com.merqo.shipping.domain.CredentialCheck;
import com.merqo.shipping.domain.LocationOption;
import com.merqo.shipping.service.CourierLocationService;
import com.merqo.shipping.service.ShippingQueryService;
import com.merqo.shipping.service.ShippingService;
import com.merqo.shipping.service.ShippingService.CourierView;
import com.merqo.user.CurrentUserService;

/**
 * The shipping endpoints of the courier configuration.
 *
 * <p>Responsibility: show which couriers Merqo can use, serve the cached location directory of the
 * booking form, and refresh that cache.
 *
 * <p>The answers never carry a secret. A courier is either configured or it is not, and the reason
 * is a sentence a staff member can act on.
 *
 * <p>OOP concept: <b>Thin controller</b> — the controller checks the access, asks the service and
 * returns the answer. Every rule lives in the service.
 */
@RestController
@RequestMapping("/api/v1/shipping")
@Tag(name = "Shipping", description = "Courier configuration and the cached location directory")
public class ShippingController {

    private final ShippingService shippingService;
    private final CourierLocationService locationService;
    private final ShippingQueryService shippingQueryService;
    private final AuditService auditService;
    private final CurrentUserService currentUserService;

    /**
     * Creates the controller.
     *
     * @param shippingService the courier registry facade
     * @param locationService the location cache
     * @param shippingQueryService the shipping queue and exceptions reader
     * @param auditService the audit log
     * @param currentUserService the signed in user
     */
    public ShippingController(
            ShippingService shippingService,
            CourierLocationService locationService,
            ShippingQueryService shippingQueryService,
            AuditService auditService,
            CurrentUserService currentUserService) {
        this.shippingService = shippingService;
        this.locationService = locationService;
        this.shippingQueryService = shippingQueryService;
        this.auditService = auditService;
        this.currentUserService = currentUserService;
    }

    @GetMapping("/summary")
    @Operation(summary = "Shipping queue counts at the online warehouse")
    public ShippingSummaryView summary() {
        return shippingQueryService.summary(currentUserService.requireAccessContext());
    }

    @GetMapping("/exceptions")
    @Operation(summary = "Shipping exceptions requiring staff attention")
    public ShippingExceptionsView exceptions() {
        return shippingQueryService.exceptions(currentUserService.requireAccessContext());
    }

    @GetMapping("/couriers")
    @Operation(summary = "List the couriers, their mode and whether they are configured")
    public List<CourierView> couriers() {
        requireConfiguredScope();
        return shippingService.couriers();
    }

    @GetMapping("/couriers/{courier}/credentials")
    @Operation(summary = "Run a read only check of the credentials of one courier")
    public CredentialCheck credentials(@PathVariable String courier) {
        requireConfiguredScope();
        return shippingService.checkCredentials(courierOf(courier));
    }

    @GetMapping("/couriers/{courier}/cities")
    @Operation(summary = "List the cached cities of a courier")
    public List<LocationOption> cities(@PathVariable String courier) {
        requireBookScope();
        return locationService.cities(courierOf(courier));
    }

    @GetMapping("/couriers/{courier}/zones")
    @Operation(summary = "List the cached zones of a city of a courier")
    public List<LocationOption> zones(
            @PathVariable String courier,
            @org.springframework.web.bind.annotation.RequestParam(name = "cityId") String cityId) {
        requireBookScope();
        return locationService.zones(courierOf(courier), cityId);
    }

    @GetMapping("/couriers/{courier}/areas")
    @Operation(summary = "List the cached areas of a zone of a courier")
    public List<LocationOption> areas(
            @PathVariable String courier,
            @org.springframework.web.bind.annotation.RequestParam(name = "zoneId") String zoneId) {
        requireBookScope();
        return locationService.areas(courierOf(courier), zoneId);
    }

    @PostMapping("/couriers/{courier}/locations/refresh")
    @Operation(summary = "Refresh the cached location directory of a courier")
    public RefreshView refresh(@PathVariable String courier, HttpServletRequest request) {
        AccessContext context = currentUserService.requireAccessContext();
        if (!context.isOwner()) {
            throw new ForbiddenException(
                    ErrorCodes.FORBIDDEN, "Only the owner may refresh the courier locations.");
        }
        context.requireGlobal(Permission.SETTINGS_MANAGE);

        Courier resolved = courierOf(courier);
        int written = locationService.refresh(resolved);
        auditService.record(
                new AuditEvent.Builder(AuditAction.COURIER_LOCATIONS_REFRESHED, "courier_locations")
                        .entityId(null)
                        .actor(context.getUserId(), context.getUsername())
                        .added("courier", resolved.name())
                        .added("written", written)
                        .build(),
                request);
        return new RefreshView(resolved.name(), written);
    }

    /**
     * The courier of a path segment.
     *
     * @param raw the code of the courier
     * @return the courier
     */
    private static Courier courierOf(String raw) {
        try {
            return Courier.fromString(raw);
        } catch (com.merqo.shipping.domain.ShippingRuleException exception) {
            throw new com.merqo.common.error.NotFoundException(
                    "The requested courier was not found.");
        }
    }

    private void requireConfiguredScope() {
        AccessContext context = currentUserService.requireAccessContext();
        if (context.isOwner()) {
            return;
        }
        if (context.visibleLocationIds(Permission.SHIPMENT_VIEW).isEmpty()) {
            throw new ForbiddenException(
                    ErrorCodes.FORBIDDEN, "You do not have permission to view shipments.");
        }
    }

    private void requireBookScope() {
        AccessContext context = currentUserService.requireAccessContext();
        if (context.isOwner()) {
            return;
        }
        if (context.visibleLocationIds(Permission.SHIPMENT_BOOK).isEmpty()) {
            throw new ForbiddenException(
                    ErrorCodes.FORBIDDEN, "You do not have permission to book shipments.");
        }
    }

    /**
     * The answer of a location refresh.
     *
     * @param courier the courier whose cache was refreshed
     * @param written the number of rows that were written
     */
    public record RefreshView(String courier, int written) {}
}
