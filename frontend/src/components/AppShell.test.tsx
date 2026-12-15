import { describe, expect, it, vi, beforeEach } from 'vitest'
import { act, render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes } from 'react-router-dom'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import AppShell from './AppShell'
import { SessionProvider } from '../session/SessionProvider'
import type { CurrentUser } from '../api/models'

const staffUser: CurrentUser = {
  id: 'u-1',
  username: 'cashier.one',
  fullName: 'Ayesha Rahman',
  email: null,
  accountType: 'STAFF',
  mustChangePassword: false,
  isDemo: false,
  employeeCode: 'EMP-10',
  maxDiscountPercent: '5.00',
  locations: [{ id: 'loc-1' }],
  permissions: [
    {
      code: 'LOCATION_VIEW',
      module: 'USERS_AND_ACCESS',
      description: 'View locations',
      scope: 'LOCATION',
      locationIds: ['loc-1'],
    },
  ],
}

function renderShell(routes: Record<string, { status?: number; body: unknown }>) {
  const fetchMock = vi.fn(async (input: RequestInfo | URL) => {
    const url = String(input)
    const match = Object.keys(routes).find((key) => url.includes(key))
    const entry = match ? routes[match] : { status: 200, body: {} }
    const status = entry.status ?? 200
    return {
      ok: status >= 200 && status < 300,
      status,
      headers: new Headers(),
      text: async () => JSON.stringify(entry.body),
      json: async () => entry.body,
    } as unknown as Response
  })
  vi.stubGlobal('fetch', fetchMock)

  const client = new QueryClient({
    defaultOptions: { queries: { retry: false, gcTime: 0, staleTime: 0 } },
  })

  return render(
    <QueryClientProvider client={client}>
      <SessionProvider>
        <MemoryRouter initialEntries={['/']}>
          <Routes>
            <Route element={<AppShell />}>
              <Route index element={<p>Dashboard content</p>} />
            </Route>
          </Routes>
        </MemoryRouter>
      </SessionProvider>
    </QueryClientProvider>,
  )
}

describe('AppShell', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
  })

  it('displays business name from /auth/me, demo banner when enabled, and permission-filtered nav', async () => {
    renderShell({
      '/auth/status': {
        body: { setupRequired: false, demoMode: true },
      },
      '/auth/me': { body: { ...staffUser, businessName: 'Northline Outfitters' } },
      '/health': {
        body: {
          status: 'UP',
          service: 'merqo',
          time: '2026-11-20T12:00:00Z',
          businessTime: '2026-11-20T18:00:00',
          database: { status: 'UP' },
        },
      },
    })

    expect(await screen.findByText('Northline Outfitters')).toBeInTheDocument()
    expect(screen.getByText(/DEMO MODE/)).toBeInTheDocument()
    expect(screen.getByText('Skip to content')).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Locations' })).toBeInTheDocument()
    expect(screen.queryByRole('link', { name: 'People' })).not.toBeInTheDocument()
    expect(screen.queryByRole('link', { name: 'Settings' })).not.toBeInTheDocument()

    // User menu opens with Change password and Sign out
    await userEvent.click(screen.getByRole('button', { name: /Ayesha Rahman/ }))
    expect(screen.getByRole('menuitem', { name: 'Change password' })).toBeInTheDocument()
    expect(screen.getByRole('menuitem', { name: 'Sign out' })).toBeInTheDocument()
  })

  it('shows offline banner when browser loses connection', async () => {
    renderShell({
      '/auth/status': {
        body: { setupRequired: false, demoMode: false },
      },
      '/auth/me': { body: { ...staffUser, businessName: 'Northline Outfitters' } },
      '/health': {
        body: {
          status: 'UP',
          service: 'merqo',
          time: '2026-11-20T12:00:00Z',
          businessTime: '2026-11-20T18:00:00',
          database: { status: 'UP' },
        },
      },
    })

    await screen.findByText('Northline Outfitters')
    act(() => {
      window.dispatchEvent(new Event('offline'))
    })

    await waitFor(() => {
      expect(screen.getByText(/Offline: connection lost/i)).toBeInTheDocument()
    })
    act(() => {
      window.dispatchEvent(new Event('online'))
    })
  })

  it('highlights only the clicked sidebar nav item across query-tab and nested route groups', async () => {
    const ownerUser: CurrentUser = {
      id: 'u-owner',
      username: 'owner',
      fullName: 'Demo Owner',
      email: null,
      accountType: 'OWNER',
      mustChangePassword: false,
      isDemo: true,
      employeeCode: null,
      maxDiscountPercent: '100.00',
      locations: [{ id: 'loc-1' }],
      permissions: [
        'SHIPMENT_VIEW',
        'PAYMENT_VIEW',
        'PAYMENT_VERIFY',
        'REFUND_REQUEST',
        'COD_SETTLEMENT_MANAGE',
        'INVENTORY_VIEW',
        'STOCK_COUNT',
        'INVENTORY_ADJUST',
        'SUPPLIER_VIEW',
        'PO_CREATE',
        'PO_APPROVE',
        'PO_RECEIVE',
        'SETTINGS_VIEW',
      ].map((code) => ({
        code,
        module: 'ALL',
        description: code,
        scope: 'ALL',
        locationIds: [],
      })),
    }

    const fetchMock = vi.fn(async (input: RequestInfo | URL) => {
      const url = String(input)
      const body = url.includes('/auth/me')
        ? ownerUser
        : url.includes('/auth/status')
          ? { setupRequired: false, demoMode: false, businessName: 'Merqo' }
          : url.includes('/health')
            ? { status: 'UP', service: 'merqo', time: '2026-12-04T00:00:00Z', businessTime: '2026-12-04T06:00:00', database: { status: 'UP' } }
            : {}
      return {
        ok: true,
        status: 200,
        headers: new Headers(),
        text: async () => JSON.stringify(body),
        json: async () => body,
      } as unknown as Response
    })
    vi.stubGlobal('fetch', fetchMock)

    const client = new QueryClient({
      defaultOptions: { queries: { retry: false, gcTime: 0, staleTime: 0 } },
    })

    render(
      <QueryClientProvider client={client}>
        <SessionProvider>
          <MemoryRouter initialEntries={['/']}>
            <Routes>
              <Route element={<AppShell />}>
                <Route index element={<p>Home</p>} />
                <Route path="shipping" element={<p>Shipping</p>} />
                <Route path="payments" element={<p>Payments</p>} />
                <Route path="inventory/*" element={<p>Inventory</p>} />
                <Route path="purchase-orders/*" element={<p>POs</p>} />
                <Route path="settings/*" element={<p>Settings</p>} />
              </Route>
            </Routes>
          </MemoryRouter>
        </SessionProvider>
      </QueryClientProvider>,
    )

    // 1. Shipping tabs (?tab=...) highlight ONLY clicked item
    await userEvent.click(await screen.findByRole('link', { name: 'Ready to ship' }))
    expect(screen.getByRole('link', { name: 'Ready to ship' })).toHaveClass('bg-merqo-50')
    for (const sibling of ['In transit', 'Delivered', 'Returns', 'Exceptions']) {
      expect(screen.getByRole('link', { name: sibling })).not.toHaveClass('bg-merqo-50')
    }

    // 2. Payments tabs (?tab=...) highlight ONLY clicked item
    await userEvent.click(screen.getByRole('link', { name: 'To verify' }))
    expect(screen.getByRole('link', { name: 'To verify' })).toHaveClass('bg-merqo-50')
    for (const sibling of ['Payments & history', 'Refunds', 'COD & settlements']) {
      expect(screen.getByRole('link', { name: sibling })).not.toHaveClass('bg-merqo-50')
    }

    // 3. Nested path siblings highlight ONLY exact/longest matching nav item
    await userEvent.click(screen.getByRole('link', { name: 'Stock counts' }))
    expect(screen.getByRole('link', { name: 'Stock counts' })).toHaveClass('bg-merqo-50')
    expect(screen.getByRole('link', { name: 'Stock' })).not.toHaveClass('bg-merqo-50')

    await userEvent.click(screen.getByRole('link', { name: 'Quick purchase' }))
    expect(screen.getByRole('link', { name: 'Quick purchase' })).toHaveClass('bg-merqo-50')
    expect(screen.getByRole('link', { name: 'Purchase orders' })).not.toHaveClass('bg-merqo-50')

    await userEvent.click(screen.getByRole('link', { name: 'Integration keys' }))
    expect(screen.getByRole('link', { name: 'Integration keys' })).toHaveClass('bg-merqo-50')
    expect(screen.getByRole('link', { name: 'Settings' })).not.toHaveClass('bg-merqo-50')
  })

  it('renders brand logos, closes mobile drawer on navigation/backdrop/Escape, locks scroll, and scrolls home on store button click', async () => {
    const ownerUser: CurrentUser = {
      id: 'u-owner',
      username: 'owner',
      fullName: 'Demo Owner',
      email: null,
      accountType: 'OWNER',
      mustChangePassword: false,
      isDemo: true,
      employeeCode: null,
      maxDiscountPercent: '100.00',
      locations: [{ id: 'loc-1' }],
      permissions: [
        'SHIPMENT_VIEW',
        'PAYMENT_VIEW',
        'SETTINGS_VIEW',
      ].map((code) => ({
        code,
        module: 'ALL',
        description: code,
        scope: 'ALL',
        locationIds: [],
      })),
    }

    const scrollToSpy = vi.fn()
    vi.stubGlobal('scrollTo', scrollToSpy)

    const fetchMock = vi.fn(async (input: RequestInfo | URL) => {
      const url = String(input)
      const body = url.includes('/auth/me')
        ? { ...ownerUser, businessName: 'Merqo Demo Store' }
        : url.includes('/auth/status')
          ? { setupRequired: false, demoMode: true }
          : url.includes('/health')
            ? {
                status: 'UP',
                service: 'merqo',
                time: '2026-12-04T00:00:00Z',
                businessTime: '2026-12-04T06:00:00',
                database: { status: 'UP' },
              }
            : {}
      return {
        ok: true,
        status: 200,
        headers: new Headers(),
        text: async () => JSON.stringify(body),
        json: async () => body,
      } as unknown as Response
    })
    vi.stubGlobal('fetch', fetchMock)

    const client = new QueryClient({
      defaultOptions: { queries: { retry: false, gcTime: 0, staleTime: 0 } },
    })

    render(
      <QueryClientProvider client={client}>
        <SessionProvider>
          <MemoryRouter initialEntries={['/shipping?tab=IN_TRANSIT']}>
            <Routes>
              <Route element={<AppShell />}>
                <Route index element={<p>Dashboard view</p>} />
                <Route path="shipping" element={<p>Shipping view</p>} />
              </Route>
            </Routes>
          </MemoryRouter>
        </SessionProvider>
      </QueryClientProvider>,
    )

    // Store button image and sidebar logo present
    const storeHomeLink = await screen.findByRole('link', { name: 'Merqo Demo Store — Home' })
    const storeImg = storeHomeLink.querySelector('img')
    expect(storeImg).toHaveAttribute('src', '/store-button.png')
    expect(screen.getByAltText('Merqo logo')).toHaveAttribute('src', '/logo.png')

    // Open mobile drawer
    await userEvent.click(screen.getByRole('button', { name: 'Toggle navigation menu' }))
    const drawer = screen.getByRole('dialog', { name: 'Mobile navigation' })
    expect(drawer).toBeInTheDocument()
    expect(document.body.style.overflow).toBe('hidden')
    const scrollContainer = drawer.querySelector('.overflow-y-auto')
    expect(scrollContainer).toHaveClass('touch-pan-y', 'overscroll-contain')

    // Clicking backdrop closes drawer and unlocks body scroll
    await userEvent.click(screen.getByTestId('mobile-sidebar-backdrop'))
    expect(screen.queryByRole('dialog', { name: 'Mobile navigation' })).not.toBeInTheDocument()
    expect(document.body.style.overflow).toBe('')

    // Re-open and close with Escape
    await userEvent.click(screen.getByRole('button', { name: 'Toggle navigation menu' }))
    expect(screen.getByRole('dialog', { name: 'Mobile navigation' })).toBeInTheDocument()
    await userEvent.keyboard('{Escape}')
    expect(screen.queryByRole('dialog', { name: 'Mobile navigation' })).not.toBeInTheDocument()

    // Re-open and click same-path query tab link inside mobile drawer -> closes drawer
    await userEvent.click(screen.getByRole('button', { name: 'Toggle navigation menu' }))
    const drawerLinks = screen.getAllByRole('link', { name: 'Ready to ship' })
    await userEvent.click(drawerLinks[drawerLinks.length - 1])
    expect(screen.queryByRole('dialog', { name: 'Mobile navigation' })).not.toBeInTheDocument()

    // Clicking store button from another route navigates to "/" and scrolls to top; clicking again on "/" also scrolls to top
    await userEvent.click(storeHomeLink)
    expect(await screen.findByText('Dashboard view')).toBeInTheDocument()
    expect(scrollToSpy).toHaveBeenCalledTimes(1)

    await userEvent.click(storeHomeLink)
    expect(scrollToSpy).toHaveBeenCalledTimes(2)
  })

  it('shows dynamic business name from /auth/me visibly across desktop and mobile and falls back when blank', async () => {
    renderShell({
      '/auth/status': {
        body: { setupRequired: false, demoMode: true },
      },
      '/auth/me': { body: { ...staffUser, businessName: '   ' } },
      '/health': {
        body: {
          status: 'UP',
          service: 'merqo',
          time: '2026-11-20T12:00:00Z',
          businessTime: '2026-11-20T18:00:00',
          database: { status: 'UP' },
        },
      },
    })

    const homeLink = await screen.findByRole('link', { name: 'Merqo — Home' })
    expect(homeLink).toHaveTextContent('Merqo')
    const nameSpan = homeLink.querySelector('span')
    expect(nameSpan).not.toHaveClass('sr-only')
  })

  it('shows Monoform in the signed-in header when /auth/me returns Monoform, and fixed Merqo during forced password change or logged-out NotFound', async () => {
    const first = renderShell({
      '/auth/status': { body: { setupRequired: false, demoMode: false } },
      '/auth/me': { body: { ...staffUser, businessName: 'Monoform' } },
      '/health': { body: { status: 'UP', database: { status: 'UP' } } },
    })

    expect(await screen.findByRole('link', { name: 'Monoform — Home' })).toHaveTextContent('Monoform')
    first.unmount()

    // Forced password change never displays the business setting
    const second = renderShell({
      '/auth/status': { body: { setupRequired: false, demoMode: false } },
      '/auth/me': { body: { ...staffUser, mustChangePassword: true, businessName: 'Monoform' } },
      '/health': { body: { status: 'UP', database: { status: 'UP' } } },
    })

    await screen.findByText('Ayesha Rahman')
    expect(screen.getAllByRole('link', { name: 'Merqo — Home' }).length).toBeGreaterThanOrEqual(1)
    expect(screen.queryByRole('link', { name: 'Monoform — Home' })).not.toBeInTheDocument()
    second.unmount()

    // Logged-out view inside shell never displays the business setting
    renderShell({
      '/auth/status': { body: { setupRequired: false, demoMode: false } },
      '/auth/me': { status: 401, body: { errorCode: 'UNAUTHENTICATED' } },
      '/health': { body: { status: 'UP', database: { status: 'UP' } } },
    })

    await waitFor(() => {
      expect(screen.queryByRole('link', { name: 'Monoform — Home' })).not.toBeInTheDocument()
    })
    expect(screen.getByRole('link', { name: 'Merqo — Home' })).toBeInTheDocument()
  })

  it('displays business.name in header when business object is provided by /auth/me', async () => {
    renderShell({
      '/auth/status': { body: { setupRequired: false, demoMode: false } },
      '/auth/me': {
        body: {
          ...staffUser,
          businessName: undefined,
          business: {
            id: 'biz-1',
            name: 'Atlas Apparel',
            slug: 'atlas-apparel',
            planCode: 'TRIAL',
            status: 'ACTIVE',
          },
        },
      },
      '/health': { body: { status: 'UP', database: { status: 'UP' } } },
    })

    expect(
      await screen.findByRole('link', { name: 'Atlas Apparel — Home' }),
    ).toHaveTextContent('Atlas Apparel')
  })
})
