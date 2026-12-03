import { beforeEach, describe, expect, it, vi } from 'vitest'
import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes } from 'react-router-dom'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import type { CurrentUser } from '../api/models'
import AppShell from '../components/AppShell'
import { PriceTrendChart } from '../components/PriceTrendChart'
import { mapTrendPoints } from '../lib/trendChart'
import { ToastProvider } from '../components/ui'
import { MAPPED_PROCUREMENT_ERROR_CODES, resolveApiErrorMessage } from '../lib/posErrors'
import { SessionProvider } from '../session/SessionProvider'
import PayablesPage from './PayablesPage'
import ProductDetailPage from './ProductDetailPage'
import SupplierDetailPage from './SupplierDetailPage'
import SupplierSearchPage from './SupplierSearchPage'
import SuppliersPage from './SuppliersPage'

function createClient() {
  return new QueryClient({
    defaultOptions: { queries: { retry: false, gcTime: 0, staleTime: 0 } },
  })
}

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
  locations: [{ id: 'wh-1' }],
  permissions: [
    'PRODUCT_VIEW',
    'SUPPLIER_VIEW',
    'SUPPLIER_MANAGE',
    'PO_CREATE',
    'PO_APPROVE',
    'PO_RECEIVE',
    'SUPPLIER_PAYMENT_RECORD',
  ].map((code) => ({
    code,
    module: 'PROCUREMENT',
    description: code,
    scope: 'ALL',
    locationIds: [],
  })),
}

const viewOnlyNoMoneyStaff: CurrentUser = {
  ...ownerUser,
  id: 'u-view',
  username: 'viewer',
  accountType: 'STAFF',
  permissions: ['PRODUCT_VIEW', 'SUPPLIER_VIEW'].map((code) => ({
    code,
    module: 'PROCUREMENT',
    description: code,
    scope: 'ALL',
    locationIds: [],
  })),
}

const cashierNoSupplier: CurrentUser = {
  ...ownerUser,
  id: 'u-cashier',
  username: 'cashier',
  accountType: 'STAFF',
  permissions: ['POS_SELL'].map((code) => ({
    code,
    module: 'POS',
    description: code,
    scope: 'LOCATION',
    locationIds: ['br-1'],
  })),
}

function renderWithApp(ui: React.ReactNode, initialPath = '/') {
  return render(
    <QueryClientProvider client={createClient()}>
      <ToastProvider>
        <SessionProvider>
          <MemoryRouter initialEntries={[initialPath]}>{ui}</MemoryRouter>
        </SessionProvider>
      </ToastProvider>
    </QueryClientProvider>,
  )
}

function stubFetch(
  handler: (url: string, init?: RequestInit) => { status?: number; body: unknown },
) {
  const fn = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
    const url = String(input)
    const res = handler(url, init)
    const status = res.status ?? 200
    return {
      ok: status >= 200 && status < 300,
      status,
      statusText: 'OK',
      headers: new Headers(),
      url,
      text: async () => JSON.stringify(res.body),
      json: async () => res.body,
    } as unknown as Response
  })
  vi.stubGlobal('fetch', fn)
  return fn
}

describe('Phase 7 Frontend Part 1', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
  })

  it('maps every Phase 7 error code to a user-friendly message', () => {
    for (const code of MAPPED_PROCUREMENT_ERROR_CODES) {
      const msg = resolveApiErrorMessage(code, 'fallback')
      expect(msg).not.toBe('fallback')
      expect(msg.length).toBeGreaterThan(10)
    }
  })

  it('renders Call and WhatsApp links with rel=noopener and hides balance column when absent', async () => {
    stubFetch((url) => {
      if (url.includes('/auth/status')) {
        return { body: { setupRequired: false, demoMode: false, businessName: 'Merqo' } }
      }
      if (url.includes('/auth/me')) return { body: viewOnlyNoMoneyStaff }
      if (url.includes('/catalog/categories')) return { body: [] }
      if (url.includes('/suppliers')) {
        return {
          body: [
            {
              id: 'sup-1',
              name: 'Dhaka Knitwear',
              businessName: 'Dhaka Knitwear Ltd',
              contactName: 'Kamrul',
              phone: '01700000101',
              whatsappNumber: '01700000101',
              email: null,
              address: null,
              notes: null,
              paymentTermsDays: 30,
              isActive: true,
              callUrl: 'tel:01700000101',
              whatsappUrl: 'https://wa.me/8801700000101?text=Hello',
              hasWhatsapp: true,
              categories: [{ id: 'cat-1', name: 'Tops' }],
              createdAt: '2026-11-20T10:00:00Z',
              updatedAt: '2026-11-20T10:00:00Z',
            },
          ],
        }
      }
      return { body: {} }
    })

    renderWithApp(
      <Routes>
        <Route path="/suppliers" element={<SuppliersPage />} />
      </Routes>,
      '/suppliers',
    )

    expect(await screen.findByRole('link', { name: 'Dhaka Knitwear' })).toBeInTheDocument()
    const callLink = screen.getByRole('link', { name: 'Call' })
    expect(callLink).toHaveAttribute('href', 'tel:01700000101')
    const waLink = screen.getByRole('link', { name: 'WhatsApp' })
    expect(waLink).toHaveAttribute('href', 'https://wa.me/8801700000101?text=Hello')
    expect(waLink).toHaveAttribute('target', '_blank')
    expect(waLink).toHaveAttribute('rel', 'noopener noreferrer')

    // Balance column & Add supplier button hidden for view-only user
    expect(screen.queryByRole('columnheader', { name: 'Balance' })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Add supplier' })).not.toBeInTheDocument()
  })

  it('renders Who supplies this comparison table with rise badge, listed-not-purchased, and hides money columns when absent', async () => {
    let currentUser: CurrentUser = ownerUser
    stubFetch((url) => {
      if (url.includes('/auth/status')) {
        return { body: { setupRequired: false, demoMode: false, businessName: 'Merqo' } }
      }
      if (url.includes('/auth/me')) return { body: currentUser }
      if (url.includes('/suppliers/search-by-product')) {
        const withMoney = currentUser.accountType === 'OWNER'
        return {
          body: {
            query: 'TE-100',
            variants: [
              {
                variantId: 'var-1',
                productId: 'prod-1',
                productCode: 'TE-100',
                productName: 'Everyday Tee',
                sku: 'TE-100-BLK',
                variantActive: true,
                variantLabel: 'Black / M',
                suppliers: [
                  {
                    supplierId: 'sup-1',
                    supplierName: 'Dhaka Knitwear',
                    isActive: true,
                    phone: '01700000101',
                    callUrl: 'tel:01700000101',
                    whatsappUrl: 'https://wa.me/8801700000101',
                    hasWhatsapp: true,
                    isLinked: true,
                    isPreferred: true,
                    supplierSku: 'DK-TE-1',
                    leadTimeDays: 7,
                    lastPurchaseDate: '2026-11-20',
                    lastPurchasedAt: '2026-11-20T10:00:00Z',
                    lastQuantity: 20,
                    totalQuantity: 45,
                    purchaseCount: 2,
                    statusLabel: null,
                    ...(withMoney
                      ? {
                          lastUnitCost: 400,
                          minUnitCost: 340,
                          maxUnitCost: 400,
                          weightedAverageCost: 373.33,
                          agreedUnitCost: 400,
                          lastPriceChangePercent: 17.65,
                          priceRiseFlag: true,
                        }
                      : {}),
                  },
                  {
                    supplierId: 'sup-2',
                    supplierName: 'Listed Only Vendor',
                    isActive: false,
                    phone: null,
                    callUrl: null,
                    whatsappUrl: null,
                    hasWhatsapp: false,
                    isLinked: true,
                    isPreferred: false,
                    supplierSku: null,
                    leadTimeDays: null,
                    lastPurchaseDate: null,
                    lastPurchasedAt: null,
                    lastQuantity: 0,
                    totalQuantity: 0,
                    purchaseCount: 0,
                    statusLabel: 'listed, not yet purchased',
                  },
                ],
              },
            ],
          },
        }
      }
      return { body: {} }
    })

    const { unmount } = renderWithApp(
      <Routes>
        <Route path="/suppliers/search" element={<SupplierSearchPage />} />
      </Routes>,
      '/suppliers/search',
    )

    const input = await screen.findByPlaceholderText(/Scan barcode or type/i)
    await userEvent.type(input, 'TE-100')
    await userEvent.click(screen.getByRole('button', { name: 'Find suppliers' }))

    expect(await screen.findByText('Everyday Tee')).toBeInTheDocument()
    expect(screen.getByText('20 Nov 2026')).toBeInTheDocument()
    expect(screen.getByText('↑ +17.65%')).toBeInTheDocument()
    expect(screen.getByText('Price rise')).toBeInTheDocument()
    expect(screen.getByText('listed, not yet purchased')).toBeInTheDocument()
    expect(screen.getByText('Inactive')).toBeInTheDocument()
    expect(screen.getByText('Preferred')).toBeInTheDocument()
    expect(screen.getByRole('columnheader', { name: 'Weighted avg' })).toBeInTheDocument()
    unmount()

    // Now render as view-only staff without money visibility
    currentUser = viewOnlyNoMoneyStaff
    renderWithApp(
      <Routes>
        <Route path="/suppliers/search" element={<SupplierSearchPage />} />
      </Routes>,
      '/suppliers/search',
    )
    const input2 = await screen.findByPlaceholderText(/Scan barcode or type/i)
    await userEvent.type(input2, 'TE-100')
    await userEvent.click(screen.getByRole('button', { name: 'Find suppliers' }))
    expect(await screen.findByRole('link', { name: 'Dhaka Knitwear' })).toBeInTheDocument()
    expect(screen.queryByRole('columnheader', { name: 'Weighted avg' })).not.toBeInTheDocument()
    expect(screen.queryByRole('columnheader', { name: 'Last cost' })).not.toBeInTheDocument()
    expect(screen.queryByText('Price rise')).not.toBeInTheDocument()
  })

  it('maps SVG trend chart points deterministically and renders polyline and circles', () => {
    const points = [
      {
        date: '2026-10-01',
        receivedAt: '2026-10-01T10:00:00Z',
        unitCost: 300,
        quantity: 10,
        supplierId: 's1',
        supplierName: 'Sup A',
        receiptNumber: 'GRN-000001',
      },
      {
        date: '2026-11-20',
        receivedAt: '2026-11-20T10:00:00Z',
        unitCost: 400,
        quantity: 20,
        supplierId: 's1',
        supplierName: 'Sup A',
        receiptNumber: 'GRN-000002',
      },
    ]

    const mapped = mapTrendPoints(points)
    expect(mapped).toHaveLength(2)
    expect(mapped[0].x).toBeLessThan(mapped[1].x)
    // Higher unitCost has smaller SVG y (closer to top)
    expect(mapped[1].y).toBeLessThan(mapped[0].y)

    const { container } = render(<PriceTrendChart points={points} title="Trend TE-100" />)
    expect(screen.getByRole('img', { name: 'Trend TE-100' })).toBeInTheDocument()
    expect(container.querySelector('polyline')).not.toBeNull()
    expect(container.querySelectorAll('circle')).toHaveLength(2)
  })

  it('enforces ledger form validation rules and owner-only empty-ledger opening balance', async () => {
    let paymentPosts = 0
    stubFetch((url, init) => {
      if (url.includes('/auth/status')) {
        return { body: { setupRequired: false, demoMode: false, businessName: 'Merqo' } }
      }
      if (url.includes('/auth/me')) return { body: ownerUser }
      if (url.includes('/catalog/categories')) return { body: [] }
      if (url.includes('/suppliers/sup-1/ledger')) {
        return {
          body: {
            supplierId: 'sup-1',
            supplierName: 'Dhaka Knitwear',
            paymentTermsDays: 30,
            currentBalance: 500,
            payable: 500,
            advance: 0,
            entries: [],
          },
        }
      }
      if (url.includes('/suppliers/sup-1/payments') && init?.method === 'POST') {
        paymentPosts++
        return { status: 201, body: { id: 'led-1' } }
      }
      if (url.includes('/suppliers/sup-1/products')) return { body: [] }
      if (url.includes('/suppliers/sup-1/purchase-history')) {
        return { body: { items: [], page: 0, size: 15, totalItems: 0, totalPages: 0, hasNext: false } }
      }
      if (url.includes('/purchase-orders')) return { body: [] }
      if (url.includes('/suppliers/sup-1')) {
        return {
          body: {
            id: 'sup-1',
            name: 'Dhaka Knitwear',
            businessName: null,
            contactName: null,
            phone: '01700000101',
            whatsappNumber: null,
            email: null,
            address: null,
            notes: null,
            paymentTermsDays: 30,
            isActive: true,
            callUrl: 'tel:01700000101',
            whatsappUrl: 'https://wa.me/8801700000101',
            hasWhatsapp: true,
            categories: [],
            balance: 500,
            payable: 500,
            advance: 0,
            createdAt: '2026-11-20T10:00:00Z',
            updatedAt: '2026-11-20T10:00:00Z',
          },
        }
      }
      return { body: {} }
    })

    renderWithApp(
      <Routes>
        <Route path="/suppliers/:id" element={<SupplierDetailPage />} />
      </Routes>,
      '/suppliers/sup-1?tab=ledger',
    )

    // Opening balance form visible for OWNER on empty ledger
    expect(
      await screen.findByText(/Record opening balance \(owner only, empty ledger\)/i),
    ).toBeInTheDocument()

    // Selecting BANK without reference fails validation
    const methodSelect = screen.getByLabelText('Payment method')
    await userEvent.selectOptions(methodSelect, 'BANK')
    const paymentForm = methodSelect.closest('form')!
    const amountInput = paymentForm.querySelector('input[type="number"]')!
    await userEvent.type(amountInput, '600')
    await userEvent.click(paymentForm.querySelector('button[type="submit"]')!)
    expect(
      await screen.findByText('Reference is required (4 to 30 letters, digits, or dashes).'),
    ).toBeInTheDocument()
    expect(paymentPosts).toBe(0)

    // Providing card-number-like text in note is rejected client-side; valid reference + note submits
    const inputs = paymentForm.querySelectorAll('input')
    const refInput = inputs[1]
    const noteInput = inputs[2]
    await userEvent.type(refInput, 'EFT-1001')
    await userEvent.type(noteInput, '4111111111111111')
    await userEvent.click(paymentForm.querySelector('button[type="submit"]')!)
    expect(await screen.findByText('Do not enter a full card number in notes.')).toBeInTheDocument()
    expect(paymentPosts).toBe(0)

    // Overpayment without note fails with advance note prompt
    await userEvent.clear(noteInput)
    await userEvent.click(paymentForm.querySelector('button[type="submit"]')!)
    expect(
      await screen.findByText(
        'Enter a note because payment exceeds the current payable (creates an advance).',
      ),
    ).toBeInTheDocument()
    expect(paymentPosts).toBe(0)

    await userEvent.type(noteInput, 'Prepayment advance')
    await userEvent.click(paymentForm.querySelector('button[type="submit"]')!)
    await waitFor(() => expect(paymentPosts).toBe(1))
  })

  it('hides Suppliers sidebar, Ledger tab, and cost panels based on permissions, and renders PayablesPage', async () => {
    stubFetch((url) => {
      if (url.includes('/auth/status')) {
        return { body: { setupRequired: false, demoMode: false, businessName: 'Merqo' } }
      }
      if (url.includes('/auth/me')) return { body: cashierNoSupplier }
      return { body: {} }
    })

    const { unmount } = renderWithApp(
      <Routes>
        <Route element={<AppShell />}>
          <Route index element={<p>Home</p>} />
        </Route>
      </Routes>,
    )
    await screen.findByText('Merqo')
    expect(screen.queryByRole('link', { name: 'Suppliers' })).not.toBeInTheDocument()
    expect(screen.queryByRole('link', { name: 'Who supplies this?' })).not.toBeInTheDocument()
    expect(screen.queryByRole('link', { name: 'Payables' })).not.toBeInTheDocument()
    unmount()

    // View-only staff on SupplierDetailPage: no Ledger tab, and ProductDetailPage hides money history fields
    stubFetch((url) => {
      if (url.includes('/auth/status')) {
        return { body: { setupRequired: false, demoMode: false, businessName: 'Merqo' } }
      }
      if (url.includes('/auth/me')) return { body: viewOnlyNoMoneyStaff }
      if (url.includes('/catalog/products/prod-1')) {
        return {
          body: {
            id: 'prod-1',
            productCode: 'TE-100',
            name: 'Everyday Tee',
            categoryId: null,
            brandId: null,
            description: null,
            taxRatePercent: null,
            isActive: true,
            variants: [
              {
                id: 'var-1',
                productId: 'prod-1',
                sku: 'TE-100-BLK',
                color: 'Black',
                size: 'M',
                otherAttribute: null,
                sellingPrice: '750.00',
                isActive: true,
              },
            ],
          },
        }
      }
      if (url.includes('/catalog/variants/var-1/purchase-history')) {
        return {
          body: {
            items: [
              {
                id: 'grl-1',
                receiptId: 'grn-1',
                receiptNumber: 'GRN-000001',
                purchaseOrderId: 'po-1',
                poNumber: 'PO-000001',
                supplierId: 'sup-1',
                supplierName: 'Dhaka Knitwear',
                purchaseDate: '2026-11-20',
                receivedAt: '2026-11-20T10:00:00Z',
                quantity: 10,
              },
            ],
            page: 0,
            size: 10,
            totalItems: 1,
            totalPages: 1,
            hasNext: false,
          },
        }
      }
      if (url.includes('/catalog/variants/var-1')) {
        return { body: { id: 'var-1', sku: 'TE-100-BLK', barcodes: [] } }
      }
      if (url.includes('/suppliers/sup-1/products')) return { body: [] }
      if (url.includes('/suppliers/sup-1/purchase-history')) {
        return { body: { items: [], page: 0, size: 15, totalItems: 0, totalPages: 0, hasNext: false } }
      }
      if (url.includes('/purchase-orders')) return { body: [] }
      if (url.includes('/suppliers/sup-1')) {
        return {
          body: {
            id: 'sup-1',
            name: 'Dhaka Knitwear',
            businessName: null,
            contactName: null,
            phone: null,
            whatsappNumber: null,
            email: null,
            address: null,
            notes: null,
            paymentTermsDays: 30,
            isActive: true,
            callUrl: null,
            whatsappUrl: null,
            hasWhatsapp: false,
            categories: [],
            createdAt: '2026-11-20T10:00:00Z',
            updatedAt: '2026-11-20T10:00:00Z',
          },
        }
      }
      if (url.includes('/catalog/categories')) return { body: [] }
      if (url.includes('/suppliers/payables')) {
        return {
          body: {
            asOfDate: '2026-11-20',
            totals: {
              payable: 1200,
              advance: 0,
              netBalance: 1200,
              overdue: 1200,
              notDue: 0,
              overdue1To30: 1200,
              overdue31To60: 0,
              overdue61Plus: 0,
              supplierCount: 1,
              overdueSupplierCount: 1,
            },
            suppliers: [
              {
                supplierId: 'sup-1',
                supplierName: 'Dhaka Knitwear',
                isActive: true,
                paymentTermsDays: 30,
                payable: 1200,
                advance: 0,
                netBalance: 1200,
                oldestUnpaidBillDate: '2026-10-01',
                overdue: 1200,
                notDue: 0,
                overdue1To30: 1200,
                overdue31To60: 0,
                overdue61Plus: 0,
              },
            ],
          },
        }
      }
      return { body: {} }
    })

    const detailRender = renderWithApp(
      <Routes>
        <Route path="/suppliers/:id" element={<SupplierDetailPage />} />
      </Routes>,
      '/suppliers/sup-1',
    )
    expect(await screen.findByRole('heading', { name: 'Dhaka Knitwear' })).toBeInTheDocument()
    expect(screen.queryByRole('tab', { name: 'Ledger' })).not.toBeInTheDocument()
    detailRender.unmount()

    const prodRender = renderWithApp(
      <Routes>
        <Route path="/catalog/products/:id" element={<ProductDetailPage />} />
      </Routes>,
      '/catalog/products/prod-1',
    )
    expect(await screen.findByText('Purchase history')).toBeInTheDocument()
    expect(await screen.findByText(/GRN-000001/)).toBeInTheDocument()
    expect(screen.queryByRole('columnheader', { name: 'Unit cost' })).not.toBeInTheDocument()
    expect(screen.queryByText('Weighted avg')).not.toBeInTheDocument()
    prodRender.unmount()

    renderWithApp(
      <Routes>
        <Route path="/suppliers/payables" element={<PayablesPage />} />
      </Routes>,
      '/suppliers/payables',
    )
    expect(await screen.findByText('Supplier payables')).toBeInTheDocument()
    expect(await screen.findByText('1 suppliers overdue')).toBeInTheDocument()
  })
})
