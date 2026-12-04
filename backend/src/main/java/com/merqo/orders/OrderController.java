package com.merqo.orders;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.merqo.common.web.PageRequest;
import com.merqo.common.web.PageResponse;
import com.merqo.orders.ManualOrderService.CreateManualOrderRequest;
import com.merqo.orders.OrderDtos.OrderCancelResponse;
import com.merqo.orders.OrderDtos.OrderCountsView;
import com.merqo.orders.OrderDtos.OrderDetailView;
import com.merqo.orders.OrderDtos.OrderSummaryView;
import com.merqo.orders.OrderDtos.WarehouseAvailabilityResponse;
import com.merqo.orders.domain.CallResult;
import com.merqo.orders.domain.CancelReason;
import com.merqo.orders.domain.DeclineReason;
import com.merqo.orders.domain.OrderChannel;
import com.merqo.orders.domain.OrderStatus;
import com.merqo.shipping.ShippingDtos.BookingCheckView;
import com.merqo.shipping.ShippingDtos.BookingPrefillView;
import com.merqo.shipping.ShippingDtos.ShipmentView;
import com.merqo.shipping.domain.Courier;
import com.merqo.shipping.service.ShipmentBookingService;
import com.merqo.user.CurrentUserService;

/**
 * Authenticated staff endpoints for reviewing, calling, editing, confirming, and cancelling orders.
 */
@RestController
@RequestMapping("/api/v1/orders")
@Tag(name = "Orders", description = "Online and manual order fulfillment workflows")
public class OrderController {

    private final OrderStaffService orderStaffService;
    private final ManualOrderService manualOrderService;
    private final ShipmentBookingService shipmentBookingService;
    private final CurrentUserService currentUserService;

    public OrderController(
            OrderStaffService orderStaffService,
            ManualOrderService manualOrderService,
            ShipmentBookingService shipmentBookingService,
            CurrentUserService currentUserService) {
        this.orderStaffService = orderStaffService;
        this.manualOrderService = manualOrderService;
        this.shipmentBookingService = shipmentBookingService;
        this.currentUserService = currentUserService;
    }

    @PostMapping("/manual")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Create a manual phone/WhatsApp order using server online pricing")
    public OrderDetailView createManual(
            @Valid @RequestBody CreateManualOrderRequest body, HttpServletRequest request) {
        return manualOrderService.create(currentUserService.requireAccessContext(), body, request);
    }

    @GetMapping
    @Operation(summary = "List orders visible to the caller's warehouse scope")
    public PageResponse<OrderSummaryView> list(
            @RequestParam(name = "status", required = false) OrderStatus status,
            @RequestParam(name = "channel", required = false) OrderChannel channel,
            @RequestParam(name = "needsAction", required = false) Boolean needsAction,
            @RequestParam(name = "priceMismatch", required = false) Boolean priceMismatch,
            @RequestParam(name = "invalidPhone", required = false) Boolean invalidPhone,
            @RequestParam(name = "cancellationRequested", required = false)
                    Boolean cancellationRequested,
            @RequestParam(name = "q", required = false) String q,
            @RequestParam(name = "fromDate", required = false)
                    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
                    LocalDate fromDate,
            @RequestParam(name = "toDate", required = false)
                    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
                    LocalDate toDate,
            @RequestParam(name = "page", defaultValue = "0") int page,
            @RequestParam(name = "size", defaultValue = "20") int size) {
        return orderStaffService.listOrders(
                currentUserService.requireAccessContext(),
                status,
                channel,
                needsAction,
                priceMismatch,
                invalidPhone,
                cancellationRequested,
                q,
                fromDate,
                toDate,
                PageRequest.of(page, size, "createdAt", PageRequest.DESC));
    }

    @GetMapping("/counts")
    @Operation(summary = "Order queue counts for overview and badges")
    public OrderCountsView counts() {
        return orderStaffService.counts(currentUserService.requireAccessContext());
    }

    @GetMapping("/availability")
    @Operation(summary = "Inspect warehouse online stock availability alongside soft holds")
    public WarehouseAvailabilityResponse availability(
            @RequestParam(name = "sku", required = false) List<String> sku,
            @RequestParam(name = "q", required = false) String q) {
        return orderStaffService.warehouseAvailability(
                currentUserService.requireAccessContext(), sku, q);
    }

    @GetMapping("/{id}")
    @Operation(
            summary = "View full order detail, call logs, status timeline, flags, and phone risk")
    public OrderDetailView detail(@PathVariable UUID id) {
        return orderStaffService.getDetail(currentUserService.requireAccessContext(), id);
    }

    @PostMapping("/{id}/calls")
    @Operation(summary = "Record a confirmation call attempt on an order")
    public OrderDetailView logCall(@PathVariable UUID id, @Valid @RequestBody LogCallRequest body) {
        return orderStaffService.logCall(
                currentUserService.requireAccessContext(),
                id,
                body.result(),
                body.note(),
                body.followUpAt());
    }

    @PutMapping("/{id}/customer")
    @Operation(
            summary = "Correct customer name, phone number, address, or note before confirmation")
    public OrderDetailView editCustomer(
            @PathVariable UUID id,
            @Valid @RequestBody EditCustomerRequest body,
            HttpServletRequest request) {
        return orderStaffService.editCustomer(
                currentUserService.requireAccessContext(),
                id,
                body.customerName(),
                body.phone(),
                body.address(),
                body.district(),
                body.note(),
                request);
    }

    @PostMapping("/{id}/confirm")
    @Operation(
            summary =
                    "Confirm order and atomically hard-reserve stock at the chosen fulfilment location")
    public OrderDetailView confirm(
            @PathVariable UUID id,
            @RequestBody(required = false) ConfirmOrderRequest body,
            HttpServletRequest request) {
        return orderStaffService.confirm(
                currentUserService.requireAccessContext(),
                id,
                body == null ? null : body.fulfillmentLocationId(),
                body == null ? null : body.note(),
                request);
    }

    @PutMapping("/{id}/fulfillment-location")
    @Operation(summary = "Move a confirmed order's fulfilment location atomically before shipment")
    public OrderDetailView changeFulfillmentLocation(
            @PathVariable UUID id,
            @Valid @RequestBody ChangeFulfillmentLocationRequest body,
            HttpServletRequest request) {
        return orderStaffService.changeFulfillmentLocation(
                currentUserService.requireAccessContext(),
                id,
                body.fulfillmentLocationId(),
                body.note(),
                request);
    }

    @PostMapping("/{id}/decline")
    @Operation(summary = "Decline an unconfirmed order with standardized reason")
    public OrderDetailView decline(
            @PathVariable UUID id,
            @Valid @RequestBody DeclineOrderRequest body,
            HttpServletRequest request) {
        return orderStaffService.decline(
                currentUserService.requireAccessContext(), id, body.reason(), body.note(), request);
    }

    @PostMapping("/{id}/cancel")
    @Operation(summary = "Cancel an order and release any hard stock reservation if confirmed")
    public OrderCancelResponse cancel(
            @PathVariable UUID id,
            @Valid @RequestBody CancelOrderRequest body,
            HttpServletRequest request) {
        return orderStaffService.cancel(
                currentUserService.requireAccessContext(), id, body.reason(), body.note(), request);
    }

    @PostMapping("/{id}/ready")
    @Operation(summary = "Mark a payment-ready confirmed order ready to ship")
    public OrderStatus markReady(@PathVariable UUID id, HttpServletRequest request) {
        return shipmentBookingService.markReady(
                currentUserService.requireAccessContext(), id, request);
    }

    @PostMapping("/{id}/unready")
    @Operation(summary = "Return an unbooked ready order to confirmed")
    public OrderStatus unmarkReady(@PathVariable UUID id, HttpServletRequest request) {
        return shipmentBookingService.unmarkReady(
                currentUserService.requireAccessContext(), id, request);
    }

    @GetMapping("/{id}/shipping/prefill")
    @Operation(summary = "Build the editable courier booking prefill for an order")
    public BookingPrefillView shippingPrefill(
            @PathVariable UUID id, @RequestParam("courier") String courier) {
        return shipmentBookingService.prefill(
                currentUserService.requireAccessContext(), id, Courier.fromString(courier));
    }

    @PostMapping("/{id}/shipments")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Book an order with its courier using a reusable idempotency key")
    public ShipmentView bookShipment(
            @PathVariable UUID id,
            @Valid @RequestBody BookingShipmentRequest body,
            HttpServletRequest request) {
        return shipmentBookingService.book(
                currentUserService.requireAccessContext(),
                id,
                Courier.fromString(body.courier()),
                body.recipientName(),
                body.recipientPhone(),
                body.recipientAddress(),
                body.cityId(),
                body.zoneId(),
                body.areaId(),
                body.itemSummary(),
                body.weightKg(),
                body.note(),
                body.idempotencyKey(),
                request);
    }

    @PostMapping("/{id}/shipments/check-booking")
    @Operation(summary = "Resolve an unknown courier booking by merchant reference")
    public BookingCheckView checkShipmentBooking(
            @PathVariable UUID id, HttpServletRequest request) {
        return shipmentBookingService.checkBooking(
                currentUserService.requireAccessContext(), id, request);
    }

    @PostMapping("/{id}/shipments/manual")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Record a consignment entered in a courier panel manually")
    public ShipmentView recordManualShipment(
            @PathVariable UUID id,
            @Valid @RequestBody ManualShipmentRequest body,
            HttpServletRequest request) {
        return shipmentBookingService.recordManual(
                currentUserService.requireAccessContext(),
                id,
                Courier.fromString(body.courier()),
                body.consignmentId(),
                body.trackingCode(),
                body.deliveryCharge(),
                body.note(),
                request);
    }

    @GetMapping("/{id}/shipments")
    @Operation(summary = "List shipments booked for an order")
    public List<ShipmentView> listOrderShipments(@PathVariable UUID id) {
        return shipmentBookingService.listByOrder(currentUserService.requireAccessContext(), id);
    }

    @PostMapping("/{id}/cancellation-request")
    @Operation(summary = "Flag an order with a customer cancellation request")
    public OrderDetailView requestCancellation(
            @PathVariable UUID id,
            @Valid @RequestBody CancellationRequestBody body,
            HttpServletRequest request) {
        return orderStaffService.requestCancellation(
                currentUserService.requireAccessContext(), id, body.note(), request);
    }

    public record LogCallRequest(@NotNull CallResult result, String note, Instant followUpAt) {}

    public record EditCustomerRequest(
            @NotBlank String customerName,
            @NotBlank String phone,
            @NotBlank String address,
            String district,
            String note) {}

    public record ConfirmOrderRequest(UUID fulfillmentLocationId, String note) {}

    public record ChangeFulfillmentLocationRequest(
            @NotNull UUID fulfillmentLocationId, String note) {}

    public record DeclineOrderRequest(@NotNull DeclineReason reason, String note) {}

    public record CancelOrderRequest(@NotNull CancelReason reason, String note) {}

    public record CancellationRequestBody(@NotBlank String note) {}

    public record BookingShipmentRequest(
            @NotBlank String courier,
            String recipientName,
            String recipientPhone,
            String recipientAddress,
            String cityId,
            String zoneId,
            String areaId,
            String itemSummary,
            java.math.BigDecimal weightKg,
            String note,
            @NotBlank String idempotencyKey) {}

    public record ManualShipmentRequest(
            @NotBlank String courier,
            @NotBlank String consignmentId,
            String trackingCode,
            java.math.BigDecimal deliveryCharge,
            String note) {}
}
