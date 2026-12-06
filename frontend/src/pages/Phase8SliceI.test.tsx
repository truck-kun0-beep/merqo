import { beforeEach, describe, expect, it, vi } from 'vitest'
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes } from 'react-router-dom'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import AppShell from '../components/AppShell'
import CostsPage from '../pages/CostsPage'
import AllocationPage from '../pages/AllocationPage'
import CapitalPage from '../pages/CapitalPage'
import ReportsPage from '../pages/ReportsPage'
import ActionCenterPage from '../pages/ActionCenterPage'
import { dhakaCurrentMonth, shiftMonth } from '../lib/financeValidation'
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
    { code: 'FINANCE_REPORT_VIEW', module: 'FINANCE', description: '', scope: 'ALL', locationIds: [] },
    { code: 'COST_VIEW', module: 'FINANCE', description: '', scope: 'ALL', locationIds: [] },
    { code: 'COST_EDIT_VARIABLE', module: 'FINANCE', description: '', scope: 'ALL', locationIds: [] },
    { code: 'COST_EDIT_FIXED', module: 'FINANCE', description: '', scope: 'ALL', locationIds: [] },
    { code: 'DASHBOARD_COMPANY_VIEW', module: 'FINANCE', description: '', scope: 'ALL', locationIds: [] },
    { code: 'ACTION_CENTER_VIEW', module: 'FINANCE', description: '', scope: 'ALL', locationIds: [] },
  ],
}

const managerUser: CurrentUser = {
  id: 'u-mgr',
  username: 'manager.dm',
  fullName: 'Branch Manager',
  email: null,
  accountType: 'MANAGER',
  mustChangePassword: false,
  isDemo: true,
  employeeCode: 'MGR-01',
  maxDiscountPercent: '20.00',
  locations: [{ id: 'loc-dm' }],
  permissions: [
    { code: 'FINANCE_REPORT_VIEW', module: 'FINANCE', description: '', scope: 'LOCATION', locationIds: ['loc-dm'] },
    { code: 'COST_VIEW', module: 'FINANCE', description: '', scope: 'LOCATION', locationIds: ['loc-dm'] },
    { code: 'COST_EDIT_VARIABLE', module: 'FINANCE', description: '', scope: 'LOCATION', locationIds: ['loc-dm'] },
    { code: 'ACTION_CENTER_VIEW', module: 'FINANCE', description: '', scope: 'LOCATION', locationIds: ['loc-dm'] },
  ],
}

const salesOnlyStaff: CurrentUser = {
  id: 'u-staff',
  username: 'sales.staff',
  fullName: 'Sales Staff',
  email: null,
  accountType: 'STAFF',
  mustChangePassword: false,
  isDemo: true,
  employeeCode: 'STF-02',
  maxDiscountPercent: '5.00',
  locations: [{ id: 'loc-dm' }],
  permissions: [
    { code: 'FINANCE_REPORT_VIEW', module: 'FINANCE', description: '', scope: 'LOCATION', locationIds: ['loc-dm'] },
  ],
}

const cashierUser: CurrentUser = {
  id: 'u-cashier',
  username: 'cashier.dm',
  fullName: 'Cashier',
  email: null,
  accountType: 'STAFF',
  mustChangePassword: false,
  isDemo: true,
  employeeCode: 'CSH-01',
  maxDiscountPercent: '5.00',
  locations: [{ id: 'loc-dm' }],
  permissions: [
    { code: 'POS_SELL', module: 'POS', description: '', scope: 'LOCATION', locationIds: ['loc-dm'] },
  ],
}

describe('Phase 8 Slice I: Costs Grid, What-If Preview, Allocation, Capital, Reports & Action Center', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
  })

  it('submits ENTRY vs SCHEDULE accurately, runs debounced what-if preview, enforces old-month note, and omits employee pay for non-owners', async () => {
    const user = userEvent.setup()
    const currentMonth = dhakaCurrentMonth()
    const olderMonth = shiftMonth(currentMonth, -2)
    const entryCalls: Array<{ url: string; body: unknown }> = []
    const scheduleCalls: Array<{ url: string; body: unknown }> = []
    const previewCalls: Array<{ url: string; body: unknown }> = []

    const ownerGridPayload = {
      month: currentMonth,
      totalEffective: 47000,
      totalConfirmed: 7000,
      unconfirmedCount: 1,
      scopes: [
        { id: 'loc-dm', code: 'DM', name: 'Dhanmondi', central: false },
        { id: null, code: 'CENTRAL', name: 'Central shared', central: true },
      ],
      employees: [],
      rows: [
        {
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
          amount: 7000,
          source: 'ENTRY',
          unconfirmed: false,
          scheduledAmount: null,
          entryAmount: 7000,
          note: 'Bill',
          lastSetBy: 'u-owner',
          lastSetByName: 'Store Owner',
          lastSetAt: '2026-11-20T10:00:00Z',
          editable: true,
        },
        {
          locationId: 'loc-dm',
          locationCode: 'DM',
          locationName: 'Dhanmondi',
          categoryId: 'cat-mgr',
          categoryCode: 'MANAGER_PAY',
          categoryLabel: 'Manager Pay',
          kind: 'FIXED',
          employeePay: true,
          employeeId: 'u-mgr',
          employeeName: 'Branch Manager',
          amount: 40000,
          source: 'SCHEDULE',
          unconfirmed: true,
          scheduledAmount: 40000,
          entryAmount: null,
          note: 'Salary',
          lastSetBy: 'u-owner',
          lastSetByName: 'Store Owner',
          lastSetAt: '2026-11-01T10:00:00Z',
          editable: true,
        },
      ],
    }

    let activeActor: CurrentUser = ownerUser
    vi.stubGlobal(
      'fetch',
      vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
        const url = String(input)
        if (url.includes('/auth/me')) return new Response(JSON.stringify(activeActor), { status: 200 })
        if (url.includes('/costs/grid')) {
          if (activeActor.accountType !== 'OWNER') {
            return new Response(
              JSON.stringify({
                ...ownerGridPayload,
                scopes: [{ id: 'loc-dm', code: 'DM', name: 'Dhanmondi', central: false }],
                rows: [ownerGridPayload.rows[0]],
              }),
              { status: 200 },
            )
          }
          return new Response(JSON.stringify(ownerGridPayload), { status: 200 })
        }
        if (url.includes('/costs/preview')) {
          previewCalls.push({ url, body: JSON.parse(String(init?.body ?? '{}')) })
          return new Response(
            JSON.stringify({
              range: { from: `${currentMonth}-01`, to: `${currentMonth}-28`, days: 28, previousFrom: '', previousTo: '', weeklyTrend: false },
              scope: { locationId: 'loc-dm', locationCode: 'DM', locationName: 'Dhanmondi', companyScope: false, visibleLocationIds: ['loc-dm'] },
              previewMonth: currentMonth,
              previewAmount: 8500,
              before: { operatingExpenses: 47000, operatingProfit: 33000, cashMovements: {} },
              after: { operatingExpenses: 48500, operatingProfit: 31500, cashMovements: {} },
              deltaOperatingExpenses: 1500,
              deltaOperatingProfit: -1500,
              deltaOperatingMarginPercent: -1.5,
            }),
            { status: 200 },
          )
        }
        if (url.includes('/costs/entries') && init?.method === 'PUT') {
          const parsed = JSON.parse(String(init.body))
          entryCalls.push({ url, body: parsed })
          return new Response(
            JSON.stringify({ writeKind: 'ENTRY', month: parsed.month, unchanged: false, row: ownerGridPayload.rows[0] }),
            { status: 200 },
          )
        }
        if (url.includes('/costs/schedules') && init?.method === 'POST') {
          const parsed = JSON.parse(String(init.body))
          scheduleCalls.push({ url, body: parsed })
          return new Response(
            JSON.stringify({ writeKind: 'SCHEDULE', month: parsed.effectiveMonth, unchanged: false, row: ownerGridPayload.rows[0] }),
            { status: 201 },
          )
        }
        return new Response(JSON.stringify([]), { status: 200 })
      }),
    )

    const { unmount } = render(
      <QueryClientProvider client={createClient()}>
        <SessionProvider>
          <MemoryRouter>
            <CostsPage />
          </MemoryRouter>
        </SessionProvider>
      </QueryClientProvider>,
    )

    // Owner sees Manager Pay employee row and Central column
    expect(await screen.findByText(/Manager Pay · Branch Manager/)).toBeInTheDocument()
    expect(screen.getByText('CENTRAL')).toBeInTheDocument()

    // Open Electricity edit modal
    await user.click(screen.getByRole('button', { name: 'Edit Electricity at DM' }))
    const dialog = await screen.findByRole('dialog')
    const amountField = within(dialog).getByLabelText('Amount (BDT)')
    await user.clear(amountField)
    await user.type(amountField, '8500')

    // Wait for debounced preview box to call /costs/preview and render before->after
    await waitFor(() => {
      expect(previewCalls.length).toBeGreaterThanOrEqual(1)
    })
    expect(await within(dialog).findByText(/৳ 33,000.00 → ৳ 31,500.00/)).toBeInTheDocument()

    // Save "This month only" -> PUT /costs/entries
    await user.click(within(dialog).getByRole('button', { name: 'Save monthly entry' }))
    await waitFor(() => expect(entryCalls).toHaveLength(1))
    expect(entryCalls[0].body).toMatchObject({
      locationId: 'loc-dm',
      categoryId: 'cat-elec',
      month: currentMonth,
      amount: 8500,
    })

    // Switch to older month -> require note before saving schedule
    const monthPicker = screen.getByLabelText('Billing month')
    await user.clear(monthPicker)
    await user.type(monthPicker, olderMonth)

    await user.click(await screen.findByRole('button', { name: 'Edit Electricity at DM' }))
    const oldDialog = await screen.findByRole('dialog')
    await user.click(within(oldDialog).getByLabelText(/Effective from this month onward/))
    await user.click(within(oldDialog).getByRole('button', { name: 'Save schedule' }))
    expect(await within(oldDialog).findByRole('alert')).toHaveTextContent(
      /explanatory note is required when editing an older month/i,
    )
    expect(scheduleCalls).toHaveLength(0)

    await user.type(within(oldDialog).getByLabelText(/Note/), 'Backdated utility tariff')
    await user.click(within(oldDialog).getByRole('button', { name: 'Save schedule' }))
    await waitFor(() => expect(scheduleCalls).toHaveLength(1))
    expect(scheduleCalls[0].body).toMatchObject({
      locationId: 'loc-dm',
      categoryId: 'cat-elec',
      effectiveMonth: olderMonth,
      amount: 7000,
      note: 'Backdated utility tariff',
    })
    unmount()

    // Manager without COST_EDIT_FIXED never sees Manager Pay or Central column
    activeActor = managerUser
    render(
      <QueryClientProvider client={createClient()}>
        <SessionProvider>
          <MemoryRouter>
            <CostsPage />
          </MemoryRouter>
        </SessionProvider>
      </QueryClientProvider>,
    )
    expect(await screen.findByText('Electricity')).toBeInTheDocument()
    expect(screen.queryByText(/Manager Pay/)).not.toBeInTheDocument()
    expect(screen.queryByText('CENTRAL')).not.toBeInTheDocument()
  })

  it('validates custom allocation percentages sum to 100.00% and records owner-only Capital entries', async () => {
    const user = userEvent.setup()
    const ruleSaves: unknown[] = []
    const capitalSaves: unknown[] = []

    vi.stubGlobal(
      'fetch',
      vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
        const url = String(input)
        if (url.includes('/auth/me')) return new Response(JSON.stringify(ownerUser), { status: 200 })
        if (url.includes('/costs/allocation/preview')) {
          return new Response(
            JSON.stringify({
              month: '2026-11',
              centralTotal: 10000,
              method: 'EQUAL',
              ruleEffectiveMonth: '2026-11',
              allocations: [
                { locationId: 'loc-dm', locationCode: 'DM', locationName: 'Dhanmondi', netSalesInMonth: 60000, percent: 50, amount: 5000 },
                { locationId: 'loc-mp', locationCode: 'MP', locationName: 'Mirpur', netSalesInMonth: 40000, percent: 50, amount: 5000 },
              ],
            }),
            { status: 200 },
          )
        }
        if (url.includes('/costs/allocation') && init?.method === 'POST') {
          const body = JSON.parse(String(init.body))
          ruleSaves.push(body)
          return new Response(
            JSON.stringify({ id: 'r1', effectiveMonth: body.effectiveMonth, method: body.method, shares: [], setBy: 'u-owner', setAt: '2026-11-20T00:00:00Z' }),
            { status: 201 },
          )
        }
        if (url.includes('/costs/allocation')) {
          return new Response(
            JSON.stringify({
              currentRule: null,
              history: [],
              targets: [
                { id: 'loc-dm', code: 'DM', name: 'Dhanmondi', locationType: 'BRANCH' },
                { id: 'loc-mp', code: 'MP', name: 'Mirpur', locationType: 'BRANCH' },
              ],
            }),
            { status: 200 },
          )
        }
        if (url.includes('/capital') && init?.method === 'POST') {
          const body = JSON.parse(String(init.body))
          capitalSaves.push(body)
          return new Response(
            JSON.stringify({ id: 'c1', entryType: body.entryType, amount: body.amount, entryDate: '2026-11-20', note: body.note, setBy: 'u-owner', setAt: '2026-11-20T00:00:00Z' }),
            { status: 201 },
          )
        }
        if (url.includes('/capital')) {
          return new Response(
            JSON.stringify({ totalInvestment: 100000, totalWithdrawal: 0, netCapital: 100000, entries: [] }),
            { status: 200 },
          )
        }
        return new Response(JSON.stringify({}), { status: 200 })
      }),
    )

    render(
      <QueryClientProvider client={createClient()}>
        <SessionProvider>
          <MemoryRouter>
            <AllocationPage />
            <CapitalPage />
          </MemoryRouter>
        </SessionProvider>
      </QueryClientProvider>,
    )

    await user.selectOptions(await screen.findByLabelText('Method'), 'CUSTOM_PERCENT')
    await user.type(screen.getByLabelText('Dhanmondi (DM) %'), '60')
    await user.type(screen.getByLabelText('Mirpur (MP) %'), '30')
    await user.click(screen.getByRole('button', { name: 'Save allocation rule' }))
    expect(await screen.findByText(/must sum to 100.00% \(currently 90.00%\)/)).toBeInTheDocument()
    expect(ruleSaves).toHaveLength(0)

    const mpShare = screen.getByLabelText('Mirpur (MP) %')
    await user.clear(mpShare)
    await user.type(mpShare, '40')
    await user.click(screen.getByRole('button', { name: 'Save allocation rule' }))
    await waitFor(() => expect(ruleSaves).toHaveLength(1))

    // Capital entry
    await user.type(screen.getByLabelText('Amount (BDT)'), '25000')
    await user.type(screen.getByLabelText('Note (required)'), 'Winter stock investment')
    await user.click(screen.getByRole('button', { name: 'Record entry' }))
    await waitFor(() => expect(capitalSaves).toHaveLength(1))
    expect(capitalSaves[0]).toEqual({
      entryType: 'INVESTMENT',
      amount: 25000,
      note: 'Winter stock investment',
    })
  })

  it('enforces sidebar permission gating, CSV button gating in ReportsPage, and ActionCenterPage filters', async () => {
    const user = userEvent.setup()
    let activeActor: CurrentUser = cashierUser
    const acCalls: string[] = []

    vi.stubGlobal(
      'fetch',
      vi.fn(async (input: RequestInfo | URL) => {
        const url = String(input)
        if (url.includes('/auth/me')) return new Response(JSON.stringify(activeActor), { status: 200 })
        if (url.includes('/auth/status')) return new Response(JSON.stringify({ businessName: 'Merqo', demoMode: false }), { status: 200 })
        if (url.includes('/locations')) return new Response(JSON.stringify([{ id: 'loc-dm', code: 'DM', name: 'Dhanmondi', isActive: true }]), { status: 200 })
        if (url.includes('/reports/profit-loss')) {
          return new Response(
            JSON.stringify({
              range: { from: '2026-11-01', to: '2026-11-20', days: 20, previousFrom: '2026-10-12', previousTo: '2026-10-31', weeklyTrend: false },
              scope: { locationId: null, locationCode: null, locationName: null, companyScope: false, visibleLocationIds: ['loc-dm'] },
              permissions: {
                canSeeSales: true,
                canSeeCosts: activeActor.accountType === 'OWNER',
                canSeeProfit: activeActor.accountType === 'OWNER',
                canSeeCompany: activeActor.accountType === 'OWNER',
                canSeeEmployeePay: activeActor.accountType === 'OWNER',
              },
              current: { netSales: 50000, deliveryIncome: 500, cashMovements: { netCashReceived: 48000 } },
              previous: { netSales: 40000, deliveryIncome: 0, cashMovements: { netCashReceived: 40000 } },
            }),
            { status: 200 },
          )
        }
        if (url.includes('/action-center')) {
          acCalls.push(url)
          return new Response(
            JSON.stringify({ totalCount: 1, highCount: 1, mediumCount: 0, lowCount: 0, items: [{ type: 'RESTOCK_NOW', severity: 'HIGH', locationId: 'loc-dm', locationCode: 'DM', title: 'Restock TE-100', detail: '1 left', occurredAt: '2026-11-20T09:00:00Z', entityType: 'VARIANT', entityId: 'v1', targetRoute: '/inventory' }] }),
            { status: 200 },
          )
        }
        return new Response(JSON.stringify({ status: 'UP', database: { status: 'UP', probe: 1 } }), { status: 200 })
      }),
    )

    // 1. Cashier sees zero finance sidebar entries
    const cashierView = render(
      <QueryClientProvider client={createClient()}>
        <SessionProvider>
          <MemoryRouter initialEntries={['/']}>
            <Routes>
              <Route element={<AppShell />}>
                <Route path="*" element={<div>Home</div>} />
              </Route>
            </Routes>
          </MemoryRouter>
        </SessionProvider>
      </QueryClientProvider>,
    )
    await screen.findByText('Home')
    expect(screen.queryByRole('link', { name: 'Reports' })).not.toBeInTheDocument()
    expect(screen.queryByRole('link', { name: 'Monthly costs' })).not.toBeInTheDocument()
    expect(screen.queryByRole('link', { name: 'Capital ledger' })).not.toBeInTheDocument()
    cashierView.unmount()

    // 2. Sales-only staff sees Reports without Export P&L CSV button or profit rows
    activeActor = salesOnlyStaff
    const staffReports = render(
      <QueryClientProvider client={createClient()}>
        <SessionProvider>
          <MemoryRouter initialEntries={['/reports']}>
            <Routes>
              <Route element={<AppShell />}>
                <Route path="/reports" element={<ReportsPage />} />
              </Route>
            </Routes>
          </MemoryRouter>
        </SessionProvider>
      </QueryClientProvider>,
    )
    expect(await screen.findByText('৳ 50,000.00')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Export P&L CSV' })).not.toBeInTheDocument()
    expect(screen.queryByText(/Operating profit/)).not.toBeInTheDocument()
    expect(screen.queryByRole('link', { name: 'Cost allocation' })).not.toBeInTheDocument()
    expect(screen.queryByRole('link', { name: 'Capital ledger' })).not.toBeInTheDocument()
    staffReports.unmount()

    // 3. Owner sees Export P&L CSV, all sidebar finance links, and ActionCenterPage filters work
    activeActor = ownerUser
    render(
      <QueryClientProvider client={createClient()}>
        <SessionProvider>
          <MemoryRouter initialEntries={['/reports']}>
            <Routes>
              <Route element={<AppShell />}>
                <Route path="/reports" element={<ReportsPage />} />
                <Route path="/action-center" element={<ActionCenterPage />} />
              </Route>
            </Routes>
          </MemoryRouter>
        </SessionProvider>
      </QueryClientProvider>,
    )
    expect(await screen.findByRole('button', { name: 'Export P&L CSV' })).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Cost allocation' })).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Capital ledger' })).toBeInTheDocument()

    await user.click(screen.getByRole('link', { name: 'Action center' }))
    expect(await screen.findByText('Restock TE-100')).toBeInTheDocument()
    await user.selectOptions(screen.getByLabelText('Severity'), 'HIGH')
    await waitFor(() => expect(acCalls.some((u) => u.includes('severity=HIGH'))).toBe(true))
  })
})
