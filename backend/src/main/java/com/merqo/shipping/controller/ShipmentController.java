package com.merqo.shipping.controller;

import java.util.UUID;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.merqo.shipping.ShippingDtos.ShipmentCancelView;
import com.merqo.shipping.service.ShipmentBookingService;
import com.merqo.user.CurrentUserService;

/**
 * Writes staff actions that target an existing parcel.
 *
 * <p>Responsibility: keep parcel URLs separate from the order booking URLs while delegating every
 * rule, permission check and transaction to {@link ShipmentBookingService}.
 *
 * <p>OOP concept: thin controller.
 */
@RestController
@RequestMapping("/api/v1/shipments")
@Tag(name = "Shipments", description = "Parcel actions and history")
public class ShipmentController {

    private final ShipmentBookingService shipmentBookingService;
    private final CurrentUserService currentUserService;

    /**
     * Creates the controller.
     *
     * @param shipmentBookingService the booking facade
     * @param currentUserService the signed-in user
     */
    public ShipmentController(
            ShipmentBookingService shipmentBookingService, CurrentUserService currentUserService) {
        this.shipmentBookingService = shipmentBookingService;
        this.currentUserService = currentUserService;
    }

    /**
     * Cancels a parcel before pickup.
     *
     * @param id the shipment
     * @param body whether staff cancelled it in the courier panel and the required panel note
     * @param request the current request for audit correlation
     * @return the cancelled parcel
     */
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

    /** The proof required when a courier only supports cancellation in its merchant panel. */
    public record CancelShipmentRequest(boolean cancelledInCourierPanel, String note) {}
}
