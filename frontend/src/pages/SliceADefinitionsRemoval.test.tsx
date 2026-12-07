import { beforeEach, describe, expect, it, vi } from 'vitest'
import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes, useLocation } from 'react-router-dom'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import App from '../App'
import { SessionProvider } from '../session/SessionProvider'
import { ToastProvider } from '../components/ui'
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
  ],
}

function LocationProbe() {
  const location = useLocation()
  return <div data-testid="current-path">{location.pathname}</div>
}

function stubOverviewFetch(requestedUrls: string[]) {
  vi.stubGlobal(
    'fetch',
    vi.fn(async (input: RequestInfo | URL) => {
      const url = String(input)
      requestedUrls.push(url)
      if (url.includes('/auth/me')) {
        return new Response(JSON.stringify(ownerUser), { status: 200 })
      }
      if (url.includes('/auth/status')) {
        return new Response(JSON.stringify({ demoMode: false }), { status: 200 })
      }
      if (url.includes('/reports/overview')) {
        return new Response(
          JSON.stringify({
            range: { from: '2026-12-01', to: '2026-12-07', days: 7, previousFrom: '2026-11-24', previousTo: '2026-11-30', weeklyTrend: false },
            scope: { locationId: null, locationCode: 'COMPANY', locationName: 'Company', companyScope: true, visibleLocationIds: [] },
            permissions: { canSeeSales: true, canSeeCosts: true, canSeeProfit: true, canSeeCompany: true, canSeeEmployeePay: true },
            kpis: {
              netSales: { current: 1000, previous: 900, delta: 100, percentChange: 11.1 },
              posSalesCount: 2,
              onlineOrdersShippedCount: 0,
              grossProfit: { current: 400, previous: 350, delta: 50, percentChange: 14.3 },
              grossMarginPercent: 40,
              operatingProfit: { current: 250, previous: 200, delta: 50, percentChange: 25 },
              operatingMarginPercent: 25,
              operatingExpenses: { current: 150, previous: 150, delta: 0, percentChange: 0 },
              cashReceived: { current: 1000, previous: 900, delta: 100, percentChange: 11.1 },
            },
            trend: [],
          }),
          { status: 200 },
        )
      }
      if (url.includes('/reports/branches')) {
        return new Response(JSON.stringify({ range: {}, sortMetric: 'NET_SALES', ascending: false, canSeeProfit: true, branches: [] }), { status: 200 })
      }
      if (url.includes('/reports/products')) {
        return new Response(JSON.stringify({ range: {}, scope: {}, sort: 'NET_SALES', ascending: false, canSeeProfit: true, totalMatching: 0, products: [] }), { status: 200 })
      }
      if (url.includes('/reports/debts')) {
        return new Response(JSON.stringify({}), { status: 200 })
      }
      if (url.includes('/reports/stock')) {
        return new Response(JSON.stringify({ scope: {}, canSeeCosts: true, onHandUnits: 0, inInspectionUnits: 0, unitsWithCouriers: 0, inTransitUnits: 0, stockValueAtCost: 0, deadStockCount: 0, overstockedCount: 0, byLocation: [], flaggedItems: [] }), { status: 200 })
      }
      if (url.includes('/reports/orders-performance')) {
        return new Response(JSON.stringify({ range: {}, scope: {}, totalCreated: 0, pendingConfirmation: 0, followUp: 0, confirmed: 0, declined: 0, cancelled: 0, readyToShip: 0, shipped: 0, delivered: 0, refused: 0, returned: 0, channels: [], couriers: [] }), { status: 200 })
      }
      if (url.includes('/action-center')) {
        return new Response(JSON.stringify({ totalCount: 0, highCount: 0, mediumCount: 0, lowCount: 0, items: [] }), { status: 200 })
      }
      return new Response(JSON.stringify({ status: 'UP', database: { status: 'UP' } }), { status: 200 })
    }),
  )
}

describe('Phase 10 Slice A: Definitions page removal', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
  })

  it('removes Definitions from the sidebar and shows static KPI popover with Learn more link without calling /reports/definitions', async () => {
    const user = userEvent.setup()
    const requestedUrls: string[] = []
    stubOverviewFetch(requestedUrls)

    render(
      <QueryClientProvider client={createClient()}>
        <SessionProvider>
          <ToastProvider>
            <MemoryRouter initialEntries={['/']}>
              <App />
            </MemoryRouter>
          </ToastProvider>
        </SessionProvider>
      </QueryClientProvider>,
    )

    expect((await screen.findAllByText('৳ 1,000.00')).length).toBeGreaterThanOrEqual(1)
    const nav = screen.getByRole('navigation', { name: 'Main' })
    expect(within(nav).queryByRole('link', { name: /definitions/i })).not.toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: 'About Sales' }))
    const dialog = await screen.findByRole('dialog', { name: 'Sales' })
    expect(within(dialog).getByText(/completed counter sales/i)).toBeInTheDocument()
    expect(within(dialog).getByRole('link', { name: 'Learn more' })).toHaveAttribute('href', '/about/reports-numbers')
    expect(requestedUrls.some((u) => u.includes('/definitions'))).toBe(false)
  })

  it('redirects old /definitions and /reports/definitions URLs to Help center', async () => {
    stubOverviewFetch([])

    for (const oldPath of ['/definitions', '/reports/definitions']) {
      const rendered = render(
        <QueryClientProvider client={createClient()}>
          <SessionProvider>
            <ToastProvider>
              <MemoryRouter initialEntries={[oldPath]}>
                <Routes>
                  <Route path="/about/*" element={<LocationProbe />} />
                  <Route path="*" element={<App />} />
                </Routes>
              </MemoryRouter>
            </ToastProvider>
          </SessionProvider>
        </QueryClientProvider>,
      )

      const probe = await screen.findByTestId('current-path')
      expect(probe.textContent).toBe('/about/reports-numbers')
      rendered.unmount()
    }
  })
})
