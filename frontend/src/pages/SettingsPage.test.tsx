import { describe, expect, it, vi, beforeEach } from 'vitest'
import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes } from 'react-router-dom'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import SettingsPage from '../pages/SettingsPage'
import LoginPage from '../pages/LoginPage'
import AppShell from '../components/AppShell'
import { SessionProvider } from '../session/SessionProvider'
import { SESSION_QUERY_KEY } from '../session/sessionContext'
import type { CurrentUser } from '../api/models'

/**
 * A signed in owner, used as the answer of the session call.
 */
const owner: CurrentUser = {
  id: '11111111-1111-4111-8111-111111111111',
  username: 'owner',
  fullName: 'Demo Owner',
  email: null,
  accountType: 'OWNER',
  mustChangePassword: false,
  isDemo: true,
  employeeCode: null,
  maxDiscountPercent: '0.00',
  locations: [{ id: 'loc-wh' }],
  permissions: [
    {
      code: 'SETTINGS_VIEW',
      module: 'USERS_AND_ACCESS',
      description: 'View business settings',
      scope: 'ALL',
      locationIds: [],
    },
  ],
}

/**
 * The settings the backend answers with.
 */
const settings = {
  groups: {
    BUSINESS: [
      {
        key: 'business.name',
        label: 'Name',
        type: 'TEXT',
        value: 'Merqo Demo Store',
        defaultValue: 'Merqo Demo Store',
        readOnly: false,
      },
    ],
    RECEIPT: [
      {
        key: 'receipt.footer',
        label: 'Footer',
        type: 'TEXT',
        value: 'Thank you.',
        defaultValue: 'Thank you.',
        readOnly: false,
      },
    ],
    TAX: [
      {
        key: 'tax.rate_percent',
        label: 'Rate percent',
        type: 'DECIMAL',
        value: '0',
        defaultValue: '0',
        readOnly: false,
      },
    ],
    THRESHOLDS: [
      {
        key: 'threshold.dead_stock_days',
        label: 'Dead stock days',
        type: 'INTEGER',
        value: '60',
        defaultValue: '60',
        readOnly: false,
      },
    ],
  },
}

/**
 * Builds a query client for a single test.
 *
 * @returns a fresh client with retries switched off
 */
function createTestQueryClient(): QueryClient {
  return new QueryClient({
    defaultOptions: {
      queries: { retry: false, gcTime: 0, staleTime: 0 },
    },
  })
}

/**
 * Builds a fetch double that answers with the given routes.
 *
 * @param routes the answers, keyed by path suffix
 * @returns the mock
 */
function createFetchMock(routes: Record<string, { status?: number; body: unknown }>) {
  return vi.fn(async (input: RequestInfo | URL, _init?: RequestInit) => {
    const url = String(input)
    const key = Object.keys(routes).find((candidate) => url.includes(candidate))
    const route = key ? routes[key] : { status: 404, body: { errorCode: 'NOT_FOUND' } }
    const status = route.status ?? 200
    return {
      ok: status >= 200 && status < 300,
      status,
      statusText: status === 200 ? 'OK' : 'Error',
      headers: new Headers(),
      url,
      text: async () => JSON.stringify(route.body),
      json: async () => route.body,
    } as unknown as Response
  })
}

/**
 * Renders the settings screen with the session provider around it.
 *
 * @returns nothing
 */
function renderSettingsPage() {
  return render(
    <QueryClientProvider client={createTestQueryClient()}>
      <SessionProvider>
        <MemoryRouter initialEntries={['/settings']}>
          <SettingsPage />
        </MemoryRouter>
      </SessionProvider>
    </QueryClientProvider>,
  )
}

describe('SettingsPage', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
  })

  it('shows the settings of every group', async () => {
    vi.stubGlobal(
      'fetch',
      createFetchMock({
        '/settings': { body: settings },
        '/auth/me': { body: owner },
      }),
    )

    renderSettingsPage()

    expect(await screen.findByDisplayValue('Merqo Demo Store')).toBeInTheDocument()
    expect(screen.getByDisplayValue('Thank you.')).toBeInTheDocument()
    expect(screen.getByDisplayValue('60')).toBeInTheDocument()
  })

  it('sends only the changed values to the backend', async () => {
    const fetchMock = createFetchMock({
      '/settings': { body: settings },
      '/auth/me': { body: owner },
    })
    vi.stubGlobal('fetch', fetchMock)

    renderSettingsPage()

    const nameField = await screen.findByDisplayValue('Merqo Demo Store')
    await userEvent.clear(nameField)
    await userEvent.type(nameField, 'Merqo Real Shop')
    await userEvent.click(screen.getByRole('button', { name: 'Save the settings' }))

    await waitFor(() => {
      expect(fetchMock).toHaveBeenCalledWith(
        '/api/v1/settings',
        expect.objectContaining({ method: 'PUT' }),
      )
    })

    const saveCall = fetchMock.mock.calls.find(
      (call) => String(call[0]).includes('/settings') && call[1]?.method === 'PUT',
    )
    const body = JSON.parse((saveCall?.[1] as RequestInit).body as string)
    expect(body.values).toEqual({ 'business.name': 'Merqo Real Shop' })
  })

  it('says when there is nothing to save', async () => {
    vi.stubGlobal(
      'fetch',
      createFetchMock({
        '/settings': { body: settings },
        '/auth/me': { body: owner },
      }),
    )

    renderSettingsPage()

    await screen.findByDisplayValue('Merqo Demo Store')

    expect(screen.getByText('No change to save.')).toBeInTheDocument()
  })

  it('shows the message of the backend when the save is refused', async () => {
    const problem = {
      type: 'about:blank',
      title: 'Unprocessable Content',
      status: 422,
      detail: 'tax.rate_percent must be a number.',
      instance: '/api/v1/settings',
      errorCode: 'VALIDATION_FAILED',
      correlationId: 'abc',
      timestamp: '2026-11-21T08:00:00Z',
      fieldErrors: {},
      errors: [],
    }
    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input)
      const isSave = url.includes('/settings') && init?.method === 'PUT'
      const body = isSave ? problem : url.includes('/settings') ? settings : owner
      const status = isSave ? 422 : 200
      return {
        ok: status >= 200 && status < 300,
        status,
        statusText: isSave ? 'Error' : 'OK',
        headers: new Headers(),
        url,
        text: async () => JSON.stringify(body),
        json: async () => body,
      } as unknown as Response
    })
    vi.stubGlobal('fetch', fetchMock)

    renderSettingsPage()

    const taxField = await screen.findByDisplayValue('0')
    await userEvent.clear(taxField)
    await userEvent.type(taxField, 'not a number')
    await userEvent.click(screen.getByRole('button', { name: 'Save the settings' }))

    await waitFor(() => {
      expect(screen.getByText('The settings were not saved.')).toBeInTheDocument()
    })
    expect(screen.getByText('tax.rate_percent must be a number.')).toBeInTheDocument()
  })

  it('organizes settings into 7 business sections, collapses Advanced, shows units, warns on unsaved edits, and saves only the clicked section', async () => {
    const user = userEvent.setup()
    const fullSettings = {
      groups: {
        BUSINESS: [
          { key: 'business.name', label: 'Store name', type: 'TEXT', value: 'Merqo Demo Store', defaultValue: 'Merqo Demo Store', readOnly: false },
          { key: 'tax.rate_percent', label: 'VAT rate', type: 'DECIMAL', value: '0', defaultValue: '0', readOnly: false },
        ],
        RECEIPT: [
          { key: 'receipt.footer', label: 'Receipt footer', type: 'TEXT', value: 'Thank you.', defaultValue: 'Thank you.', readOnly: false },
        ],
        TAX: [],
        INVENTORY: [
          { key: 'inventory.default_reorder_point', label: 'Default reorder point', type: 'INTEGER', value: '5', defaultValue: '5', readOnly: false },
          { key: 'online.stock_sources', label: 'Online stock source', type: 'STOCK_SOURCE', value: 'DESK_ONLY', defaultValue: 'DESK_ONLY', readOnly: false },
        ],
        THRESHOLDS: [
          { key: 'threshold.dead_stock_days', label: 'Dead stock threshold', type: 'INTEGER', value: '60', defaultValue: '60', readOnly: false },
          { key: 'threshold.supplier_price_rise_percent', label: 'Supplier price rise alert', type: 'DECIMAL', value: '10', defaultValue: '10', readOnly: false },
          { key: 'threshold.unusual_adjustment_value', label: 'Unusual adjustment alert', type: 'AMOUNT', value: '5000.00', defaultValue: '5000.00', readOnly: false },
          { key: 'threshold.unconfirmed_order_hours', label: 'Unconfirmed order timeout', type: 'INTEGER', value: '2', defaultValue: '2', readOnly: false },
          { key: 'payments.verification_overdue_hours', label: 'Verification overdue alert', type: 'INTEGER', value: '24', defaultValue: '24', readOnly: false },
          { key: 'courier.default_weight_kg', label: 'Default parcel weight', type: 'DECIMAL', value: '0.5', defaultValue: '0.5', readOnly: false },
          { key: 'shipping.stale_days', label: 'Stale active shipment threshold', type: 'INTEGER', value: '5', defaultValue: '5', readOnly: false },
          { key: 'procurement.require_po_approval', label: 'Require PO approval', type: 'BOOLEAN', value: 'true', defaultValue: 'true', readOnly: false },
          { key: 'procurement.price_variance_percent', label: 'Price variance note threshold', type: 'DECIMAL', value: '5', defaultValue: '5', readOnly: false },
          { key: 'integration.signature_window_seconds', label: 'Signature time window', type: 'INTEGER', value: '300', defaultValue: '300', readOnly: false },
        ],
      },
    }

    const fetchMock = createFetchMock({
      '/settings': { body: fullSettings },
      '/auth/me': { body: owner },
    })
    vi.stubGlobal('fetch', fetchMock)
    const addListenerSpy = vi.spyOn(window, 'addEventListener')

    renderSettingsPage()

    expect(await screen.findByRole('heading', { name: 'Inventory and profit alerts' })).toBeInTheDocument()
    expect(screen.getByRole('heading', { name: 'Orders and returns' })).toBeInTheDocument()
    expect(screen.getByRole('heading', { name: 'Payments and COD' })).toBeInTheDocument()
    expect(screen.getByRole('heading', { name: 'Shipping' })).toBeInTheDocument()
    expect(screen.getByRole('heading', { name: 'Procurement' })).toBeInTheDocument()
    expect(screen.getByRole('heading', { name: 'Business and receipt' })).toBeInTheDocument()
    expect(screen.getByRole('heading', { name: 'Advanced' })).toBeInTheDocument()

    // Advanced is collapsed by default
    expect(screen.queryByLabelText('Signature time window')).not.toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: 'Show Advanced' }))
    expect(screen.getByText(/Technical settings:/)).toBeInTheDocument()
    expect(screen.getByLabelText('Signature time window')).toBeInTheDocument()

    // Unit suffixes shown
    expect(screen.getAllByText('%').length).toBeGreaterThanOrEqual(2)
    expect(screen.getAllByText('days').length).toBeGreaterThanOrEqual(2)
    expect(screen.getByText('kg')).toBeInTheDocument()
    expect(screen.getByText('৳')).toBeInTheDocument()

    // Modify two different sections, then save ONLY Shipping
    const nameField = screen.getByLabelText('Store name')
    await user.clear(nameField)
    await user.type(nameField, 'Merqo Flagship')

    const staleField = screen.getByLabelText('Stale active shipment threshold')
    await user.clear(staleField)
    await user.type(staleField, '9')

    expect(screen.getByText(/You have unsaved changes \(2 value\(s\) modified\)/)).toBeInTheDocument()
    expect(addListenerSpy.mock.calls.some(([ev]) => ev === 'beforeunload')).toBe(true)

    await user.click(screen.getByRole('button', { name: 'Save Shipping' }))

    await waitFor(() => {
      const saveCall = fetchMock.mock.calls.find(
        (call) => String(call[0]).includes('/settings') && call[1]?.method === 'PUT',
      )
      expect(saveCall).toBeTruthy()
      const body = JSON.parse((saveCall?.[1] as RequestInit).body as string)
      expect(body).toEqual({ values: { 'shipping.stale_days': '9' } })
    })
  })

  it('hides raw technical keys and renders receipt paper width once with a clean label', async () => {
    const technicalSample = {
      groups: {
        BUSINESS: [
          {
            key: 'business.name',
            label: 'Name',
            type: 'TEXT',
            value: 'Merqo Demo Store',
            defaultValue: 'Merqo Demo Store',
            readOnly: false,
          },
        ],
        RECEIPT: [
          {
            key: 'receipt.paper_width_mm',
            label: 'Paper Width Mm',
            type: 'PAPER_WIDTH',
            value: '80',
            defaultValue: '80',
            readOnly: false,
          },
        ],
        TAX: [],
        INVENTORY: [],
        THRESHOLDS: [
          {
            key: 'threshold.refusal_risk_count',
            label: 'Refusal Risk Count',
            type: 'INTEGER',
            value: '2',
            defaultValue: '2',
            readOnly: false,
          },
        ],
      },
    }

    vi.stubGlobal(
      'fetch',
      createFetchMock({
        '/settings': { body: technicalSample },
        '/auth/me': { body: owner },
      }),
    )

    renderSettingsPage()

    const paperWidthSelects = await screen.findAllByLabelText('Receipt paper width')
    expect(paperWidthSelects).toHaveLength(1)
    expect(screen.queryByLabelText('Paper Width Mm')).not.toBeInTheDocument()

    for (const rawKey of [
      'business.name',
      'receipt.paper_width_mm',
      'threshold.refusal_risk_count',
    ]) {
      expect(screen.queryByText(rawKey)).not.toBeInTheDocument()
    }
  })

  it('invalidates /auth/me when saving settings so navigation header updates immediately to Monoform and returns to Merqo after logout', async () => {
    const user = userEvent.setup()
    let savedName = 'Merqo Demo Store'
    let signedIn = true
    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input)
      let body: unknown = {}
      let status = 200
      if (url.includes('/settings') && init?.method === 'PUT') {
        const parsed = JSON.parse(init.body as string) as { values: Record<string, string> }
        if (parsed.values['business.name'] !== undefined) {
          savedName = parsed.values['business.name']
        }
        body = { values: parsed.values }
      } else if (url.includes('/settings')) {
        body = {
          groups: {
            BUSINESS: [
              {
                key: 'business.name',
                label: 'Name',
                type: 'TEXT',
                value: savedName,
                defaultValue: 'Merqo Demo Store',
                readOnly: false,
              },
            ],
            RECEIPT: [],
            TAX: [],
            INVENTORY: [],
            THRESHOLDS: [],
          },
        }
      } else if (url.includes('/auth/logout')) {
        signedIn = false
        status = 204
        body = {}
      } else if (url.includes('/auth/me')) {
        if (!signedIn) {
          status = 401
          body = { errorCode: 'UNAUTHENTICATED' }
        } else {
          body = { ...owner, businessName: savedName }
        }
      } else if (url.includes('/auth/status')) {
        body = { setupRequired: false, demoMode: true }
      } else if (url.includes('/health')) {
        body = { status: 'UP', database: { status: 'UP' } }
      }
      return {
        ok: status >= 200 && status < 300,
        status,
        statusText: status >= 200 && status < 300 ? 'OK' : 'Error',
        headers: new Headers(),
        url,
        text: async () => (status === 204 ? '' : JSON.stringify(body)),
        json: async () => body,
      } as unknown as Response
    })
    vi.stubGlobal('fetch', fetchMock)

    const client = createTestQueryClient()
    const invalidateSpy = vi.spyOn(client, 'invalidateQueries')

    render(
      <QueryClientProvider client={client}>
        <SessionProvider>
          <MemoryRouter initialEntries={['/settings']}>
            <Routes>
              <Route path="/login" element={<LoginPage />} />
              <Route element={<AppShell />}>
                <Route path="settings" element={<SettingsPage />} />
              </Route>
            </Routes>
          </MemoryRouter>
        </SessionProvider>
      </QueryClientProvider>,
    )

    expect(await screen.findByRole('link', { name: 'Merqo Demo Store — Home' })).toBeInTheDocument()

    const nameField = await screen.findByDisplayValue('Merqo Demo Store')
    await user.clear(nameField)
    await user.type(nameField, 'Monoform')
    await user.click(screen.getByRole('button', { name: 'Save the settings' }))

    await waitFor(() => {
      expect(invalidateSpy).toHaveBeenCalledWith({ queryKey: SESSION_QUERY_KEY })
    })
    expect(await screen.findByRole('link', { name: 'Monoform — Home' })).toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: /Demo Owner/ }))
    await user.click(screen.getByRole('menuitem', { name: 'Sign out' }))
    expect(await screen.findByRole('heading', { name: 'Merqo' })).toBeInTheDocument()
  })
})
