package com.merqo.shipping.controller;

import java.math.BigDecimal;
import java.util.UUID;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.merqo.shipping.ShippingDtos.ResolvePartialRequest;
import com.merqo.shipping.ShippingDtos.ResolvePartialView;
import com.merqo.shipping.ShippingDtos.ShipmentCancelView;
import com.merqo.shipping.ShippingDtos.ShipmentView;
import com.merqo.shipping.domain.ShipmentStatus;
import com.merqo.shipping.service.ShipmentBookingService;
import com.merqo.shipping.service.ShipmentTrackingService;
import com.merqo.user.CurrentUserService;

/**
 * Writes staff actions that target an existing parcel.
 *
 * <p>Responsibility: keep parcel URLs separate from the order booking URLs while delegating every
 * rule, permission check and transaction to {@link ShipmentBookingService} and {@link
 * ShipmentTrackingService}.
 *
 * <p>OOP concept: thin controller.
 */
@RestController
@RequestMapping("/api/v1/shipments")
@Tag(name = "Shipments", description = "Parcel actions and history")
public class ShipmentController {

    private final ShipmentBookingService shipmentBookingService;
    private final ShipmentTrackingService shipmentTrackingService;
    private final CurrentUserService currentUserService;

    public ShipmentController(
            ShipmentBookingService shipmentBookingService,
            ShipmentTrackingService shipmentTrackingService,
            CurrentUserService currentUserService) {
        this.shipmentBookingService = shipmentBookingService;
        this.shipmentTrackingService = shipmentTrackingService;
        this.currentUserService = currentUserService;
    }

    /** Cancels a parcel before pickup. */
    @PostMapping("/{id}/cancel")
    @Operation(summary = "Cancel a parcel before pickup")
    public ShipmentCancelView cancel(
            @PathVariable UUID id,
            @Valid @RequestBody CancelShipmentRequest body,
            HttpServletRequest request) {
        return shipmentBookingService.cancelShipment(
                currentUserService.requireAccessContext(),
                id,
                body.cancelledInCourierPanel(),
                body.note(),
                request);
    }

    /** Refreshes one parcel from its courier (rate-limited to 1 per 30 seconds). */
    @PostMapping("/{id}/refresh")
    @Operation(summary = "Refresh parcel status from the courier")
    public ShipmentView refresh(@PathVariable UUID id, HttpServletRequest request) {
        return shipmentTrackingService.refreshShipment(
                currentUserService.requireAccessContext(), id, request);
    }

    /** Applies an audited manual status override. */
    @PostMapping("/{id}/status")
    @Operation(summary = "Manually override a parcel status with required reason")
    public ShipmentView overrideStatus(
            @PathVariable UUID id,
            @Valid @RequestBody OverrideStatusRequest body,
            HttpServletRequest request) {
        return shipmentTrackingService.overrideStatus(
                currentUserService.requireAccessContext(),
                id,
                body.status(),
                body.reason(),
                body.collectedAmount(),
                body.deliveryCharge(),
                body.note(),
                request);
    }

    /** Resolves a partial delivery into DELIVERED plus expected return quantities. */
    @PostMapping("/{id}/resolve-partial")
    @Operation(
            summary = "Resolve a partial delivery with collected COD and returned line quantities")
    public ResolvePartialView resolvePartial(
            @PathVariable UUID id,
            @Valid @RequestBody ResolvePartialRequest body,
            HttpServletRequest request) {
        return shipmentTrackingService.resolvePartialDelivery(
                currentUserService.requireAccessContext(), id, body, request);
    }

    /** The proof required when a courier only supports cancellation in its merchant panel. */
    public record CancelShipmentRequest(boolean cancelledInCourierPanel, String note) {}

    /** Manual status override payload. */
    public record OverrideStatusRequest(
            @NotNull ShipmentStatus status,
            String reason,
            BigDecimal collectedAmount,
            BigDecimal deliveryCharge,
            String note) {}
}
