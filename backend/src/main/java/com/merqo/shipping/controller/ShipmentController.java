package com.merqo.shipping.controller;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.merqo.common.web.PageRequest;
import com.merqo.common.web.PageResponse;
import com.merqo.shipping.ShippingDtos.CloseReturnShortRequest;
import com.merqo.shipping.ShippingDtos.ReceiveReturnRequest;
import com.merqo.shipping.ShippingDtos.ResolvePartialRequest;
import com.merqo.shipping.ShippingDtos.ResolvePartialView;
import com.merqo.shipping.ShippingDtos.ShipmentCancelView;
import com.merqo.shipping.ShippingDtos.ShipmentDetailView;
import com.merqo.shipping.ShippingDtos.ShipmentListItemView;
import com.merqo.shipping.ShippingDtos.ShipmentReturnProgressView;
import com.merqo.shipping.ShippingDtos.ShipmentView;
import com.merqo.shipping.domain.Courier;
import com.merqo.shipping.domain.ShipmentStatus;
import com.merqo.shipping.service.ShipmentBookingService;
import com.merqo.shipping.service.ShipmentReturnService;
import com.merqo.shipping.service.ShipmentTrackingService;
import com.merqo.shipping.service.ShippingQueryService;
import com.merqo.user.CurrentUserService;

/**
 * Writes staff actions that target an existing parcel.
 *
 * <p>Responsibility: keep parcel URLs separate from the order booking URLs while delegating every
 * rule, permission check and transaction to {@link ShipmentBookingService}, {@link
 * ShipmentTrackingService}, and {@link ShipmentReturnService}.
 *
 * <p>OOP concept: thin controller.
 */
@RestController
@RequestMapping("/api/v1/shipments")
@Tag(name = "Shipments", description = "Parcel actions and history")
public class ShipmentController {

    private final ShipmentBookingService shipmentBookingService;
    private final ShipmentTrackingService shipmentTrackingService;
    private final ShipmentReturnService shipmentReturnService;
    private final ShippingQueryService shippingQueryService;
    private final CurrentUserService currentUserService;

    public ShipmentController(
            ShipmentBookingService shipmentBookingService,
            ShipmentTrackingService shipmentTrackingService,
            ShipmentReturnService shipmentReturnService,
            ShippingQueryService shippingQueryService,
            CurrentUserService currentUserService) {
        this.shipmentBookingService = shipmentBookingService;
        this.shipmentTrackingService = shipmentTrackingService;
        this.shipmentReturnService = shipmentReturnService;
        this.shippingQueryService = shippingQueryService;
        this.currentUserService = currentUserService;
    }

    /** Lists shipments at the online warehouse with filtering and pagination. */
    @GetMapping
    @Operation(summary = "List shipments with filters and pagination")
    public PageResponse<ShipmentListItemView> list(
            @RequestParam(name = "courier", required = false) String courier,
            @RequestParam(name = "group", required = false) String group,
            @RequestParam(name = "orderNumber", required = false) String orderNumber,
            @RequestParam(name = "consignmentId", required = false) String consignmentId,
            @RequestParam(name = "phone", required = false) String phone,
            @RequestParam(name = "staleOnly", required = false) Boolean staleOnly,
            @RequestParam(name = "fromDate", required = false)
                    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
                    LocalDate fromDate,
            @RequestParam(name = "toDate", required = false)
                    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
                    LocalDate toDate,
            @RequestParam(name = "page", defaultValue = "0") int page,
            @RequestParam(name = "size", defaultValue = "20") int size) {
        Courier resolvedCourier =
                (courier == null || courier.isBlank()) ? null : Courier.fromString(courier);
        return shippingQueryService.listShipments(
                currentUserService.requireAccessContext(),
                resolvedCourier,
                group,
                orderNumber,
                consignmentId,
                phone,
                staleOnly,
                fromDate,
                toDate,
                PageRequest.of(page, size, "createdAt", PageRequest.DESC));
    }

    /** Views full shipment detail, derived status, timeline, and return progress. */
    @GetMapping("/{id}")
    @Operation(summary = "View shipment detail, event timeline, and return progress")
    public ShipmentDetailView detail(@PathVariable UUID id) {
        return shippingQueryService.getDetail(currentUserService.requireAccessContext(), id);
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

    /** Receives returned units back into Phase 3 inspection. */
    @PostMapping("/{id}/receive-return")
    @Operation(summary = "Receive returned parcel units into warehouse inspection")
    public ShipmentReturnProgressView receiveReturn(
            @PathVariable UUID id,
            @Valid @RequestBody ReceiveReturnRequest body,
            HttpServletRequest request) {
        return shipmentReturnService.receiveReturn(
                currentUserService.requireAccessContext(), id, body, request);
    }

    /** Closes a return short when fewer units arrived than expected. */
    @PostMapping("/{id}/close-return-short")
    @Operation(summary = "Close a return short with an explanatory note")
    public ShipmentReturnProgressView closeReturnShort(
            @PathVariable UUID id,
            @Valid @RequestBody CloseReturnShortRequest body,
            HttpServletRequest request) {
        return shipmentReturnService.closeReturnShort(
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
