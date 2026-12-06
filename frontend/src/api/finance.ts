import { apiRequest, apiText, toQueryString } from './client'

export type PeriodPreset = 'TODAY' | 'LAST_7_DAYS' | 'LAST_30_DAYS' | 'THIS_MONTH' | 'LAST_MONTH'

export type BranchSortMetric =
  | 'NET_SALES'
  | 'GROSS_PROFIT'
  | 'OPERATING_PROFIT'
  | 'MARGIN'
  | 'SALES_PER_EMPLOYEE'
  | 'CANCELLATION_RATE'

export type ProductSortMetric =
  | 'NET_SALES'
  | 'UNITS'
  | 'GROSS_PROFIT'
  | 'MARGIN'
  | 'RETURN_RATE'
  | 'DISCOUNT_PERCENT'

export type CostKind = 'FIXED' | 'VARIABLE'
export type CostSource = 'ENTRY' | 'SCHEDULE' | 'NONE'
export type AllocationMethod = 'EQUAL' | 'PROPORTIONAL_SALES' | 'CUSTOM_PERCENT'
export type CapitalEntryType = 'INVESTMENT' | 'WITHDRAWAL'
export type InsightSeverity = 'HIGH' | 'MEDIUM' | 'LOW'

export type InsightType =
  | 'RESTOCK_NOW'
  | 'DEAD_STOCK'
  | 'MARGIN_DROPPING'
  | 'SUPPLIER_PRICE_RISE'
  | 'WEAK_BRANCH'
  | 'ORDER_FOLLOW_UP'
  | 'HIGH_REFUSAL_RISK'
  | 'COD_GAP'
  | 'UNUSUAL_ADJUSTMENT'
  | 'PAYMENT_OVERDUE'
  | 'SHIPPING_EXCEPTION'
  | 'REFUND_DUE'
  | 'SUPPLIER_OVERDUE'
  | 'PO_AWAITING_APPROVAL'
  | 'BELOW_COST_PRICE'

export interface ReportFilterParams {
  from?: string
  to?: string
  preset?: PeriodPreset
  locationId?: string
}

export interface RangeView {
  from: string
  to: string
  days: number
  previousFrom: string
  previousTo: string
  weeklyTrend: boolean
}

export interface ScopeView {
  locationId: string | null
  locationCode: string | null
  locationName: string | null
  companyScope: boolean
  visibleLocationIds: string[]
}

export interface PermissionsView {
  canSeeSales: boolean
  canSeeCosts: boolean
  canSeeProfit: boolean
  canSeeCompany: boolean
  canSeeEmployeePay: boolean
}

export interface ComparisonView {
  current: number | string
  previous: number | string
  delta: number | string
  percentChange: number | string | null
}

export interface CashMovementsView {
  posPayments: number | string
  verifiedOnlinePayments: number | string
  courierSettlementsReceived: number | string
  posRefunds: number | string
  onlineRefundPayouts: number | string
  netCashReceived: number | string
}

export interface OverviewKpisView {
  netSales: ComparisonView
  posSalesCount: number
  onlineOrdersShippedCount: number
  grossProfit?: ComparisonView
  grossMarginPercent?: number | string | null
  operatingProfit?: ComparisonView
  operatingMarginPercent?: number | string | null
  operatingExpenses?: ComparisonView
  cashReceived: ComparisonView
}

export interface ProfitLinesView {
  netSales: number | string
  deliveryIncome: number | string
  posSalesCount: number
  onlineOrdersShippedCount: number
  cogs?: number | string
  grossProfit?: number | string
  grossMarginPercent?: number | string | null
  shrinkage?: number | string
  courierFees?: number | string
  directCostsTotal?: number | string
  allocatedCentralCosts?: number | string
  operatingExpenses?: number | string
  operatingProfit?: number | string
  operatingMarginPercent?: number | string | null
  cashMovements: CashMovementsView
}

export interface TrendPointView {
  date: string
  netSales: number | string
  cogs?: number | string
  grossProfit?: number | string
  operatingProfit?: number | string
}

export interface OverviewView {
  range: RangeView
  scope: ScopeView
  permissions: PermissionsView
  unconfirmedCostsPresent?: boolean
  employeePayExcluded?: boolean
  kpis: OverviewKpisView
  profitSummary?: ProfitLinesView
  trend: TrendPointView[]
}

export interface CostLineView {
  categoryId: string
  code: string
  label: string
  kind: CostKind
  amount: number | string
  allocatedCentral: boolean
}

export interface ProfitLossView {
  range: RangeView
  scope: ScopeView
  permissions: PermissionsView
  unconfirmedCostsPresent?: boolean
  employeePayExcluded?: boolean
  current: ProfitLinesView
  previous: ProfitLinesView
  netSalesComparison: ComparisonView
  grossProfitComparison?: ComparisonView
  operatingExpensesComparison?: ComparisonView
  operatingProfitComparison?: ComparisonView
  costLines?: CostLineView[]
}

export interface DefinitionView {
  id: string
  term: string
  formula: string
  recognitionTiming: string
  scopeNote: string
}

export interface BranchReportRowView {
  locationId: string
  locationCode: string
  locationName: string
  netSales: number | string
  grossProfit?: number | string
  operatingProfit?: number | string
  operatingMarginPercent?: number | string | null
  activeEmployees: number
  salesPerEmployee: number | string
  orderCount: number
  cancelledCount: number
  cancellationRatePercent: number | string | null
}

export interface BranchReportView {
  range: RangeView
  sortMetric: BranchSortMetric
  ascending: boolean
  canSeeProfit: boolean
  branches: BranchReportRowView[]
}

export interface ProductReportRowView {
  productId: string
  variantId: string
  sku: string
  productName: string
  variantLabel: string | null
  categoryName: string | null
  brandName: string | null
  units: number
  unitsReturned: number
  returnRatePercent: number | string | null
  discountGiven: number | string
  discountPercentOfList: number | string | null
  netSales: number | string
  cogs?: number | string
  grossProfit?: number | string
  marginPercent?: number | string | null
}

export interface ProductReportView {
  range: RangeView
  scope: ScopeView
  sort: ProductSortMetric
  ascending: boolean
  canSeeProfit: boolean
  totalMatching: number
  products: ProductReportRowView[]
}

export interface StaffReportRowView {
  userId: string
  username: string
  fullName: string | null
  accountType: string
  posSalesCount: number
  posNetSales: number | string
  avgTicket: number | string | null
  manualDiscountTotal: number | string
  posReturnsCount: number
  posRefundsTotal: number | string
  receiptReprintsCount: number
  callAttemptsCount: number
  ordersConfirmedCount: number
  ordersDeclinedCount: number
  manualOrdersCreatedCount: number
  shipmentsBookedCount: number
  returnsReceivedCount: number
}

export interface StaffReportView {
  range: RangeView
  scope: ScopeView
  staff: StaffReportRowView[]
}

export interface LocationStockView {
  locationId: string
  locationCode: string
  locationName: string
  onHandUnits: number
  inInspectionUnits: number
  stockValueAtCost?: number | string
  inInspectionValue?: number | string
  unitsWithCouriers: number
  withCouriersValue?: number | string
  inTransitUnits: number
  inTransitValue?: number | string
}

export interface StockHealthItemView {
  locationId: string
  locationCode: string
  variantId: string
  sku: string
  productName: string
  variantLabel: string | null
  onHand: number
  inInspection: number
  reorderPoint: number
  unitsSoldLast30Days: number
  lastSoldDate: string | null
  deadStock: boolean
  overstocked: boolean
  unitCost?: number | string
  valueAtCost?: number | string
}

export interface StockReportView {
  scope: ScopeView
  canSeeCosts: boolean
  onHandUnits: number
  inInspectionUnits: number
  unitsWithCouriers: number
  inTransitUnits: number
  stockValueAtCost?: number | string
  inInspectionValue?: number | string
  withCouriersValue?: number | string
  inTransitValue?: number | string
  periodGrossProfit?: number | string
  returnOnStockPercent?: number | string | null
  deadStockCount: number
  overstockedCount: number
  byLocation: LocationStockView[]
  flaggedItems: StockHealthItemView[]
}

export interface SupplierDebtItemView {
  supplierId: string
  supplierName: string
  netBalance: number | string
  payable: boolean
  oldestPurchaseDate: string | null
  paymentTermsDays: number | null
}

export interface SupplierPayablesSection {
  totalPayable: number | string
  totalAdvance: number | string
  suppliersWithPayableCount: number
  suppliers: SupplierDebtItemView[]
}

export interface CourierReceivableSummary {
  courier: string
  totalCodCollected: number | string
  totalSettledGross: number | string
  balanceWithCourier: number | string
  unsettledOrdersCount: number
}

export interface CourierReceivablesSection {
  totalWithCourier: number | string
  unsettledOrdersCount: number
  unverifiedOnlinePaymentsCount: number
  unverifiedOnlinePaymentsAmount: number | string
  byCourier: CourierReceivableSummary[]
}

export interface DebtsReportView {
  supplierPayables?: SupplierPayablesSection
  courierReceivables?: CourierReceivablesSection
}

export interface InvestmentReportView {
  range: RangeView
  totalInvested: number | string
  totalWithdrawn: number | string
  netInvestedCapital: number | string
  currentStockValueAtCost: number | string
  courierCodReceivable: number | string
  supplierPayables: number | string
  supplierAdvances: number | string
  estimatedNetBusinessAssets: number | string
  periodOperatingProfit: number | string
  periodReturnOnStockPercent: number | string | null
}

export interface ChannelPerfRow {
  channel: string
  ordersCount: number
  cancelledOrDeclined: number
  netSales: number | string
}

export interface CourierPerfRow {
  courier: string
  totalShipments: number
  deliveredCount: number
  refusedOrReturnedCount: number
  activeInTransitCount: number
}

export interface OrdersPerformanceView {
  range: RangeView
  scope: ScopeView
  totalCreated: number
  pendingConfirmation: number
  followUp: number
  confirmed: number
  declined: number
  cancelled: number
  readyToShip: number
  shipped: number
  delivered: number
  refused: number
  returned: number
  confirmationRatePercent: number | string | null
  cancellationRatePercent: number | string | null
  deliverySuccessRatePercent: number | string | null
  refusalRatePercent: number | string | null
  avgConfirmationMinutes: number | null
  avgShipMinutes: number | null
  channels: ChannelPerfRow[]
  couriers: CourierPerfRow[]
}

export interface ActionCenterItemView {
  type: InsightType
  severity: InsightSeverity
  locationId: string | null
  locationCode: string | null
  locationName: string | null
  title: string
  detail: string
  occurredAt: string
  entityType: string
  entityId: string | null
  targetRoute: string
}

export interface ActionCenterView {
  totalCount: number
  highCount: number
  mediumCount: number
  lowCount: number
  items: ActionCenterItemView[]
}

export interface CostCategoryView {
  id: string
  code: string
  label: string
  kind: CostKind
  active: boolean
  system: boolean
  employeePay: boolean
  sortOrder: number
}

export interface CostLocationOptionView {
  id: string | null
  code: string
  name: string
  central: boolean
}

export interface CostEmployeeOptionView {
  id: string
  username: string
  fullName: string | null
  accountType: string
}

export interface CostGridRowView {
  locationId: string | null
  locationCode: string
  locationName: string
  categoryId: string
  categoryCode: string
  categoryLabel: string
  kind: CostKind
  employeePay: boolean
  employeeId: string | null
  employeeName: string | null
  amount: number | string
  source: CostSource
  unconfirmed: boolean
  scheduledAmount: number | string | null
  entryAmount: number | string | null
  note: string | null
  lastSetBy: string | null
  lastSetByName: string | null
  lastSetAt: string | null
  editable: boolean
}

export interface CostGridView {
  month: string
  totalEffective: number | string
  totalConfirmed: number | string
  unconfirmedCount: number
  scopes: CostLocationOptionView[]
  rows: CostGridRowView[]
  employees: CostEmployeeOptionView[]
}

export interface CostWriteResultView {
  writeKind: 'ENTRY' | 'SCHEDULE'
  month: string
  unchanged: boolean
  row: CostGridRowView
}

export interface CostHistoryItemView {
  id: string
  writeKind: 'ENTRY' | 'SCHEDULE'
  locationId: string | null
  locationCode: string
  locationName: string
  categoryId: string
  categoryCode: string
  categoryLabel: string
  employeeId: string | null
  employeeName: string | null
  month: string
  amount: number | string
  previousAmount: number | string | null
  note: string | null
  who: string
  whoUsername: string | null
  whoName: string | null
  when: string
  seq: number
}

export interface CostPreviewView {
  range: RangeView
  scope: ScopeView
  previewMonth: string
  previewAmount: number | string
  before: ProfitLinesView
  after: ProfitLinesView
  deltaOperatingExpenses: number | string
  deltaOperatingProfit: number | string
  deltaOperatingMarginPercent: number | string | null
}

export interface AllocationShareView {
  locationId: string
  locationCode: string
  locationName: string
  percent: number | string
}

export interface AllocationTargetLocationView {
  id: string
  code: string
  name: string
  locationType: string
}

export interface AllocationRuleView {
  id: string
  effectiveMonth: string
  method: AllocationMethod
  note: string | null
  setBy: string
  setByUsername: string | null
  setByName: string | null
  setAt: string
  shares: AllocationShareView[]
}

export interface AllocationOverviewView {
  currentRule: AllocationRuleView | null
  history: AllocationRuleView[]
  targets: AllocationTargetLocationView[]
}

export interface AllocationPreviewRowView {
  locationId: string
  locationCode: string
  locationName: string
  netSalesInMonth: number | string
  percent: number | string
  amount: number | string
}

export interface AllocationPreviewView {
  month: string
  centralTotal: number | string
  method: AllocationMethod | null
  ruleEffectiveMonth: string | null
  allocations: AllocationPreviewRowView[]
}

export interface CapitalEntryView {
  id: string
  entryType: CapitalEntryType
  amount: number | string
  entryDate: string
  note: string | null
  setBy: string
  setByUsername: string | null
  setByName: string | null
  setAt: string
}

export interface CapitalOverviewView {
  totalInvestment: number | string
  totalWithdrawal: number | string
  netCapital: number | string
  entries: CapitalEntryView[]
}

export function fetchOverview(params: ReportFilterParams = {}): Promise<OverviewView> {
  return apiRequest<OverviewView>(`/reports/overview${toQueryString(params)}`)
}

export function fetchProfitLoss(params: ReportFilterParams = {}): Promise<ProfitLossView> {
  return apiRequest<ProfitLossView>(`/reports/profit-loss${toQueryString(params)}`)
}

export function fetchDefinitions(): Promise<DefinitionView[]> {
  return apiRequest<DefinitionView[]>('/reports/definitions')
}

export function fetchBranchesReport(
  params: ReportFilterParams & { sort?: BranchSortMetric; asc?: boolean } = {},
): Promise<BranchReportView> {
  return apiRequest<BranchReportView>(`/reports/branches${toQueryString(params)}`)
}

export function fetchProductsReport(
  params: ReportFilterParams & {
    categoryId?: string
    brandId?: string
    q?: string
    sort?: ProductSortMetric
    asc?: boolean
    limit?: number
  } = {},
): Promise<ProductReportView> {
  return apiRequest<ProductReportView>(`/reports/products${toQueryString(params)}`)
}

export function fetchStaffReport(params: ReportFilterParams = {}): Promise<StaffReportView> {
  return apiRequest<StaffReportView>(`/reports/staff${toQueryString(params)}`)
}

export function fetchStockReport(params: ReportFilterParams = {}): Promise<StockReportView> {
  return apiRequest<StockReportView>(`/reports/stock${toQueryString(params)}`)
}

export function fetchDebtsReport(): Promise<DebtsReportView> {
  return apiRequest<DebtsReportView>('/reports/debts')
}

export function fetchInvestmentReport(params: ReportFilterParams = {}): Promise<InvestmentReportView> {
  return apiRequest<InvestmentReportView>(`/reports/investment${toQueryString(params)}`)
}

export function fetchOrdersPerformance(
  params: ReportFilterParams = {},
): Promise<OrdersPerformanceView> {
  return apiRequest<OrdersPerformanceView>(`/reports/orders-performance${toQueryString(params)}`)
}

export async function downloadProfitCsv(params: ReportFilterParams = {}): Promise<string> {
  return apiText(`/reports/profit.csv${toQueryString(params)}`)
}

export async function downloadProductsCsv(
  params: ReportFilterParams & { q?: string; sort?: ProductSortMetric; asc?: boolean } = {},
): Promise<string> {
  return apiText(`/reports/products.csv${toQueryString(params)}`)
}

export function fetchActionCenter(
  params: {
    locationId?: string
    type?: InsightType
    severity?: InsightSeverity
    from?: string
    to?: string
  } = {},
): Promise<ActionCenterView> {
  return apiRequest<ActionCenterView>(`/action-center${toQueryString(params)}`)
}

export function fetchCostCategories(activeOnly = false): Promise<CostCategoryView[]> {
  return apiRequest<CostCategoryView[]>(`/costs/categories${toQueryString({ activeOnly })}`)
}

export function createCostCategory(input: {
  code: string
  label: string
  kind: CostKind
  sortOrder?: number
}): Promise<CostCategoryView> {
  return apiRequest<CostCategoryView>('/costs/categories', {
    method: 'POST',
    body: JSON.stringify(input),
  })
}

export function updateCostCategory(
  id: string,
  input: { label: string; kind: CostKind; active: boolean; sortOrder: number },
): Promise<CostCategoryView> {
  return apiRequest<CostCategoryView>(`/costs/categories/${id}`, {
    method: 'PUT',
    body: JSON.stringify(input),
  })
}

export function fetchCostGrid(
  params: { month?: string; locationId?: string; centralOnly?: boolean } = {},
): Promise<CostGridView> {
  return apiRequest<CostGridView>(`/costs/grid${toQueryString(params)}`)
}

export function setCostEntry(input: {
  locationId: string | null
  categoryId: string
  employeeId?: string | null
  month: string
  amount: number
  note?: string
}): Promise<CostWriteResultView> {
  return apiRequest<CostWriteResultView>('/costs/entries', {
    method: 'PUT',
    body: JSON.stringify(input),
  })
}

export function setCostSchedule(input: {
  locationId: string | null
  categoryId: string
  employeeId?: string | null
  effectiveMonth: string
  amount: number
  note?: string
}): Promise<CostWriteResultView> {
  return apiRequest<CostWriteResultView>('/costs/schedules', {
    method: 'POST',
    body: JSON.stringify(input),
  })
}

export function fetchCostHistory(
  params: { locationId?: string; centralOnly?: boolean; categoryId?: string } = {},
): Promise<CostHistoryItemView[]> {
  return apiRequest<CostHistoryItemView[]>(`/costs/history${toQueryString(params)}`)
}

export function previewCostImpact(input: {
  from?: string
  to?: string
  preset?: PeriodPreset
  locationId?: string | null
  categoryId: string
  employeeId?: string | null
  month: string
  amount: number
}): Promise<CostPreviewView> {
  return apiRequest<CostPreviewView>('/costs/preview', {
    method: 'POST',
    body: JSON.stringify(input),
  })
}

export function fetchAllocationOverview(): Promise<AllocationOverviewView> {
  return apiRequest<AllocationOverviewView>('/costs/allocation')
}

export function saveAllocationRule(input: {
  effectiveMonth: string
  method: AllocationMethod
  shares?: Array<{ locationId: string; percent: number }>
  note?: string
}): Promise<AllocationRuleView> {
  return apiRequest<AllocationRuleView>('/costs/allocation', {
    method: 'POST',
    body: JSON.stringify(input),
  })
}

export function previewAllocation(month: string): Promise<AllocationPreviewView> {
  return apiRequest<AllocationPreviewView>(`/costs/allocation/preview${toQueryString({ month })}`)
}

export function fetchCapitalOverview(): Promise<CapitalOverviewView> {
  return apiRequest<CapitalOverviewView>('/capital')
}

export function recordCapitalEntry(input: {
  entryType: CapitalEntryType
  amount: number
  note: string
}): Promise<CapitalEntryView> {
  return apiRequest<CapitalEntryView>('/capital', {
    method: 'POST',
    body: JSON.stringify(input),
  })
}
