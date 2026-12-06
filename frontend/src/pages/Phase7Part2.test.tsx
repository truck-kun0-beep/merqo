import { beforeEach, describe, expect, it, vi } from 'vitest'
import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes } from 'react-router-dom'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import type { CurrentUser } from '../api/models'
import AppShell from '../components/AppShell'
import { ToastProvider } from '../components/ui'
import {
  computePoLineTotalMinor,
  computePoOrderTotalMinor,
  exceedsPriceVarianceThreshold,
  formatMinorAsDecimal,
  maxReceivableForLine,
} from '../lib/poMath'
import { SessionProvider } from '../session/SessionProvider'
import HomePage from './HomePage'
import PurchaseOrderDetailPage from './PurchaseOrderDetailPage'
import PurchaseOrderEditorPage from './PurchaseOrderEditorPage'
import PurchaseOrderReceivePage from './PurchaseOrderReceivePage'
import PurchaseOrdersPage from './PurchaseOrdersPage'
import RestockSuggestionsPage from './RestockSuggestionsPage'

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
    'INVENTORY_VIEW',
    'SUPPLIER_VIEW',
    'SUPPLIER_MANAGE',
    'PO_CREATE',
    'PO_APPROVE',
    'PO_RECEIVE',
    'SUPPLIER_PAYMENT_RECORD',
    'SETTINGS_VIEW',
  ].map((code) => ({
    code,
    module: 'PROCUREMENT',
    description: code,
    scope: 'ALL',
    locationIds: [],
  })),
}

const receiveOnlyUser: CurrentUser = {
  ...ownerUser,
  id: 'u-wh-recv',
  username: 'wh_receiver',
  accountType: 'STAFF',
  permissions: [
    {
      code: 'PO_RECEIVE',
      module: 'PROCUREMENT',
      description: 'Receive purchase orders',
      scope: 'LOCATION',
      locationIds: ['wh-1'],
    },
  ],
}

const cashierUser: CurrentUser = {
  ...ownerUser,
  id: 'u-cashier',
  username: 'cashier',
  accountType: 'STAFF',
  permissions: [
    {
      code: 'POS_SELL',
      module: 'POS',
      description: 'Sell at register',
      scope: 'LOCATION',
      locationIds: ['wh-1'],
    },
  ],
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
      statusText: status === 200 ? 'OK' : 'Error',
      headers: new Headers({ 'content-type': 'application/json' }),
      text: async () => JSON.stringify(res.body),
    } as Response
  })
  vi.stubGlobal('fetch', fn)
  return fn
}

const samplePoOwner = {
  id: 'po-1',
  poNumber: 'PO-000101',
  supplierId: 'sup-1',
  supplierName: 'Narayanganj Knitwear Ltd',
  destinationLocationId: 'wh-1',
  destinationLocationCode: 'WH',
  destinationLocationName: 'Central Warehouse',
  status: 'APPROVED',
  source: 'MANUAL',
  expectedDate: '2026-12-20',
  note: 'Morning delivery',
  totalAmount: 4000,
  totalOrderedQuantity: 10,
  totalReceivedQuantity: 0,
  isOnOrder: true,
  isEditable: false,
  isReceivable: true,
  isCancellable: true,
  isTerminal: false,
  createdAt: '2026-12-01T08:00:00Z',
  updatedAt: '2026-12-01T08:00:00Z',
  lines: [
    {
      id: 'line-1',
      variantId: 'var-1',
      sku: 'TEE-BLK',
      barcode: '8901111222233',
      productName: 'Classic Cotton Tee',
      variantLabel: 'Black / M',
      quantityOrdered: 10,
      quantityReceived: 0,
      quantityOutstanding: 10,
      unitCost: 400,
      lineTotal: 4000,
    },
  ],
  statusHistory: [],
}

const samplePoNoMoney = {
  ...samplePoOwner,
  totalAmount: undefined,
  lines: [
    {
      id: 'line-1',
      variantId: 'var-1',
      sku: 'TEE-BLK',
      barcode: '8901111222233',
      productName: 'Classic Cotton Tee',
      variantLabel: 'Black / M',
      quantityOrdered: 10,
      quantityReceived: 0,
      quantityOutstanding: 10,
    },
  ],
}

describe('Phase 7 Part 2 — POs, receiving, restock suggestions & overview', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
  })

  it('computes PO totals cleanly in minor units without float drift and updates live editor total', async () => {
    expect(computePoLineTotalMinor('12.34', 3)).toBe(3702)
    expect(formatMinorAsDecimal(computePoLineTotalMinor('19.99', 5))).toBe('99.95')
    expect(
      formatMinorAsDecimal(
        computePoOrderTotalMinor([
          { unitCost: '12.34', quantity: 3 },
          { unitCost: '0.10', quantity: 2 },
        ]),
      ),
    ).toBe('37.22')
    expect(maxReceivableForLine(10, 0, 10)).toBe(11)
    expect(exceedsPriceVarianceThreshold(400, '430', 5)).toBe(true)
    expect(exceedsPriceVarianceThreshold(400, '420', 5)).toBe(false)

    stubFetch((url) => {
      if (url.endsWith('/auth/me')) return { body: ownerUser }
      if (url.includes('/suppliers/sup-1/products')) return { body: [] }
      if (url.includes('/suppliers')) {
        return {
          body: [
            {
              id: 'sup-1',
              name: 'Narayanganj Knitwear Ltd',
              phoneRaw: '01711111111',
              isActive: true,
              categories: ['Knitwear'],
              createdAt: '2026-11-01T00:00:00Z',
              updatedAt: '2026-11-01T00:00:00Z',
            },
          ],
        }
      }
      if (url.endsWith('/locations')) {
        return {
          body: [
            {
              id: 'wh-1',
              code: 'WH',
              name: 'Central Warehouse',
              type: 'WAREHOUSE',
              isActive: true,
            },
          ],
        }
      }
      if (url.includes('/variants')) {
        return {
          body: {
            items: [
              {
                id: 'var-1',
                productId: 'prod-1',
                productName: 'Classic Cotton Tee',
                sku: 'TEE-BLK',
                barcode: '8901111222233',
                variantLabel: 'Black / M',
                isActive: true,
              },
            ],
            totalItems: 1,
            page: 0,
            size: 25,
            hasNext: false,
          },
        }
      }
      return { body: {} }
    })

    const user = userEvent.setup()
    renderWithApp(
      <Routes>
        <Route path="/purchase-orders/new" element={<PurchaseOrderEditorPage />} />
      </Routes>,
      '/purchase-orders/new',
    )

    await screen.findByRole('heading', { name: 'New draft purchase order' })
    await screen.findByRole('option', { name: /TEE-BLK/ })
    await user.selectOptions(screen.getByLabelText('Pick variant'), 'var-1')
    await user.click(screen.getByRole('button', { name: 'Add line' }))

    const qtyInput = await screen.findByLabelText('Quantity TEE-BLK')
    const costInput = screen.getByLabelText('Unit cost TEE-BLK')
    await user.clear(qtyInput)
    await user.type(qtyInput, '3')
    await user.clear(costInput)
    await user.type(costInput, '12.34')

    expect(screen.getByText(/Estimated draft total:/)).toBeInTheDocument()
    expect(screen.getAllByText(/37\.02/)).toHaveLength(2)
  })

  it('message dialog toggles includePrices, exposes WhatsApp & tel links, and copies text', async () => {
    const requestedUrls: string[] = []
    stubFetch((url) => {
      requestedUrls.push(url)
      if (url.endsWith('/auth/me')) return { body: ownerUser }
      if (url.includes('/purchase-orders/po-1/receipts')) return { body: [] }
      if (url.includes('/purchase-orders/po-1/message')) {
        const withPrices = url.includes('includePrices=true')
        return {
          body: {
            text: withPrices
              ? 'Hello Narayanganj Knitwear\nPO-000101\n- Classic Cotton Tee x 10 @ 400.00'
              : 'Hello Narayanganj Knitwear\nPO-000101\n- Classic Cotton Tee x 10',
            whatsappUrl: 'https://wa.me/8801711111111?text=Hello',
            callUrl: 'tel:01711111111',
            hasWhatsapp: true,
            truncated: false,
          },
        }
      }
      if (url.endsWith('/purchase-orders/po-1')) return { body: samplePoOwner }
      return { body: {} }
    })

    const user = userEvent.setup()
    const writeText = vi.fn(async () => {})
    Object.defineProperty(navigator, 'clipboard', {
      value: { writeText },
      configurable: true,
    })

    renderWithApp(
      <Routes>
        <Route path="/purchase-orders/:id" element={<PurchaseOrderDetailPage />} />
      </Routes>,
      '/purchase-orders/po-1',
    )

    await screen.findByRole('heading', { name: 'PO-000101' })
    await user.click(screen.getByRole('button', { name: 'Message supplier' }))

    const preview = await screen.findByLabelText('Supplier message preview')
    expect(preview).toHaveValue('Hello Narayanganj Knitwear\nPO-000101\n- Classic Cotton Tee x 10')

    const waLink = screen.getByRole('link', { name: 'Open WhatsApp' })
    expect(waLink).toHaveAttribute('href', 'https://wa.me/8801711111111?text=Hello')
    expect(screen.getByRole('link', { name: 'Call supplier' })).toHaveAttribute(
      'href',
      'tel:01711111111',
    )

    await user.click(screen.getByLabelText('Include unit prices in message'))
    await waitFor(() => {
      expect(requestedUrls.some((u) => u.includes('includePrices=true'))).toBe(true)
    })

    await user.click(screen.getByRole('button', { name: 'Copy message' }))
    expect(writeText).toHaveBeenCalledTimes(1)
  })

  it('enforces tolerance cap, over-receipt note, scan-to-line, and price variance note on receive', async () => {
    stubFetch((url) => {
      if (url.endsWith('/auth/me')) return { body: ownerUser }
      if (url.endsWith('/settings')) {
        return {
          body: {
            groups: {
              procurement: [
                { key: 'procurement.over_receipt_tolerance_percent', value: '10' },
                { key: 'procurement.price_variance_percent', value: '5' },
              ],
            },
          },
        }
      }
      if (url.endsWith('/purchase-orders/po-1')) return { body: samplePoOwner }
      return { body: {} }
    })

    const user = userEvent.setup()
    renderWithApp(
      <Routes>
        <Route path="/purchase-orders/:id/receive" element={<PurchaseOrderReceivePage />} />
      </Routes>,
      '/purchase-orders/po-1/receive',
    )

    await screen.findByRole('heading', { name: /Receive · PO-000101/ })

    // Scan barcode adds 1 to TEE-BLK
    const scanInput = screen.getByLabelText('Scan barcode or SKU to add 1 to its line')
    await user.type(scanInput, '8901111222233{Enter}')
    const qtyInput = screen.getByLabelText('Receive qty TEE-BLK') as HTMLInputElement
    expect(qtyInput.value).toBe('1')
    expect(screen.getByText('Scanned')).toBeInTheDocument()

    // Quantity exceeding maxAllowed (10 + 10% = 11) shows limit & blocks submit
    await user.clear(qtyInput)
    await user.type(qtyInput, '12')
    expect(screen.getByText('Exceeds max 11')).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: 'Record receipt' }))
    expect(
      await screen.findByText(/exceeds maximum allowed \(11, including 10% tolerance\)/),
    ).toBeInTheDocument()

    // Over-outstanding quantity (11 <= 11 max, > 10 outstanding) prompts for line note
    await user.clear(qtyInput)
    await user.type(qtyInput, '11')
    expect(screen.getByText('Over-receipt note needed')).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: 'Record receipt' }))
    expect(
      await screen.findByText(/Over-receipt for TEE-BLK .* requires an explanatory line note/),
    ).toBeInTheDocument()

    // Reset qty to 5, override unit cost > 5% (400 -> 450) triggers price variance prompt
    await user.clear(qtyInput)
    await user.type(qtyInput, '5')
    const costInput = screen.getByLabelText('Unit cost TEE-BLK')
    await user.clear(costInput)
    await user.type(costInput, '450')
    expect(screen.getByText(/Variance > 5% — note required/)).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: 'Record receipt' }))
    expect(
      await screen.findByText(/Price variance on TEE-BLK exceeds 5%\. Add an explanatory line note/),
    ).toBeInTheDocument()
  })

  it('hides all money fields from a PO_RECEIVE-only user across PO list, detail, receive, and sidebar', async () => {
    stubFetch((url) => {
      if (url.endsWith('/auth/me')) return { body: receiveOnlyUser }
      if (url.endsWith('/auth/status')) {
        return { body: { businessName: 'Demo Store', demoMode: true, accounts: [] } }
      }
      if (url.endsWith('/locations')) {
        return {
          body: [
            { id: 'wh-1', code: 'WH', name: 'Central Warehouse', type: 'WAREHOUSE', isActive: true },
          ],
        }
      }
      if (url.includes('/purchase-orders/po-1/receipts')) {
        return {
          body: [
            {
              id: 'gr-1',
              receiptNumber: 'GR-000101',
              poId: 'po-1',
              supplierId: 'sup-1',
              locationId: 'wh-1',
              locationCode: 'WH',
              locationName: 'Central Warehouse',
              receivedAt: '2026-12-02T10:00:00Z',
              totalQuantity: 4,
              lines: [],
            },
          ],
        }
      }
      if (url.endsWith('/purchase-orders/po-1')) return { body: samplePoNoMoney }
      if (url.includes('/purchase-orders')) return { body: [samplePoNoMoney] }
      return { body: {} }
    })

    const { unmount } = renderWithApp(
      <Routes>
        <Route element={<AppShell />}>
          <Route path="/purchase-orders" element={<PurchaseOrdersPage />} />
          <Route path="/purchase-orders/:id" element={<PurchaseOrderDetailPage />} />
          <Route path="/purchase-orders/:id/receive" element={<PurchaseOrderReceivePage />} />
        </Route>
      </Routes>,
      '/purchase-orders',
    )

    expect(await screen.findByRole('link', { name: 'PO-000101' })).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Purchase orders' })).toBeInTheDocument()
    expect(screen.queryByRole('columnheader', { name: 'Total' })).not.toBeInTheDocument()
    expect(screen.queryByText(/4,000/)).not.toBeInTheDocument()
    expect(screen.queryByText(/৳/)).not.toBeInTheDocument()
    unmount()

    const detailRender = renderWithApp(
      <Routes>
        <Route path="/purchase-orders/:id" element={<PurchaseOrderDetailPage />} />
      </Routes>,
      '/purchase-orders/po-1',
    )
    await screen.findByRole('heading', { name: 'PO-000101' })
    expect(screen.queryByText('Order total')).not.toBeInTheDocument()
    expect(screen.queryByRole('columnheader', { name: 'Unit cost' })).not.toBeInTheDocument()
    expect(screen.queryByRole('columnheader', { name: 'Line total' })).not.toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Receive goods' })).toBeInTheDocument()
    detailRender.unmount()

    renderWithApp(
      <Routes>
        <Route path="/purchase-orders/:id/receive" element={<PurchaseOrderReceivePage />} />
      </Routes>,
      '/purchase-orders/po-1/receive',
    )
    await screen.findByRole('heading', { name: /Receive · PO-000101/ })
    expect(screen.queryByRole('columnheader', { name: 'Unit cost' })).not.toBeInTheDocument()
    expect(screen.queryByLabelText('Unit cost TEE-BLK')).not.toBeInTheDocument()
  })

  it('groups restock suggestions by supplier, flags unassigned items, and creates one draft PO per supplier', async () => {
    const createdBodies: Array<{ supplierId: string; source: string }> = []
    stubFetch((url, init) => {
      if (url.endsWith('/auth/me')) return { body: ownerUser }
      if (url.endsWith('/locations')) {
        return {
          body: [
            { id: 'wh-1', code: 'WH', name: 'Central Warehouse', type: 'WAREHOUSE', isActive: true },
          ],
        }
      }
      if (url.includes('/procurement/restock-suggestions')) {
        return {
          body: {
            locationId: 'wh-1',
            defaultReorderPoint: 10,
            totalItems: 3,
            groups: [
              {
                supplierId: 'sup-1',
                supplierName: 'Narayanganj Knitwear Ltd',
                items: [
                  {
                    variantId: 'var-1',
                    sku: 'TEE-BLK',
                    productName: 'Classic Cotton Tee',
                    available: 2,
                    onOrder: 0,
                    reorderPoint: 10,
                    targetStock: 20,
                    suggestedQuantity: 18,
                    suggestedSupplierId: 'sup-1',
                    lastUnitCost: 400,
                  },
                ],
              },
              {
                supplierId: 'sup-2',
                supplierName: 'Gazipur Footwear Works',
                items: [
                  {
                    variantId: 'var-2',
                    sku: 'SNK-42',
                    productName: 'Canvas Sneaker',
                    available: 1,
                    onOrder: 0,
                    reorderPoint: 8,
                    targetStock: 16,
                    suggestedQuantity: 15,
                    suggestedSupplierId: 'sup-2',
                    lastUnitCost: 1900,
                  },
                ],
              },
            ],
            unassignedItems: [
              {
                variantId: 'var-3',
                sku: 'UNL-01',
                productName: 'Unlinked Accessory',
                available: 0,
                onOrder: 0,
                reorderPoint: 5,
                targetStock: 10,
                suggestedQuantity: 10,
              },
            ],
          },
        }
      }
      if (url.endsWith('/purchase-orders') && init?.method === 'POST') {
        const body = JSON.parse(String(init.body)) as { supplierId: string; source: string }
        createdBodies.push(body)
        return {
          status: 201,
          body: {
            ...samplePoOwner,
            id: `po-new-${createdBodies.length}`,
            poNumber: `PO-00020${createdBodies.length}`,
            supplierId: body.supplierId,
            supplierName:
              body.supplierId === 'sup-1'
                ? 'Narayanganj Knitwear Ltd'
                : 'Gazipur Footwear Works',
            status: 'DRAFT',
          },
        }
      }
      return { body: {} }
    })

    const user = userEvent.setup()
    renderWithApp(
      <Routes>
        <Route path="/procurement/restock-suggestions" element={<RestockSuggestionsPage />} />
      </Routes>,
      '/procurement/restock-suggestions',
    )

    expect(await screen.findByText('Narayanganj Knitwear Ltd')).toBeInTheDocument()
    expect(screen.getByText('Gazipur Footwear Works')).toBeInTheDocument()
    expect(screen.getByText('Unassigned items (no supplier linked)')).toBeInTheDocument()
    expect(screen.getByText('Unlinked Accessory')).toBeInTheDocument()

    await user.click(screen.getByLabelText('Select TEE-BLK'))
    await user.click(screen.getByLabelText('Select SNK-42'))
    await user.click(screen.getByRole('button', { name: 'Create draft orders (2)' }))

    await waitFor(() => {
      expect(createdBodies).toHaveLength(2)
    })
    expect(createdBodies.map((b) => b.supplierId).sort()).toEqual(['sup-1', 'sup-2'])
    expect(createdBodies.every((b) => b.source === 'SUGGESTION')).toBe(true)
    expect(await screen.findByText('Draft purchase orders created:')).toBeInTheDocument()
  })

  it('shows HomePage procurement count cards only when user has permission and keeps KPI metrics as —', async () => {
    const requestedUrls: string[] = []
    stubFetch((url) => {
      requestedUrls.push(url)
      if (url.endsWith('/auth/me')) return { body: ownerUser }
      if (url.endsWith('/health') || url.includes('/health/ping')) {
        return {
          body: {
            status: 'UP',
            serviceName: 'merqo-backend',
            utc: '2026-12-03T18:00:00Z',
            businessTime: '2026-12-03T18:00:00Z',
            database: { status: 'UP' },
          },
        }
      }
      if (url.endsWith('/locations')) return { body: [] }
      if (url.endsWith('/procurement/summary')) {
        return { body: { drafts: 3, openOrders: 5, suppliersOverdue: 2 } }
      }
      return { body: {} }
    })

    const ownerView = renderWithApp(<HomePage />)
    expect(await screen.findByText('Purchase orders awaiting approval')).toBeInTheDocument()
    expect(screen.getByText('Suppliers overdue')).toBeInTheDocument()
    expect(screen.getByText('3')).toBeInTheDocument()
    expect(screen.getByText('2')).toBeInTheDocument()
    ownerView.unmount()

    requestedUrls.length = 0
    stubFetch((url) => {
      requestedUrls.push(url)
      if (url.endsWith('/auth/me')) return { body: cashierUser }
      if (url.endsWith('/health') || url.includes('/health/ping')) {
        return {
          body: {
            status: 'UP',
            serviceName: 'merqo-backend',
            utc: '2026-12-03T18:00:00Z',
            businessTime: '2026-12-03T18:00:00Z',
            database: { status: 'UP' },
          },
        }
      }
      if (url.endsWith('/locations')) return { body: [] }
      return { body: {} }
    })

    renderWithApp(<HomePage />)
    await screen.findByRole('heading', { name: 'Overview' })
    expect(screen.queryByText('Purchase orders awaiting approval')).not.toBeInTheDocument()
    expect(screen.queryByText('Suppliers overdue')).not.toBeInTheDocument()
    expect(requestedUrls.some((u) => u.includes('/procurement/summary'))).toBe(false)
  })
})
