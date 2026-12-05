import { beforeEach, describe, expect, it, vi } from 'vitest'
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes } from 'react-router-dom'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import AppShell from '../components/AppShell'
import { ToastProvider } from '../components/ui'
import type { CurrentUser } from '../api/models'
import { MAPPED_SHIPPING_ERROR_CODES, resolveApiErrorMessage } from '../lib/posErrors'
import { SessionProvider } from '../session/SessionProvider'
import DemoConsolePage from './DemoConsolePage'
import HomePage from './HomePage'
import OrderDetailPage from './OrderDetailPage'
import PaymentsPage from './PaymentsPage'
import SettingsPage from './SettingsPage'
import ShippingPage from './ShippingPage'

function createClient() {
  return new QueryClient({
    defaultOptions: { queries: { retry: false, gcTime: 0, staleTime: 0 } },
  })
}

const fullShippingOwner: CurrentUser = {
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
    'ORDER_VIEW',
    'PAYMENT_VIEW',
    'COD_SETTLEMENT_MANAGE',
    'SHIPMENT_VIEW',
    'SHIPMENT_BOOK',
    'SHIPMENT_UPDATE',
    'SETTINGS_VIEW',
    'SETTINGS_MANAGE',
  ].map((code) => ({
    code,
    module: 'SHIPPING',
    description: code,
    scope: 'ALL',
    locationIds: [],
  })),
}

const viewOnlyShippingStaff: CurrentUser = {
  ...fullShippingOwner,
  id: 'u-view',
  username: 'viewer',
  accountType: 'STAFF',
  permissions: ['ORDER_VIEW', 'SHIPMENT_VIEW'].map((code) => ({
    code,
    module: 'SHIPPING',
    description: code,
    scope: 'LOCATION',
    locationIds: ['wh-1'],
  })),
}

const cashierNoShipping: CurrentUser = {
  ...fullShippingOwner,
  id: 'u-cashier',
  username: 'cashier',
  accountType: 'STAFF',
  permissions: ['POS_SELL', 'ORDER_VIEW'].map((code) => ({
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

function stubFetch(handler: (url: string, init?: RequestInit) => { status?: number; body: unknown }) {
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

const baseOrderDetail = {
  id: 'ord-1',
  orderNumber: 'ORD-000101',
  channel: 'ONLINE',
  status: 'READY_TO_SHIP',
  locationId: 'wh-1',
  customerId: null,
  customerName: 'Sadia Rahman',
  phoneRaw: '01722100001',
  phoneNormalized: '01722100001',
  address: 'Road 27, Dhanmondi, Dhaka',
  district: 'Dhaka',
  note: null,
  sourceLabel: 'Demo Webshop',
  externalOrderId: 'WEB-101',
  subtotal: '900.00',
  discountTotal: '0.00',
  shippingFee: '60.00',
  total: '960.00',
  paymentMode: 'ADVANCE_COD',
  advanceAmount: '300.00',
  codAmount: '660.00',
  claimedAdvanceMethod: null,
  claimedAdvanceReference: null,
  flags: {
    priceMismatch: false,
    invalidPhone: false,
    highRisk: false,
    cancellationRequested: false,
  },
  phoneHistory: { delivered: 1, cancelled: 0, declined: 0, refused: 0, returned: 0, total: 1 },
  riskTier: 'OK',
  followUpAt: null,
  cancellationRequestedAt: null,
  cancellationRequestNote: null,
  createdAt: '2026-12-01T08:00:00Z',
  confirmedAt: '2026-12-01T08:10:00Z',
  closedAt: null,
  lines: [
    {
      id: 'line-1',
      lineIndex: 0,
      variantId: 'var-1',
      productName: 'Classic Tee',
      sku: 'TE-100-BLU',
      barcode: '123456',
      color: 'Blue',
      size: 'M',
      quantity: 2,
      unitPrice: '450.00',
      lineTotal: '900.00',
      catalogOnlinePrice: '450.00',
      availability: { onHand: 20, reserved: 2, softHolds: 0, safetyStock: 5, available: 18 },
    },
  ],
  callLogs: [],
  statusHistory: [],
  paymentPosition: {
    requiredPrepayment: '300.00',
    verifiedPaid: '300.00',
    pendingPaid: '0.00',
    rejectedPaid: '0.00',
    refundedPaid: '0.00',
    refundReserved: '0.00',
    netHeld: '300.00',
    refundable: '300.00',
    prepaymentSatisfied: true,
    shortfall: '0.00',
    codExpected: '660.00',
    codCollected: '0.00',
    codSettledGross: '0.00',
    codFeesDeducted: '0.00',
    codWithCourier: '0.00',
    codUncollected: '660.00',
    readyForShipment: true,
    refundDue: false,
  },
  readyForShipment: true,
  activeShipment: null,
  shipmentPosition: {
    hasActiveShipment: false,
    activeShipment: null,
    latestShipment: null,
    latestAttemptState: null,
    latestAttemptErrorCode: null,
    latestAttemptErrorMessage: null,
    shipmentCount: 0,
    needsReview: false,
    returnPending: false,
  },
}

const bookedShipment = {
  shipmentId: 'shp-1',
  shipmentNumber: 'SHP-000101',
  orderId: 'ord-1',
  courier: 'PATHAO',
  consignmentId: 'MOCK-ABCD1234',
  trackingCode: 'MOCK-MOCK-ABCD1234',
  merchantRef: 'ORD-000101',
  status: 'BOOKED',
  rawStatus: 'Booked',
  source: 'API',
  codAmount: '660.00',
  weightKg: '0.50',
  itemSummary: 'Classic Tee x2',
  cityName: 'Dhaka',
  zoneName: 'Dhanmondi',
  areaName: 'Road 27',
  bookedAt: '2026-12-01T08:30:00Z',
}

describe('Phase 6 Shipping, Tracking, COD Suggestions, Print & Demo Console UI', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
  })

  it('maps every Phase 6 shipping error code to a user-friendly message', () => {
    for (const code of MAPPED_SHIPPING_ERROR_CODES) {
      const msg = resolveApiErrorMessage(code, 'fallback')
      expect(msg).not.toBe('fallback')
      expect(msg.length).toBeGreaterThan(10)
    }
  })

  it('books Pathao with Please confirm hint, read-only server COD, same idempotencyKey retry, and check-booking', async () => {
    let bookCalls = 0
    const capturedKeys: string[] = []
    const capturedBodies: Array<Record<string, unknown>> = []

    stubFetch((url, init) => {
      if (url.includes('/auth/status')) {
        return {
          body: {
            setupRequired: false,
            demoMode: true,
            businessName: 'Merqo Demo',
            courierMode: 'mock',
          },
        }
      }
      if (url.includes('/auth/me')) return { body: fullShippingOwner }
      if (url.includes('/orders/ord-1/payments')) {
        return {
          body: {
            orderId: 'ord-1',
            orderNumber: 'ORD-000101',
            orderStatus: 'READY_TO_SHIP',
            paymentMode: 'ADVANCE_COD',
            total: '960.00',
            advanceAmount: '300.00',
            codAmount: '660.00',
            claimedAdvance: {
              hasClaim: false,
              method: null,
              reference: null,
              claimedAmount: '0.00',
              remainingAllowed: '300.00',
            },
            position: baseOrderDetail.paymentPosition,
            payments: [],
            refunds: [],
            codCollections: [],
          },
        }
      }
      if (url.includes('/orders/ord-1/shipping/prefill')) {
        return {
          body: {
            orderId: 'ord-1',
            orderNumber: 'ORD-000101',
            courier: 'PATHAO',
            recipientName: 'Sadia Rahman',
            recipientPhone: '01722100001',
            recipientAddress: 'Road 27, Dhanmondi, Dhaka',
            itemSummary: 'Classic Tee x2',
            weightKg: 0.5,
            codAmount: '660.00',
            codAmountIsServerSet: true,
            merchantRef: 'ORD-000101',
            note: null,
            warnings: ['UNMATCHED_LOCATION'],
            cities: [
              {
                kind: 'CITY',
                externalId: '1',
                name: 'Dhaka',
                parentExternalId: null,
                score: 0.72,
                selected: false,
                guessed: false,
              },
            ],
            zones: [
              {
                kind: 'ZONE',
                externalId: '298',
                name: 'Dhanmondi',
                parentExternalId: '1',
                score: 0.75,
                selected: false,
                guessed: false,
              },
            ],
            areas: [],
            paymentReady: true,
          },
        }
      }
      if (url.includes('/shipping/couriers/PATHAO/zones')) {
        return {
          body: [{ externalId: '298', parentExternalId: '1', kind: 'ZONE', name: 'Dhanmondi' }],
        }
      }
      if (url.includes('/shipping/couriers/PATHAO/areas')) {
        return { body: [] }
      }
      if (url.includes('/shipping/couriers')) {
        return {
          body: [
            {
              courier: 'PATHAO',
              displayName: 'Pathao',
              needsLocationIds: true,
              supportsCancel: false,
              mode: 'mock',
              configured: true,
            },
            {
              courier: 'STEADFAST',
              displayName: 'Steadfast',
              needsLocationIds: false,
              supportsCancel: false,
              mode: 'mock',
              configured: true,
            },
          ],
        }
      }
      if (url.includes('/orders/ord-1/shipments/check-booking')) {
        return {
          body: {
            orderId: 'ord-1',
            courier: 'PATHAO',
            merchantRef: 'ORD-000101',
            shipment: bookedShipment,
            attemptState: 'SUCCEEDED',
            resolved: true,
            message: 'Adopted courier parcel MOCK-ABCD1234.',
          },
        }
      }
      if (url.includes('/orders/ord-1/shipments') && init?.method === 'POST') {
        bookCalls++
        const parsed = JSON.parse(String(init.body)) as Record<string, unknown>
        capturedKeys.push(String(parsed.idempotencyKey))
        capturedBodies.push(parsed)
        if (bookCalls === 1) {
          return {
            status: 503,
            body: {
              errorCode: 'COURIER_UNAVAILABLE',
              detail: 'Courier timed out',
            },
          }
        }
        return {
          status: 409,
          body: {
            errorCode: 'BOOKING_OUTCOME_UNKNOWN',
            detail: 'Outcome uncertain; run check-booking.',
          },
        }
      }
      if (url.includes('/orders/ord-1/shipments')) {
        return { body: [] }
      }
      if (url.includes('/orders/ord-1')) {
        return { body: baseOrderDetail }
      }
      return { body: {} }
    })

    renderWithApp(
      <Routes>
        <Route path="/orders/:id" element={<OrderDetailPage />} />
      </Routes>,
      '/orders/ord-1',
    )

    const bookBtn = await screen.findByRole('button', { name: 'Book courier' })
    await userEvent.click(bookBtn)

    // Please confirm badge + read-only server COD field
    expect(await screen.findByText('Please confirm')).toBeInTheDocument()
    const codInput = screen.getByLabelText('Server COD amount') as HTMLInputElement
    expect(codInput.value).toBe('660.00')
    expect(codInput.disabled).toBe(true)

    await userEvent.click(screen.getByRole('button', { name: 'Book parcel' }))
    expect(await screen.findByRole('button', { name: 'Retry booking' })).toBeInTheDocument()

    // Retry uses exact same idempotencyKey and never sends codAmount
    await userEvent.click(screen.getByRole('button', { name: 'Retry booking' }))
    await waitFor(() => expect(bookCalls).toBe(2))
    expect(capturedKeys[0]).toBe(capturedKeys[1])
    expect(capturedBodies[0]).not.toHaveProperty('codAmount')

    // BOOKING_OUTCOME_UNKNOWN offers Check with courier
    const checkBtn = await screen.findByRole('button', { name: 'Check with courier' })
    await userEvent.click(checkBtn)
    await waitFor(() => expect(screen.queryByText('Adopted courier parcel')).toBeNull())
  })

  it('renders Packing Slip (80mm / A4 + Code 128 barcode, zero cost), partial delivery resolution, and return/refund-due banner', async () => {
    const partialShip = {
      ...bookedShipment,
      status: 'PARTIAL_DELIVERED',
      rawStatus: 'Partial Delivered',
    }
    const partialOrder = {
      ...baseOrderDetail,
      status: 'REFUSED',
      paymentPosition: { ...baseOrderDetail.paymentPosition, refundDue: true },
      activeShipment: null,
      shipmentPosition: {
        ...baseOrderDetail.shipmentPosition,
        hasActiveShipment: true,
        activeShipment: partialShip,
        latestShipment: partialShip,
        needsReview: true,
        returnPending: true,
      },
    }

    let resolvedPartialPayload: Record<string, unknown> | null = null

    stubFetch((url, init) => {
      if (url.includes('/auth/status')) {
        return { body: { setupRequired: false, demoMode: true, businessName: 'Merqo Store' } }
      }
      if (url.includes('/auth/me')) return { body: fullShippingOwner }
      if (url.includes('/orders/ord-1/payments')) {
        return {
          body: {
            orderId: 'ord-1',
            orderNumber: 'ORD-000101',
            orderStatus: 'REFUSED',
            paymentMode: 'ADVANCE_COD',
            total: '960.00',
            advanceAmount: '300.00',
            codAmount: '660.00',
            claimedAdvance: {
              hasClaim: false,
              method: null,
              reference: null,
              claimedAmount: '0.00',
              remainingAllowed: '300.00',
            },
            position: partialOrder.paymentPosition,
            payments: [],
            refunds: [],
            codCollections: [],
          },
        }
      }
      if (url.includes('/shipments/shp-1/resolve-partial') && init?.method === 'POST') {
        resolvedPartialPayload = JSON.parse(String(init.body)) as Record<string, unknown>
        return {
          body: {
            shipment: { ...partialShip, status: 'DELIVERED' },
            orderStatus: 'DELIVERED',
            recordedCodAmount: '300.00',
            collectedMismatch: true,
            expectedReturnQuantity: 1,
          },
        }
      }
      if (url.includes('/shipments/shp-1')) {
        return {
          body: {
            shipment: partialShip,
            orderNumber: 'ORD-000101',
            orderStatus: 'REFUSED',
            customerName: 'Sadia Rahman',
            recipientName: 'Sadia Rahman',
            recipientPhone: '01722100001',
            recipientAddress: 'Road 27, Dhanmondi, Dhaka',
            note: 'Call first',
            stale: false,
            needsReview: true,
            collectedMismatch: false,
            supportsCancel: false,
            latestEventAt: '2026-12-01T09:00:00Z',
            events: [
              {
                id: 'ev-1',
                status: 'PARTIAL_DELIVERED',
                rawStatus: 'Partial Delivered',
                source: 'COURIER_POLL',
                actorId: null,
                actorUsername: null,
                occurredAt: '2026-12-01T09:00:00Z',
                recordedAt: '2026-12-01T09:00:00Z',
                reportedCollected: '300.00',
                deliveryCharge: '70.00',
                reason: null,
                note: null,
                needsReview: true,
              },
            ],
            returnProgress: {
              shipmentId: 'shp-1',
              closedShort: false,
              closureNote: null,
              complete: false,
              totalExpected: 1,
              totalReceived: 0,
              totalRemaining: 1,
              lines: [
                {
                  orderLineId: 'line-1',
                  variantId: 'var-1',
                  sku: 'TE-100-BLU',
                  productName: 'Classic Tee',
                  expectedQuantity: 1,
                  receivedQuantity: 0,
                  remainingQuantity: 1,
                },
              ],
            },
            returnReceipts: [],
            packingLines: [
              {
                sku: 'TE-100-BLU',
                productName: 'Classic Tee',
                color: 'Blue',
                size: 'M',
                quantity: 2,
              },
            ],
          },
        }
      }
      if (url.includes('/orders/ord-1/shipments')) return { body: [partialShip] }
      if (url.includes('/orders/ord-1')) return { body: partialOrder }
      return { body: {} }
    })

    renderWithApp(
      <Routes>
        <Route path="/orders/:id" element={<OrderDetailPage />} />
      </Routes>,
      '/orders/ord-1',
    )

    // Refund due banner
    expect(await screen.findByText('Customer refund due')).toBeInTheDocument()

    // Open Packing Slip, toggle A4, verify barcode SVG & zero cost keys
    await userEvent.click(await screen.findByRole('button', { name: 'Packing slip' }))
    const slip = await screen.findByLabelText('Packing slip ORD-000101')
    expect(slip).toHaveAttribute('data-slip-format', '80mm')
    expect(within(slip).getByRole('img', { name: 'Barcode for ORD-000101' })).toBeInTheDocument()
    expect(slip.textContent?.toLowerCase()).not.toContain('unitcost')
    await userEvent.click(screen.getByRole('button', { name: 'A4 sheet' }))
    expect(screen.getByLabelText('Packing slip ORD-000101')).toHaveAttribute('data-slip-format', 'A4')
    await userEvent.keyboard('{Escape}')

    // Resolve partial delivery
    await userEvent.click(screen.getByRole('button', { name: 'Resolve partial delivery' }))
    const codField = await screen.findByLabelText('Partial collected COD')
    await userEvent.clear(codField)
    await userEvent.type(codField, '300.00')
    const retQty = screen.getByLabelText('Return qty TE-100-BLU')
    await userEvent.clear(retQty)
    await userEvent.type(retQty, '1')
    await userEvent.click(screen.getByRole('button', { name: 'Confirm partial delivery' }))

    await waitFor(() => expect(resolvedPartialPayload).not.toBeNull())
    expect(resolvedPartialPayload).toMatchObject({
      collectedAmount: '300.00',
      returnedLines: [{ orderLineId: 'line-1', quantity: 1 }],
    })
  })

  it('enforces sidebar gating and hides shipping mutations for view-only staff', async () => {
    stubFetch((url) => {
      if (url.includes('/auth/status')) {
        return { body: { setupRequired: false, demoMode: false, businessName: 'Merqo' } }
      }
      if (url.includes('/auth/me')) return { body: cashierNoShipping }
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
    expect(screen.queryByRole('link', { name: 'In transit' })).not.toBeInTheDocument()
    unmount()

    stubFetch((url) => {
      if (url.includes('/auth/status')) {
        return { body: { setupRequired: false, demoMode: false, businessName: 'Merqo' } }
      }
      if (url.includes('/auth/me')) return { body: viewOnlyShippingStaff }
      if (url.includes('/orders/ord-1/shipments')) return { body: [bookedShipment] }
      if (url.includes('/shipments/shp-1')) {
        return {
          body: {
            shipment: bookedShipment,
            orderNumber: 'ORD-000101',
            orderStatus: 'READY_TO_SHIP',
            customerName: 'Sadia Rahman',
            recipientName: 'Sadia Rahman',
            recipientPhone: '01722100001',
            recipientAddress: 'Road 27, Dhaka',
            note: null,
            stale: false,
            needsReview: false,
            collectedMismatch: false,
            supportsCancel: false,
            latestEventAt: '2026-12-01T08:30:00Z',
            events: [],
            returnProgress: {
              shipmentId: 'shp-1',
              closedShort: false,
              closureNote: null,
              complete: true,
              totalExpected: 0,
              totalReceived: 0,
              totalRemaining: 0,
              lines: [],
            },
            returnReceipts: [],
            packingLines: [],
          },
        }
      }
      if (url.includes('/orders/ord-1')) return { body: { ...baseOrderDetail, activeShipment: bookedShipment } }
      return { body: {} }
    })

    renderWithApp(
      <Routes>
        <Route path="/orders/:id" element={<OrderDetailPage />} />
      </Routes>,
      '/orders/ord-1',
    )
    expect(await screen.findByText('SHP-000101')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Packing slip' })).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Refresh status' })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Update status' })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Cancel parcel' })).not.toBeInTheDocument()
  })

  it('renders ShippingPage summary + tabs, Overview shipping counters, Suggest from delivered parcels, Settings shipping keys, and DemoConsole courier simulator', async () => {
    let simulatePayload: Record<string, unknown> | null = null
    let savedSettingsPayload: Record<string, unknown> | null = null

    stubFetch((url, init) => {
      if (url.includes('/auth/status')) {
        return {
          body: {
            setupRequired: false,
            demoMode: true,
            businessName: 'Merqo Store',
            courierMode: 'mock',
          },
        }
      }
      if (url.includes('/auth/me')) return { body: fullShippingOwner }
      if (url.includes('/health')) {
        return {
          body: {
            status: 'UP',
            service: 'merqo-backend',
            time: '2026-12-01T08:00:00Z',
            businessTime: '2026-12-01T14:00:00',
            database: { status: 'UP' },
          },
        }
      }
      if (url.includes('/orders/counts')) {
        return { body: { pendingConfirmation: 1, followUp: 0, needsAction: 9, confirmed: 3 } }
      }
      if (url.includes('/payments/pending')) return { body: [] }
      if (url.includes('/shipping/summary')) {
        return {
          body: {
            confirmedOrders: 3,
            readyToShipOrders: 4,
            activeShipments: 6,
            inTransitShipments: 5,
            deliveredShipments: 3,
            returnsAwaitingReceipt: 1,
            exceptionsCount: 2,
            staleCount: 1,
          },
        }
      }
      if (url.includes('/orders?')) {
        return { body: { items: [], page: 0, size: 20, totalItems: 0, totalPages: 1, hasNext: false } }
      }
      if (url.includes('/shipping/exceptions')) {
        return {
          body: {
            totalCount: 1,
            failedOrUnknownBookings: [],
            staleShipments: [
              {
                type: 'STALE_SHIPMENT',
                orderId: 'ord-7',
                orderNumber: 'ORD-000107',
                shipmentId: 'shp-7',
                shipmentNumber: 'SHP-000107',
                courier: 'PATHAO',
                consignmentId: 'MOCK-STALE1',
                shipmentStatus: 'IN_TRANSIT',
                rawStatus: 'In Transit',
                errorCode: null,
                errorMessage: 'No courier event for 6 day(s).',
                occurredAt: '2026-11-24T10:00:00Z',
                outstandingReturnQuantity: 0,
              },
            ],
            needsReviewShipments: [],
            collectedMismatchShipments: [],
            unknownStatusShipments: [],
            awaitingReturnReceipts: [],
            items: [],
          },
        }
      }
      if (url.includes('/shipments')) {
        return {
          body: {
            items: [
              {
                shipmentId: 'shp-1',
                shipmentNumber: 'SHP-000101',
                orderId: 'ord-1',
                orderNumber: 'ORD-000101',
                orderStatus: 'SHIPPED',
                courier: 'STEADFAST',
                consignmentId: 'MOCK-SF-1234',
                trackingCode: 'MOCK-MOCK-SF-1234',
                recipientName: 'Farhana',
                recipientPhone: '01722100005',
                status: 'IN_TRANSIT',
                rawStatus: 'In Transit',
                source: 'API',
                codAmount: '500.00',
                bookedAt: '2026-12-01T08:00:00Z',
                latestEventAt: '2026-12-01T09:00:00Z',
                stale: false,
                needsReview: false,
                collectedMismatch: false,
                returnPending: false,
                outstandingReturnQuantity: 0,
              },
            ],
            page: 0,
            size: 20,
            totalItems: 1,
            totalPages: 1,
            hasNext: false,
          },
        }
      }
      if (url.includes('/cod/settlements/suggest')) {
        return {
          body: [
            {
              orderId: 'ord-del-1',
              orderNumber: 'ORD-000161',
              shipmentId: 'shp-del-1',
              shipmentNumber: 'SHP-000161',
              consignmentId: 'MOCK-SF-DEL1',
              courier: 'STEADFAST',
              codCollectedAmount: '720.00',
              codWithCourier: '720.00',
              deliveredAt: '2026-12-01T08:00:00Z',
            },
          ],
        }
      }
      if (url.includes('/cod/outstanding')) {
        return {
          body: {
            gapThresholdDays: 7,
            courierTotals: [],
            orders: [
              {
                orderId: 'ord-del-1',
                orderNumber: 'ORD-000161',
                customerName: 'Samira',
                courier: 'STEADFAST',
                earliestCollectionDate: '2026-12-01',
                expected: '720.00',
                collected: '720.00',
                settledGross: '0.00',
                withCourier: '720.00',
                uncollected: '0.00',
                gap: false,
              },
            ],
          },
        }
      }
      if (url.includes('/cod/settlements')) return { body: [] }
      if (url.includes('/demo/simulator-info')) {
        return {
          body: {
            demoMode: true,
            websiteMode: 'mock',
            paymentMode: 'mock',
            demoClient: { id: 'c1', name: 'Demo Webshop', keyId: 'mk_demo', secret: 'ms_sec' },
            sampleSkus: [],
            presets: ['STANDARD_COD'],
          },
        }
      }
      if (url.includes('/demo/simulate-courier-status') && init?.method === 'POST') {
        simulatePayload = JSON.parse(String(init.body)) as Record<string, unknown>
        return {
          body: {
            consignmentId: 'MOCK-SF-1234',
            courier: 'STEADFAST',
            rawStatus: 'Delivered',
            mappedStatus: 'DELIVERED',
            collectedAmount: '500.00',
            deliveryCharge: '70.00',
            updatedAt: '2026-12-01T10:00:00Z',
          },
        }
      }
      if (url.includes('/settings') && init?.method === 'PUT') {
        savedSettingsPayload = JSON.parse(String(init.body)) as Record<string, unknown>
        return { body: { updatedCount: 1 } }
      }
      if (url.includes('/settings')) {
        return {
          body: {
            groups: {
              BUSINESS: [],
              RECEIPT: [],
              TAX: [],
              INVENTORY: [],
              THRESHOLDS: [
                {
                  key: 'courier.default_weight_kg',
                  label: 'Default courier parcel weight (kg)',
                  type: 'DECIMAL',
                  value: '0.5',
                  defaultValue: '0.5',
                  readOnly: false,
                },
                {
                  key: 'shipping.status_poll_minutes',
                  label: 'Courier status poll interval (minutes)',
                  type: 'INTEGER',
                  value: '30',
                  defaultValue: '30',
                  readOnly: false,
                },
                {
                  key: 'shipping.stale_days',
                  label: 'Stale active shipment threshold (days)',
                  type: 'INTEGER',
                  value: '5',
                  defaultValue: '5',
                  readOnly: false,
                },
              ],
            },
          },
        }
      }
      return { body: {} }
    })

    // 1. Overview shows Ready to ship (4) & Shipping exceptions (2)
    const { unmount: unmountHome } = renderWithApp(<HomePage />)
    expect(await screen.findByText('Shipping exceptions')).toBeInTheDocument()
    const actionSection = screen.getByRole('region', { name: 'Action center' })
    expect(await within(actionSection).findByText('4')).toBeInTheDocument()
    expect(await within(actionSection).findByText('2')).toBeInTheDocument()
    unmountHome()

    // 2. ShippingPage tabs + Exceptions tab
    const { unmount: unmountShipping } = renderWithApp(
      <Routes>
        <Route path="/shipping" element={<ShippingPage />} />
      </Routes>,
      '/shipping?tab=exceptions',
    )
    expect(await screen.findByText('Stale active parcels')).toBeInTheDocument()
    expect(screen.getByText('ORD-000107')).toBeInTheDocument()
    unmountShipping()

    // 3. PaymentsPage COD "Suggest from delivered parcels"
    const { unmount: unmountCod } = renderWithApp(
      <Routes>
        <Route path="/payments" element={<PaymentsPage />} />
      </Routes>,
      '/payments?tab=cod',
    )
    await userEvent.click(await screen.findByRole('button', { name: 'New courier settlement' }))
    await userEvent.click(
      await screen.findByRole('button', { name: 'Suggest from delivered parcels' }),
    )
    expect(await screen.findByText(/Selected 1 delivered STEADFAST/)).toBeInTheDocument()
    expect((screen.getByLabelText('Amount received') as HTMLInputElement).value).toBe('720.00')
    unmountCod()

    // 4. DemoConsolePage courier simulator
    const { unmount: unmountDemo } = renderWithApp(
      <Routes>
        <Route path="/demo/console" element={<DemoConsolePage />} />
      </Routes>,
      '/demo/console',
    )
    const selectParcel = await screen.findByLabelText('Simulated courier parcel')
    await userEvent.selectOptions(selectParcel, 'MOCK-SF-1234')
    await userEvent.click(screen.getByRole('button', { name: 'Advance next step' }))
    await waitFor(() => expect(simulatePayload).not.toBeNull())
    expect(simulatePayload).toMatchObject({ consignmentId: 'MOCK-SF-1234', advanceNext: true })
    unmountDemo()

    // 5. SettingsPage shows and saves the 3 new shipping settings without raw technical keys
    renderWithApp(<SettingsPage />)
    const staleInput = await screen.findByLabelText('Stale active shipment threshold (days)')
    expect(screen.getByLabelText('Default courier parcel weight (kg)')).toBeInTheDocument()
    expect(screen.getByLabelText('Courier status poll interval (minutes)')).toBeInTheDocument()
    expect(screen.queryByText('courier.default_weight_kg')).not.toBeInTheDocument()
    expect(screen.queryByText('shipping.status_poll_minutes')).not.toBeInTheDocument()
    await userEvent.clear(staleInput)
    await userEvent.type(staleInput, '7')
    await userEvent.click(screen.getByRole('button', { name: 'Save the settings' }))
    await waitFor(() => expect(savedSettingsPayload).not.toBeNull())
    expect(savedSettingsPayload).toMatchObject({ values: { 'shipping.stale_days': '7' } })
  })
})
