import { beforeEach, describe, expect, it, vi } from 'vitest'
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes } from 'react-router-dom'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { adjustmentFormSchema, manualOrderFormSchema, policyFormSchema, transferRequestSchema } from '../lib/validation'
import { ToastProvider } from '../components/ui'
import type { CurrentUser } from '../api/models'
import { SessionProvider } from '../session/SessionProvider'
import { OrderPaymentsCard } from '../components/OrderPaymentsCard'
import PaymentsPage from './PaymentsPage'
import SupplierDetailPage from './SupplierDetailPage'
import PurchaseOrderEditorPage from './PurchaseOrderEditorPage'
import PurchaseOrderReceivePage from './PurchaseOrderReceivePage'
import QuickPurchasePage from './QuickPurchasePage'
import InventoryPage from './InventoryPage'
import ProductsPage from './ProductsPage'
import ProductDetailPage from './ProductDetailPage'
import PromotionsPage from './PromotionsPage'
import PosPage from './PosPage'
import ApprovalPinPage from './ApprovalPinPage'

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
  locations: [{ id: 'wh-1' }, { id: 'br-1' }],
  permissions: [
    'ORDER_VIEW',
    'ORDER_CONFIRM',
    'PAYMENT_VIEW',
    'PAYMENT_RECORD',
    'PAYMENT_VERIFY',
    'REFUND_REQUEST',
    'REFUND_APPROVE',
    'REFUND_PAY',
    'COD_SETTLEMENT_MANAGE',
    'SUPPLIER_VIEW',
    'SUPPLIER_MANAGE',
    'SUPPLIER_LEDGER_VIEW',
    'SUPPLIER_PAYMENT_RECORD',
    'SUPPLIER_LEDGER_ADJUST',
    'PO_VIEW',
    'PO_CREATE',
    'PO_APPROVE',
    'PO_RECEIVE',
    'COST_VIEW',
    'STOCK_VIEW',
    'INVENTORY_ADJUST',
    'PRODUCT_VIEW',
    'PRODUCT_CREATE',
    'PRODUCT_EDIT',
    'COST_MANAGE',
    'PROMOTION_VIEW',
    'DISCOUNT_MANAGE',
    'POS_SELL',
    'POS_DISCOUNT',
    'POS_DISCOUNT_APPROVE',
    'POS_CASH_SESSION',
    'SETTINGS_VIEW',
  ].map((code) => ({
    code,
    module: 'ALL',
    description: code,
    scope: 'ALL',
    locationIds: [],
  })),
}

function renderApp(ui: React.ReactNode, initialPath = '/') {
  const client = new QueryClient({
    defaultOptions: { queries: { retry: false, gcTime: 0, staleTime: 0 } },
  })
  return render(
    <QueryClientProvider client={client}>
      <ToastProvider>
        <SessionProvider>
          <MemoryRouter initialEntries={[initialPath]}>{ui}</MemoryRouter>
        </SessionProvider>
      </ToastProvider>
    </QueryClientProvider>,
  )
}

function stubFetch(handler: (url: string, init?: RequestInit) => { status?: number; body: unknown }) {
  const fn = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
    const url = String(input)
    const res = handler(url, init)
    const status = res.status ?? 200
    return {
      ok: status >= 200 && status < 300,
      status,
      statusText: status >= 200 && status < 300 ? 'OK' : 'Error',
      headers: new Headers(),
      url,
      text: async () => JSON.stringify(res.body),
      json: async () => res.body,
    } as unknown as Response
  })
  vi.stubGlobal('fetch', fn)
  return fn
}

const locationsBody = [
  {
    id: 'wh-1',
    code: 'WH',
    name: 'Main Warehouse',
    locationType: 'WAREHOUSE',
    address: null,
    phone: null,
    isActive: true,
    isOnlineFulfillment: true,
  },
  {
    id: 'br-1',
    code: 'DHK1',
    name: 'Banani Branch',
    locationType: 'BRANCH',
    address: null,
    phone: null,
    isActive: true,
    isOnlineFulfillment: false,
  },
]

describe('Phase 7B Slice A1: Realistic numeric backend payload form submissions', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
  })

  it('OrderPaymentsCard submits prefilled Record payment (numeric claim & numeric TrxID), Verify, Refund request & payout, and COD collection', async () => {
    const submitted: Array<{ url: string; body: Record<string, unknown> }> = []
    stubFetch((url, init) => {
      if (url.includes('/auth/me')) return { body: ownerUser }
      if (url.includes('/auth/status')) {
        return { body: { setupRequired: false, demoMode: true, businessName: 'Merqo', paymentMode: 'manual', providerCheckEnabled: false } }
      }
      if (url.includes('/orders/ord-1/payments/claim-prefill')) {
        return {
          body: {
            hasClaim: true,
            method: 'BKASH',
            // Realistic Jackson BigDecimal + numeric TrxID edge case
            reference: '12345678',
            claimedAmount: 300.0,
            remainingAllowed: 300.0,
          },
        }
      }
      if (url.includes('/orders/ord-1/payments') && init?.method === 'POST') {
        submitted.push({ url, body: JSON.parse(String(init.body)) })
        return { status: 201, body: { id: 'p-new', paymentNumber: 'PAY-099', method: 'BKASH', amount: 300, reference: '12345678', source: 'WEBSITE_CLAIM', status: 'PENDING_VERIFICATION' } }
      }
      if (url.includes('/payments/p-1/verify') && init?.method === 'POST') {
        submitted.push({ url, body: JSON.parse(String(init.body)) })
        return { body: { id: 'p-1', status: 'VERIFIED' } }
      }
      if (url.includes('/orders/ord-1/refunds') && init?.method === 'POST') {
        submitted.push({ url, body: JSON.parse(String(init.body)) })
        return { status: 201, body: { id: 'rf-new', refundNumber: 'RF-002', status: 'REQUESTED' } }
      }
      if (url.includes('/refunds/rf-1/pay') && init?.method === 'POST') {
        submitted.push({ url, body: JSON.parse(String(init.body)) })
        return { body: { id: 'rf-1', status: 'PAID' } }
      }
      if (url.includes('/orders/ord-1/cod-collections') && init?.method === 'POST') {
        submitted.push({ url, body: JSON.parse(String(init.body)) })
        return { status: 201, body: { id: 'cod-1' } }
      }
      if (url.includes('/orders/ord-1/payments')) {
        return {
          body: {
            orderId: 'ord-1',
            orderNumber: 'ORD-000101',
            orderStatus: 'CONFIRMED',
            paymentMode: 'ADVANCE_COD',
            total: 1060.0,
            advanceAmount: 300.0,
            codAmount: 760.0,
            claimedAdvance: { hasClaim: true, method: 'BKASH', reference: '12345678', claimedAmount: 300.0, remainingAllowed: 300.0 },
            position: {
              requiredPrepayment: 300.0,
              verifiedPaid: 500.0,
              pendingPaid: 300.0,
              rejectedPaid: 0,
              refundedPaid: 0,
              refundReserved: 0,
              netHeld: 500.0,
              refundable: 200.0,
              prepaymentSatisfied: false,
              shortfall: 300.0,
              codExpected: 760.0,
              codCollected: 0,
              codSettledGross: 0,
              codFeesDeducted: 0,
              codWithCourier: 0,
              codUncollected: 760.0,
              readyForShipment: true,
              refundDue: false,
            },
            payments: [
              {
                id: 'p-1',
                paymentNumber: 'PAY-001',
                orderId: 'ord-1',
                orderNumber: 'ORD-000101',
                method: 'BKASH',
                amount: 300.0,
                reference: '99887766',
                source: 'WEBSITE_CLAIM',
                payerNote: null,
                recordedBy: 'u-owner',
                recordedByUsername: 'owner',
                recordedAt: '2026-11-28T06:00:00Z',
                status: 'PENDING_VERIFICATION',
                decision: null,
              },
            ],
            refunds: [
              {
                id: 'rf-1',
                refundNumber: 'RF-001',
                orderId: 'ord-1',
                orderNumber: 'ORD-000101',
                customerName: 'Nadia',
                amount: 100.0,
                reason: 'Customer cancelled',
                status: 'APPROVED',
                requestedByUsername: 'owner',
                requestedAt: '2026-11-28T07:00:00Z',
                approvedByUsername: 'owner',
                approvedAt: '2026-11-28T07:05:00Z',
                payoutMethod: null,
                payoutReference: null,
                paidByUsername: null,
                paidAt: null,
                note: null,
              },
            ],
            codCollections: [],
          },
        }
      }
      return { body: {} }
    })

    renderApp(<OrderPaymentsCard orderId="ord-1" />)
    expect(await screen.findByText('PAY-001')).toBeInTheDocument()

    // 1. Record payment with prefilled numeric claim -> submit directly
    await userEvent.click(screen.getByRole('button', { name: 'Record payment' }))
    const recDialog = await screen.findByRole('dialog')
    await userEvent.click(within(recDialog).getByRole('button', { name: 'Save payment' }))
    await waitFor(() => expect(submitted.some((s) => s.url.endsWith('/orders/ord-1/payments'))).toBe(true))
    expect(submitted.find((s) => s.url.endsWith('/orders/ord-1/payments'))?.body).toMatchObject({
      method: 'BKASH',
      amount: '300',
      reference: '12345678',
      fromClaim: true,
    })

    // 2. Record COD collection with prefilled numeric codUncollected (760)
    await userEvent.click(screen.getByRole('button', { name: 'Record COD collection' }))
    const codDialog = await screen.findByRole('dialog')
    await userEvent.click(within(codDialog).getByRole('button', { name: 'Save COD collection' }))
    await waitFor(() => expect(submitted.some((s) => s.url.includes('/cod-collections'))).toBe(true))
    expect(submitted.find((s) => s.url.includes('/cod-collections'))?.body).toMatchObject({
      amount: '760',
    })

    // 3. Verify payment with prefilled numeric payment.amount (300)
    await userEvent.click(screen.getByRole('button', { name: 'Verify / Reject' }))
    const verDialog = await screen.findByRole('dialog')
    await userEvent.type(within(verDialog).getByLabelText('Verification evidence'), 'Matched in bKash statement')
    await userEvent.click(within(verDialog).getByRole('button', { name: 'Confirm verified' }))
    await waitFor(() => expect(submitted.some((s) => s.url.includes('/payments/p-1/verify'))).toBe(true))
    expect(submitted.find((s) => s.url.includes('/payments/p-1/verify'))?.body).toMatchObject({
      decision: 'VERIFIED',
      confirmedAmount: '300',
    })

    // 4. Request refund with prefilled numeric refundable (200)
    await userEvent.click(screen.getByRole('button', { name: 'Request refund' }))
    const reqDialog = await screen.findByRole('dialog')
    await userEvent.type(within(reqDialog).getByLabelText('Refund note'), 'Overpayment')
    await userEvent.click(within(reqDialog).getByRole('button', { name: 'Submit request' }))
    await waitFor(() => expect(submitted.some((s) => s.url.includes('/orders/ord-1/refunds'))).toBe(true))
    expect(submitted.find((s) => s.url.includes('/orders/ord-1/refunds'))?.body).toMatchObject({
      amount: '200',
    })

    // 5. Payout approved refund
    await userEvent.click(screen.getByRole('button', { name: 'Record payout' }))
    const payOutDialog = await screen.findByRole('dialog')
    await userEvent.type(within(payOutDialog).getByLabelText('Payout reference'), 'RFBK1001')
    await userEvent.click(within(payOutDialog).getByRole('button', { name: 'Confirm payout' }))
    await waitFor(() => expect(submitted.some((s) => s.url.includes('/refunds/rf-1/pay'))).toBe(true))
  })

  it('PaymentsPage submits Verify payment, Refund request from Refunds due, and COD settlement with numeric JSON balances', async () => {
    const submitted: Array<{ url: string; body: Record<string, unknown> }> = []
    stubFetch((url, init) => {
      if (url.includes('/auth/me')) return { body: ownerUser }
      if (url.includes('/auth/status')) {
        return { body: { setupRequired: false, demoMode: true, businessName: 'Merqo', paymentMode: 'manual', providerCheckEnabled: false } }
      }
      if (url.includes('/locations')) return { body: locationsBody }
      if (url.includes('/payments/history')) return { body: { items: [], page: 0, size: 20, totalItems: 0, totalPages: 0, hasNext: false } }
      if (url.includes('/payments/summary')) return { body: { totalCount: 0, totalAmount: 0, byType: [], byMethod: [] } }
      if (url.includes('/payments/pending')) {
        return {
          body: [
            {
              id: 'p-pend',
              paymentNumber: 'PAY-020',
              orderId: 'ord-2',
              orderNumber: 'ORD-000200',
              orderStatus: 'CONFIRMED',
              customerName: 'Nadia',
              method: 'BKASH',
              amount: 450.0,
              reference: 'BK4500',
              source: 'WEBSITE_CLAIM',
              recordedBy: 'u-owner',
              recordedByUsername: 'owner',
              recordedAt: '2026-11-28T06:00:00Z',
              hoursPending: 2,
              overdue: false,
            },
          ],
        }
      }
      if (url.includes('/payments/p-pend/verify') && init?.method === 'POST') {
        submitted.push({ url, body: JSON.parse(String(init.body)) })
        return { body: { id: 'p-pend', status: 'VERIFIED' } }
      }
      if (url.includes('/refunds/due')) {
        return {
          body: [
            {
              orderId: 'ord-can',
              orderNumber: 'ORD-000300',
              orderStatus: 'CANCELLED',
              customerName: 'Kamal',
              verifiedPaid: 500.0,
              refundedPaid: 0,
              refundable: 500.0,
              closedAt: '2026-11-28T05:00:00Z',
            },
          ],
        }
      }
      if (url.includes('/orders/ord-can/refunds') && init?.method === 'POST') {
        submitted.push({ url, body: JSON.parse(String(init.body)) })
        return { status: 201, body: { id: 'rf-due-1' } }
      }
      if (url.includes('/refunds')) return { body: [] }
      if (url.includes('/cod/outstanding')) {
        return {
          body: {
            gapThresholdDays: 7,
            courierTotals: [
              { courier: 'STEADFAST', orderCount: 1, expected: 760.0, collected: 760.0, settledGross: 0, withCourier: 760.0, uncollected: 0, gapCount: 0 },
            ],
            orders: [
              { orderId: 'ord-cod', orderNumber: 'ORD-000701', customerName: 'Tariq', courier: 'STEADFAST', earliestCollectionDate: '2026-11-28', expected: 760.0, collected: 760.0, settledGross: 0, withCourier: 760.0, uncollected: 0, gap: false },
            ],
          },
        }
      }
      if (url.includes('/cod/settlements') && init?.method === 'POST') {
        submitted.push({ url, body: JSON.parse(String(init.body)) })
        return { status: 201, body: { id: 'set-1', settlementNumber: 'SET-1', lines: [] } }
      }
      if (url.includes('/cod/settlements')) return { body: [] }
      return { body: {} }
    })

    renderApp(
      <Routes>
        <Route path="/payments" element={<PaymentsPage />} />
      </Routes>,
      '/payments?tab=pending',
    )

    // Verify payment with prefilled numeric amount
    await userEvent.click(await screen.findByRole('button', { name: 'Review' }))
    const verDialog = await screen.findByRole('dialog')
    await userEvent.type(within(verDialog).getByLabelText('Evidence / note'), 'Verified')
    await userEvent.click(within(verDialog).getByRole('button', { name: 'Confirm' }))
    await waitFor(() => expect(submitted.some((s) => s.url.includes('/payments/p-pend/verify'))).toBe(true))

    // Refunds due prefill numeric refundable
    await userEvent.click(screen.getByRole('tab', { name: /Refunds/i }))
    await userEvent.click(await screen.findByRole('button', { name: 'Request refund' }))
    const reqDialog = await screen.findByRole('dialog')
    await userEvent.type(within(reqDialog).getByLabelText('Note'), 'Cancelled order')
    await userEvent.click(within(reqDialog).getByRole('button', { name: 'Submit refund' }))
    await waitFor(() => expect(submitted.some((s) => s.url.includes('/orders/ord-can/refunds'))).toBe(true))

    // COD settlement prefill numeric withCourier
    await userEvent.click(screen.getByRole('tab', { name: /COD & settlements/i }))
    await userEvent.click(await screen.findByRole('button', { name: 'Settle' }))
    const setDialog = await screen.findByRole('dialog')
    await userEvent.type(within(setDialog).getByLabelText('Settlement reference'), 'STF-2026-99')
    await userEvent.click(within(setDialog).getByRole('button', { name: 'Save settlement' }))
    await waitFor(() => expect(submitted.some((s) => s.url.includes('/cod/settlements'))).toBe(true))
  })

  it('ProductsPage and ProductDetailPage edit forms work when BigDecimal fields are JSON numbers', async () => {
    const submitted: Array<{ url: string; body: Record<string, unknown> }> = []
    stubFetch((url, init) => {
      if (url.includes('/auth/me')) return { body: ownerUser }
      if (url.includes('/auth/status')) return { body: { setupRequired: false, demoMode: true, businessName: 'Merqo' } }
      if (url.includes('/catalog/categories')) return { body: [{ id: 'cat-1', name: 'Shirts', parentId: null, isActive: true }] }
      if (url.includes('/catalog/brands')) return { body: [{ id: 'br-1', name: 'Merqo Basic', isActive: true }] }
      if (url.includes('/catalog/products/prod-1') && init?.method === 'PUT') {
        submitted.push({ url, body: JSON.parse(String(init.body)) })
        return { body: { id: 'prod-1', name: 'Classic Tee' } }
      }
      if (url.includes('/catalog/products/prod-1')) {
        return {
          body: {
            id: 'prod-1',
            productCode: 'PRD-001',
            name: 'Classic Tee',
            description: 'Cotton tee',
            categoryId: 'cat-1',
            categoryName: 'Shirts',
            brandId: 'br-1',
            brandName: 'Merqo Basic',
            taxRatePercent: 5.0,
            isActive: true,
            variants: [
              {
                id: 'var-1',
                sku: 'TEE-M-BLK',
                barcode: '8901001',
                color: 'Black',
                size: 'M',
                otherAttribute: null,
                costPrice: 350.0,
                sellingPrice: 750.0,
                isActive: true,
              },
            ],
          },
        }
      }
      if (url.includes('/catalog/variants/var-1') && init?.method === 'PUT') {
        submitted.push({ url, body: JSON.parse(String(init.body)) })
        return { body: { id: 'var-1', sku: 'TEE-M-BLK' } }
      }
      if (url.includes('/catalog/products')) {
        return {
          body: {
            items: [
              {
                id: 'prod-1',
                productCode: 'PRD-001',
                name: 'Classic Tee',
                categoryId: 'cat-1',
                categoryName: 'Shirts',
                brandId: 'br-1',
                brandName: 'Merqo Basic',
                taxRatePercent: 5.0,
                isActive: true,
                variants: [
                  {
                    id: 'var-1',
                    sku: 'TEE-M-BLK',
                    barcode: '8901001',
                    color: 'Black',
                    size: 'M',
                    otherAttribute: null,
                    costPrice: 350.0,
                    sellingPrice: 750.0,
                    isActive: true,
                  },
                ],
              },
            ],
            page: 0,
            size: 20,
            totalItems: 1,
            totalPages: 1,
          },
        }
      }
      return { body: {} }
    })

    // 1. Edit product with numeric taxRatePercent (5.0)
    const prodRender = renderApp(<ProductsPage />)
    await userEvent.click(await screen.findByRole('button', { name: 'Edit' }))
    const prodDialog = await screen.findByRole('dialog')
    await userEvent.click(within(prodDialog).getByRole('button', { name: 'Save changes' }))
    await waitFor(() => expect(submitted.some((s) => s.url.includes('/catalog/products/prod-1'))).toBe(true))
    prodRender.unmount()

    // 2. Edit variant with numeric sellingPrice (750.0)
    renderApp(
      <Routes>
        <Route path="/products/:id" element={<ProductDetailPage />} />
      </Routes>,
      '/products/prod-1',
    )
    await userEvent.click(await screen.findByRole('button', { name: 'Edit' }))
    const varDialog = await screen.findByRole('dialog')
    await userEvent.click(within(varDialog).getByRole('button', { name: 'Save changes' }))
    await waitFor(() => expect(submitted.some((s) => s.url.includes('/catalog/variants/var-1'))).toBe(true))
  })

  it('SupplierDetailPage ledger (payment, adjustment, opening balance), InventoryPage adjustment, QuickPurchase, PO Editor, PO Receive, Promotion, POS payment, Approval PIN submit cleanly', async () => {
    const submitted: Array<{ url: string; body: Record<string, unknown> }> = []
    stubFetch((url, init) => {
      if (url.includes('/auth/me')) return { body: ownerUser }
      if (url.includes('/auth/status')) return { body: { setupRequired: false, demoMode: true, businessName: 'Merqo' } }
      if (url.includes('/locations')) return { body: locationsBody }
      if (url.includes('/settings')) return { body: { groups: {} } }
      if (url.includes('/suppliers/sup-1/payments') && init?.method === 'POST') {
        submitted.push({ url, body: JSON.parse(String(init.body)) })
        return { status: 201, body: { id: 'e-1' } }
      }
      if (url.includes('/suppliers/sup-1/adjustments') && init?.method === 'POST') {
        submitted.push({ url, body: JSON.parse(String(init.body)) })
        return { status: 201, body: { id: 'e-2' } }
      }
      if (url.includes('/suppliers/sup-1/opening-balance') && init?.method === 'POST') {
        submitted.push({ url, body: JSON.parse(String(init.body)) })
        return { status: 201, body: { id: 'e-3' } }
      }
      if (url.includes('/suppliers/sup-1/ledger')) {
        return { body: { supplierId: 'sup-1', netBalance: 0, payable: 0, advance: 0, entries: [] } }
      }
      if (url.includes('/suppliers/sup-1/products')) {
        return { body: [] }
      }
      if (url.includes('/suppliers/sup-1')) {
        return {
          body: {
            id: 'sup-1',
            name: 'Dhaka Knitwear',
            businessName: 'DK Mills',
            contactName: 'Karim',
            phone: '01711111111',
            whatsappNumber: '01711111111',
            email: null,
            address: null,
            notes: null,
            paymentTermsDays: 30,
            isActive: true,
            categories: [],
            balance: 0,
            callUrl: 'tel:+8801711111111',
            whatsappUrl: 'https://wa.me/8801711111111',
          },
        }
      }
      if (url.includes('/suppliers')) {
        return { body: [{ id: 'sup-1', name: 'Dhaka Knitwear', categories: [], paymentTermsDays: 30, isActive: true }] }
      }
      if (url.includes('/catalog/lookup') || url.includes('/catalog/variants/lookup')) {
        return {
          body: {
            variant: { id: 'var-1', productId: 'prod-1', productName: 'Tee', sku: 'TEE-1', barcode: '8901', color: 'Black', size: 'M', sellingPrice: 500, isActive: true },
            listPrice: '500.00',
            promotion: null,
            promotionDiscount: '0.00',
            netUnitPrice: '500.00',
            taxRatePercent: '0.00',
            taxInclusive: true,
            belowCost: false,
            cost: '300.00',
            stock: { available: 10 },
          },
        }
      }
      if (url.includes('/catalog/variants')) {
        return { body: { items: [{ id: 'var-1', sku: 'TEE-1', barcode: '8901', color: 'Black', size: 'M', sellingPrice: 500, costPrice: 300, isActive: true }], totalItems: 1 } }
      }
      if (url.includes('/purchase-orders/quick') && init?.method === 'POST') {
        submitted.push({ url, body: JSON.parse(String(init.body)) })
        return { status: 201, body: { purchaseOrder: { id: 'po-1', poNumber: 'PO-1' }, goodsReceipt: { id: 'gr-1', receiptNumber: 'GR-1' } } }
      }
      if (url.includes('/purchase-orders/po-1/receipts') && init?.method === 'POST') {
        submitted.push({ url, body: JSON.parse(String(init.body)) })
        return { status: 201, body: { id: 'gr-2', receiptNumber: 'GR-2', totalQuantity: 2, locationName: 'Main Warehouse', receivedAt: '2026-11-28T06:00:00Z' } }
      }
      if (url.includes('/purchase-orders/po-1')) {
        return {
          body: {
            id: 'po-1',
            poNumber: 'PO-001',
            supplierId: 'sup-1',
            supplierName: 'Dhaka Knitwear',
            destinationLocationId: 'wh-1',
            destinationLocationName: 'Main Warehouse',
            status: 'APPROVED',
            lines: [
              { id: 'pol-1', variantId: 'var-1', sku: 'TEE-1', productName: 'Tee', quantityOrdered: 5, quantityReceived: 0, quantityOutstanding: 5, unitCost: 300.0 },
            ],
          },
        }
      }
      if (url.includes('/purchase-orders') && init?.method === 'POST') {
        submitted.push({ url, body: JSON.parse(String(init.body)) })
        return { status: 201, body: { id: 'po-new', poNumber: 'PO-002' } }
      }
      if (url.includes('/inventory/adjustments') && init?.method === 'POST') {
        submitted.push({ url, body: JSON.parse(String(init.body)) })
        return { status: 201, body: { id: 'adj-1' } }
      }
      if (url.includes('/inventory/stock/totals')) return { body: [] }
      if (url.includes('/inventory/stock')) {
        return {
          body: [
            {
              locationId: 'wh-1',
              locationCode: 'WH',
              locationName: 'Main Warehouse',
              variantId: 'var-1',
              sku: 'TEE-1',
              productName: 'Tee',
              productCode: 'PRD-1',
              color: 'Black',
              size: 'M',
              otherAttribute: null,
              onHand: 10,
              reserved: 0,
              available: 10,
              reorderPoint: 2,
              lowStock: false,
              active: true,
            },
          ],
        }
      }
      if (url.includes('/catalog/products')) {
        return { body: { items: [{ id: 'prod-1', productCode: 'PRD-1', name: 'Tee', isActive: true, variants: [{ id: 'var-1', sku: 'TEE-1', sellingPrice: 500, isActive: true }] }], page: 0, size: 100, totalItems: 1, totalPages: 1 } }
      }
      if (url.includes('/promotions/preview') && init?.method === 'POST') {
        return { body: { conflicts: [], variantImpacts: [] } }
      }
      if (url.includes('/promotions') && init?.method === 'POST') {
        submitted.push({ url, body: JSON.parse(String(init.body)) })
        return { status: 201, body: { id: 'promo-1', name: 'Winter 10' } }
      }
      if (url.includes('/promotions')) return { body: [] }
      if (url.includes('/pos/sessions/current')) {
        return { body: { session: { id: 'cs-1', openingCash: '500.00', expectedCash: '500.00', saleCount: 0, byMethod: [] } } }
      }
      if (url.includes('/pos/sales') && init?.method === 'POST') {
        submitted.push({ url, body: JSON.parse(String(init.body)) })
        return { status: 201, body: { id: 'sale-1', receiptNumber: 'MQ-1', receipt: { receiptNumber: 'MQ-1', lines: [], payments: [] }, belowCostWarnings: [] } }
      }
      if (url.includes('/auth/approval-pin') && init?.method === 'PUT') {
        submitted.push({ url, body: JSON.parse(String(init.body)) })
        return { status: 204, body: {} }
      }
      return { body: [] }
    })

    // 1. Approval PIN
    const pinRender = renderApp(<ApprovalPinPage />)
    await userEvent.type(await screen.findByLabelText(/Current password/i), 'Owner123!')
    await userEvent.type(screen.getByLabelText(/New approval PIN/i), '4829')
    await userEvent.type(screen.getByLabelText(/Confirm approval PIN/i), '4829')
    await userEvent.click(screen.getByRole('button', { name: 'Save approval PIN' }))
    await waitFor(() => expect(submitted.some((s) => s.url.includes('/auth/approval-pin'))).toBe(true))
    pinRender.unmount()

    // 2. Supplier ledger: opening balance, payment, adjustment
    const supRender = renderApp(
      <Routes>
        <Route path="/suppliers/:id" element={<SupplierDetailPage />} />
      </Routes>,
      '/suppliers/sup-1',
    )
    await userEvent.click(await screen.findByRole('tab', { name: 'Ledger' }))
    // Opening balance
    const openBtn = await screen.findByRole('button', { name: 'Record opening balance' })
    const openForm = openBtn.closest('form')!
    await userEvent.type(within(openForm).getByLabelText(/Amount/i), '1000')
    await userEvent.type(within(openForm).getByLabelText(/Note/i), 'Initial balance')
    await userEvent.click(openBtn)
    await waitFor(() => expect(submitted.some((s) => s.url.includes('/opening-balance'))).toBe(true))
    // Supplier payment
    const payBtn = screen.getByRole('button', { name: 'Record payment' })
    const payForm = payBtn.closest('form')!
    await userEvent.type(within(payForm).getByLabelText(/Amount/i), '250')
    await userEvent.type(within(payForm).getByLabelText(/Note/i), 'Advance paid')
    await userEvent.click(payBtn)
    await waitFor(() => expect(submitted.some((s) => s.url.includes('/payments'))).toBe(true))
    // Supplier adjustment
    const adjBtn = screen.getByRole('button', { name: 'Record adjustment' })
    const adjForm = adjBtn.closest('form')!
    await userEvent.type(within(adjForm).getByLabelText(/Amount/i), '50')
    await userEvent.type(within(adjForm).getByLabelText(/Adjustment note/i), 'Return credit')
    await userEvent.click(adjBtn)
    await waitFor(() => expect(submitted.some((s) => s.url.includes('/adjustments'))).toBe(true))
    supRender.unmount()

    // 3. PO Editor
    const poRender = renderApp(
      <Routes>
        <Route path="/purchase-orders/new" element={<PurchaseOrderEditorPage />} />
      </Routes>,
      '/purchase-orders/new',
    )
    const poSupplier = await screen.findByLabelText('Supplier')
    await within(poSupplier).findByRole('option', { name: 'Dhaka Knitwear' })
    await userEvent.selectOptions(poSupplier, 'sup-1')
    const poLoc = screen.getByLabelText('Destination location')
    await within(poLoc).findByRole('option', { name: /Main Warehouse/ })
    await userEvent.selectOptions(poLoc, 'wh-1')
    const poVar = screen.getByLabelText('Pick variant')
    await within(poVar).findByRole('option', { name: /TEE-1/ })
    await userEvent.selectOptions(poVar, 'var-1')
    await userEvent.click(screen.getByRole('button', { name: 'Add line' }))
    await userEvent.click(screen.getByRole('button', { name: 'Save draft' }))
    await waitFor(() => expect(submitted.some((s) => s.url.endsWith('/purchase-orders'))).toBe(true))
    poRender.unmount()

    // 4. PO Receive
    const rcvRender = renderApp(
      <Routes>
        <Route path="/purchase-orders/:id/receive" element={<PurchaseOrderReceivePage />} />
      </Routes>,
      '/purchase-orders/po-1/receive',
    )
    await userEvent.click(await screen.findByRole('button', { name: 'Fill all outstanding' }))
    await userEvent.click(screen.getByRole('button', { name: 'Record receipt' }))
    await waitFor(() => expect(submitted.some((s) => s.url.includes('/receipts'))).toBe(true))
    rcvRender.unmount()

    // 5. Quick Purchase
    const qpRender = renderApp(
      <Routes>
        <Route path="/purchase-orders/quick" element={<QuickPurchasePage />} />
      </Routes>,
      '/purchase-orders/quick',
    )
    const qpSupplier = await screen.findByLabelText('Supplier')
    await within(qpSupplier).findByRole('option', { name: 'Dhaka Knitwear' })
    await userEvent.selectOptions(qpSupplier, 'sup-1')
    const qpDest = screen.getByLabelText('Destination')
    await within(qpDest).findByRole('option', { name: /Main Warehouse/ })
    await userEvent.selectOptions(qpDest, 'wh-1')
    const qpVar = screen.getByLabelText('Pick variant')
    await within(qpVar).findByRole('option', { name: /TEE-1/ })
    await userEvent.selectOptions(qpVar, 'var-1')
    await userEvent.click(screen.getByRole('button', { name: 'Add line' }))
    await userEvent.click(screen.getByRole('button', { name: 'Complete quick purchase' }))
    await waitFor(() => expect(submitted.some((s) => s.url.includes('/purchase-orders/quick'))).toBe(true))
    qpRender.unmount()

    // 6. Stock Adjustment
    const invRender = renderApp(<InventoryPage />)
    await userEvent.click(await screen.findByRole('button', { name: 'Adjust stock' }))
    const invDialog = await screen.findByRole('dialog')
    const invVar = within(invDialog).getByLabelText('Variant for line 1')
    await within(invVar).findByRole('option', { name: /TEE-1/ })
    await userEvent.selectOptions(invVar, 'var-1')
    fireEvent.change(within(invDialog).getByLabelText('Quantity delta for line 1'), { target: { value: '3' } })
    await userEvent.type(within(invDialog).getByLabelText(/Note/i), 'Count gain')
    await userEvent.click(within(invDialog).getByRole('button', { name: 'Apply adjustment' }))
    await waitFor(() => expect(submitted.some((s) => s.url.includes('/inventory/adjustments'))).toBe(true))
    invRender.unmount()

    // 7. Promotion Form
    const promoRender = renderApp(<PromotionsPage />)
    await userEvent.click(await screen.findByRole('button', { name: 'New promotion' }))
    const promoDialog = await screen.findByRole('dialog')
    await userEvent.type(within(promoDialog).getByLabelText(/Promotion name/i), 'Winter 10')
    fireEvent.change(within(promoDialog).getByLabelText(/Discount value/i), { target: { value: '10' } })
    await userEvent.click(await within(promoDialog).findByRole('checkbox', { name: /Tee \(1 active variants\)/i }))
    await userEvent.click(within(promoDialog).getByRole('button', { name: 'Preview promotion' }))
    await userEvent.click(await within(promoDialog).findByRole('button', { name: 'Save promotion' }))
    await waitFor(() => expect(submitted.some((s) => s.url.endsWith('/promotions'))).toBe(true))
    promoRender.unmount()

    // 8. POS Payment
    renderApp(<PosPage />)
    const scanInput = await screen.findByPlaceholderText('Scan item barcode and press Enter...')
    await userEvent.type(scanInput, '8901{enter}')
    await waitFor(() => expect(screen.getByText('Cart (1 items)')).toBeInTheDocument())
    await userEvent.click(screen.getByRole('button', { name: /Pay/i }))
    const posDialog = await screen.findByRole('dialog')
    await userEvent.click(within(posDialog).getByRole('button', { name: 'Complete sale' }))
    await waitFor(() => expect(submitted.some((s) => s.url.includes('/pos/sales'))).toBe(true))
  })

  it('rejects empty/non-whole-number string inputs in inventory, transfer, and manual order schemas without coercing empty string to 0', () => {
    expect(
      adjustmentFormSchema.safeParse({
        locationId: 'wh-1',
        reason: 'DAMAGED',
        note: '',
        lines: [{ variantId: 'var-1', quantityDelta: '' }],
      }).success,
    ).toBe(false)
    expect(
      policyFormSchema.safeParse({
        reorderPoint: '',
        targetStock: '10',
        onlineSafetyStock: '2',
      }).success,
    ).toBe(false)
    expect(
      transferRequestSchema.safeParse({
        sourceLocationId: 'wh-1',
        destinationLocationId: 'br-1',
        lines: [{ variantId: 'var-1', quantity: '1.5' }],
      }).success,
    ).toBe(false)
    expect(
      manualOrderFormSchema.safeParse({
        customerName: 'Nadia',
        phone: '01711223344',
        address: 'Dhaka',
        shippingFee: '60',
        discountTotal: '0',
        paymentMode: 'COD',
        lines: [{ variantId: 'var-1', quantity: '' }],
      }).success,
    ).toBe(false)
  })
})
