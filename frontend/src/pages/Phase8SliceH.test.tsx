import { beforeEach, describe, expect, it, vi } from 'vitest'
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import HomePage from '../pages/HomePage'
import DefinitionsPage from '../pages/DefinitionsPage'
import SettingsPage from '../pages/SettingsPage'
import { mapFinanceTrendPoints } from '../lib/financeTrend'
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
  email: null,
  accountType: 'OWNER',
  mustChangePassword: false,
  isDemo: true,
  employeeCode: null,
  maxDiscountPercent: '100.00',
  locations: [],
  permissions: [
    { code: 'FINANCE_REPORT_VIEW', module: 'FINANCE', description: 'View reports', scope: 'ALL', locationIds: [] },
    { code: 'COST_VIEW', module: 'FINANCE', description: 'View costs', scope: 'ALL', locationIds: [] },
    { code: 'ACTION_CENTER_VIEW', module: 'FINANCE', description: 'View alerts', scope: 'ALL', locationIds: [] },
    { code: 'SETTINGS_VIEW', module: 'USERS', description: 'Settings', scope: 'ALL', locationIds: [] },
    { code: 'SETTINGS_MANAGE', module: 'USERS', description: 'Manage', scope: 'ALL', locationIds: [] },
  ],
}

const salesOnlyStaff: CurrentUser = {
  id: 'u-sales-only',
  username: 'sales.analyst',
  fullName: 'Sales Analyst',
  email: null,
  accountType: 'STAFF',
  mustChangePassword: false,
  isDemo: true,
  employeeCode: 'EMP-02',
  maxDiscountPercent: '10.00',
  locations: [{ id: 'loc-dm' }],
  permissions: [
    {
      code: 'FINANCE_REPORT_VIEW',
      module: 'FINANCE',
      description: 'View reports',
      scope: 'LOCATION',
      locationIds: ['loc-dm'],
    },
    {
      code: 'DASHBOARD_BRANCH_RANK_VIEW',
      module: 'FINANCE',
      description: 'View ranking',
      scope: 'LOCATION',
      locationIds: ['loc-dm'],
    },
  ],
}

describe('Phase 8 Slice H: Dashboard, Trend Mapping, Definitions & Threshold Settings', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
  })

  it('maps SVG trend coordinates deterministically and handles optional profit line', () => {
    const mapped = mapFinanceTrendPoints([
      { date: '2026-11-01', netSales: '1000.00', operatingProfit: '200.00' },
      { date: '2026-11-02', netSales: '3000.00', operatingProfit: '600.00' },
    ])
    expect(mapped.hasProfitSeries).toBe(true)
    expect(mapped.mapped).toHaveLength(2)
    expect(mapped.mapped[0].x).toBeLessThan(mapped.mapped[1].x)
    expect(mapped.mapped[1].salesY).toBeLessThan(mapped.mapped[0].salesY)
    expect(mapped.mapped[0].profitY).not.toBeNull()

    const noProfit = mapFinanceTrendPoints([{ date: '2026-11-01', netSales: '500.00' }])
    expect(noProfit.hasProfitSeries).toBe(false)
    expect(noProfit.mapped[0].profitY).toBeNull()
  })

  it('renders KPI cards, comparisons, branch sorting, Action Center links, definitions dialog, and omits absent profit fields cleanly', async () => {
    const user = userEvent.setup()
    const branchCalls: string[] = []

    vi.stubGlobal(
      'fetch',
      vi.fn(async (input: RequestInfo | URL) => {
        const url = String(input)
        if (url.includes('/auth/me')) {
          return new Response(JSON.stringify(ownerUser), { status: 200 })
        }
        if (url.includes('/locations')) {
          return new Response(
            JSON.stringify([
              { id: 'loc-dm', code: 'DM', name: 'Dhanmondi', locationType: 'BRANCH', isActive: true, isOnlineFulfillment: true },
              { id: 'loc-mp', code: 'MP', name: 'Mirpur', locationType: 'BRANCH', isActive: true, isOnlineFulfillment: false },
            ]),
            { status: 200 },
          )
        }
        if (url.includes('/reports/overview')) {
          return new Response(
            JSON.stringify({
              range: { from: '2026-11-01', to: '2026-11-20', days: 20, previousFrom: '2026-10-12', previousTo: '2026-10-31', weeklyTrend: false },
              scope: { locationId: null, locationCode: null, locationName: null, companyScope: true, visibleLocationIds: ['loc-dm', 'loc-mp'] },
              permissions: { canSeeSales: true, canSeeCosts: true, canSeeProfit: true, canSeeCompany: true, canSeeEmployeePay: true },
              unconfirmedCostsPresent: true,
              employeePayExcluded: false,
              kpis: {
                netSales: { current: 125000, previous: 100000, delta: 25000, percentChange: 25 },
                posSalesCount: 40,
                onlineOrdersShippedCount: 12,
                grossProfit: { current: 55000, previous: 44000, delta: 11000, percentChange: 25 },
                grossMarginPercent: 44,
                operatingProfit: { current: 22000, previous: 25000, delta: -3000, percentChange: -12 },
                operatingMarginPercent: 17.6,
                operatingExpenses: { current: 33000, previous: 19000, delta: 14000, percentChange: 73.7 },
                cashReceived: { current: 118000, previous: 95000, delta: 23000, percentChange: 24.2 },
              },
              trend: [
                { date: '2026-11-01', netSales: 4000, operatingProfit: 800 },
                { date: '2026-11-20', netSales: 8500, operatingProfit: 1900 },
              ],
            }),
            { status: 200 },
          )
        }
        if (url.includes('/reports/definitions')) {
          return new Response(
            JSON.stringify([
              { id: 'gross_profit', term: 'Gross profit', formula: 'Net sales - COGS', recognitionTiming: 'On sale/delivery date', scopeNote: 'Requires cost permission' },
            ]),
            { status: 200 },
          )
        }
        if (url.includes('/reports/branches')) {
          branchCalls.push(url)
          return new Response(
            JSON.stringify({
              range: { from: '2026-11-01', to: '2026-11-20', days: 20, previousFrom: '2026-10-12', previousTo: '2026-10-31', weeklyTrend: false },
              sortMetric: 'NET_SALES',
              ascending: false,
              canSeeProfit: true,
              branches: [
                { locationId: 'loc-dm', locationCode: 'DM', locationName: 'Dhanmondi', netSales: 80000, grossProfit: 36000, operatingProfit: 18000, operatingMarginPercent: 22.5, activeEmployees: 4, salesPerEmployee: 20000, orderCount: 10, cancelledCount: 0, cancellationRatePercent: 0 },
              ],
            }),
            { status: 200 },
          )
        }
        if (url.includes('/reports/products')) {
          return new Response(JSON.stringify({ range: {}, scope: {}, sort: 'GROSS_PROFIT', ascending: false, canSeeProfit: true, totalMatching: 0, products: [] }), { status: 200 })
        }
        if (url.includes('/reports/debts')) {
          return new Response(JSON.stringify({}), { status: 200 })
        }
        if (url.includes('/reports/investment')) {
          return new Response(JSON.stringify({ range: {}, totalInvested: 1500000, totalWithdrawn: 120000, netInvestedCapital: 1380000, currentStockValueAtCost: 500000, courierCodReceivable: 15000, supplierPayables: 40000, supplierAdvances: 0, estimatedNetBusinessAssets: 1855000, periodOperatingProfit: 22000, periodReturnOnStockPercent: 11 }), { status: 200 })
        }
        if (url.includes('/reports/stock')) {
          return new Response(JSON.stringify({ scope: {}, canSeeCosts: true, onHandUnits: 200, inInspectionUnits: 2, unitsWithCouriers: 5, inTransitUnits: 0, stockValueAtCost: 500000, deadStockCount: 1, overstockedCount: 0, byLocation: [], flaggedItems: [] }), { status: 200 })
        }
        if (url.includes('/reports/orders-performance')) {
          return new Response(JSON.stringify({ range: {}, scope: {}, totalCreated: 12, pendingConfirmation: 1, followUp: 0, confirmed: 1, declined: 0, cancelled: 1, readyToShip: 0, shipped: 1, delivered: 8, refused: 0, returned: 0, confirmationRatePercent: 90, cancellationRatePercent: 8.3, deliverySuccessRatePercent: 100, refusalRatePercent: 0, avgConfirmationMinutes: 15, avgShipMinutes: 45, channels: [], couriers: [] }), { status: 200 })
        }
        if (url.includes('/action-center')) {
          return new Response(
            JSON.stringify({
              totalCount: 1,
              highCount: 1,
              mediumCount: 0,
              lowCount: 0,
              items: [
                {
                  type: 'RESTOCK_NOW',
                  severity: 'HIGH',
                  locationId: 'loc-mp',
                  locationCode: 'MP',
                  locationName: 'Mirpur',
                  title: 'Restock needed: SK-700-BLK',
                  detail: 'Only 2 units left at MP.',
                  occurredAt: '2026-11-20T10:00:00Z',
                  entityType: 'VARIANT',
                  entityId: 'v-1',
                  targetRoute: '/procurement/restock-suggestions',
                },
              ],
            }),
            { status: 200 },
          )
        }
        return new Response(JSON.stringify({ status: 'UP', service: 'merqo-backend', time: '2026-11-20T12:00:00Z', businessTime: '2026-11-20T18:00:00', database: { status: 'UP', probe: 1 } }), { status: 200 })
      }),
    )

    render(
      <QueryClientProvider client={createClient()}>
        <SessionProvider>
          <MemoryRouter>
            <HomePage />
          </MemoryRouter>
        </SessionProvider>
      </QueryClientProvider>,
    )

    expect(await screen.findByText('৳ 125,000.00')).toBeInTheDocument()
    expect(screen.getByText('৳ 55,000.00')).toBeInTheDocument()
    expect(screen.getByText('৳ 22,000.00')).toBeInTheDocument()
    expect(screen.getByText('৳ 118,000.00')).toBeInTheDocument()
    expect(screen.getAllByText(/▼/).length).toBeGreaterThanOrEqual(1)
    expect(screen.getAllByText(/▲/).length).toBeGreaterThanOrEqual(1)

    // Open Gross profit definition popover
    await user.click(screen.getByRole('button', { name: 'Definition for Gross profit' }))
    const dialog = await screen.findByRole('dialog', { name: 'Gross profit' })
    expect(within(dialog).getByText(/Net sales - COGS/)).toBeInTheDocument()

    // Branch ranking sort toggle calls backend with sort=NET_SALES
    await user.click(screen.getByRole('button', { name: /Net sales/i }))
    await waitFor(() => {
      expect(branchCalls.some((u) => u.includes('sort=NET_SALES'))).toBe(true)
    })

    // Action center deep link
    const acSection = screen.getByRole('region', { name: 'Action center' })
    const reviewLink = within(acSection).getByRole('link', { name: /Review/i })
    expect(reviewLink).toHaveAttribute('href', '/procurement/restock-suggestions')

    // Absent Debts panel (backend returned {}) must not render
    expect(screen.queryByText('Debts & receivables')).not.toBeInTheDocument()
  })

  it('hides Gross profit and Operating profit cards cleanly when user lacks COST_VIEW', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn(async (input: RequestInfo | URL) => {
        const url = String(input)
        if (url.includes('/auth/me')) {
          return new Response(JSON.stringify(salesOnlyStaff), { status: 200 })
        }
        if (url.includes('/locations')) {
          return new Response(
            JSON.stringify([{ id: 'loc-dm', code: 'DM', name: 'Dhanmondi', locationType: 'BRANCH', isActive: true, isOnlineFulfillment: false }]),
            { status: 200 },
          )
        }
        if (url.includes('/reports/overview')) {
          return new Response(
            JSON.stringify({
              range: { from: '2026-11-01', to: '2026-11-20', days: 20, previousFrom: '2026-10-12', previousTo: '2026-10-31', weeklyTrend: false },
              scope: { locationId: null, locationCode: null, locationName: null, companyScope: false, visibleLocationIds: ['loc-dm'] },
              permissions: { canSeeSales: true, canSeeCosts: false, canSeeProfit: false, canSeeCompany: false, canSeeEmployeePay: false },
              kpis: {
                netSales: { current: 50000, previous: 40000, delta: 10000, percentChange: 25 },
                posSalesCount: 15,
                onlineOrdersShippedCount: 0,
                cashReceived: { current: 50000, previous: 40000, delta: 10000, percentChange: 25 },
              },
              trend: [{ date: '2026-11-20', netSales: 50000 }],
            }),
            { status: 200 },
          )
        }
        if (url.includes('/reports/branches')) {
          return new Response(
            JSON.stringify({ range: {}, sortMetric: 'NET_SALES', ascending: false, canSeeProfit: false, branches: [] }),
            { status: 200 },
          )
        }
        if (url.includes('/reports/products')) {
          return new Response(JSON.stringify({ range: {}, scope: {}, sort: 'NET_SALES', ascending: false, canSeeProfit: false, totalMatching: 0, products: [] }), { status: 200 })
        }
        if (url.includes('/reports/definitions')) {
          return new Response(JSON.stringify([]), { status: 200 })
        }
        return new Response(JSON.stringify({ status: 'UP', service: 'merqo-backend', time: '2026-11-20T12:00:00Z', businessTime: '2026-11-20T18:00:00', database: { status: 'UP', probe: 1 } }), { status: 200 })
      }),
    )

    render(
      <QueryClientProvider client={createClient()}>
        <SessionProvider>
          <MemoryRouter>
            <HomePage />
          </MemoryRouter>
        </SessionProvider>
      </QueryClientProvider>,
    )

    const metricsSection = await screen.findByRole('region', { name: 'Financial summary' })
    expect((await within(metricsSection).findAllByText('৳ 50,000.00')).length).toBeGreaterThanOrEqual(1)
    expect(within(metricsSection).getByText('Sales')).toBeInTheDocument()
    expect(within(metricsSection).getByText('Cash received')).toBeInTheDocument()
    expect(within(metricsSection).queryByText('Gross profit')).not.toBeInTheDocument()
    expect(within(metricsSection).queryByText('Operating profit')).not.toBeInTheDocument()
  })

  it('renders DefinitionsPage and both new threshold settings in SettingsPage', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn(async (input: RequestInfo | URL) => {
        const url = String(input)
        if (url.includes('/auth/me')) {
          return new Response(JSON.stringify(ownerUser), { status: 200 })
        }
        if (url.includes('/reports/definitions')) {
          return new Response(
            JSON.stringify([
              { id: 'cash_received', term: 'Cash received (net)', formula: 'Payments - refunds', recognitionTiming: 'Event date', scopeNote: 'Does not track expense payouts.' },
            ]),
            { status: 200 },
          )
        }
        if (url.includes('/settings')) {
          return new Response(
            JSON.stringify({
              groups: {
                THRESHOLDS: [
                  { key: 'threshold.margin_min_units', label: 'Margin minimum units', type: 'INTEGER', value: '5', defaultValue: '5', readOnly: false },
                  { key: 'threshold.expense_growth_percent', label: 'Expense growth percent', type: 'DECIMAL', value: '25', defaultValue: '25', readOnly: false },
                ],
              },
            }),
            { status: 200 },
          )
        }
        return new Response(JSON.stringify([]), { status: 200 })
      }),
    )

    render(
      <QueryClientProvider client={createClient()}>
        <SessionProvider>
          <MemoryRouter>
            <DefinitionsPage />
            <SettingsPage />
          </MemoryRouter>
        </SessionProvider>
      </QueryClientProvider>,
    )

    expect(await screen.findByText('Cash received (net)')).toBeInTheDocument()
    expect(screen.getByText(/Does not track expense payouts/)).toBeInTheDocument()
    expect(await screen.findByLabelText(/Margin minimum units/)).toBeInTheDocument()
    expect(await screen.findByLabelText(/Expense growth percent/)).toBeInTheDocument()
  })
})
