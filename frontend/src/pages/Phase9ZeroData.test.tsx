import type { ReactNode } from 'react'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import HomePage from './HomePage'
import ReportsPage from './ReportsPage'
import ActionCenterPage from './ActionCenterPage'
import LocationsPage from './LocationsPage'
import ProductsPage from './ProductsPage'
import InventoryPage from './InventoryPage'
import SuppliersPage from './SuppliersPage'
import PurchaseOrdersPage from './PurchaseOrdersPage'
import OrdersPage from './OrdersPage'
import SalesHistoryPage from './SalesHistoryPage'
import { ToastProvider } from '../components/ui'
import { SessionProvider } from '../session/SessionProvider'
import type { CurrentUser } from '../api/models'

function createClient() {
  return new QueryClient({
    defaultOptions: { queries: { retry: false, gcTime: 0, staleTime: 0 } },
  })
}

const ownerUser: CurrentUser = {
  id: 'u-owner',
  username: 'owner',
  fullName: 'Store Owner',
  email: 'owner@merqo.test',
  accountType: 'OWNER',
  mustChangePassword: false,
  isDemo: false,
  employeeCode: null,
  maxDiscountPercent: '100.00',
  locations: [],
  permissions: [
    { code: 'FINANCE_REPORT_VIEW', module: 'FINANCE', description: 'View reports', scope: 'ALL', locationIds: [] },
    { code: 'COST_VIEW', module: 'FINANCE', description: 'View costs', scope: 'ALL', locationIds: [] },
    { code: 'ACTION_CENTER_VIEW', module: 'FINANCE', description: 'View alerts', scope: 'ALL', locationIds: [] },
    { code: 'PRODUCT_CREATE', module: 'CATALOG', description: 'Create products', scope: 'ALL', locationIds: [] },
    { code: 'SUPPLIER_MANAGE', module: 'PROCUREMENT', description: 'Manage suppliers', scope: 'ALL', locationIds: [] },
    { code: 'PO_CREATE', module: 'PROCUREMENT', description: 'Create POs', scope: 'ALL', locationIds: [] },
    { code: 'ORDER_CREATE_MANUAL', module: 'ORDERS', description: 'Create orders', scope: 'ALL', locationIds: [] },
    { code: 'POS_SELL', module: 'POS', description: 'Sell', scope: 'ALL', locationIds: [] },
  ],
}

function renderWithProviders(ui: ReactNode, initialEntry = '/') {
  return render(
    <QueryClientProvider client={createClient()}>
      <SessionProvider>
        <ToastProvider>
          <MemoryRouter initialEntries={[initialEntry]}>{ui}</MemoryRouter>
        </ToastProvider>
      </SessionProvider>
    </QueryClientProvider>,
  )
}

function mockZeroDataFetch(options?: { locations?: Array<Record<string, unknown>> }) {
  const locations = options?.locations ?? []
  const emptyRange = {
    from: '2026-12-01',
    to: '2026-12-07',
    days: 7,
    previousFrom: '2026-11-24',
    previousTo: '2026-11-30',
    weeklyTrend: false,
  }
  const emptyScope = {
    locationId: null,
    locationCode: 'COMPANY',
    locationName: 'All locations (Company)',
    companyScope: true,
    visibleLocationIds: locations.map((l) => l.id),
  }
  const emptyProfitLines = {
    netSales: 0,
    deliveryIncome: 0,
    posSalesCount: 0,
    onlineOrdersShippedCount: 0,
    cogs: 0,
    grossProfit: 0,
    grossMarginPercent: null,
    shrinkage: 0,
    courierFees: 0,
    directCostsTotal: 0,
    allocatedCentralCosts: 0,
    operatingExpenses: 0,
    operatingProfit: 0,
    operatingMarginPercent: null,
    cashMovements: {
      posPayments: 0,
      verifiedOnlinePayments: 0,
      courierSettlementsReceived: 0,
      posRefunds: 0,
      onlineRefundPayouts: 0,
      netCashReceived: 0,
    },
  }

  vi.stubGlobal(
    'fetch',
    vi.fn(async (input: RequestInfo | URL) => {
      const url = String(input)
      if (url.includes('/auth/me')) {
        return new Response(JSON.stringify(ownerUser), { status: 200 })
      }
      if (url.includes('/locations')) {
        return new Response(JSON.stringify(locations), { status: 200 })
      }
      if (url.includes('/reports/overview')) {
        return new Response(
          JSON.stringify({
            range: emptyRange,
            scope: emptyScope,
            permissions: {
              canSeeSales: true,
              canSeeCosts: true,
              canSeeProfit: true,
              canSeeCompany: true,
              canSeeEmployeePay: true,
            },
            unconfirmedCostsPresent: false,
            employeePayExcluded: false,
            kpis: {
              netSales: { current: 0, previous: 0, delta: 0, percentChange: null },
              posSalesCount: 0,
              onlineOrdersShippedCount: 0,
              grossProfit: { current: 0, previous: 0, delta: 0, percentChange: null },
              grossMarginPercent: null,
              operatingProfit: { current: 0, previous: 0, delta: 0, percentChange: null },
              operatingMarginPercent: null,
              operatingExpenses: { current: 0, previous: 0, delta: 0, percentChange: null },
              cashReceived: { current: 0, previous: 0, delta: 0, percentChange: null },
            },
            trend: [
              { date: '2026-12-01', netSales: 0, cogs: 0, grossProfit: 0, operatingProfit: 0 },
              { date: '2026-12-07', netSales: 0, cogs: 0, grossProfit: 0, operatingProfit: 0 },
            ],
          }),
          { status: 200 },
        )
      }
      if (url.includes('/reports/profit-loss')) {
        return new Response(
          JSON.stringify({
            range: emptyRange,
            scope: emptyScope,
            permissions: {
              canSeeSales: true,
              canSeeCosts: true,
              canSeeProfit: true,
              canSeeCompany: true,
              canSeeEmployeePay: true,
            },
            unconfirmedCostsPresent: false,
            employeePayExcluded: false,
            current: emptyProfitLines,
            previous: emptyProfitLines,
            netSalesComparison: { current: 0, previous: 0, delta: 0, percentChange: null },
            grossProfitComparison: { current: 0, previous: 0, delta: 0, percentChange: null },
            operatingExpensesComparison: { current: 0, previous: 0, delta: 0, percentChange: null },
            operatingProfitComparison: { current: 0, previous: 0, delta: 0, percentChange: null },
            costLines: [],
          }),
          { status: 200 },
        )
      }
      if (url.includes('/reports/branches')) {
        return new Response(
          JSON.stringify({ range: emptyRange, sortMetric: 'NET_SALES', ascending: false, canSeeProfit: true, branches: [] }),
          { status: 200 },
        )
      }
      if (url.includes('/reports/products')) {
        return new Response(
          JSON.stringify({ range: emptyRange, scope: emptyScope, sort: 'NET_SALES', ascending: false, canSeeProfit: true, totalMatching: 0, products: [] }),
          { status: 200 },
        )
      }
      if (url.includes('/reports/staff')) {
        return new Response(
          JSON.stringify({ range: emptyRange, scope: emptyScope, staff: [] }),
          { status: 200 },
        )
      }
      if (url.includes('/reports/stock')) {
        return new Response(
          JSON.stringify({
            scope: emptyScope,
            canSeeCosts: true,
            onHandUnits: 0,
            inInspectionUnits: 0,
            unitsWithCouriers: 0,
            inTransitUnits: 0,
            stockValueAtCost: 0,
            inInspectionValue: 0,
            withCouriersValue: 0,
            inTransitValue: 0,
            periodGrossProfit: 0,
            returnOnStockPercent: null,
            deadStockCount: 0,
            overstockedCount: 0,
            byLocation: [],
            flaggedItems: [],
          }),
          { status: 200 },
        )
      }
      if (url.includes('/reports/debts')) {
        return new Response(
          JSON.stringify({
            supplierPayables: { totalPayable: 0, totalAdvance: 0, suppliersWithPayableCount: 0, suppliers: [] },
            courierReceivables: { totalWithCourier: 0, unsettledOrdersCount: 0, unverifiedOnlinePaymentsCount: 0, unverifiedOnlinePaymentsAmount: 0, byCourier: [] },
          }),
          { status: 200 },
        )
      }
      if (url.includes('/reports/investment')) {
        return new Response(
          JSON.stringify({
            range: emptyRange,
            totalInvested: 0,
            totalWithdrawn: 0,
            netInvestedCapital: 0,
            currentStockValueAtCost: 0,
            courierCodReceivable: 0,
            supplierPayables: 0,
            supplierAdvances: 0,
            estimatedNetBusinessAssets: 0,
            periodOperatingProfit: 0,
            periodReturnOnStockPercent: null,
          }),
          { status: 200 },
        )
      }
      if (url.includes('/reports/orders-performance')) {
        return new Response(
          JSON.stringify({
            range: emptyRange,
            scope: emptyScope,
            totalCreated: 0,
            pendingConfirmation: 0,
            followUp: 0,
            confirmed: 0,
            declined: 0,
            cancelled: 0,
            readyToShip: 0,
            shipped: 0,
            delivered: 0,
            refused: 0,
            returned: 0,
            confirmationRatePercent: null,
            cancellationRatePercent: null,
            deliverySuccessRatePercent: null,
            refusalRatePercent: null,
            avgConfirmationMinutes: null,
            avgShipMinutes: null,
            channels: [],
            couriers: [],
          }),
          { status: 200 },
        )
      }
      if (url.includes('/action-center')) {
        return new Response(
          JSON.stringify({ totalCount: 0, highCount: 0, mediumCount: 0, lowCount: 0, items: [] }),
          { status: 200 },
        )
      }
      if (url.includes('/reports/definitions')) {
        return new Response(JSON.stringify([]), { status: 200 })
      }
      if (url.includes('/orders/counts')) {
        return new Response(
          JSON.stringify({ needsAction: 0, pendingConfirmation: 0, followUp: 0, confirmed: 0 }),
          { status: 200 },
        )
      }
      if (url.includes('/payments/pending')) {
        return new Response(JSON.stringify([]), { status: 200 })
      }
      if (url.includes('/shipping/summary')) {
        return new Response(
          JSON.stringify({
            confirmedOrders: 0,
            readyToShipOrders: 0,
            inTransitShipments: 0,
            deliveredShipments: 0,
            returnsAwaitingReceipt: 0,
            exceptionsCount: 0,
            staleCount: 0,
          }),
          { status: 200 },
        )
      }
      if (url.includes('/procurement/summary')) {
        return new Response(JSON.stringify({ drafts: 0, suppliersOverdue: 0 }), { status: 200 })
      }
      if (
        url.includes('/catalog/products') ||
        url.includes('/orders') ||
        url.includes('/pos/sales')
      ) {
        return new Response(
          JSON.stringify({ items: [], page: 0, size: 25, totalItems: 0, totalPages: 0 }),
          { status: 200 },
        )
      }
      if (
        url.includes('/inventory/stock') ||
        url.includes('/inventory/totals') ||
        url.includes('/suppliers') ||
        url.includes('/purchase-orders') ||
        url.includes('/catalog/categories') ||
        url.includes('/catalog/brands')
      ) {
        return new Response(JSON.stringify([]), { status: 200 })
      }
      return new Response(
        JSON.stringify({ status: 'UP', service: 'merqo-backend', time: '2026-12-07T12:00:00Z', businessTime: '2026-12-07T18:00:00', database: { status: 'UP', probe: 1 } }),
        { status: 200 },
      )
    }),
  )
}

describe('Phase 9-lite Slice B: Zero-data screens and next-action empty states', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
  })

  it('renders HomePage dashboard cleanly on a fresh shop with zero locations and zero sales (no NaN/Infinity)', async () => {
    mockZeroDataFetch({ locations: [] })
    renderWithProviders(<HomePage />)

    expect(await screen.findByText('No locations or sales yet')).toBeInTheDocument()
    const locLink = screen.getByRole('link', { name: 'Go to Locations' })
    expect(locLink).toHaveAttribute('href', '/locations')
    expect(screen.getByText('No branches in this range')).toBeInTheDocument()
    expect(screen.getByText('No product sales in this range')).toBeInTheDocument()
    expect(screen.getByText('All clear')).toBeInTheDocument()
    expect(screen.getAllByText('৳ 0.00').length).toBeGreaterThanOrEqual(4)
    expect(document.body.textContent ?? '').not.toMatch(/\bNaN\b|\bInfinity\b/)
  })

  it('renders HomePage zero-sales prompt with Open Point of sale link once locations exist', async () => {
    mockZeroDataFetch({
      locations: [{ id: 'loc-1', code: 'DH', name: 'Main Branch', locationType: 'BRANCH', isActive: true }],
    })
    renderWithProviders(<HomePage />)

    expect(await screen.findByText(/Open a cash session in Point of sale to make the first sale/i)).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Open Point of sale' })).toHaveAttribute('href', '/pos')
    expect(document.body.textContent ?? '').not.toMatch(/\bNaN\b|\bInfinity\b/)
  })

  it('renders ReportsPage across all 5 tabs and ActionCenterPage cleanly with zero/empty responses', async () => {
    const user = userEvent.setup()
    mockZeroDataFetch({ locations: [] })
    renderWithProviders(<ReportsPage />, '/reports?tab=pnl')

    expect(await screen.findByText(/Gross profit \(—\)/)).toBeInTheDocument()
    expect(screen.getByText(/Operating profit \(—\)/)).toBeInTheDocument()

    await user.click(screen.getByRole('tab', { name: 'Products' }))
    expect(await screen.findByText('No matching product rows')).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Open Point of sale' })).toHaveAttribute('href', '/pos')

    await user.click(screen.getByRole('tab', { name: 'Branches' }))
    expect(await screen.findByText('No branches in range')).toBeInTheDocument()

    await user.click(screen.getByRole('tab', { name: 'Staff' }))
    expect(await screen.findByText('No staff activity')).toBeInTheDocument()

    await user.click(screen.getByRole('tab', { name: 'Stock' }))
    expect(await screen.findByText('No stock on hand yet')).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Open Inventory' })).toHaveAttribute('href', '/inventory')
    expect(document.body.textContent ?? '').not.toMatch(/\bNaN\b|\bInfinity\b/)
  })

  it('renders ActionCenterPage empty state with Back to Overview action', async () => {
    mockZeroDataFetch({ locations: [] })
    renderWithProviders(<ActionCenterPage />)

    expect(await screen.findByText('All clear')).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Back to Overview' })).toHaveAttribute('href', '/')
  })

  it('renders next-action empty states across main list screens (Locations, Products, Inventory, Suppliers, POs, Orders, Sales history)', async () => {
    mockZeroDataFetch({ locations: [] })

    const r1 = renderWithProviders(<LocationsPage />)
    expect(await screen.findByText('No locations yet')).toBeInTheDocument()
    expect(screen.getAllByRole('button', { name: 'Add a location' }).length).toBeGreaterThanOrEqual(2)
    r1.unmount()

    const r2 = renderWithProviders(<ProductsPage />)
    expect(await screen.findByText('No products found')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Add first product' })).toBeInTheDocument()
    r2.unmount()

    const r3 = renderWithProviders(<InventoryPage />)
    expect(await screen.findByText('No stock balances yet')).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Import opening stock' })).toHaveAttribute('href', '/catalog/import')
    r3.unmount()

    const r4 = renderWithProviders(<SuppliersPage />)
    expect(await screen.findByText('No suppliers found')).toBeInTheDocument()
    expect(screen.getAllByRole('button', { name: 'Add supplier' }).length).toBeGreaterThanOrEqual(2)
    r4.unmount()

    const r5 = renderWithProviders(<PurchaseOrdersPage />)
    expect(await screen.findByText('No purchase orders')).toBeInTheDocument()
    expect(screen.getAllByRole('link', { name: 'New purchase order' }).length).toBeGreaterThanOrEqual(2)
    r5.unmount()

    const r6 = renderWithProviders(<OrdersPage />)
    expect(await screen.findByText('No online or manual orders yet')).toBeInTheDocument()
    expect(screen.getAllByRole('button', { name: 'New manual order' }).length).toBeGreaterThanOrEqual(2)
    r6.unmount()

    const r7 = renderWithProviders(<SalesHistoryPage />)
    expect(await screen.findByText('No sales yet')).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Open Point of sale' })).toHaveAttribute('href', '/pos')
    r7.unmount()
  })
})
