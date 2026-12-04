import { beforeEach, describe, expect, it, vi } from 'vitest'
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes } from 'react-router-dom'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { ToastProvider } from '../components/ui'
import type { CurrentUser, LocationSummary } from '../api/models'
import type { OrderDetailView, OrderSummaryView, WarehouseAvailabilityResponse } from '../api/orders'
import type { ShipmentDetailView } from '../api/shipping'
import { SessionProvider } from '../session/SessionProvider'
import { PackingSlip } from '../components/PackingSlip'
import OrderDetailPage from './OrderDetailPage'
import OrdersPage from './OrdersPage'
import WarehouseAvailabilityPage from './WarehouseAvailabilityPage'
import LocationsPage from './LocationsPage'
import SettingsPage from './SettingsPage'

function makeUser(accountType: 'OWNER' | 'STAFF', codes: string[]): CurrentUser {
  return {
    id: 'u-1',
    username: accountType === 'OWNER' ? 'owner' : 'staff.test',
    fullName: accountType === 'OWNER' ? 'Demo Owner' : 'Branch Staff',
    email: null,
    accountType,
    mustChangePassword: false,
    isDemo: false,
    employeeCode: null,
    maxDiscountPercent: '0.00',
    locations: [{ id: 'loc-wh' }],
    permissions: codes.map((code) => ({
      code,
      module: 'ORDERS',
      description: code,
      scope: 'ALL',
      locationIds: [],
    })),
  }
}

function renderWithApp(ui: React.ReactNode, initialPath = '/') {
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

function baseOrder(overrides: Partial<OrderDetailView> = {}): OrderDetailView {
  return {
    id: 'ord-1',
    orderNumber: 'ORD-000101',
    channel: 'ONLINE',
    status: 'PENDING_CONFIRMATION',
    locationId: 'loc-wh',
    fulfillmentLocationId: 'loc-wh',
    fulfillmentLocationCode: 'WH',
    fulfillmentLocationName: 'Main Warehouse',
    readOnlyBranchView: false,
    customerId: 'cust-1',
    customerName: 'Ayesha Rahman',
    phoneRaw: '01711009988',
    phoneNormalized: '01711009988',
    address: 'House 10, Road 5, Dhanmondi',
    district: 'Dhaka',
    note: null,
    sourceLabel: 'Demo Webshop',
    externalOrderId: 'EXT-101',
    subtotal: '1800.00',
    discountTotal: '0.00',
    shippingFee: '0.00',
    total: '1800.00',
    paymentMode: 'COD',
    advanceAmount: '0.00',
    codAmount: '1800.00',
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
    createdAt: '2026-12-01T10:00:00Z',
    confirmedAt: null,
    closedAt: null,
    canFulfilLocations: [
      { id: 'loc-dm', code: 'DM', name: 'Dhanmondi', locationType: 'BRANCH', desk: false, sellsOnline: false },
      { id: 'loc-ut', code: 'UT', name: 'Uttara', locationType: 'BRANCH', desk: false, sellsOnline: false },
    ],
    lines: [
      {
        id: 'line-1',
        lineIndex: 1,
        variantId: 'var-1',
        productName: 'Slim Jeans',
        sku: 'JEANS-32-BLU',
        barcode: '8901',
        color: 'Blue',
        size: '32',
        quantity: 2,
        unitPrice: '900.00',
        lineTotal: '1800.00',
        catalogOnlinePrice: '900.00',
        availability: { onHand: 1, reserved: 0, softHolds: 0, safetyStock: 0, available: 1 },
        locationAvailability: [
          {
            locationId: 'loc-wh',
            locationCode: 'WH',
            locationName: 'Main Warehouse',
            locationType: 'WAREHOUSE',
            desk: true,
            sellsOnline: true,
            onHand: 1,
            reserved: 0,
            available: 1,
            canFulfilLine: false,
          },
          {
            locationId: 'loc-dm',
            locationCode: 'DM',
            locationName: 'Dhanmondi',
            locationType: 'BRANCH',
            desk: false,
            sellsOnline: false,
            available: 5,
            canFulfilLine: true,
          },
          {
            locationId: 'loc-ut',
            locationCode: 'UT',
            locationName: 'Uttara',
            locationType: 'BRANCH',
            desk: false,
            sellsOnline: false,
            available: 4,
            canFulfilLine: true,
          },
        ],
      },
    ],
    callLogs: [],
    statusHistory: [],
    paymentPosition: {
      requiredPrepayment: '0.00',
      verifiedPaid: '0.00',
      pendingPaid: '0.00',
      rejectedPaid: '0.00',
      refundedPaid: '0.00',
      refundReserved: '0.00',
      netHeld: '0.00',
      refundable: '0.00',
      prepaymentSatisfied: true,
      shortfall: '0.00',
      codExpected: '1800.00',
      codCollected: '0.00',
      codSettledGross: '0.00',
      codFeesDeducted: '0.00',
      codWithCourier: '0.00',
      codUncollected: '1800.00',
      readyForShipment: false,
      refundDue: false,
    },
    readyForShipment: false,
    activeShipment: null,
    shipmentPosition: null,
    ...overrides,
  }
}

beforeEach(() => {
  vi.restoreAllMocks()
})

describe('Phase 7B Slice D — Branch fulfilment UI & visibility', () => {
  it('OrderDetailPage shows per-location availability without branch onHand, preselects fulfilling branch, shows INSUFFICIENT_STOCK quick switch, and supports moving fulfilment location', async () => {
    const user = userEvent.setup()
    let currentOrder = baseOrder()
    const calls: Array<{ url: string; method: string; body?: string }> = []
    let failFirstWhConfirm = true

    stubFetch((url, init) => {
      const method = init?.method ?? 'GET'
      const bodyStr = typeof init?.body === 'string' ? init.body : undefined
      calls.push({ url, method, body: bodyStr })
      if (url.endsWith('/api/v1/auth/me')) {
        return {
          body: makeUser('STAFF', ['ORDER_VIEW', 'ORDER_CALL', 'ORDER_CONFIRM', 'ORDER_DECLINE', 'ORDER_CANCEL']),
        }
      }
      if (url.endsWith('/api/v1/orders/ord-1')) {
        return { body: currentOrder }
      }
      if (url.endsWith('/api/v1/orders/ord-1/payments')) {
        return { body: currentOrder.paymentPosition }
      }
      if (url.endsWith('/api/v1/orders/ord-1/confirm')) {
        const parsed = JSON.parse(bodyStr ?? '{}')
        if (failFirstWhConfirm && parsed.fulfillmentLocationId === 'loc-wh') {
          failFirstWhConfirm = false
          return {
            status: 409,
            body: {
              type: 'about:blank',
              title: 'Conflict',
              status: 409,
              detail: 'Insufficient stock at Main Warehouse for: JEANS-32-BLU (need 2, available 1). Can fulfil from: Dhanmondi (DM), Uttara (UT).',
              instance: '/api/v1/orders/ord-1/confirm',
              errorCode: 'INSUFFICIENT_STOCK',
              correlationId: 'c-1',
              timestamp: '2026-12-01T10:00:00Z',
              fieldErrors: {},
              errors: [],
            },
          }
        }
        currentOrder = baseOrder({
          status: 'CONFIRMED',
          fulfillmentLocationId: parsed.fulfillmentLocationId ?? 'loc-dm',
          fulfillmentLocationCode: 'DM',
          fulfillmentLocationName: 'Dhanmondi',
        })
        return { body: currentOrder }
      }
      if (url.endsWith('/api/v1/orders/ord-1/fulfillment-location')) {
        const parsed = JSON.parse(bodyStr ?? '{}')
        currentOrder = baseOrder({
          status: 'CONFIRMED',
          fulfillmentLocationId: parsed.fulfillmentLocationId,
          fulfillmentLocationCode: 'UT',
          fulfillmentLocationName: 'Uttara',
        })
        return { body: currentOrder }
      }
      return { body: [] }
    })

    renderWithApp(
      <Routes>
        <Route path="/orders/:id" element={<OrderDetailPage />} />
      </Routes>,
      '/orders/ord-1',
    )

    expect(await screen.findByText('Stock by location')).toBeInTheDocument()
    expect(screen.getByText(/Can fully fulfil from:/i)).toBeInTheDocument()
    expect(screen.getByText('5')).toBeInTheDocument()
    expect(screen.getAllByText(/on hand 1, res 0/).length).toBeGreaterThanOrEqual(1)
    expect(screen.queryByText(/on hand 5/)).not.toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: 'Confirm order' }))
    const dialog = await screen.findByRole('dialog')
    const select = within(dialog).getByLabelText('Fulfilment location') as HTMLSelectElement
    expect(select.value).toBe('loc-dm')
    expect(within(dialog).getByText(/Online desk stock is short/i)).toBeInTheDocument()

    // Switch back to WH to trigger 409 INSUFFICIENT_STOCK quick-switch UX
    await user.selectOptions(select, 'loc-wh')
    await user.click(within(dialog).getByRole('button', { name: 'Confirm order' }))
    expect(await within(dialog).findByText('Confirmation failed')).toBeInTheDocument()
    const quickPick = within(dialog).getByRole('button', { name: /Use Dhanmondi \(DM\)/ })
    await user.click(quickPick)
    expect(select.value).toBe('loc-dm')

    await user.type(within(dialog).getByLabelText('Confirmation note'), 'Send from DM')
    await user.click(within(dialog).getByRole('button', { name: 'Confirm order' }))

    await waitFor(() => {
      expect(screen.getByText('Fulfils from: Dhanmondi')).toBeInTheDocument()
    })
    const confirmCall = calls.filter((c) => c.url.endsWith('/confirm')).at(-1)
    expect(JSON.parse(confirmCall!.body!)).toEqual({
      fulfillmentLocationId: 'loc-dm',
      note: 'Send from DM',
    })

    // Move reservation while CONFIRMED before shipment exists
    await user.click(screen.getByRole('button', { name: 'Change fulfilment location' }))
    const moveDialog = await screen.findByRole('dialog')
    await user.selectOptions(within(moveDialog).getByLabelText('New fulfilment location'), 'loc-ut')
    await user.type(within(moveDialog).getByLabelText('Move note'), 'Move to Uttara')
    await user.click(within(moveDialog).getByRole('button', { name: 'Move reservation' }))

    await waitFor(() => {
      expect(screen.getByText('Fulfils from: Uttara')).toBeInTheDocument()
    })
    const moveCall = calls.find((c) => c.url.endsWith('/fulfillment-location'))
    expect(JSON.parse(moveCall!.body!)).toEqual({
      fulfillmentLocationId: 'loc-ut',
      note: 'Move to Uttara',
    })
  })

  it('OrderDetailPage renders read-only branch view without actions, totals, or customer history', async () => {
    const branchOrder = baseOrder({
      status: 'CONFIRMED',
      fulfillmentLocationId: 'loc-dm',
      fulfillmentLocationCode: 'DM',
      fulfillmentLocationName: 'Dhanmondi',
      readOnlyBranchView: true,
      subtotal: null,
      discountTotal: null,
      shippingFee: null,
      total: null,
      paymentMode: null,
      advanceAmount: null,
      codAmount: null,
      flags: null,
      phoneHistory: null,
      riskTier: null,
      paymentPosition: undefined,
      lines: [
        {
          id: 'l-1',
          lineIndex: 1,
          variantId: 'var-1',
          productName: 'Leather Sneaker 42',
          sku: 'SNK-42',
          barcode: null,
          color: 'White',
          size: '42',
          quantity: 1,
          unitPrice: null,
          lineTotal: null,
          catalogOnlinePrice: null,
          availability: null,
        },
      ],
    })

    stubFetch((url) => {
      if (url.endsWith('/api/v1/auth/me')) {
        return { body: makeUser('STAFF', ['ORDER_VIEW']) }
      }
      if (url.endsWith('/api/v1/orders/ord-1')) {
        return { body: branchOrder }
      }
      return { body: [] }
    })

    renderWithApp(
      <Routes>
        <Route path="/orders/:id" element={<OrderDetailPage />} />
      </Routes>,
      '/orders/ord-1',
    )

    expect(await screen.findByText('Read-only branch view')).toBeInTheDocument()
    expect(screen.getByText('Fulfils from: Dhanmondi')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Confirm order' })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Cancel order' })).not.toBeInTheDocument()
    expect(screen.queryByText(/Total:/)).not.toBeInTheDocument()
    expect(screen.queryByText('Prior orders')).not.toBeInTheDocument()
  })

  it('OrdersPage, WarehouseAvailabilityPage, and PackingSlip show fulfilment location and per-location stock', async () => {
    const summaryRow: OrderSummaryView = {
      id: 'ord-21',
      orderNumber: 'ORD-000021',
      channel: 'ONLINE',
      status: 'CONFIRMED',
      locationId: 'loc-wh',
      fulfillmentLocationId: 'loc-dm',
      fulfillmentLocationCode: 'DM',
      fulfillmentLocationName: 'Dhanmondi',
      customerName: 'Tahmid Hasan',
      phoneRaw: '01722200021',
      phoneNormalized: '01722200021',
      district: 'Dhaka',
      sourceLabel: 'Demo Webshop',
      externalOrderId: null,
      subtotal: null,
      discountTotal: null,
      shippingFee: null,
      total: null,
      paymentMode: null,
      advanceAmount: null,
      codAmount: null,
      flags: null,
      riskTier: null,
      followUpAt: null,
      cancellationRequestedAt: null,
      createdAt: '2026-12-01T08:00:00Z',
      confirmedAt: '2026-12-01T09:00:00Z',
      closedAt: null,
    }

    const availResp: WarehouseAvailabilityResponse = {
      locationId: 'loc-wh',
      locationCode: 'WH',
      items: [
        {
          variantId: 'var-1',
          sku: 'SNK-42',
          productName: 'Leather Sneaker',
          color: 'White',
          size: '42',
          onHand: 1,
          reserved: 0,
          softHolds: 0,
          safetyStock: 0,
          available: 1,
          locations: [
            {
              locationId: 'loc-wh',
              locationCode: 'WH',
              locationName: 'Main Warehouse',
              locationType: 'WAREHOUSE',
              desk: true,
              sellsOnline: true,
              onHand: 1,
              reserved: 0,
              available: 1,
            },
            {
              locationId: 'loc-dm',
              locationCode: 'DM',
              locationName: 'Dhanmondi',
              locationType: 'BRANCH',
              desk: false,
              sellsOnline: false,
              available: 9,
            },
          ],
        },
      ],
    }

    stubFetch((url) => {
      if (url.endsWith('/api/v1/auth/me')) {
        return { body: makeUser('STAFF', ['ORDER_VIEW']) }
      }
      if (url.includes('/api/v1/orders/counts')) {
        return { body: { pendingConfirmation: 0, followUp: 0, needsAction: 0, confirmed: 1 } }
      }
      if (url.includes('/api/v1/orders/availability')) {
        return { body: availResp }
      }
      if (url.includes('/api/v1/orders')) {
        return {
          body: { items: [summaryRow], page: 0, size: 20, totalItems: 1, totalPages: 1 },
        }
      }
      return { body: [] }
    })

    renderWithApp(<OrdersPage />)
    expect(await screen.findByText('Fulfils from: Dhanmondi')).toBeInTheDocument()

    renderWithApp(<WarehouseAvailabilityPage />)
    expect(await screen.findByText('By location')).toBeInTheDocument()
    expect(screen.getByText('DM')).toBeInTheDocument()
    expect(screen.getByText('9')).toBeInTheDocument()

    const slip: ShipmentDetailView = {
      shipment: {
        shipmentId: 'shp-1',
        shipmentNumber: 'SHP-000001',
        orderId: 'ord-21',
        courier: 'PATHAO',
        consignmentId: 'CON-99',
        trackingCode: 'TRK-99',
        merchantRef: null,
        status: 'BOOKED',
        rawStatus: null,
        source: 'MANUAL',
        codAmount: '1500.00',
        weightKg: '0.50',
        itemSummary: 'Leather Sneaker 42',
        cityName: 'Dhaka',
        zoneName: 'Dhanmondi',
        areaName: null,
        bookedAt: '2026-12-01T10:00:00Z',
      },
      orderNumber: 'ORD-000021',
      orderStatus: 'READY_TO_SHIP',
      fulfillmentLocationId: 'loc-dm',
      fulfillmentLocationCode: 'DM',
      fulfillmentLocationName: 'Dhanmondi',
      customerName: 'Tahmid Hasan',
      recipientName: 'Tahmid Hasan',
      recipientPhone: '01722200021',
      recipientAddress: 'Dhanmondi 27',
      note: null,
      stale: false,
      needsReview: false,
      collectedMismatch: false,
      supportsCancel: true,
      latestEventAt: '2026-12-01T10:00:00Z',
      events: [],
      returnProgress: {
        shipmentId: 'shp-1',
        closedShort: false,
        closureNote: null,
        complete: false,
        totalExpected: 1,
        totalReceived: 0,
        totalRemaining: 1,
        lines: [],
      },
      returnReceipts: [],
      packingLines: [
        {
          sku: 'SNK-42',
          productName: 'Leather Sneaker 42',
          color: 'White',
          size: '42',
          quantity: 1,
        },
      ],
    }

    render(<PackingSlip businessName="Merqo Demo Store" detail={slip} />)
    expect(screen.getByText('Ship from:')).toBeInTheDocument()
    expect(screen.getByText('Dhanmondi')).toBeInTheDocument()
  })

  it('LocationsPage toggles sellsOnline and SettingsPage edits STOCK_SOURCE', async () => {
    const user = userEvent.setup()
    let locationsState: LocationSummary[] = [
      {
        id: 'loc-wh',
        code: 'WH',
        name: 'Main Warehouse',
        locationType: 'WAREHOUSE',
        address: null,
        phone: null,
        isActive: true,
        isOnlineFulfillment: true,
        sellsOnline: true,
      },
      {
        id: 'loc-dm',
        code: 'DM',
        name: 'Dhanmondi',
        locationType: 'BRANCH',
        address: null,
        phone: null,
        isActive: true,
        isOnlineFulfillment: false,
        sellsOnline: false,
      },
    ]

    let savedSettingsPayload: unknown = null

    stubFetch((url, init) => {
      if (url.endsWith('/api/v1/auth/me')) {
        return {
          body: makeUser('OWNER', ['LOCATION_VIEW', 'LOCATION_MANAGE', 'SETTINGS_VIEW', 'SETTINGS_MANAGE']),
        }
      }
      if (url.endsWith('/api/v1/locations')) {
        return { body: locationsState }
      }
      if (url.endsWith('/api/v1/locations/loc-dm/sells-online')) {
        const parsed = JSON.parse(String(init?.body ?? '{}'))
        locationsState = locationsState.map((l) =>
          l.id === 'loc-dm' ? { ...l, sellsOnline: Boolean(parsed.sellsOnline) } : l,
        )
        return { body: locationsState[1] }
      }
      if (url.endsWith('/api/v1/settings') && (!init?.method || init.method === 'GET')) {
        return {
          body: {
            groups: {
              BUSINESS: [],
              RECEIPT: [],
              TAX: [],
              INVENTORY: [
                {
                  key: 'online.stock_sources',
                  label: 'Online sellable stock source',
                  type: 'STOCK_SOURCE',
                  value: 'DESK_ONLY',
                  defaultValue: 'DESK_ONLY',
                  readOnly: false,
                },
              ],
              THRESHOLDS: [],
            },
          },
        }
      }
      if (url.endsWith('/api/v1/settings') && init?.method === 'PUT') {
        savedSettingsPayload = JSON.parse(String(init.body ?? '{}'))
        return {
          body: {
            groups: {
              BUSINESS: [],
              RECEIPT: [],
              TAX: [],
              INVENTORY: [
                {
                  key: 'online.stock_sources',
                  label: 'Online sellable stock source',
                  type: 'STOCK_SOURCE',
                  value: 'ALL_FLAGGED',
                  defaultValue: 'DESK_ONLY',
                  readOnly: false,
                },
              ],
              THRESHOLDS: [],
            },
          },
        }
      }
      return { body: {} }
    })

    renderWithApp(<LocationsPage />)
    const sellsOnlineBtns = await screen.findAllByRole('button', { name: 'Sells online' })
    expect(sellsOnlineBtns).toHaveLength(1)
    await user.click(sellsOnlineBtns[0])
    await waitFor(() => {
      expect(screen.getAllByRole('button', { name: 'Disable sells online' })).toHaveLength(2)
    })

    renderWithApp(<SettingsPage />)
    const stockSourceSelect = await screen.findByLabelText('Online sellable stock source')
    await user.selectOptions(stockSourceSelect, 'ALL_FLAGGED')
    await user.click(screen.getByRole('button', { name: 'Save the settings' }))
    await waitFor(() => {
      expect(savedSettingsPayload).toEqual({
        values: { 'online.stock_sources': 'ALL_FLAGGED' },
      })
    })
  })
})
