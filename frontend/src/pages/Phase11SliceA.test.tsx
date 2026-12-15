import { beforeEach, describe, expect, it, vi } from 'vitest'
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes } from 'react-router-dom'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import AllocationPage from './AllocationPage'
import CostsPage from './CostsPage'
import ReportsPage from './ReportsPage'
import PromotionsPage from './PromotionsPage'
import SupplierDetailPage from './SupplierDetailPage'
import PurchaseOrdersPage from './PurchaseOrdersPage'
import PurchaseOrderEditorPage from './PurchaseOrderEditorPage'
import QuickPurchasePage from './QuickPurchasePage'
import SalesHistoryPage from './SalesHistoryPage'
import PosPage from './PosPage'
import PaymentsPage from './PaymentsPage'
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
  email: null,
  accountType: 'OWNER',
  mustChangePassword: false,
  isDemo: true,
  employeeCode: null,
  maxDiscountPercent: '100.00',
  locations: [{ id: 'loc-dm' }, { id: 'loc-wh' }],
  permissions: [
    { code: 'FINANCE_REPORT_VIEW', module: 'FINANCE', description: '', scope: 'ALL', locationIds: [] },
    { code: 'COST_VIEW', module: 'FINANCE', description: '', scope: 'ALL', locationIds: [] },
    { code: 'COST_EDIT_VARIABLE', module: 'FINANCE', description: '', scope: 'ALL', locationIds: [] },
    { code: 'COST_EDIT_FIXED', module: 'FINANCE', description: '', scope: 'ALL', locationIds: [] },
    { code: 'DASHBOARD_COMPANY_VIEW', module: 'FINANCE', description: '', scope: 'ALL', locationIds: [] },
    { code: 'DISCOUNT_MANAGE', module: 'CATALOG', description: '', scope: 'ALL', locationIds: [] },
    { code: 'SUPPLIER_VIEW', module: 'PROCUREMENT', description: '', scope: 'ALL', locationIds: [] },
    { code: 'SUPPLIER_MANAGE', module: 'PROCUREMENT', description: '', scope: 'ALL', locationIds: [] },
    { code: 'PO_CREATE', module: 'PROCUREMENT', description: '', scope: 'ALL', locationIds: [] },
    { code: 'PO_APPROVE', module: 'PROCUREMENT', description: '', scope: 'ALL', locationIds: [] },
    { code: 'PO_RECEIVE', module: 'PROCUREMENT', description: '', scope: 'ALL', locationIds: [] },
    { code: 'POS_SELL', module: 'POS', description: '', scope: 'ALL', locationIds: [] },
    { code: 'POS_CASH_SESSION', module: 'POS', description: '', scope: 'ALL', locationIds: [] },
    { code: 'PAYMENT_VIEW', module: 'PAYMENTS', description: '', scope: 'ALL', locationIds: [] },
    { code: 'COD_SETTLEMENT_MANAGE', module: 'PAYMENTS', description: '', scope: 'ALL', locationIds: [] },
  ],
}

function renderWithProviders(ui: React.ReactNode, initialEntries: string[] = ['/']) {
  return render(
    <QueryClientProvider client={createClient()}>
      <SessionProvider>
        <ToastProvider>
          <MemoryRouter initialEntries={initialEntries}>{ui}</MemoryRouter>
        </ToastProvider>
      </SessionProvider>
    </QueryClientProvider>,
  )
}

describe('Phase 11 Slice A: allocation rule save and date/month input sweep', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
  })

  it('submits AllocationPage for EQUAL, BY_SALES, and CUSTOM_PERCENT (exact 100%) matching backend enum and month format', async () => {
    const user = userEvent.setup()
    const savedBodies: Array<Record<string, unknown>> = []

    vi.stubGlobal(
      'fetch',
      vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
        const url = String(input)
        if (url.includes('/auth/me')) return new Response(JSON.stringify(ownerUser), { status: 200 })
        if (url.includes('/costs/allocation/preview')) {
          return new Response(
            JSON.stringify({
              month: '2026-12',
              centralTotal: 10000,
              method: 'EQUAL',
              ruleEffectiveMonth: '2026-11',
              allocations: [
                { locationId: 'loc-dm', locationCode: 'DM', locationName: 'Dhanmondi', netSalesInMonth: 50000, percent: 50, amount: 5000 },
                { locationId: 'loc-mp', locationCode: 'MP', locationName: 'Mirpur', netSalesInMonth: 50000, percent: 50, amount: 5000 },
              ],
            }),
            { status: 200 },
          )
        }
        if (url.includes('/costs/allocation') && init?.method === 'POST') {
          const body = JSON.parse(String(init.body)) as Record<string, unknown>
          savedBodies.push(body)
          return new Response(
            JSON.stringify({
              id: `rule-${savedBodies.length}`,
              effectiveMonth: body.effectiveMonth,
              method: body.method,
              shares: body.shares ?? [],
              setBy: 'u-owner',
              setAt: '2026-12-01T00:00:00Z',
            }),
            { status: 201 },
          )
        }
        if (url.includes('/costs/allocation')) {
          return new Response(
            JSON.stringify({
              currentRule: {
                id: 'r0',
                effectiveMonth: '2026-11',
                method: 'EQUAL',
                note: null,
                setBy: 'u-owner',
                setByName: 'Store Owner',
                setAt: '2026-11-01T00:00:00Z',
                shares: [],
              },
              history: [],
              targets: [
                { id: 'loc-dm', code: 'DM', name: 'Dhanmondi', locationType: 'BRANCH' },
                { id: 'loc-mp', code: 'MP', name: 'Mirpur', locationType: 'BRANCH' },
              ],
            }),
            { status: 200 },
          )
        }
        return new Response(JSON.stringify({}), { status: 200 })
      }),
    )

    renderWithProviders(<AllocationPage />)

    expect(await screen.findByText(/EQUAL \(from 2026-11\)/)).toBeInTheDocument()

    const monthInput = screen.getByLabelText('Effective month')
    await user.clear(monthInput)
    await user.type(monthInput, '2026-12')

    // 1. EQUAL
    await user.click(screen.getByRole('button', { name: 'Save allocation rule' }))
    await waitFor(() => expect(savedBodies).toHaveLength(1))
    expect(savedBodies[0]).toEqual({
      effectiveMonth: '2026-12',
      method: 'EQUAL',
      shares: [],
    })

    // 2. BY_SALES (selected via user-visible option "Proportional to monthly net sales")
    await user.selectOptions(
      screen.getByLabelText('Method'),
      screen.getByRole('option', { name: 'Proportional to monthly net sales' }),
    )
    await user.click(screen.getByRole('button', { name: 'Save allocation rule' }))
    await waitFor(() => expect(savedBodies).toHaveLength(2))
    expect(savedBodies[1]).toEqual({
      effectiveMonth: '2026-12',
      method: 'BY_SALES',
      shares: [],
    })

    // 3. CUSTOM_PERCENT summing to exactly 100
    await user.selectOptions(screen.getByLabelText('Method'), 'CUSTOM_PERCENT')
    await user.type(screen.getByLabelText('Dhanmondi (DM) %'), '65.50')
    await user.type(screen.getByLabelText('Mirpur (MP) %'), '34.50')
    await user.click(screen.getByRole('button', { name: 'Save allocation rule' }))
    await waitFor(() => expect(savedBodies).toHaveLength(3))
    expect(savedBodies[2]).toEqual({
      effectiveMonth: '2026-12',
      method: 'CUSTOM_PERCENT',
      shares: [
        { locationId: 'loc-dm', percent: 65.5 },
        { locationId: 'loc-mp', percent: 34.5 },
      ],
    })
  })

  it('sweeps CostsPage grid entry, schedule, and cost preview month/date formats', async () => {
    const user = userEvent.setup()
    const previews: Array<Record<string, unknown>> = []
    const entries: Array<Record<string, unknown>> = []
    const schedules: Array<Record<string, unknown>> = []

    const gridRow = {
      locationId: 'loc-dm',
      locationCode: 'DM',
      locationName: 'Dhanmondi',
      categoryId: 'cat-elec',
      categoryCode: 'ELECTRICITY',
      categoryLabel: 'Electricity',
      kind: 'VARIABLE',
      employeePay: false,
      employeeId: null,
      employeeName: null,
      amount: 5000,
      source: 'NONE',
      unconfirmed: false,
      scheduledAmount: null,
      entryAmount: null,
      note: null,
      lastSetBy: null,
      lastSetByName: null,
      lastSetAt: null,
      editable: true,
    }

    vi.stubGlobal(
      'fetch',
      vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
        const url = String(input)
        if (url.includes('/auth/me')) return new Response(JSON.stringify(ownerUser), { status: 200 })
        if (url.includes('/costs/grid')) {
          return new Response(
            JSON.stringify({
              month: '2026-12',
              totalEffective: 5000,
              totalConfirmed: 0,
              unconfirmedCount: 0,
              scopes: [{ id: 'loc-dm', code: 'DM', name: 'Dhanmondi', central: false }],
              rows: [gridRow],
              employees: [],
            }),
            { status: 200 },
          )
        }
        if (url.includes('/costs/preview') && init?.method === 'POST') {
          const body = JSON.parse(String(init.body)) as Record<string, unknown>
          previews.push(body)
          return new Response(
            JSON.stringify({
              range: { from: '2026-12-01', to: '2026-12-31', days: 31, previousFrom: '2026-11-01', previousTo: '2026-11-30', weeklyTrend: false },
              scope: { locationId: 'loc-dm', locationCode: 'DM', locationName: 'Dhanmondi', companyScope: false, visibleLocationIds: ['loc-dm'] },
              previewMonth: '2026-12',
              previewAmount: body.amount,
              before: { operatingExpenses: 5000, operatingProfit: 10000, cashMovements: {} },
              after: { operatingExpenses: 6000, operatingProfit: 9000, cashMovements: {} },
              deltaOperatingExpenses: 1000,
              deltaOperatingProfit: -1000,
              deltaOperatingMarginPercent: -1,
            }),
            { status: 200 },
          )
        }
        if (url.includes('/costs/entries') && init?.method === 'PUT') {
          const body = JSON.parse(String(init.body)) as Record<string, unknown>
          entries.push(body)
          return new Response(JSON.stringify({ writeKind: 'ENTRY', month: body.month, unchanged: false, row: gridRow }), { status: 200 })
        }
        if (url.includes('/costs/schedules') && init?.method === 'POST') {
          const body = JSON.parse(String(init.body)) as Record<string, unknown>
          schedules.push(body)
          return new Response(JSON.stringify({ writeKind: 'SCHEDULE', month: body.effectiveMonth, unchanged: false, row: gridRow }), { status: 201 })
        }
        return new Response(JSON.stringify([]), { status: 200 })
      }),
    )

    renderWithProviders(<CostsPage />)

    const billingMonth = await screen.findByLabelText('Billing month')
    await user.clear(billingMonth)
    await user.type(billingMonth, '2026-12')

    await user.click(await screen.findByRole('button', { name: 'Edit Electricity at DM' }))
    const dialog = await screen.findByRole('dialog')
    const amt = within(dialog).getByLabelText('Amount (BDT)')
    await user.clear(amt)
    await user.type(amt, '6000')

    await waitFor(() => expect(previews.length).toBeGreaterThanOrEqual(1))
    expect(previews.at(-1)).toMatchObject({
      from: '2026-12-01',
      to: '2026-12-31',
      month: '2026-12',
      amount: 6000,
    })

    await user.click(within(dialog).getByRole('button', { name: 'Save monthly entry' }))
    await waitFor(() => expect(entries).toHaveLength(1))
    expect(entries[0].month).toBe('2026-12')

    await user.click(await screen.findByRole('button', { name: 'Edit Electricity at DM' }))
    const schedDialog = await screen.findByRole('dialog')
    await user.click(within(schedDialog).getByLabelText(/Effective from this month onward/))
    await user.click(within(schedDialog).getByRole('button', { name: 'Save schedule' }))
    await waitFor(() => expect(schedules).toHaveLength(1))
    expect(schedules[0].effectiveMonth).toBe('2026-12')
  })

  it('sweeps ReportsPage custom date range and PromotionsPage datetime-local inputs', async () => {
    const user = userEvent.setup()
    const reportUrls: string[] = []
    const promoBodies: Array<Record<string, unknown>> = []

    vi.stubGlobal(
      'fetch',
      vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
        const url = String(input)
        if (url.includes('/auth/me')) return new Response(JSON.stringify(ownerUser), { status: 200 })
        if (url.includes('/locations')) {
          return new Response(JSON.stringify([{ id: 'loc-dm', code: 'DM', name: 'Dhanmondi', isActive: true, locationType: 'BRANCH' }]), { status: 200 })
        }
        if (url.includes('/reports/profit-loss')) {
          reportUrls.push(url)
          return new Response(
            JSON.stringify({
              range: { from: '2026-12-01', to: '2026-12-15', days: 15, previousFrom: '2026-11-16', previousTo: '2026-11-30', weeklyTrend: false },
              scope: { locationId: null, locationCode: null, locationName: null, companyScope: true, visibleLocationIds: ['loc-dm'] },
              permissions: { canSeeSales: true, canSeeCosts: true, canSeeProfit: true, canSeeCompany: true, canSeeEmployeePay: true },
              current: { netSales: 1000, deliveryIncome: 0, cashMovements: { netCashReceived: 1000 } },
              previous: { netSales: 1000, deliveryIncome: 0, cashMovements: { netCashReceived: 1000 } },
            }),
            { status: 200 },
          )
        }
        if (url.includes('/promotions') && init?.method === 'POST') {
          const body = JSON.parse(String(init.body)) as Record<string, unknown>
          promoBodies.push(body)
          return new Response(JSON.stringify({ id: 'pr-1', ...body, status: 'SCHEDULED', isEnabled: true }), { status: 201 })
        }
        if (url.includes('/promotions')) return new Response(JSON.stringify([]), { status: 200 })
        if (url.includes('/catalog/products')) {
          return new Response(
            JSON.stringify({
              items: [{ id: 'p1', name: 'Tee', variants: [{ id: 'v1', sku: 'TEE-1', isActive: true, sellingPrice: '500.00' }] }],
              page: 0,
              size: 200,
              totalItems: 1,
              totalPages: 1,
              hasNext: false,
            }),
            { status: 200 },
          )
        }
        if (url.includes('/catalog/variants')) {
          return new Response(JSON.stringify({ items: [{ id: 'v1', sku: 'TEE-1', isActive: true, sellingPrice: '500.00' }], page: 0, size: 200, totalItems: 1, totalPages: 1, hasNext: false }), { status: 200 })
        }
        return new Response(JSON.stringify([]), { status: 200 })
      }),
    )

    const reportsView = renderWithProviders(<ReportsPage />)
    await user.selectOptions(await screen.findByLabelText('Period'), 'CUSTOM')
    const fromInput = screen.getByLabelText('From')
    const toInput = screen.getByLabelText('To')
    await user.clear(fromInput)
    await user.type(fromInput, '2026-12-01')
    await user.clear(toInput)
    await user.type(toInput, '2026-12-15')

    await waitFor(() => expect(reportUrls.some((u) => u.includes('from=2026-12-01') && u.includes('to=2026-12-15'))).toBe(true))
    reportsView.unmount()

    renderWithProviders(<PromotionsPage />)
    await user.click(await screen.findByRole('button', { name: 'New promotion' }))
    await user.type(screen.getByLabelText('Promotion name'), 'Winter Promo')
    const startsInput = screen.getByLabelText('Starts at (optional)')
    const endsInput = screen.getByLabelText('Ends at (optional)')
    await user.type(startsInput, '2026-12-01T10:00')
    await user.type(endsInput, '2026-12-10T22:00')
    await user.click(await screen.findByRole('checkbox', { name: /Tee/ }))
    await user.click(screen.getByRole('button', { name: 'Preview promotion' }))
    await user.click(await screen.findByRole('button', { name: 'Save promotion' }))

    await waitFor(() => expect(promoBodies).toHaveLength(1))
    expect(promoBodies[0].startsAt).toBe(new Date('2026-12-01T10:00').toISOString())
    expect(promoBodies[0].endsAt).toBe(new Date('2026-12-10T22:00').toISOString())
  })

  it('sweeps Supplier purchase history, PurchaseOrders list/editor/QuickPurchase, SalesHistory, PosPage cash session, and PaymentsPage dates', async () => {
    const user = userEvent.setup()
    const supHistoryUrls: string[] = []
    const poListUrls: string[] = []
    const poCreateBodies: Array<Record<string, unknown>> = []
    const quickBodies: Array<Record<string, unknown>> = []
    const salesUrls: string[] = []
    const sessionOpenBodies: Array<Record<string, unknown>> = []
    const sessionCloseBodies: Array<Record<string, unknown>> = []
    const paymentHistoryUrls: string[] = []

    let sessionOpen = false

    vi.stubGlobal(
      'fetch',
      vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
        const url = String(input)
        if (url.includes('/auth/me')) return new Response(JSON.stringify(ownerUser), { status: 200 })
        if (url.includes('/locations')) {
          return new Response(JSON.stringify([{ id: 'loc-dm', code: 'DM', name: 'Dhanmondi', isActive: true, locationType: 'BRANCH' }]), { status: 200 })
        }
        if (url.includes('/suppliers/sup-1/purchase-history')) {
          supHistoryUrls.push(url)
          return new Response(JSON.stringify({ items: [], page: 0, size: 15, totalItems: 0, totalPages: 0, hasNext: false }), { status: 200 })
        }
        if (url.includes('/suppliers/sup-1/products')) return new Response(JSON.stringify([]), { status: 200 })
        if (url.includes('/suppliers/sup-1/orderable-variants')) {
          return new Response(
            JSON.stringify({
              items: [{ id: 'v1', productId: 'p1', productName: 'Tee', sku: 'TEE-1', sellingPrice: 500, isActive: true, suppliedBySupplier: true, isLinked: true, isPreferred: true, lastUnitCost: 200 }],
              page: 0,
              size: 20,
              totalItems: 1,
              totalPages: 1,
              hasNext: false,
            }),
            { status: 200 },
          )
        }
        if (url.includes('/suppliers/sup-1')) {
          return new Response(
            JSON.stringify({
              id: 'sup-1',
              name: 'Dhaka Knit',
              businessName: null,
              contactName: null,
              phone: null,
              whatsappNumber: null,
              email: null,
              address: null,
              notes: null,
              paymentTermsDays: 15,
              isActive: true,
              callUrl: null,
              whatsappUrl: null,
              hasWhatsapp: false,
              categories: [],
              createdAt: '2026-12-01T00:00:00Z',
              updatedAt: '2026-12-01T00:00:00Z',
            }),
            { status: 200 },
          )
        }
        if (url.includes('/suppliers')) {
          return new Response(JSON.stringify([{ id: 'sup-1', name: 'Dhaka Knit', isActive: true, categories: [] }]), { status: 200 })
        }
        if (url.includes('/purchase-orders/quick') && init?.method === 'POST') {
          const body = JSON.parse(String(init.body)) as Record<string, unknown>
          quickBodies.push(body)
          return new Response(
            JSON.stringify({
              id: 'po-q1',
              poNumber: 'PO-001',
              status: 'RECEIVED',
              purchaseOrder: { id: 'po-q1', poNumber: 'PO-001' },
              receipt: { id: 'gr-1', receiptNumber: 'GR-001' },
            }),
            { status: 201 },
          )
        }
        if (url.includes('/purchase-orders') && init?.method === 'POST') {
          const body = JSON.parse(String(init.body)) as Record<string, unknown>
          poCreateBodies.push(body)
          return new Response(JSON.stringify({ id: 'po-1', poNumber: 'PO-002', status: 'DRAFT' }), { status: 201 })
        }
        if (url.includes('/purchase-orders')) {
          poListUrls.push(url)
          return new Response(JSON.stringify([]), { status: 200 })
        }
        if (url.includes('/pos/sessions/current')) {
          return new Response(
            JSON.stringify({
              session: sessionOpen
                ? {
                    id: 'sess-1',
                    sessionNumber: 'CS-001',
                    locationId: 'loc-dm',
                    openingCash: '500.00',
                    expectedCash: '500.00',
                    saleCount: 0,
                    byMethod: [{ method: 'CASH', expected: '500.00', counted: null, difference: null }],
                  }
                : null,
            }),
            { status: 200 },
          )
        }
        if (url.includes('/pos/sessions/sess-1/summary')) {
          return new Response(
            JSON.stringify({
              id: 'sess-1',
              sessionNumber: 'CS-001',
              locationId: 'loc-dm',
              openingCash: '500.00',
              expectedCash: '500.00',
              saleCount: 0,
              byMethod: [{ method: 'CASH', expected: '500.00', counted: null, difference: null }],
            }),
            { status: 200 },
          )
        }
        if (url.includes('/pos/sessions/sess-1/close') && init?.method === 'POST') {
          const body = JSON.parse(String(init.body)) as Record<string, unknown>
          sessionCloseBodies.push(body)
          return new Response(
            JSON.stringify({
              id: 'sess-1',
              sessionNumber: 'CS-001',
              locationId: 'loc-dm',
              openingCash: '500.00',
              expectedCash: '500.00',
              saleCount: 0,
              byMethod: [{ method: 'CASH', expected: '500.00', counted: '500.00', difference: '0.00' }],
            }),
            { status: 200 },
          )
        }
        if (url.includes('/pos/sessions') && init?.method === 'POST') {
          const body = JSON.parse(String(init.body)) as Record<string, unknown>
          sessionOpenBodies.push(body)
          sessionOpen = true
          return new Response(
            JSON.stringify({
              id: 'sess-1',
              sessionNumber: 'CS-001',
              locationId: 'loc-dm',
              openingCash: body.openingCash,
              expectedCash: body.openingCash,
              saleCount: 0,
              byMethod: [],
            }),
            { status: 201 },
          )
        }
        if (url.includes('/pos/sales')) {
          salesUrls.push(url)
          return new Response(JSON.stringify({ items: [], page: 0, size: 20, totalItems: 0, totalPages: 0, hasNext: false }), { status: 200 })
        }
        if (url.includes('/payments/history')) {
          paymentHistoryUrls.push(url)
          return new Response(JSON.stringify({ items: [], page: 0, size: 20, totalItems: 0, totalPages: 0, hasNext: false }), { status: 200 })
        }
        if (url.includes('/payments/summary')) {
          return new Response(JSON.stringify({ totalCount: 0, totalAmount: '0.00', byMethod: [] }), { status: 200 })
        }
        return new Response(JSON.stringify([]), { status: 200 })
      }),
    )

    // 1. Supplier Purchase History dates
    const supView = renderWithProviders(
      <Routes>
        <Route path="/suppliers/:id" element={<SupplierDetailPage />} />
      </Routes>,
      ['/suppliers/sup-1?tab=history'],
    )
    await user.type(await screen.findByLabelText('From date'), '2026-12-01')
    await user.type(screen.getByLabelText('To date'), '2026-12-15')
    await waitFor(() =>
      expect(supHistoryUrls.some((u) => u.includes('fromDate=2026-12-01') && u.includes('toDate=2026-12-15'))).toBe(true),
    )
    supView.unmount()

    // 2. PurchaseOrders list dates
    const poListView = renderWithProviders(<PurchaseOrdersPage />)
    await user.type(await screen.findByLabelText('From'), '2026-12-02')
    await user.type(screen.getByLabelText('To'), '2026-12-16')
    await waitFor(() =>
      expect(poListUrls.some((u) => u.includes('fromDate=2026-12-02') && u.includes('toDate=2026-12-16'))).toBe(true),
    )
    poListView.unmount()

    // 3. PurchaseOrderEditor expectedDate
    const poEditView = renderWithProviders(<PurchaseOrderEditorPage />)
    await screen.findByRole('option', { name: 'Dhaka Knit' })
    await user.selectOptions(screen.getByLabelText('Supplier'), 'sup-1')
    await user.selectOptions(screen.getByLabelText('Destination location'), 'loc-dm')
    await user.type(screen.getByLabelText('Expected date'), '2026-12-20')
    await screen.findByRole('option', { name: /TEE-1/ })
    await user.selectOptions(screen.getByLabelText('Pick variant'), 'v1')
    await user.click(screen.getByRole('button', { name: 'Add line' }))
    await user.click(screen.getByRole('button', { name: 'Save draft' }))
    await waitFor(() => expect(poCreateBodies).toHaveLength(1))
    expect(poCreateBodies[0].expectedDate).toBe('2026-12-20')
    poEditView.unmount()

    // 4. QuickPurchase expectedDate
    const quickView = renderWithProviders(<QuickPurchasePage />)
    await screen.findByRole('option', { name: 'Dhaka Knit' })
    await user.selectOptions(screen.getByLabelText('Supplier'), 'sup-1')
    await user.selectOptions(screen.getByLabelText('Destination'), 'loc-dm')
    await user.type(screen.getByLabelText('Expected date'), '2026-12-22')
    await screen.findByRole('option', { name: /TEE-1/ })
    await user.selectOptions(screen.getByLabelText('Pick variant'), 'v1')
    await user.click(screen.getByRole('button', { name: 'Add line' }))
    await user.click(screen.getByRole('button', { name: 'Complete quick purchase' }))
    await waitFor(() => expect(quickBodies).toHaveLength(1))
    expect(quickBodies[0].expectedDate).toBe('2026-12-22')
    quickView.unmount()

    // 5. SalesHistory dates
    const salesView = renderWithProviders(<SalesHistoryPage />)
    await user.type(await screen.findByLabelText('From date'), '2026-12-03')
    await user.type(screen.getByLabelText('To date'), '2026-12-14')
    await waitFor(() =>
      expect(salesUrls.some((u) => u.includes('fromDate=2026-12-03') && u.includes('toDate=2026-12-14'))).toBe(true),
    )
    salesView.unmount()

    // 6. PosPage open & close cash session
    const posView = renderWithProviders(<PosPage />)
    await user.click(await screen.findByRole('button', { name: 'Open cash session' }))
    const openCashInput = await screen.findByLabelText(/Opening cash float/)
    await user.clear(openCashInput)
    await user.type(openCashInput, '500.00')
    await user.click(screen.getByRole('button', { name: 'Open session' }))
    await waitFor(() => expect(sessionOpenBodies).toHaveLength(1))
    expect(sessionOpenBodies[0]).toEqual({ locationId: 'loc-dm', openingCash: '500.00' })

    await user.click(await screen.findByRole('button', { name: 'Close session' }))
    await user.click(await screen.findByRole('button', { name: 'Close & reconcile' }))
    await waitFor(() => expect(sessionCloseBodies).toHaveLength(1))
    expect(sessionCloseBodies[0]).toMatchObject({ countedCash: '500.00' })
    posView.unmount()

    // 7. PaymentsPage history date range
    renderWithProviders(<PaymentsPage />)
    await user.type(await screen.findByLabelText('From date'), '2026-12-04')
    await user.type(screen.getByLabelText('To date'), '2026-12-15')
    await waitFor(() =>
      expect(paymentHistoryUrls.some((u) => u.includes('fromDate=2026-12-04') && u.includes('toDate=2026-12-15'))).toBe(true),
    )
  })
})
