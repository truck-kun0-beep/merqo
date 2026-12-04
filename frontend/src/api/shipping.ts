import { apiRequest, toQueryString } from './client'
import type { PageResponse } from './models'
import type { OrderStatus } from './orders'

export type CourierPartner = 'PATHAO' | 'STEADFAST'

export type ShipmentStatus =
  | 'BOOKED'
  | 'PICKUP_PENDING'
  | 'PICKED_UP'
  | 'IN_TRANSIT'
  | 'OUT_FOR_DELIVERY'
  | 'ON_HOLD'
  | 'DELIVERED'
  | 'PARTIAL_DELIVERED'
  | 'DELIVERY_FAILED'
  | 'RETURNING'
  | 'RETURNED_TO_SENDER'
  | 'CANCELLED'
  | 'UNKNOWN'

export type LocationKind = 'CITY' | 'ZONE' | 'AREA'

export type ShipmentQueueGroup = 'IN_TRANSIT' | 'DELIVERED' | 'RETURNS' | 'EXCEPTIONS'

export interface CourierView {
  courier: CourierPartner
  displayName: string
  needsLocationIds: boolean
  supportsCancel: boolean
  mode: string
  configured: boolean
}

export interface CredentialCheckView {
  courier: CourierPartner
  configured: boolean
  reachable: boolean
  message: string
}

export interface LocationOptionView {
  externalId: string
  parentExternalId: string | null
  kind: LocationKind
  name: string
}

export interface LocationCandidateView {
  kind: LocationKind
  externalId: string
  name: string
  parentExternalId: string | null
  score: number
  selected: boolean
  guessed: boolean
}

export type BookingWarningCode =
  | 'INVALID_PHONE'
  | 'HIGH_RISK'
  | 'PAYMENT_NOT_READY'
  | 'UNMATCHED_LOCATION'
  | string

export interface BookingPrefillView {
  orderId: string
  orderNumber: string
  courier: CourierPartner
  recipientName: string
  recipientPhone: string
  recipientAddress: string
  itemSummary: string
  weightKg: number
  codAmount: string
  codAmountIsServerSet: boolean
  merchantRef: string
  note: string | null
  warnings: BookingWarningCode[]
  cities: LocationCandidateView[]
  zones: LocationCandidateView[]
  areas: LocationCandidateView[]
  paymentReady: boolean
}

export interface PackingLineView {
  sku: string
  productName: string
  color: string | null
  size: string | null
  quantity: number
}

export interface ShipmentView {
  shipmentId: string
  shipmentNumber: string
  orderId: string
  courier: CourierPartner
  consignmentId: string
  trackingCode: string | null
  merchantRef: string | null
  status: ShipmentStatus
  rawStatus: string | null
  source: string
  codAmount: string
  weightKg: string
  itemSummary: string | null
  cityName: string | null
  zoneName: string | null
  areaName: string | null
  bookedAt: string
}

export interface BookingCheckView {
  orderId: string
  courier: CourierPartner
  merchantRef: string
  shipment: ShipmentView | null
  attemptState: string
  resolved: boolean
  message: string
}

export interface ShipmentCancelView {
  shipment: ShipmentView
  cancelledInCourierPanel: boolean
  message: string
}

export interface OrderShipmentPositionView {
  hasActiveShipment: boolean
  activeShipment: ShipmentView | null
  latestShipment: ShipmentView | null
  latestAttemptState: string | null
  latestAttemptErrorCode: string | null
  latestAttemptErrorMessage: string | null
  shipmentCount: number
  needsReview: boolean
  returnPending: boolean
}

export interface ShipmentEventView {
  id: string
  status: ShipmentStatus
  rawStatus: string | null
  source: string
  actorId: string | null
  actorUsername: string | null
  occurredAt: string | null
  recordedAt: string
  reportedCollected: string | null
  deliveryCharge: string | null
  reason: string | null
  note: string | null
  needsReview: boolean
}

export interface PartialReturnLineInput {
  orderLineId: string
  quantity: number
}

export interface ResolvePartialView {
  shipment: ShipmentView
  orderStatus: OrderStatus
  recordedCodAmount: string
  collectedMismatch: boolean
  expectedReturnQuantity: number
}

export interface CodSettlementSuggestionView {
  orderId: string
  orderNumber: string
  shipmentId: string
  shipmentNumber: string
  consignmentId: string
  courier: CourierPartner
  codCollectedAmount: string
  codWithCourier: string
  deliveredAt: string | null
}

export interface ReturnLineReceiptInput {
  orderLineId: string
  quantity: number
}

export interface ReturnLineProgressView {
  orderLineId: string
  variantId: string
  sku: string
  productName: string
  expectedQuantity: number
  receivedQuantity: number
  remainingQuantity: number
}

export interface ShipmentReturnProgressView {
  shipmentId: string
  closedShort: boolean
  closureNote: string | null
  complete: boolean
  totalExpected: number
  totalReceived: number
  totalRemaining: number
  lines: ReturnLineProgressView[]
}

export interface ShipmentReturnReceiptView {
  id: string
  orderLineId: string
  sku: string
  productName: string
  quantity: number
  receivedBy: string | null
  receivedByUsername: string | null
  receivedAt: string
  note: string | null
}

export interface ShipmentListItemView {
  shipmentId: string
  shipmentNumber: string
  orderId: string
  orderNumber: string
  orderStatus: OrderStatus
  courier: CourierPartner
  consignmentId: string
  trackingCode: string | null
  recipientName: string
  recipientPhone: string
  status: ShipmentStatus
  rawStatus: string | null
  source: string
  codAmount: string
  bookedAt: string
  latestEventAt: string
  stale: boolean
  needsReview: boolean
  collectedMismatch: boolean
  returnPending: boolean
  outstandingReturnQuantity: number
}

export interface ShipmentDetailView {
  shipment: ShipmentView
  orderNumber: string
  orderStatus: OrderStatus
  fulfillmentLocationId?: string
  fulfillmentLocationCode?: string | null
  fulfillmentLocationName?: string | null
  customerName: string
  recipientName: string
  recipientPhone: string
  recipientAddress: string
  note: string | null
  stale: boolean
  needsReview: boolean
  collectedMismatch: boolean
  supportsCancel: boolean
  latestEventAt: string
  events: ShipmentEventView[]
  returnProgress: ShipmentReturnProgressView
  returnReceipts: ShipmentReturnReceiptView[]
  packingLines: PackingLineView[]
}

export interface ShippingSummaryView {
  confirmedOrders: number
  readyToShipOrders: number
  activeShipments: number
  inTransitShipments: number
  deliveredShipments: number
  returnsAwaitingReceipt: number
  exceptionsCount: number
  staleCount: number
}

export interface ShippingExceptionItemView {
  type: string
  orderId: string
  orderNumber: string
  shipmentId: string | null
  shipmentNumber: string | null
  courier: CourierPartner
  consignmentId: string | null
  shipmentStatus: ShipmentStatus | null
  rawStatus: string | null
  errorCode: string | null
  errorMessage: string | null
  occurredAt: string
  outstandingReturnQuantity: number
}

export interface ShippingExceptionsView {
  totalCount: number
  failedOrUnknownBookings: ShippingExceptionItemView[]
  staleShipments: ShippingExceptionItemView[]
  needsReviewShipments: ShippingExceptionItemView[]
  collectedMismatchShipments: ShippingExceptionItemView[]
  unknownStatusShipments: ShippingExceptionItemView[]
  awaitingReturnReceipts: ShippingExceptionItemView[]
  items: ShippingExceptionItemView[]
}

export interface SimulateCourierStatusResponse {
  consignmentId: string
  courier: CourierPartner
  rawStatus: string
  mappedStatus: ShipmentStatus
  collectedAmount: string | null
  deliveryCharge: string | null
  updatedAt: string
}

export function fetchCouriers(): Promise<CourierView[]> {
  return apiRequest<CourierView[]>('/shipping/couriers')
}

export function checkCourierCredentials(courier: CourierPartner): Promise<CredentialCheckView> {
  return apiRequest<CredentialCheckView>(`/shipping/couriers/${courier}/credentials`)
}

export function fetchCourierCities(courier: CourierPartner): Promise<LocationOptionView[]> {
  return apiRequest<LocationOptionView[]>(`/shipping/couriers/${courier}/cities`)
}

export function fetchCourierZones(
  courier: CourierPartner,
  cityId: string,
): Promise<LocationOptionView[]> {
  return apiRequest<LocationOptionView[]>(
    `/shipping/couriers/${courier}/zones${toQueryString({ cityId })}`,
  )
}

export function fetchCourierAreas(
  courier: CourierPartner,
  zoneId: string,
): Promise<LocationOptionView[]> {
  return apiRequest<LocationOptionView[]>(
    `/shipping/couriers/${courier}/areas${toQueryString({ zoneId })}`,
  )
}

export function refreshCourierLocations(
  courier: CourierPartner,
): Promise<{ courier: string; written: number }> {
  return apiRequest<{ courier: string; written: number }>(
    `/shipping/couriers/${courier}/locations/refresh`,
    { method: 'POST' },
  )
}

export function fetchShippingSummary(): Promise<ShippingSummaryView> {
  return apiRequest<ShippingSummaryView>('/shipping/summary')
}

export function fetchShippingExceptions(): Promise<ShippingExceptionsView> {
  return apiRequest<ShippingExceptionsView>('/shipping/exceptions')
}

export function markOrderReady(orderId: string): Promise<OrderStatus> {
  return apiRequest<OrderStatus>(`/orders/${orderId}/ready`, { method: 'POST' })
}

export function unmarkOrderReady(orderId: string): Promise<OrderStatus> {
  return apiRequest<OrderStatus>(`/orders/${orderId}/unready`, { method: 'POST' })
}

export function fetchBookingPrefill(
  orderId: string,
  courier: CourierPartner,
): Promise<BookingPrefillView> {
  return apiRequest<BookingPrefillView>(
    `/orders/${orderId}/shipping/prefill${toQueryString({ courier })}`,
  )
}

export function bookOrderShipment(
  orderId: string,
  body: {
    courier: CourierPartner
    recipientName?: string
    recipientPhone?: string
    recipientAddress?: string
    cityId?: string | null
    zoneId?: string | null
    areaId?: string | null
    itemSummary?: string
    weightKg?: string | number
    note?: string | null
    idempotencyKey: string
  },
): Promise<ShipmentView> {
  return apiRequest<ShipmentView>(`/orders/${orderId}/shipments`, {
    method: 'POST',
    body: JSON.stringify(body),
  })
}

export function checkOrderBooking(orderId: string): Promise<BookingCheckView> {
  return apiRequest<BookingCheckView>(`/orders/${orderId}/shipments/check-booking`, {
    method: 'POST',
  })
}

export function recordManualShipment(
  orderId: string,
  body: {
    courier: CourierPartner
    consignmentId: string
    trackingCode?: string | null
    deliveryCharge?: string | null
    note?: string | null
  },
): Promise<ShipmentView> {
  return apiRequest<ShipmentView>(`/orders/${orderId}/shipments/manual`, {
    method: 'POST',
    body: JSON.stringify(body),
  })
}

export function fetchOrderShipments(orderId: string): Promise<ShipmentView[]> {
  return apiRequest<ShipmentView[]>(`/orders/${orderId}/shipments`)
}

export interface ShipmentsFilter {
  courier?: CourierPartner | ''
  group?: ShipmentQueueGroup | ''
  orderNumber?: string
  consignmentId?: string
  phone?: string
  staleOnly?: boolean
  fromDate?: string
  toDate?: string
  page?: number
  size?: number
}

export function fetchShipments(
  filters: ShipmentsFilter = {},
): Promise<PageResponse<ShipmentListItemView>> {
  return apiRequest<PageResponse<ShipmentListItemView>>(
    `/shipments${toQueryString({
      courier: filters.courier || undefined,
      group: filters.group || undefined,
      orderNumber: filters.orderNumber?.trim() || undefined,
      consignmentId: filters.consignmentId?.trim() || undefined,
      phone: filters.phone?.trim() || undefined,
      staleOnly: filters.staleOnly ? 'true' : undefined,
      fromDate: filters.fromDate || undefined,
      toDate: filters.toDate || undefined,
      page: filters.page ?? 0,
      size: filters.size ?? 20,
    })}`,
  )
}

export function fetchShipmentDetail(shipmentId: string): Promise<ShipmentDetailView> {
  return apiRequest<ShipmentDetailView>(`/shipments/${shipmentId}`)
}

export function cancelShipment(
  shipmentId: string,
  body: { cancelledInCourierPanel: boolean; note?: string | null },
): Promise<ShipmentCancelView> {
  return apiRequest<ShipmentCancelView>(`/shipments/${shipmentId}/cancel`, {
    method: 'POST',
    body: JSON.stringify(body),
  })
}

export function refreshShipment(shipmentId: string): Promise<ShipmentView> {
  return apiRequest<ShipmentView>(`/shipments/${shipmentId}/refresh`, { method: 'POST' })
}

export function overrideShipmentStatus(
  shipmentId: string,
  body: {
    status: ShipmentStatus
    reason: string
    collectedAmount?: string | null
    deliveryCharge?: string | null
    note?: string | null
  },
): Promise<ShipmentView> {
  return apiRequest<ShipmentView>(`/shipments/${shipmentId}/status`, {
    method: 'POST',
    body: JSON.stringify(body),
  })
}

export function resolvePartialDelivery(
  shipmentId: string,
  body: {
    collectedAmount: string
    returnedLines: PartialReturnLineInput[]
    note?: string | null
  },
): Promise<ResolvePartialView> {
  return apiRequest<ResolvePartialView>(`/shipments/${shipmentId}/resolve-partial`, {
    method: 'POST',
    body: JSON.stringify(body),
  })
}

export function receiveShipmentReturn(
  shipmentId: string,
  body: { lines: ReturnLineReceiptInput[]; note?: string | null },
): Promise<ShipmentReturnProgressView> {
  return apiRequest<ShipmentReturnProgressView>(`/shipments/${shipmentId}/receive-return`, {
    method: 'POST',
    body: JSON.stringify(body),
  })
}

export function closeShipmentReturnShort(
  shipmentId: string,
  body: { note: string },
): Promise<ShipmentReturnProgressView> {
  return apiRequest<ShipmentReturnProgressView>(`/shipments/${shipmentId}/close-return-short`, {
    method: 'POST',
    body: JSON.stringify(body),
  })
}

export function fetchCodSettlementSuggestions(
  courier: CourierPartner,
): Promise<CodSettlementSuggestionView[]> {
  return apiRequest<CodSettlementSuggestionView[]>(
    `/cod/settlements/suggest${toQueryString({ courier })}`,
  )
}

export function simulateDemoCourierStatus(body: {
  consignmentId: string
  rawStatus?: string
  collectedAmount?: string | null
  deliveryCharge?: string | null
  advanceNext?: boolean
}): Promise<SimulateCourierStatusResponse> {
  return apiRequest<SimulateCourierStatusResponse>('/demo/simulate-courier-status', {
    method: 'POST',
    body: JSON.stringify(body),
  })
}
