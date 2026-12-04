import { apiRequest, toQueryString } from './client'
import type { PageResponse } from './models'

export type PurchaseOrderStatus =
  | 'DRAFT'
  | 'APPROVED'
  | 'SENT'
  | 'PARTIALLY_RECEIVED'
  | 'RECEIVED'
  | 'CLOSED_SHORT'
  | 'CANCELLED'

export type SentVia = 'WHATSAPP' | 'CALL' | 'OTHER'
export type SupplierPaymentMethod = 'CASH' | 'BANK' | 'BKASH' | 'NAGAD' | 'OTHER'
export type LedgerEntryType =
  | 'PURCHASE'
  | 'PAYMENT'
  | 'ADJUSTMENT_DEBIT'
  | 'ADJUSTMENT_CREDIT'
  | 'OPENING_PAYABLE'
  | 'OPENING_ADVANCE'

export interface SupplierCategoryRef {
  id: string
  name: string
}

export interface SupplierSummary {
  id: string
  name: string
  businessName: string | null
  contactName: string | null
  phone: string | null
  whatsappNumber: string | null
  email: string | null
  address: string | null
  notes: string | null
  paymentTermsDays: number | null
  isActive: boolean
  callUrl: string | null
  whatsappUrl: string | null
  hasWhatsapp: boolean
  categories: SupplierCategoryRef[]
  productCount?: number
  balance?: number
  payable?: number
  advance?: number
  createdAt: string
  updatedAt: string
}

export interface SaveSupplierRequest {
  name: string
  businessName?: string | null
  contactName?: string | null
  phone?: string | null
  whatsappNumber?: string | null
  email?: string | null
  address?: string | null
  notes?: string | null
  paymentTermsDays?: number | null
  categoryIds?: string[]
}

export interface SupplierProductLink {
  id: string
  supplierId: string
  variantId: string
  productId?: string
  productCode?: string
  productName?: string
  variantSku?: string
  color?: string | null
  size?: string | null
  otherAttribute?: string | null
  variantLabel?: string
  variantActive?: boolean
  supplierSku: string | null
  agreedUnitCost?: number | null
  leadTimeDays: number | null
  isPreferred: boolean
  updatedAt: string
}

export interface UpsertSupplierProductRequest {
  supplierSku?: string | null
  agreedUnitCost?: number | null
  leadTimeDays?: number | null
  preferred?: boolean
}

export interface SupplierSearchComparison {
  supplierId: string
  supplierName: string
  isActive: boolean
  phone: string | null
  callUrl: string | null
  whatsappUrl: string | null
  hasWhatsapp: boolean
  isLinked: boolean
  isPreferred: boolean
  supplierSku: string | null
  leadTimeDays: number | null
  lastPurchaseDate: string | null
  lastPurchasedAt: string | null
  lastQuantity: number
  totalQuantity: number
  purchaseCount: number
  statusLabel: string | null
  lastUnitCost?: number | null
  minUnitCost?: number | null
  maxUnitCost?: number | null
  weightedAverageCost?: number | null
  agreedUnitCost?: number | null
  lastPriceChangePercent?: number | null
  priceRiseFlag?: boolean
}

export interface SupplierSearchVariantResult {
  variantId: string
  productId: string
  productCode: string | null
  productName: string | null
  sku: string
  variantActive: boolean
  variantLabel: string
  suppliers: SupplierSearchComparison[]
}

export interface ProductSupplierSearchResponse {
  query: string
  variants: SupplierSearchVariantResult[]
}

export interface PurchaseHistoryRow {
  id: string
  receiptId: string
  receiptNumber: string
  purchaseOrderId: string
  poNumber: string | null
  supplierId: string
  supplierName: string | null
  variantId?: string
  productName?: string | null
  sku?: string | null
  variantLabel?: string | null
  purchaseDate: string
  receivedAt: string
  quantity: number
  unitCost?: number
  lineTotal?: number
  changePercent?: number | null
  priceRiseFlag?: boolean
}

export interface PurchaseHistoryStatsDto {
  lastUnitCost: number | null
  lastPurchaseDate: string | null
  lastSupplierId: string | null
  lastSupplierName: string | null
  minUnitCost: number | null
  maxUnitCost: number | null
  weightedAverageCost: number | null
  totalQuantity: number
  purchaseCount: number
}

export interface PurchaseTrendPoint {
  date: string
  receivedAt: string
  unitCost: number
  quantity: number
  supplierId: string
  supplierName: string | null
  receiptNumber: string
}

export interface PurchaseHistoryResponse {
  items: PurchaseHistoryRow[]
  page: number
  size: number
  totalItems: number
  totalPages: number
  hasNext: boolean
  stats?: PurchaseHistoryStatsDto
  trend?: PurchaseTrendPoint[]
  variantId?: string
  productId?: string
  productCode?: string | null
  productName?: string | null
  sku?: string
  variantLabel?: string
  supplierId?: string
  supplierName?: string
}

export interface SupplierLedgerEntryDto {
  id: string
  entryNumber: string
  supplierId: string
  entryType: LedgerEntryType
  direction: 'DEBIT' | 'CREDIT'
  amount: number
  signedAmount: number
  runningBalance: number
  entryDate: string
  purchaseOrderId: string | null
  poNumber: string | null
  goodsReceiptId: string | null
  receiptNumber: string | null
  method: SupplierPaymentMethod | null
  reference: string | null
  note: string | null
  createdBy: string
  createdByUsername: string | null
  createdAt: string
}

export interface SupplierLedgerResponse {
  supplierId: string
  supplierName: string
  paymentTermsDays: number | null
  currentBalance: number
  payable: number
  advance: number
  entries: SupplierLedgerEntryDto[]
}

export interface SupplierPayableRow {
  supplierId: string
  supplierName: string
  isActive: boolean
  paymentTermsDays: number | null
  payable: number
  advance: number
  netBalance: number
  oldestUnpaidBillDate: string | null
  overdue: number
  notDue: number
  overdue1To30: number
  overdue31To60: number
  overdue61Plus: number
}

export interface SupplierPayablesResponse {
  asOfDate: string
  totals: {
    payable: number
    advance: number
    netBalance: number
    overdue: number
    notDue: number
    overdue1To30: number
    overdue31To60: number
    overdue61Plus: number
    supplierCount: number
    overdueSupplierCount: number
  }
  suppliers: SupplierPayableRow[]
}

export interface PurchaseOrderLineDto {
  id: string
  variantId: string
  productName: string
  sku: string
  barcode: string | null
  color: string | null
  size: string | null
  variantLabel: string
  quantityOrdered: number
  quantityReceived: number
  quantityOutstanding: number
  unitCost?: number
  lineTotal?: number
}

export interface PurchaseOrderStatusHistoryDto {
  id: string
  fromStatus: PurchaseOrderStatus | null
  toStatus: PurchaseOrderStatus
  changedBy: string
  changedByUsername: string | null
  reason: string | null
  note: string | null
  createdAt: string
}

export interface PurchaseOrderDto {
  id: string
  poNumber: string
  supplierId: string
  supplierName: string | null
  destinationLocationId: string
  destinationLocationCode: string | null
  destinationLocationName: string | null
  status: PurchaseOrderStatus
  isEditable: boolean
  isReceivable: boolean
  isCancellable: boolean
  isTerminal: boolean
  note: string | null
  expectedDate: string | null
  source: 'MANUAL' | 'QUICK' | 'SUGGESTION'
  createdBy: string
  createdByUsername: string | null
  createdAt: string
  updatedAt: string
  approvedBy: string | null
  approvedByUsername: string | null
  approvedAt: string | null
  sentAt: string | null
  sentVia: SentVia | null
  closedAt: string | null
  closedNote: string | null
  lineCount: number
  totalOrderedQuantity: number
  totalReceivedQuantity: number
  totalAmount?: number
  lines?: PurchaseOrderLineDto[]
  statusHistory?: PurchaseOrderStatusHistoryDto[]
  warnings?: string[]
}

export interface GoodsReceiptLineDto {
  id: string
  purchaseOrderLineId: string
  variantId: string
  productName: string
  sku: string
  barcode: string | null
  color: string | null
  size: string | null
  variantLabel: string
  quantity: number
  priceChangedNote: string | null
  overReceiptNote: string | null
  unitCost?: number
  poUnitCost?: number
  lineTotal?: number
}

export interface GoodsReceiptDto {
  id: string
  receiptNumber: string
  purchaseOrderId: string
  poNumber: string | null
  poStatus: PurchaseOrderStatus | null
  supplierId: string
  supplierName: string | null
  locationId: string
  locationCode: string | null
  locationName: string | null
  challanNumber: string | null
  note: string | null
  receivedBy: string
  receivedByUsername: string | null
  receivedAt: string
  lineCount: number
  totalQuantity: number
  totalValue?: number
  lines?: GoodsReceiptLineDto[]
}

export interface PurchaseOrderMessageDto {
  text: string
  whatsappUrl: string | null
  callUrl: string | null
  hasWhatsapp: boolean
  truncated: boolean
}

export interface RestockSuggestionItem {
  variantId: string
  productId: string
  productCode: string | null
  productName: string | null
  sku: string
  variantLabel: string
  available: number
  onOrder: number
  reorderPoint: number
  targetStock: number
  suggestedQuantity: number
  suggestedSupplierId: string | null
  suggestedSupplierName: string | null
  hasSupplier: boolean
  lastUnitCost?: number | null
}

export interface RestockSuggestionGroup {
  supplierId: string
  supplierName: string | null
  items: RestockSuggestionItem[]
}

export interface RestockSuggestionsResponse {
  locationId: string
  locationCode: string
  locationName: string
  defaultReorderPoint: number
  totalItems: number
  groups: RestockSuggestionGroup[]
  unassignedItems: RestockSuggestionItem[]
}

export interface ProcurementSummaryDto {
  drafts?: number
  openOrders?: number
  receivableAtMyLocations?: number
  suppliersOverdue?: number
}

export function fetchSuppliers(
  filters: { q?: string; categoryId?: string; active?: boolean } = {},
): Promise<SupplierSummary[]> {
  return apiRequest<SupplierSummary[]>(`/suppliers${toQueryString(filters)}`)
}

export function fetchSupplier(id: string): Promise<SupplierSummary> {
  return apiRequest<SupplierSummary>(`/suppliers/${id}`)
}

export function createSupplier(request: SaveSupplierRequest): Promise<SupplierSummary> {
  return apiRequest<SupplierSummary>('/suppliers', {
    method: 'POST',
    body: JSON.stringify(request),
  })
}

export function updateSupplier(
  id: string,
  request: SaveSupplierRequest,
): Promise<SupplierSummary> {
  return apiRequest<SupplierSummary>(`/suppliers/${id}`, {
    method: 'PUT',
    body: JSON.stringify(request),
  })
}

export function activateSupplier(id: string): Promise<SupplierSummary> {
  return apiRequest<SupplierSummary>(`/suppliers/${id}/activate`, { method: 'POST' })
}

export function deactivateSupplier(id: string): Promise<SupplierSummary> {
  return apiRequest<SupplierSummary>(`/suppliers/${id}/deactivate`, { method: 'POST' })
}

export function replaceSupplierCategories(
  id: string,
  categoryIds: string[],
): Promise<SupplierCategoryRef[]> {
  return apiRequest<SupplierCategoryRef[]>(`/suppliers/${id}/categories`, {
    method: 'PUT',
    body: JSON.stringify({ categoryIds }),
  })
}

export interface OrderableVariantDto {
  id: string
  productId: string
  productCode: string | null
  productName: string | null
  sku: string
  color: string | null
  size: string | null
  otherAttribute: string | null
  primaryBarcode: string | null
  sellingPrice: number | string
  isActive: boolean
  suppliedBySupplier: boolean
  isLinked: boolean
  isPreferred: boolean
  costPrice?: number | string | null
  agreedUnitCost?: number | string | null
  lastUnitCost?: number | string | null
}

export interface QuickPurchaseResponseDto {
  id: string
  poNumber: string
  status: PurchaseOrderStatus
  receiptId?: string
  receiptNumber?: string
  totalValue?: number
  purchaseOrder: PurchaseOrderDto
  receipt: GoodsReceiptDto
}

export function fetchSupplierProducts(id: string): Promise<SupplierProductLink[]> {
  return apiRequest<SupplierProductLink[]>(`/suppliers/${id}/products`)
}

export function fetchSupplierOrderableVariants(
  id: string,
  filters: { q?: string; includeAll?: boolean; page?: number; size?: number } = {},
): Promise<PageResponse<OrderableVariantDto>> {
  return apiRequest<PageResponse<OrderableVariantDto>>(
    `/suppliers/${id}/orderable-variants${toQueryString(filters)}`,
  )
}

export function upsertSupplierProduct(
  supplierId: string,
  variantId: string,
  request: UpsertSupplierProductRequest,
): Promise<SupplierProductLink> {
  return apiRequest<SupplierProductLink>(`/suppliers/${supplierId}/products/${variantId}`, {
    method: 'PUT',
    body: JSON.stringify(request),
  })
}

export function removeSupplierProduct(supplierId: string, variantId: string): Promise<void> {
  return apiRequest<void>(`/suppliers/${supplierId}/products/${variantId}`, {
    method: 'DELETE',
  })
}

export function searchSuppliersByProduct(q: string): Promise<ProductSupplierSearchResponse> {
  return apiRequest<ProductSupplierSearchResponse>(
    `/suppliers/search-by-product${toQueryString({ q })}`,
  )
}

export function fetchVariantPurchaseHistory(
  variantId: string,
  filters: {
    supplierId?: string
    fromDate?: string
    toDate?: string
    page?: number
    size?: number
  } = {},
): Promise<PurchaseHistoryResponse> {
  return apiRequest<PurchaseHistoryResponse>(
    `/catalog/variants/${variantId}/purchase-history${toQueryString(filters)}`,
  )
}

export function fetchSupplierPurchaseHistory(
  supplierId: string,
  filters: {
    q?: string
    fromDate?: string
    toDate?: string
    page?: number
    size?: number
  } = {},
): Promise<PurchaseHistoryResponse> {
  return apiRequest<PurchaseHistoryResponse>(
    `/suppliers/${supplierId}/purchase-history${toQueryString(filters)}`,
  )
}

export function fetchSupplierLedger(supplierId: string): Promise<SupplierLedgerResponse> {
  return apiRequest<SupplierLedgerResponse>(`/suppliers/${supplierId}/ledger`)
}

export function recordSupplierPayment(
  supplierId: string,
  request: {
    method: SupplierPaymentMethod
    amount: number
    reference?: string | null
    note?: string | null
    purchaseOrderId?: string | null
  },
  idempotencyKey: string,
): Promise<SupplierLedgerEntryDto> {
  return apiRequest<SupplierLedgerEntryDto>(`/suppliers/${supplierId}/payments`, {
    method: 'POST',
    headers: { 'Idempotency-Key': idempotencyKey },
    body: JSON.stringify(request),
  })
}

export function recordSupplierAdjustment(
  supplierId: string,
  request: { direction: 'DEBIT' | 'CREDIT'; amount: number; note: string },
  idempotencyKey: string,
): Promise<SupplierLedgerEntryDto> {
  return apiRequest<SupplierLedgerEntryDto>(`/suppliers/${supplierId}/adjustments`, {
    method: 'POST',
    headers: { 'Idempotency-Key': idempotencyKey },
    body: JSON.stringify(request),
  })
}

export function recordSupplierOpeningBalance(
  supplierId: string,
  request: { type: 'OPENING_PAYABLE' | 'OPENING_ADVANCE'; amount: number; note: string },
): Promise<SupplierLedgerEntryDto> {
  return apiRequest<SupplierLedgerEntryDto>(`/suppliers/${supplierId}/opening-balance`, {
    method: 'POST',
    body: JSON.stringify(request),
  })
}

export function fetchSupplierPayables(
  filters: { overdueOnly?: boolean; q?: string } = {},
): Promise<SupplierPayablesResponse> {
  return apiRequest<SupplierPayablesResponse>(`/suppliers/payables${toQueryString(filters)}`)
}

export function fetchPurchaseOrders(
  filters: {
    status?: PurchaseOrderStatus
    supplierId?: string
    destinationLocationId?: string
    q?: string
    fromDate?: string
    toDate?: string
  } = {},
): Promise<PurchaseOrderDto[]> {
  return apiRequest<PurchaseOrderDto[]>(`/purchase-orders${toQueryString(filters)}`)
}

export function fetchPurchaseOrder(id: string): Promise<PurchaseOrderDto> {
  return apiRequest<PurchaseOrderDto>(`/purchase-orders/${id}`)
}

export function createPurchaseOrder(request: {
  supplierId: string
  destinationLocationId: string
  expectedDate?: string | null
  note?: string | null
  source?: 'MANUAL' | 'QUICK' | 'SUGGESTION'
  lines: { variantId: string; quantity: number; unitCost?: number | null }[]
}): Promise<PurchaseOrderDto> {
  return apiRequest<PurchaseOrderDto>('/purchase-orders', {
    method: 'POST',
    body: JSON.stringify(request),
  })
}

export function updatePurchaseOrder(
  id: string,
  request: {
    supplierId: string
    destinationLocationId: string
    expectedDate?: string | null
    note?: string | null
    lines: { variantId: string; quantity: number; unitCost?: number | null }[]
  },
): Promise<PurchaseOrderDto> {
  return apiRequest<PurchaseOrderDto>(`/purchase-orders/${id}`, {
    method: 'PUT',
    body: JSON.stringify(request),
  })
}

export function approvePurchaseOrder(id: string): Promise<PurchaseOrderDto> {
  return apiRequest<PurchaseOrderDto>(`/purchase-orders/${id}/approve`, { method: 'POST' })
}

export function markPurchaseOrderSent(
  id: string,
  request: { via: SentVia; note?: string | null },
): Promise<PurchaseOrderDto> {
  return apiRequest<PurchaseOrderDto>(`/purchase-orders/${id}/mark-sent`, {
    method: 'POST',
    body: JSON.stringify(request),
  })
}

export function cancelPurchaseOrder(
  id: string,
  request: { reason: string; note?: string | null },
): Promise<PurchaseOrderDto> {
  return apiRequest<PurchaseOrderDto>(`/purchase-orders/${id}/cancel`, {
    method: 'POST',
    body: JSON.stringify(request),
  })
}

export function closeShortPurchaseOrder(
  id: string,
  request: { note: string },
): Promise<PurchaseOrderDto> {
  return apiRequest<PurchaseOrderDto>(`/purchase-orders/${id}/close-short`, {
    method: 'POST',
    body: JSON.stringify(request),
  })
}

export function fetchPurchaseOrderMessage(
  id: string,
  includePrices: boolean,
): Promise<PurchaseOrderMessageDto> {
  return apiRequest<PurchaseOrderMessageDto>(
    `/purchase-orders/${id}/message${toQueryString({ includePrices })}`,
  )
}

export function fetchPurchaseOrderReceipts(id: string): Promise<GoodsReceiptDto[]> {
  return apiRequest<GoodsReceiptDto[]>(`/purchase-orders/${id}/receipts`)
}

export function receivePurchaseOrder(
  id: string,
  request: {
    challanNumber?: string | null
    note?: string | null
    lines: { poLineId: string; quantity: number; unitCost?: number | null; note?: string | null }[]
  },
  idempotencyKey: string,
): Promise<GoodsReceiptDto> {
  return apiRequest<GoodsReceiptDto>(`/purchase-orders/${id}/receipts`, {
    method: 'POST',
    headers: { 'Idempotency-Key': idempotencyKey },
    body: JSON.stringify(request),
  })
}

export function quickPurchase(
  request: {
    supplierId: string
    destinationLocationId: string
    expectedDate?: string | null
    challanNumber?: string | null
    note?: string | null
    lines: { variantId: string; quantity: number; unitCost?: number | null }[]
  },
  idempotencyKey: string,
): Promise<QuickPurchaseResponseDto> {
  return apiRequest<QuickPurchaseResponseDto>(
    '/purchase-orders/quick',
    {
      method: 'POST',
      headers: { 'Idempotency-Key': idempotencyKey },
      body: JSON.stringify(request),
    },
  )
}

export function fetchRestockSuggestions(locationId: string): Promise<RestockSuggestionsResponse> {
  return apiRequest<RestockSuggestionsResponse>(
    `/procurement/restock-suggestions${toQueryString({ locationId })}`,
  )
}

export function fetchProcurementSummary(): Promise<ProcurementSummaryDto> {
  return apiRequest<ProcurementSummaryDto>('/procurement/summary')
}
