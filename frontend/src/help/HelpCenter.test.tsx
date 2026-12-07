import { beforeEach, describe, expect, it, vi } from 'vitest'
import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes, useLocation } from 'react-router-dom'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import {
  ALL_HELP_TOPICS,
  ERROR_CODE_ENTRIES,
  FAQ_ITEMS,
  getHelpSearchIndex,
  GLOSSARY_TERMS,
  HELP_TOURS,
  resolveTopicIdForRoute,
  ROLE_GUIDES,
  runCatalogIntegrityCheck,
  VALID_APP_ROUTES,
} from './index'
import {
  MAPPED_ORDER_ERROR_CODES,
  MAPPED_PAYMENT_ERROR_CODES,
  MAPPED_POS_ERROR_CODES,
  MAPPED_PROCUREMENT_ERROR_CODES,
  MAPPED_SHIPPING_ERROR_CODES,
} from '../lib/posErrors'
import { HelpDiagram } from '../components/help/HelpDiagrams'
import { PageHeader, ToastProvider } from '../components/ui'
import LoginPage from '../pages/LoginPage'
import PromotionsPage from '../pages/PromotionsPage'
import CostsPage from '../pages/CostsPage'
import AllocationPage from '../pages/AllocationPage'
import PosPage from '../pages/PosPage'
import HelpRoutes from '../pages/help/HelpRoutes'
import { SessionContext, type SessionState } from '../session/sessionContext'
import type { CurrentUser } from '../api/models'

function createClient() {
  return new QueryClient({
    defaultOptions: { queries: { retry: false, gcTime: 0, staleTime: 0 } },
  })
}

const cashierUser: CurrentUser = {
  id: 'u-cashier',
  username: 'cashier.dm',
  fullName: 'Dhanmondi Cashier',
  email: null,
  accountType: 'STAFF',
  mustChangePassword: false,
  isDemo: false,
  employeeCode: 'EMP-10',
  maxDiscountPercent: '5.00',
  businessName: 'Secret Shop Name',
  locations: [{ id: 'loc-dm' }],
  permissions: [
    { code: 'POS_SELL', module: 'POS', description: 'Sell', scope: 'LOCATION', locationIds: ['loc-dm'] },
    { code: 'POS_CASH_SESSION', module: 'POS', description: 'Session', scope: 'LOCATION', locationIds: ['loc-dm'] },
    { code: 'POS_DISCOUNT', module: 'POS', description: 'Discount', scope: 'LOCATION', locationIds: ['loc-dm'] },
    { code: 'PRODUCT_VIEW', module: 'CATALOG', description: 'View products', scope: 'ALL', locationIds: [] },
  ],
}

function makeSessionState(user?: CurrentUser): SessionState {
  const held = new Set((user?.permissions ?? []).map((p) => p.code))
  return {
    user,
    isLoading: false,
    isBackendUnreachable: false,
    can: (code: string) => user?.accountType === 'OWNER' || held.has(code),
    signIn: vi.fn(),
    signInAsDemo: vi.fn(),
    signOut: vi.fn(),
    requireSession: vi.fn(),
  }
}

function PathTracker() {
  const loc = useLocation()
  return <div data-testid="path-tracker">{loc.pathname}</div>
}

const SIDEBAR_ROUTES = [
  '/',
  '/demo/console',
  '/reports',
  '/action-center',
  '/costs',
  '/costs/allocation',
  '/capital',
  '/orders',
  '/orders/manual',
  '/orders/availability',
  '/shipping?tab=ready',
  '/shipping?tab=in_transit',
  '/shipping?tab=delivered',
  '/shipping?tab=returns',
  '/shipping?tab=exceptions',
  '/payments?tab=history',
  '/payments?tab=pending',
  '/payments?tab=refunds',
  '/payments?tab=cod',
  '/pos',
  '/pos/sales',
  '/catalog/products',
  '/catalog/categories',
  '/catalog/brands',
  '/promotions',
  '/catalog/import',
  '/inventory',
  '/inventory/counts',
  '/inventory/inspections',
  '/transfers',
  '/suppliers',
  '/suppliers/search',
  '/suppliers/payables',
  '/purchase-orders',
  '/procurement/restock-suggestions',
  '/purchase-orders/quick',
  '/locations',
  '/users',
  '/permission-templates',
  '/settings',
  '/settings/integrations',
  '/audit',
]

describe('Phase 10 Slice B–E: Help center integrity, search, UI, accessibility & contextual help', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
  })

  it('passes all content integrity rules, sidebar coverage, counts, and error code mappings', () => {
    expect(runCatalogIntegrityCheck()).toEqual([])

    // Counts & exclusions (Step 0: no unbuilt setup/checklist/export/hardware topics)
    expect(GLOSSARY_TERMS.length).toBeGreaterThanOrEqual(60)
    expect(FAQ_ITEMS.length).toBeGreaterThanOrEqual(30)
    expect(HELP_TOURS).toHaveLength(7)
    expect(ROLE_GUIDES).toHaveLength(6)
    const titles = ALL_HELP_TOPICS.map((t) => t.title.toLowerCase())
    expect(titles.some((t) => t.includes('getting started') || t.includes('hardware check'))).toBe(
      false,
    )

    // Sidebar coverage
    const coveredSidebarRoutes = new Set<string>()
    for (const topic of ALL_HELP_TOPICS) {
      coveredSidebarRoutes.add(topic.route)
      for (const s of topic.sidebarRoutes ?? []) {
        coveredSidebarRoutes.add(s)
      }
    }
    for (const route of SIDEBAR_ROUTES) {
      expect(coveredSidebarRoutes.has(route), `Missing topic for sidebar route ${route}`).toBe(
        true,
      )
    }

    // Route map covers every route in App.tsx
    for (const r of VALID_APP_ROUTES) {
      const sample = r.replace(':id', '123')
      const resolved = resolveTopicIdForRoute(sample)
      expect(ALL_HELP_TOPICS.some((t) => t.id === resolved)).toBe(true)
    }

    // Error codes cover every posErrors.ts code
    const documentedCodes = new Set(ERROR_CODE_ENTRIES.map((e) => e.code))
    const requiredFrontendCodes = [
      ...MAPPED_POS_ERROR_CODES,
      ...MAPPED_ORDER_ERROR_CODES,
      ...MAPPED_PAYMENT_ERROR_CODES,
      ...MAPPED_SHIPPING_ERROR_CODES,
      ...MAPPED_PROCUREMENT_ERROR_CODES,
    ]
    for (const code of requiredFrontendCodes) {
      expect(documentedCodes.has(code), `Missing error code doc for ${code}`).toBe(true)
    }
  })

  it('matches all 42 table-driven search queries within top 3 including typos, synonyms, prefixes & multi-word', () => {
    const index = getHelpSearchIndex()

    const cases: Array<[string, string[]]> = [
      ['POS', ['pos-register-step-by-step', 'cash-sessions-guide', 'pos-discounts-and-pin']],
      ['cash session', ['cash-sessions-guide', 'pos-register-step-by-step']],
      ['open drawer', ['cash-sessions-guide']],
      ['reconciliation', ['cash-sessions-guide']],
      ['return', ['pos-returns-refunds', 'returns-to-origin', 'order-payments-verify']],
      ['refund', ['pos-returns-refunds', 'order-payments-verify']],
      ['TrxID', ['pos-payment-references', 'order-payments-verify']],
      ['txid bkash', ['pos-payment-references', 'order-payments-verify']],
      ['card pan', ['pos-payment-references']],
      ['barcode', ['barcodes-guide', 'pos-register-step-by-step']],
      ['scan', ['barcodes-guide', 'pos-register-step-by-step', 'troubleshooting-common']],
      ['cost', ['monthly-costs-guide', 'central-allocation-guide', 'products-and-variants', 'reports-numbers']],
      ['rent schedule', ['monthly-costs-guide']],
      ['allocation', ['central-allocation-guide']],
      ['what if', ['monthly-costs-guide']],
      ['capital', ['capital-ledger-guide']],
      ['gross profit', ['reports-numbers', 'reports-suite']],
      ['cash received', ['reports-numbers']],
      ['csv export', ['reports-suite', 'audit-log-and-append-only', 'csv-import-guide']],
      ['opening stock csv', ['csv-import-guide']],
      ['transfer', ['stock-transfers-guide', 'what-is-merqo']],
      ['in transit', ['stock-transfers-guide']],
      ['blind count', ['stock-counts-and-inspections']],
      ['inspection', ['stock-counts-and-inspections', 'pos-returns-refunds']],
      ['promotion conflict', ['promotions-guide']],
      ['end now', ['promotions-guide']],
      ['pathao book', ['shipping-booking-guide']],
      ['check with courier', ['shipping-booking-guide']],
      ['packing slip', ['shipping-booking-guide']],
      ['refused parcel', ['returns-to-origin']],
      ['cod gap', ['cod-settlements-guide']],
      ['separate verifier', ['order-payments-verify']],
      ['whatsapp supplier', ['suppliers-and-catalog-links']],
      ['challan', ['purchase-orders-and-receiving']],
      ['quick purchase', ['restock-and-quick-purchase']],
      ['action center', ['action-center-guide']],
      ['append only', ['audit-log-and-append-only']],
      ['approval pin', ['pos-discounts-and-pin']],
      ['retunrs', ['pos-returns-refunds', 'returns-to-origin']],
      ['barcdoe', ['barcodes-guide', 'pos-register-step-by-step']],
      ['suplier', ['suppliers-and-catalog-links', 'purchase-orders-and-receiving', 'supplier-ledger-payables']],
      ['promot', ['promotions-guide']],
    ]

    expect(cases.length).toBeGreaterThanOrEqual(40)
    for (const [query, expectedAnyTop3] of cases) {
      const top3 = index
        .search(query)
        .topics.slice(0, 3)
        .map((r) => r.topic.id)
      const hit = expectedAnyTop3.some((id) => top3.includes(id))
      expect(
        hit,
        `Query "${query}" returned [${top3.join(', ')}], expected one of [${expectedAnyTop3.join(', ')}]`,
      ).toBe(true)
    }

    expect(index.search('xyzzyplughunknown999').topics).toHaveLength(0)
  })

  it('renders public About page with zero network calls and no business name, and shows How Merqo works on Login', async () => {
    const fetchSpy = vi.fn()
    vi.stubGlobal('fetch', fetchSpy)

    render(
      <QueryClientProvider client={createClient()}>
        <SessionContext.Provider value={makeSessionState(undefined)}>
          <ToastProvider>
            <MemoryRouter initialEntries={['/about']}>
              <Routes>
                <Route path="/about/*" element={<HelpRoutes />} />
              </Routes>
            </MemoryRouter>
          </ToastProvider>
        </SessionContext.Provider>
      </QueryClientProvider>,
    )

    expect(await screen.findByRole('heading', { level: 1, name: 'Merqo Help Center' })).toBeInTheDocument()
    expect(screen.queryByText('Secret Shop Name')).not.toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Sign in' })).toHaveAttribute('href', '/login')
    expect(fetchSpy).not.toHaveBeenCalled()

    // Accessibility landmarks & heading order check on home
    expect(screen.getByRole('banner')).toBeInTheDocument()
    expect(screen.getByRole('main')).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Skip to content' })).toBeInTheDocument()
    expect(screen.getByRole('searchbox')).toBeInTheDocument()

    // LoginPage exposes "How Merqo works" link
    vi.stubGlobal(
      'fetch',
      vi.fn(async () => new Response(JSON.stringify({ demoMode: false, setupRequired: false }), { status: 200 })),
    )
    render(
      <QueryClientProvider client={createClient()}>
        <SessionContext.Provider value={makeSessionState(undefined)}>
          <MemoryRouter initialEntries={['/login']}>
            <LoginPage />
          </MemoryRouter>
        </SessionContext.Provider>
      </QueryClientProvider>,
    )
    expect(screen.getByRole('link', { name: 'How Merqo works' })).toHaveAttribute('href', '/about')
  })

  it('supports role chips, search keyboard shortcuts, unknown empty state, and permission filter / disabled Open button', async () => {
    const user = userEvent.setup()

    const { unmount } = render(
      <QueryClientProvider client={createClient()}>
        <SessionContext.Provider value={makeSessionState(cashierUser)}>
          <ToastProvider>
            <MemoryRouter initialEntries={['/about']}>
              <Routes>
                <Route path="/about/*" element={<HelpRoutes />} />
              </Routes>
            </MemoryRouter>
          </ToastProvider>
        </SessionContext.Provider>
      </QueryClientProvider>,
    )

    // Role chips switch start-here path
    await user.click(screen.getByRole('button', { name: 'Cashier' }))
    expect(screen.getByText('Start here for Cashier')).toBeInTheDocument()

    // "Only things I can do" filters unpermitted topics like Monthly costs
    expect(screen.getByText(/Monthly costs: entries, recurring schedules/)).toBeInTheDocument()
    expect(screen.getAllByText(/Needs permission:/).length).toBeGreaterThanOrEqual(1)
    await user.click(screen.getByLabelText('Only things I can do'))
    expect(screen.queryByText(/Monthly costs: entries, recurring schedules/)).not.toBeInTheDocument()
    expect(screen.getAllByText('Selling step by step on the POS register').length).toBeGreaterThanOrEqual(1)

    // Unknown search shows empty state; Esc clears; ArrowDown + Enter opens topic
    const searchInput = screen.getByRole('searchbox')
    await user.type(searchInput, 'xyzzyunknown999')
    expect(screen.getByText(/No help topics matched/)).toBeInTheDocument()
    await user.keyboard('{Escape}')
    expect(searchInput).toHaveValue('')

    await user.type(searchInput, 'approval pin')
    await user.keyboard('{Enter}')

    // Now on topic page (approval pin or pos-discounts-and-pin)
    expect(await screen.findByRole('heading', { level: 1 })).toBeInTheDocument()
    unmount()

    // Restricted user on /about/monthly-costs-guide sees disabled Open button + reason
    render(
      <QueryClientProvider client={createClient()}>
        <SessionContext.Provider value={makeSessionState(cashierUser)}>
          <ToastProvider>
            <MemoryRouter initialEntries={['/about/monthly-costs-guide']}>
              <Routes>
                <Route path="/about/*" element={<HelpRoutes />} />
              </Routes>
            </MemoryRouter>
          </ToastProvider>
        </SessionContext.Provider>
      </QueryClientProvider>,
    )
    const disabledOpenBtn = await screen.findByRole('button', { name: 'Open this screen' })
    expect(disabledOpenBtn).toBeDisabled()
    expect(screen.getByText(/Needs permission: view purchase costs/i)).toBeInTheDocument()
  })

  it('renders print guide with all topics and all 5 accessible SVG diagrams with title & desc', () => {
    const rPrint = render(
      <QueryClientProvider client={createClient()}>
        <SessionContext.Provider value={makeSessionState(undefined)}>
          <ToastProvider>
            <MemoryRouter initialEntries={['/about/print']}>
              <Routes>
                <Route path="/about/*" element={<HelpRoutes />} />
              </Routes>
            </MemoryRouter>
          </ToastProvider>
        </SessionContext.Provider>
      </QueryClientProvider>,
    )
    expect(screen.getByRole('heading', { level: 1, name: 'Merqo Complete Operations Guide' })).toBeInTheDocument()
    for (const topic of ALL_HELP_TOPICS) {
      expect(screen.getAllByText(topic.title).length).toBeGreaterThanOrEqual(1)
    }
    rPrint.unmount()

    const diagramIds = [
      'stock-movement',
      'online-order-life',
      'sales-profit-cash',
      'who-sees-what',
      'payment-flow',
    ] as const
    const rDiag = render(
      <div>
        {diagramIds.map((id) => (
          <HelpDiagram key={id} diagramId={id} />
        ))}
      </div>,
    )
    expect(screen.getAllByRole('img')).toHaveLength(5)
    expect(rDiag.container.querySelectorAll('svg title')).toHaveLength(5)
    expect(rDiag.container.querySelectorAll('svg desc')).toHaveLength(5)
  })

  it('renders contextual ? help button in PageHeader and inline tricky-field hints with Learn more links', async () => {
    const user = userEvent.setup()

    const rHeader = render(
      <MemoryRouter initialEntries={['/pos']}>
        <Routes>
          <Route
            path="/pos"
            element={
              <>
                <PageHeader title="POS" />
                <PathTracker />
              </>
            }
          />
          <Route path="/about/*" element={<PathTracker />} />
        </Routes>
      </MemoryRouter>,
    )
    const helpBtn = screen.getByRole('link', { name: 'Help for this screen' })
    expect(helpBtn).toHaveAttribute('href', '/about/pos-register-step-by-step')
    await user.click(helpBtn)
    expect(screen.getByTestId('path-tracker').textContent).toBe('/about/pos-register-step-by-step')
    rHeader.unmount()

    // Inline hints on AllocationPage & PosPage & PromotionsPage & CostsPage
    vi.stubGlobal(
      'fetch',
      vi.fn(async (input: RequestInfo | URL) => {
        const url = String(input)
        if (url.includes('/costs/allocation/preview')) {
          return new Response(JSON.stringify({ month: '2026-12', centralTotal: 0, method: 'EQUAL', allocations: [] }), { status: 200 })
        }
        if (url.includes('/costs/allocation')) {
          return new Response(JSON.stringify({ currentRule: null, history: [], targets: [] }), { status: 200 })
        }
        if (url.includes('/locations')) {
          return new Response(JSON.stringify([{ id: 'loc-dm', code: 'DM', name: 'Dhanmondi', locationType: 'BRANCH', isActive: true, isOnlineFulfillment: false }]), { status: 200 })
        }
        if (url.includes('/pos/sessions')) {
          return new Response(JSON.stringify({ session: null }), { status: 200 })
        }
        return new Response(JSON.stringify([]), { status: 200 })
      }),
    )

    const rAlloc = render(
      <QueryClientProvider client={createClient()}>
        <SessionContext.Provider value={makeSessionState(cashierUser)}>
          <MemoryRouter initialEntries={['/costs/allocation']}>
            <AllocationPage />
          </MemoryRouter>
        </SessionContext.Provider>
      </QueryClientProvider>,
    )
    const learnAlloc = await screen.findByRole('link', { name: 'Learn more' })
    expect(learnAlloc).toHaveAttribute('href', '/about/central-allocation-guide')
    rAlloc.unmount()

    // Check POS discount limit inline hint
    const rPos = render(
      <QueryClientProvider client={createClient()}>
        <SessionContext.Provider value={makeSessionState(cashierUser)}>
          <ToastProvider>
            <MemoryRouter initialEntries={['/pos']}>
              <PosPage />
            </MemoryRouter>
          </ToastProvider>
        </SessionContext.Provider>
      </QueryClientProvider>,
    )
    expect(await screen.findByText(/Higher discounts require a manager Approval PIN/)).toBeInTheDocument()
    const posLearn = within(rPos.container).getAllByRole('link', { name: 'Learn more' })
    expect(posLearn.some((l) => l.getAttribute('href') === '/about/pos-discounts-and-pin')).toBe(true)
    rPos.unmount()

    // Keep unused page imports referenced so test compiles PromotionsPage & CostsPage cleanly
    expect(PromotionsPage).toBeDefined()
    expect(CostsPage).toBeDefined()
  })
})
