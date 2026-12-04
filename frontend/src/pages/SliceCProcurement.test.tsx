import { beforeEach, describe, expect, it, vi } from 'vitest'
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes } from 'react-router-dom'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import App from '../App'
import { ToastProvider } from '../components/ui'
import { SessionProvider } from '../session/SessionProvider'
import type { CurrentUser } from '../api/models'
import PurchaseOrderEditorPage from './PurchaseOrderEditorPage'
import QuickPurchasePage from './QuickPurchasePage'

function createClient() {
  return new QueryClient({
    defaultOptions: { queries: { retry: false, gcTime: 0, staleTime: 0 } },
  })
}

function makeUser(
  username: string,
  accountType: 'OWNER' | 'MANAGER' | 'STAFF',
  permissionCodes: string[],
): CurrentUser {
  return {
    id: `u-${username}`,
    username,
    fullName: username,
    email: null,
    accountType,
    mustChangePassword: false,
    isDemo: false,
    employeeCode: null,
    maxDiscountPercent: '100.00',
    locations: [{ id: 'wh-1' }],
    permissions: permissionCodes.map((code) => ({
      code,
      module: 'PROCUREMENT',
      description: code,
      scope: 'ALL',
      locationIds: [],
    })),
  }
}

const ownerUser = makeUser('owner', 'OWNER', [
  'PRODUCT_VIEW',
  'COST_VIEW',
  'INVENTORY_VIEW',
  'SUPPLIER_VIEW',
  'SUPPLIER_MANAGE',
  'PO_CREATE',
  'PO_APPROVE',
  'PO_RECEIVE',
  'SUPPLIER_PAYMENT_RECORD',
])

const restrictedPoCreator = makeUser('buyer', 'STAFF', [
  'PRODUCT_VIEW',
  'PO_CREATE',
])

function renderAt(initialPath: string, ui?: React.ReactNode) {
  return render(
    <QueryClientProvider client={createClient()}>
      <ToastProvider>
        <SessionProvider>
          <MemoryRouter initialEntries={[initialPath]}>
            {ui ?? <App />}
          </MemoryRouter>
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

const suppliersFixture = [
  {
    id: 'sup-1',
    name: 'Dhaka Knitwear',
    businessName: null,
    contactName: 'Karim',
    phone: '01711000111',
    whatsappNumber: '01711000111',
    email: null,
    address: null,
    notes: null,
    paymentTermsDays: 15,
    isActive: true,
    callUrl: 'tel:01711000111',
    whatsappUrl: 'https://wa.me/8801711000111',
    hasWhatsapp: true,
    categories: [],
    createdAt: '2026-12-01T00:00:00Z',
    updatedAt: '2026-12-01T00:00:00Z',
  },
]

const locationsFixture = [
  {
    id: 'wh-1',
    code: 'WH',
    name: 'Main Warehouse',
    type: 'WAREHOUSE',
    isActive: true,
    isOnlineFulfillment: true,
  },
]

const supplierVariantsList = [
  {
    id: 'var-1',
    productId: 'prod-1',
    productCode: 'P-100',
    productName: 'Classic Tee',
    sku: 'TEE-1',
    color: 'Black',
    size: 'M',
    otherAttribute: null,
    primaryBarcode: '8901234567890',
    sellingPrice: 800,
    costPrice: 420,
    agreedUnitCost: 410,
    lastUnitCost: 415,
    isActive: true,
    suppliedBySupplier: true,
    isLinked: true,
    isPreferred: true,
  },
]

const allCatalogVariants = [
  {
    id: 'var-1',
    productId: 'prod-1',
    productCode: 'P-100',
    productName: 'Classic Tee',
    sku: 'TEE-1',
    color: 'Black',
    size: 'M',
    otherAttribute: null,
    primaryBarcode: '8901234567890',
    sellingPrice: '800.00',
    costPrice: '420.00',
    isActive: true,
  },
  {
    id: 'var-2',
    productId: 'prod-2',
    productCode: 'P-200',
    productName: 'Oxford Polo',
    sku: 'POLO-NVY',
    color: 'Navy',
    size: 'L',
    otherAttribute: null,
    primaryBarcode: '8901234567999',
    sellingPrice: '1200.00',
    costPrice: '650.00',
    isActive: true,
  },
]

function filterItems<T extends { productName?: string | null; productCode?: string | null; sku: string; primaryBarcode?: string | null }>(
  items: T[],
  url: string,
): T[] {
  const qMatch = /[?&]q=([^&]+)/.exec(url)
  const q = qMatch ? decodeURIComponent(qMatch[1]).toLowerCase() : ''
  if (!q) return items
  return items.filter(
    (item) =>
      (item.productName ?? '').toLowerCase().includes(q) ||
      (item.productCode ?? '').toLowerCase().includes(q) ||
      item.sku.toLowerCase().includes(q) ||
      (item.primaryBarcode ?? '').toLowerCase().includes(q),
  )
}

describe('Phase 7B Slice C: PO Editor, Quick Purchase, Product Search & Supplier Filter', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
  })

  it('submits QuickPurchasePage with real backend response body (receipt key) and navigates to PO detail', async () => {
    const submitted: Array<{ url: string; headers?: HeadersInit; body: Record<string, unknown> }> = []
    stubFetch((url, init) => {
      if (url.includes('/auth/me')) return { body: ownerUser }
      if (url.includes('/auth/status')) {
        return { body: { setupRequired: false, demoMode: false, businessName: 'Merqo' } }
      }
      if (url.includes('/suppliers/sup-1/products')) return { body: [] }
      if (url.includes('/suppliers/sup-1/orderable-variants')) {
        const items = filterItems(supplierVariantsList, url)
        return { body: { items, page: 0, size: 50, totalItems: items.length, totalPages: 1, hasNext: false } }
      }
      if (url.includes('/suppliers?') || url.endsWith('/suppliers')) return { body: suppliersFixture }
      if (url.endsWith('/locations')) return { body: locationsFixture }
      if (url.includes('/catalog/variants?')) {
        const items = filterItems(allCatalogVariants, url)
        return { body: { items, page: 0, size: 50, totalItems: items.length, totalPages: 1, hasNext: false } }
      }
      if (url.endsWith('/purchase-orders/quick') && init?.method === 'POST') {
        submitted.push({
          url,
          headers: init.headers,
          body: JSON.parse(String(init.body)),
        })
        return {
          status: 201,
          body: {
            id: 'po-q1',
            poNumber: 'PO-000201',
            status: 'RECEIVED',
            receiptId: 'grn-q1',
            receiptNumber: 'GRN-000201',
            totalValue: 2050.0,
            purchaseOrder: {
              id: 'po-q1',
              poNumber: 'PO-000201',
              supplierId: 'sup-1',
              supplierName: 'Dhaka Knitwear',
              destinationLocationId: 'wh-1',
              status: 'RECEIVED',
              source: 'QUICK',
              lineCount: 1,
              totalOrderedQuantity: 1,
              totalReceivedQuantity: 1,
              totalAmount: 410.0,
            },
            receipt: {
              id: 'grn-q1',
              receiptNumber: 'GRN-000201',
              purchaseOrderId: 'po-q1',
              poNumber: 'PO-000201',
              poStatus: 'RECEIVED',
              supplierId: 'sup-1',
              locationId: 'wh-1',
              lineCount: 1,
              totalQuantity: 1,
              totalValue: 410.0,
            },
          },
        }
      }
      return { body: {} }
    })

    renderAt(
      '/purchase-orders/quick',
      <Routes>
        <Route path="/purchase-orders/quick" element={<QuickPurchasePage />} />
        <Route path="/purchase-orders/:id" element={<div>PO Detail Route Rendered</div>} />
      </Routes>,
    )

    const supplierSelect = await screen.findByLabelText('Supplier')
    await within(supplierSelect).findByRole('option', { name: 'Dhaka Knitwear' })
    await userEvent.selectOptions(supplierSelect, 'sup-1')

    const destSelect = screen.getByLabelText('Destination')
    await within(destSelect).findByRole('option', { name: /Main Warehouse/ })
    await userEvent.selectOptions(destSelect, 'wh-1')

    const varSelect = screen.getByLabelText('Pick variant')
    await within(varSelect).findByRole('option', { name: /TEE-1/ })
    await userEvent.selectOptions(varSelect, 'var-1')
    await userEvent.click(screen.getByRole('button', { name: 'Add line' }))

    await userEvent.click(screen.getByRole('button', { name: 'Complete quick purchase' }))
    await waitFor(() => expect(submitted).toHaveLength(1))
    expect(submitted[0].body).toMatchObject({
      supplierId: 'sup-1',
      destinationLocationId: 'wh-1',
      lines: [{ variantId: 'var-1', quantity: 1, unitCost: 410 }],
    })
    expect(await screen.findByText('PO Detail Route Rendered')).toBeInTheDocument()
  })

  it('allows restricted PO_CREATE user without COST_VIEW/SUPPLIER_VIEW to submit a draft PO via App route', async () => {
    const submitted: Array<{ url: string; body: Record<string, unknown> }> = []
    stubFetch((url, init) => {
      if (url.includes('/auth/me')) return { body: restrictedPoCreator }
      if (url.includes('/auth/status')) {
        return { body: { setupRequired: false, demoMode: false, businessName: 'Merqo' } }
      }
      if (url.includes('/suppliers/sup-1/products')) return { body: [] }
      if (url.includes('/suppliers/sup-1/orderable-variants')) {
        const items = filterItems(supplierVariantsList, url)
        return { body: { items, page: 0, size: 50, totalItems: items.length, totalPages: 1, hasNext: false } }
      }
      if (url.includes('/suppliers?') || url.endsWith('/suppliers')) return { body: suppliersFixture }
      if (url.endsWith('/locations')) return { body: locationsFixture }
      if (url.includes('/catalog/variants?')) {
        const items = filterItems(allCatalogVariants, url)
        return { body: { items, page: 0, size: 50, totalItems: items.length, totalPages: 1, hasNext: false } }
      }
      if (url.endsWith('/purchase-orders') && init?.method === 'POST') {
        submitted.push({ url, body: JSON.parse(String(init.body)) })
        return {
          status: 201,
          body: {
            id: 'po-r1',
            poNumber: 'PO-000202',
            supplierId: 'sup-1',
            supplierName: 'Dhaka Knitwear',
            destinationLocationId: 'wh-1',
            status: 'DRAFT',
            isEditable: true,
            isReceivable: false,
            isCancellable: true,
            isTerminal: false,
            source: 'MANUAL',
            lines: [],
            statusHistory: [],
          },
        }
      }
      if (url.includes('/purchase-orders/po-r1/receipts')) return { body: [] }
      if (url.includes('/purchase-orders/po-r1')) {
        return {
          body: {
            id: 'po-r1',
            poNumber: 'PO-000202',
            supplierId: 'sup-1',
            supplierName: 'Dhaka Knitwear',
            destinationLocationId: 'wh-1',
            status: 'DRAFT',
            isEditable: true,
            isReceivable: false,
            isCancellable: true,
            isTerminal: false,
            source: 'MANUAL',
            lineCount: 1,
            totalOrderedQuantity: 1,
            totalReceivedQuantity: 0,
            lines: [],
            statusHistory: [],
          },
        }
      }
      return { body: {} }
    })

    renderAt('/purchase-orders/new')

    const supplierSelect = await screen.findByLabelText('Supplier')
    await within(supplierSelect).findByRole('option', { name: 'Dhaka Knitwear' })
    await userEvent.selectOptions(supplierSelect, 'sup-1')

    const destSelect = screen.getByLabelText('Destination location')
    await within(destSelect).findByRole('option', { name: /Main Warehouse/ })
    await userEvent.selectOptions(destSelect, 'wh-1')

    const varSelect = screen.getByLabelText('Pick variant')
    await within(varSelect).findByRole('option', { name: /TEE-1/ })
    await userEvent.selectOptions(varSelect, 'var-1')
    await userEvent.click(screen.getByRole('button', { name: 'Add line' }))

    await userEvent.click(screen.getByRole('button', { name: 'Save draft' }))
    await waitFor(() => expect(submitted).toHaveLength(1))
    expect(await screen.findByRole('heading', { name: 'PO-000202' })).toBeInTheDocument()
  })

  it('blocks PO_CREATE-only user without PO_APPROVE and PO_RECEIVE from /purchase-orders/quick route in App', async () => {
    stubFetch((url) => {
      if (url.includes('/auth/me')) return { body: restrictedPoCreator }
      if (url.includes('/auth/status')) {
        return { body: { setupRequired: false, demoMode: false, businessName: 'Merqo' } }
      }
      return { body: {} }
    })

    renderAt('/purchase-orders/quick')
    expect(await screen.findByText(/This screen is not open to your account/i)).toBeInTheDocument()
  })

  it('supports debounced product search with keyboard selection, supplier-default filter, Show all products toggle, and Not previously supplied badge', async () => {
    const requestedUrls: string[] = []
    stubFetch((url, init) => {
      requestedUrls.push(url)
      if (url.includes('/auth/me')) return { body: ownerUser }
      if (url.includes('/auth/status')) {
        return { body: { setupRequired: false, demoMode: false, businessName: 'Merqo' } }
      }
      if (url.includes('/suppliers/sup-1/products')) return { body: [] }
      if (url.includes('/suppliers/sup-1/orderable-variants')) {
        const items = filterItems(supplierVariantsList, url)
        return { body: { items, page: 0, size: 50, totalItems: items.length, totalPages: 1, hasNext: false } }
      }
      if (url.includes('/suppliers?') || url.endsWith('/suppliers')) return { body: suppliersFixture }
      if (url.endsWith('/locations')) return { body: locationsFixture }
      if (url.includes('/catalog/variants?')) {
        const items = filterItems(allCatalogVariants, url)
        return { body: { items, page: 0, size: 50, totalItems: items.length, totalPages: 1, hasNext: false } }
      }
      if (url.endsWith('/purchase-orders') && init?.method === 'POST') {
        return {
          status: 201,
          body: {
            id: 'po-s1',
            poNumber: 'PO-000203',
            supplierId: 'sup-1',
            destinationLocationId: 'wh-1',
            status: 'DRAFT',
            isEditable: true,
            isReceivable: false,
            isCancellable: true,
            isTerminal: false,
            source: 'MANUAL',
            lines: [],
            statusHistory: [],
          },
        }
      }
      return { body: {} }
    })

    renderAt(
      '/purchase-orders/new',
      <Routes>
        <Route path="/purchase-orders/new" element={<PurchaseOrderEditorPage />} />
        <Route path="/purchase-orders/:id" element={<div>Saved PO Screen</div>} />
      </Routes>,
    )

    const supplierSelect = await screen.findByLabelText('Supplier')
    await within(supplierSelect).findByRole('option', { name: 'Dhaka Knitwear' })
    await userEvent.selectOptions(supplierSelect, 'sup-1')

    // Default filter: only sup-1's orderable variant (TEE-1) is shown; POLO-NVY is absent
    const pickSelect = screen.getByLabelText('Pick variant')
    await within(pickSelect).findByRole('option', { name: /TEE-1/ })
    expect(within(pickSelect).queryByRole('option', { name: /POLO-NVY/ })).not.toBeInTheDocument()
    expect(requestedUrls.some((u) => u.includes('/suppliers/sup-1/orderable-variants'))).toBe(true)

    // Toggle "Show all products" -> queries /catalog/variants and reveals POLO-NVY with badge
    await userEvent.click(screen.getByLabelText('Show all products'))
    await within(pickSelect).findByRole('option', { name: /POLO-NVY/ })

    // Type partial product code / name in debounced search box and pick via keyboard Enter
    const searchBox = screen.getByLabelText('Search products')
    await userEvent.type(searchBox, 'Oxford')
    const listbox = await screen.findByRole('listbox')
    // Wait for the 200ms debounce to filter out TEE-1 so only Oxford Polo remains
    await waitFor(() =>
      expect(within(listbox).queryByRole('option', { name: /TEE-1/ })).not.toBeInTheDocument(),
    )
    const option = await within(listbox).findByRole('option', { name: /Oxford Polo.*POLO-NVY/i })
    expect(within(option).getByText('Not previously supplied')).toBeInTheDocument()

    await userEvent.keyboard('{ArrowDown}{ArrowUp}{Enter}')
    // Line table adds POLO-NVY and badges it as Not previously supplied
    expect(await screen.findByLabelText('Quantity POLO-NVY')).toBeInTheDocument()
    expect(screen.getAllByText('Not previously supplied').length).toBeGreaterThanOrEqual(1)
  })

  it('filters QuickPurchasePage picker to selected supplier by default and reveals catalog when Show all products is toggled', async () => {
    stubFetch((url) => {
      if (url.includes('/auth/me')) return { body: ownerUser }
      if (url.includes('/auth/status')) {
        return { body: { setupRequired: false, demoMode: false, businessName: 'Merqo' } }
      }
      if (url.includes('/suppliers/sup-1/products')) return { body: [] }
      if (url.includes('/suppliers/sup-1/orderable-variants')) {
        const items = filterItems(supplierVariantsList, url)
        return { body: { items, page: 0, size: 50, totalItems: items.length, totalPages: 1, hasNext: false } }
      }
      if (url.includes('/suppliers?') || url.endsWith('/suppliers')) return { body: suppliersFixture }
      if (url.endsWith('/locations')) return { body: locationsFixture }
      if (url.includes('/catalog/variants?')) {
        const items = filterItems(allCatalogVariants, url)
        return { body: { items, page: 0, size: 50, totalItems: items.length, totalPages: 1, hasNext: false } }
      }
      return { body: {} }
    })

    renderAt(
      '/purchase-orders/quick',
      <Routes>
        <Route path="/purchase-orders/quick" element={<QuickPurchasePage />} />
      </Routes>,
    )

    const supplierSelect = await screen.findByLabelText('Supplier')
    await within(supplierSelect).findByRole('option', { name: 'Dhaka Knitwear' })
    await userEvent.selectOptions(supplierSelect, 'sup-1')

    const pickSelect = screen.getByLabelText('Pick variant')
    await within(pickSelect).findByRole('option', { name: /TEE-1/ })
    expect(within(pickSelect).queryByRole('option', { name: /POLO-NVY/ })).not.toBeInTheDocument()

    await userEvent.click(screen.getByLabelText('Show all products'))
    await within(pickSelect).findByRole('option', { name: /POLO-NVY/ })
  })
})
