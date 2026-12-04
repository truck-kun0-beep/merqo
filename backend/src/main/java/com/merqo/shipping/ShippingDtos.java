package com.merqo.shipping;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.merqo.shipping.domain.BookingPrefillBuilder.Warning;
import com.merqo.shipping.domain.Courier;
import com.merqo.shipping.domain.LocationCandidate.LocationKind;
import com.merqo.shipping.domain.ShipmentStatus;

/**
 * The answers of the booking endpoints of Phase 6.
 *
 * <p>Responsibility: name every field the frontend of the booking form reads, so the DTO and the
 * service never drift apart.
 *
 * <p>No answer of this file ever carries a cost, a margin or a profit, and no answer ever carries a
 * courier secret.
 *
 * <p>OOP concept: <b>Immutable value objects</b> — the records are the contract of the API.
 */
public final class ShippingDtos {

    private ShippingDtos() {}

    /**
     * One candidate of a location dropdown.
     *
     * @param kind the kind of the location
     * @param externalId the identifier the courier knows it by
     * @param name the name as the courier writes it
     * @param parentExternalId the identifier of the parent, {@code null} for a city
     * @param score how well it matches the address of the order, from 0 to 1
     * @param selected whether Merqo chose it by itself
     * @param guessed whether Merqo chose it by itself, so the staff should confirm it
     */
    public record LocationCandidateView(
            LocationKind kind,
            String externalId,
            String name,
            String parentExternalId,
            double score,
            boolean selected,
            boolean guessed) {}

    /**
     * The filled in booking form of one order.
     *
     * @param orderId the order
     * @param orderNumber the number of the order
     * @param courier the courier the form is filled in for
     * @param recipientName the name of the recipient
     * @param recipientPhone the normalized phone number, empty when it is not valid
     * @param recipientAddress the address of the recipient
     * @param itemSummary the summary of the goods
     * @param weightKg the weight of the parcel in kilogram
     * @param codAmount the cash the courier collects, always computed by the server
     * @param codAmountIsServerSet always {@code true}, so the frontend knows it may not be edited
     * @param merchantRef the reference the courier sees, which is the order number
     * @param note the note for the rider
     * @param warnings the things that still need the attention of the staff
     * @param cities the ranked cities
     * @param zones the ranked zones
     * @param areas the ranked areas
     * @param paymentReady whether the payment of the order is settled
     */
    public record BookingPrefillView(
            UUID orderId,
            String orderNumber,
            Courier courier,
            String recipientName,
            String recipientPhone,
            String recipientAddress,
            String itemSummary,
            double weightKg,
            BigDecimal codAmount,
            boolean codAmountIsServerSet,
            String merchantRef,
            String note,
            List<Warning> warnings,
            List<LocationCandidateView> cities,
            List<LocationCandidateView> zones,
            List<LocationCandidateView> areas,
            boolean paymentReady) {}

    /**
     * One line of the order, as the packing slip shows it.
     *
     * @param sku the SKU of the variant
     * @param productName the name of the product
     * @param color the colour of the variant
     * @param size the size of the variant
     * @param quantity how many pieces of it
     */
    public record PackingLineView(
            String sku, String productName, String color, String size, int quantity) {}

    /**
     * The answer of a booking.
     *
     * @param shipmentId the id of the parcel
     * @param shipmentNumber the human readable number of the parcel
     * @param orderId the order the parcel belongs to
     * @param courier the courier that owns the parcel
     * @param consignmentId the identifier of the parcel at the courier
     * @param trackingCode the tracking code of the parcel
     * @param merchantRef the reference Merqo sent
     * @param status the status of the parcel right now
     * @param rawStatus the status exactly as the courier wrote it
     * @param source whether the courier booked it or staff wrote it down
     * @param codAmount the cash the courier collects
     * @param weightKg the weight of the parcel in kilogram
     * @param itemSummary the summary of the goods
     * @param cityName the name of the city
     * @param zoneName the name of the zone
     * @param areaName the name of the area
     * @param bookedAt when the parcel was booked
     */
    public record ShipmentView(
            UUID shipmentId,
            String shipmentNumber,
            UUID orderId,
            Courier courier,
            String consignmentId,
            String trackingCode,
            String merchantRef,
            ShipmentStatus status,
            String rawStatus,
            String source,
            BigDecimal codAmount,
            BigDecimal weightKg,
            String itemSummary,
            String cityName,
            String zoneName,
            String areaName,
            Instant bookedAt) {}

    /**
     * The answer of the check of a booking.
     *
     * @param orderId the order
     * @param courier the courier the parcel was booked with
     * @param merchantRef the reference Merqo sent
     * @param shipment the parcel, or {@code null} when the courier definitely has none
     * @param attemptState the state of the attempt after the check
     * @param resolved whether the check settled the attempt
     * @param message a short explanation of what the check found
     */
    public record BookingCheckView(
            UUID orderId,
            Courier courier,
            String merchantRef,
            ShipmentView shipment,
            String attemptState,
            boolean resolved,
            String message) {}

    /**
     * The answer of a cancel of a parcel.
     *
     * @param shipment the parcel after the cancel
     * @param cancelledInCourierPanel whether staff cancelled the parcel in the courier panel
     * @param message a short explanation
     */
    public record ShipmentCancelView(
            ShipmentView shipment, boolean cancelledInCourierPanel, String message) {}

    /**
     * The answer of a booking attempt that is not finished.
     *
     * @param orderId the order
     * @param courier the courier
     * @param attemptState the state of the attempt
     * @param errorCode the code of the failure, or {@code null}
     * @param message what the staff should do next
     */
    public record BookingProblemView(
            UUID orderId, Courier courier, String attemptState, String errorCode, String message) {}

    /**
     * The order of the booking form, with the lines the packing slip shows.
     *
     * @param shipment the parcel, or {@code null} when the order was not booked yet
     * @param lines the lines of the order
     */
    public record OrderShippingView(ShipmentView shipment, List<PackingLineView> lines) {}

    /**
     * Derived shipping summary attached to the order detail view.
     *
     * @param hasActiveShipment whether the order currently has an active shipment
     * @param activeShipment the active shipment, or {@code null}
     * @param latestShipment the most recent shipment, or {@code null}
     * @param latestAttemptState the state of the latest booking attempt, or {@code null}
     * @param latestAttemptErrorCode the error code of the latest booking attempt, or {@code null}
     * @param latestAttemptErrorMessage the sanitized error message of the latest booking attempt,
     *     or {@code null}
     * @param shipmentCount total shipments booked for the order
     * @param needsReview whether the latest shipment event requires staff review
     * @param returnPending whether the order has a refused parcel awaiting return receipt
     */
    public record OrderShipmentPositionView(
            boolean hasActiveShipment,
            ShipmentView activeShipment,
            ShipmentView latestShipment,
            String latestAttemptState,
            String latestAttemptErrorCode,
            String latestAttemptErrorMessage,
            int shipmentCount,
            boolean needsReview,
            boolean returnPending) {}

    /** One immutable timeline event on a shipment. */
    public record ShipmentEventView(
            UUID id,
            ShipmentStatus status,
            String rawStatus,
            String source,
            UUID actorId,
            String actorUsername,
            Instant occurredAt,
            Instant recordedAt,
            BigDecimal reportedCollected,
            BigDecimal deliveryCharge,
            String reason,
            String note,
            boolean needsReview) {}

    /** Per-line returned quantity submitted when resolving a partial delivery. */
    public record PartialReturnLineInput(UUID orderLineId, int quantity) {}

    /** Staff resolution payload for a {@code PARTIAL_DELIVERED} shipment. */
    public record ResolvePartialRequest(
            BigDecimal collectedAmount, List<PartialReturnLineInput> returnedLines, String note) {}

    /** Result of resolving a partial delivery. */
    public record ResolvePartialView(
            ShipmentView shipment,
            com.merqo.orders.domain.OrderStatus orderStatus,
            BigDecimal recordedCodAmount,
            boolean collectedMismatch,
            int expectedReturnQuantity) {}

    /** Delivered shipment suggested to prefill a courier COD settlement. */
    public record CodSettlementSuggestionView(
            UUID orderId,
            String orderNumber,
            UUID shipmentId,
            String shipmentNumber,
            String consignmentId,
            Courier courier,
            BigDecimal codCollectedAmount,
            BigDecimal codWithCourier,
            Instant deliveredAt) {}

    /** Quantity of one order line received back into inspection on a return to origin. */
    public record ReturnLineReceiptInput(UUID orderLineId, int quantity) {}

    /** Request body for receiving returned parcel units into inspection. */
    public record ReceiveReturnRequest(List<ReturnLineReceiptInput> lines, String note) {}

    /** Request body for closing a return short when units are missing. */
    public record CloseReturnShortRequest(String note) {}

    /** Return progress for one order line of a shipment. */
    public record ReturnLineProgressView(
            UUID orderLineId,
            UUID variantId,
            String sku,
            String productName,
            int expectedQuantity,
            int receivedQuantity,
            int remainingQuantity) {}

    /** Overall return-to-origin progress for a shipment. */
    public record ShipmentReturnProgressView(
            UUID shipmentId,
            boolean closedShort,
            String closureNote,
            boolean complete,
            int totalExpected,
            int totalReceived,
            int totalRemaining,
            List<ReturnLineProgressView> lines) {}

    /** One immutable return receipt entry shown on shipment detail. */
    public record ShipmentReturnReceiptView(
            UUID id,
            UUID orderLineId,
            String sku,
            String productName,
            int quantity,
            UUID receivedBy,
            String receivedByUsername,
            Instant receivedAt,
            String note) {}

    /** Summary row for the shipments queue table. */
    public record ShipmentListItemView(
            UUID shipmentId,
            String shipmentNumber,
            UUID orderId,
            String orderNumber,
            com.merqo.orders.domain.OrderStatus orderStatus,
            Courier courier,
            String consignmentId,
            String trackingCode,
            String recipientName,
            String recipientPhone,
            ShipmentStatus status,
            String rawStatus,
            String source,
            BigDecimal codAmount,
            Instant bookedAt,
            Instant latestEventAt,
            boolean stale,
            boolean needsReview,
            boolean collectedMismatch,
            boolean returnPending,
            int outstandingReturnQuantity) {}

    /** Full shipment detail view including event timeline, return progress, and packing lines. */
    public record ShipmentDetailView(
            ShipmentView shipment,
            String orderNumber,
            com.merqo.orders.domain.OrderStatus orderStatus,
            UUID fulfillmentLocationId,
            String fulfillmentLocationCode,
            String fulfillmentLocationName,
            String customerName,
            String recipientName,
            String recipientPhone,
            String recipientAddress,
            String note,
            boolean stale,
            boolean needsReview,
            boolean collectedMismatch,
            boolean supportsCancel,
            Instant latestEventAt,
            List<ShipmentEventView> events,
            ShipmentReturnProgressView returnProgress,
            List<ShipmentReturnReceiptView> returnReceipts,
            List<PackingLineView> packingLines) {}

    /** Queue counts across the shipping workflow. */
    public record ShippingSummaryView(
            long confirmedOrders,
            long readyToShipOrders,
            long activeShipments,
            long inTransitShipments,
            long deliveredShipments,
            long returnsAwaitingReceipt,
            long exceptionsCount,
            long staleCount) {}

    /** One actionable exception item in the shipping exceptions queue. */
    public record ShippingExceptionItemView(
            String type,
            UUID orderId,
            String orderNumber,
            UUID shipmentId,
            String shipmentNumber,
            Courier courier,
            String consignmentId,
            ShipmentStatus shipmentStatus,
            String rawStatus,
            String errorCode,
            String errorMessage,
            Instant occurredAt,
            int outstandingReturnQuantity) {}

    /** Categorized shipping exceptions response. */
    public record ShippingExceptionsView(
            long totalCount,
            List<ShippingExceptionItemView> failedOrUnknownBookings,
            List<ShippingExceptionItemView> staleShipments,
            List<ShippingExceptionItemView> needsReviewShipments,
            List<ShippingExceptionItemView> collectedMismatchShipments,
            List<ShippingExceptionItemView> unknownStatusShipments,
            List<ShippingExceptionItemView> awaitingReturnReceipts,
            List<ShippingExceptionItemView> items) {}
}
