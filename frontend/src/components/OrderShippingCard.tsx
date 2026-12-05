import { useState, type FormEvent } from 'react'
import { Link } from 'react-router-dom'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { fetchAuthStatus } from '../api/auth'
import type { OrderDetailView } from '../api/orders'
import {
  bookOrderShipment,
  cancelShipment,
  checkOrderBooking,
  closeShipmentReturnShort,
  fetchBookingPrefill,
  fetchCourierAreas,
  fetchCourierZones,
  fetchCouriers,
  fetchOrderShipments,
  fetchShipmentDetail,
  markOrderReady,
  overrideShipmentStatus,
  receiveShipmentReturn,
  recordManualShipment,
  refreshShipment,
  resolvePartialDelivery,
  unmarkOrderReady,
  type BookingCheckView,
  type BookingPrefillView,
  type CourierPartner,
  type ShipmentDetailView,
  type ShipmentStatus,
} from '../api/shipping'
import { ApiError } from '../api/types'
import { useSession } from '../session/sessionContext'
import { PackingSlip, type PackingSlipFormat } from './PackingSlip'
import {
  Badge,
  Button,
  DateText,
  Drawer,
  ErrorState,
  FormField,
  Input,
  Modal,
  MoneyText,
  Select,
  Skeleton,
  StatusPill,
  Textarea,
  useToast,
} from './ui'

const OVERRIDE_STATUS_OPTIONS: Array<{ value: ShipmentStatus; label: string }> = [
  { value: 'PICKED_UP', label: 'Picked up' },
  { value: 'IN_TRANSIT', label: 'In transit' },
  { value: 'OUT_FOR_DELIVERY', label: 'Out for delivery' },
  { value: 'ON_HOLD', label: 'On hold' },
  { value: 'DELIVERED', label: 'Delivered' },
  { value: 'DELIVERY_FAILED', label: 'Delivery failed' },
  { value: 'RETURNING', label: 'Returning to sender' },
  { value: 'CANCELLED', label: 'Cancelled' },
]

function newIdempotencyKey(): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return crypto.randomUUID()
  }
  return `book-${Date.now()}-${Math.random().toString(36).slice(2, 10)}`
}

export function OrderShippingCard({ order }: { order: OrderDetailView }) {
  const { can } = useSession()
  const queryClient = useQueryClient()
  const { toast } = useToast()

  const canView = can('SHIPMENT_VIEW')
  const canBook = can('SHIPMENT_BOOK')
  const canUpdate = can('SHIPMENT_UPDATE')

  const statusQuery = useQuery({
    queryKey: ['auth', 'status'],
    queryFn: fetchAuthStatus,
    staleTime: 60_000,
    enabled: canView,
  })

  const shipmentsQuery = useQuery({
    queryKey: ['orders', order.id, 'shipments'],
    queryFn: () => fetchOrderShipments(order.id),
    enabled: canView,
  })

  const shipments = shipmentsQuery.data ?? []
  const primaryShipment =
    order.activeShipment ?? order.shipmentPosition?.latestShipment ?? shipments[0] ?? null

  const detailQuery = useQuery({
    queryKey: ['shipments', 'detail', primaryShipment?.shipmentId],
    queryFn: () => fetchShipmentDetail(primaryShipment!.shipmentId),
    enabled: canView && Boolean(primaryShipment?.shipmentId),
  })

  const [bookingOpen, setBookingOpen] = useState(false)
  const [selectedCourier, setSelectedCourier] = useState<CourierPartner>('PATHAO')
  const [bookingIdempotencyKey, setBookingIdempotencyKey] = useState(() => newIdempotencyKey())
  const [checkResult, setCheckResult] = useState<BookingCheckView | null>(null)

  const [manualOpen, setManualOpen] = useState(false)
  const [manualCourier, setManualCourier] = useState<CourierPartner>('STEADFAST')
  const [manualConsignment, setManualConsignment] = useState('')
  const [manualTracking, setManualTracking] = useState('')
  const [manualCharge, setManualCharge] = useState('')
  const [manualNote, setManualNote] = useState('')
  const [manualError, setManualError] = useState<string | null>(null)

  const [cancelOpen, setCancelOpen] = useState(false)
  const [cancelledInPanel, setCancelledInPanel] = useState(false)
  const [cancelNote, setCancelNote] = useState('')
  const [cancelError, setCancelError] = useState<string | null>(null)

  const [overrideOpen, setOverrideOpen] = useState(false)
  const [overrideStatus, setOverrideStatus] = useState<ShipmentStatus>('IN_TRANSIT')
  const [overrideReason, setOverrideReason] = useState('')
  const [overrideCollected, setOverrideCollected] = useState('')
  const [overrideCharge, setOverrideCharge] = useState('')
  const [overrideNote, setOverrideNote] = useState('')
  const [overrideError, setOverrideError] = useState<string | null>(null)

  const [partialOpen, setPartialOpen] = useState(false)
  const [partialCollected, setPartialCollected] = useState('')
  const [partialQtys, setPartialQtys] = useState<Record<string, string>>({})
  const [partialNote, setPartialNote] = useState('')
  const [partialError, setPartialError] = useState<string | null>(null)

  const [returnOpen, setReturnOpen] = useState(false)
  const [returnMode, setReturnMode] = useState<'RECEIVE' | 'CLOSE_SHORT'>('RECEIVE')
  const [returnQtys, setReturnQtys] = useState<Record<string, string>>({})
  const [returnNote, setReturnNote] = useState('')
  const [returnError, setReturnError] = useState<string | null>(null)

  const [slipOpen, setSlipOpen] = useState(false)
  const [slipFormat, setSlipFormat] = useState<PackingSlipFormat>('80mm')

  const couriersQuery = useQuery({
    queryKey: ['shipping', 'couriers'],
    queryFn: fetchCouriers,
    enabled: canView && bookingOpen,
  })

  const prefillQuery = useQuery({
    queryKey: ['orders', order.id, 'shipping', 'prefill', selectedCourier],
    queryFn: () => fetchBookingPrefill(order.id, selectedCourier),
    enabled: canBook && bookingOpen,
  })

  function invalidateShipping() {
    queryClient.invalidateQueries({ queryKey: ['orders', 'detail', order.id] })
    queryClient.invalidateQueries({ queryKey: ['orders', order.id, 'shipments'] })
    queryClient.invalidateQueries({ queryKey: ['orders', order.id, 'payments'] })
    queryClient.invalidateQueries({ queryKey: ['shipments'] })
    queryClient.invalidateQueries({ queryKey: ['shipping'] })
    queryClient.invalidateQueries({ queryKey: ['cod'] })
    queryClient.invalidateQueries({ queryKey: ['refunds'] })
  }

  const readyMutation = useMutation({
    mutationFn: () => markOrderReady(order.id),
    onSuccess: () => {
      invalidateShipping()
      toast({ title: 'Order marked ready to ship', tone: 'success' })
    },
  })

  const unreadyMutation = useMutation({
    mutationFn: () => unmarkOrderReady(order.id),
    onSuccess: () => {
      invalidateShipping()
      toast({ title: 'Order returned to CONFIRMED', tone: 'info' })
    },
  })

  const checkBookingMutation = useMutation({
    mutationFn: () => checkOrderBooking(order.id),
    onSuccess: (res) => {
      setCheckResult(res)
      if (res.resolved) {
        invalidateShipping()
        toast({ title: res.message, tone: res.shipment ? 'success' : 'info' })
      }
    },
  })

  const manualMutation = useMutation({
    mutationFn: () =>
      recordManualShipment(order.id, {
        courier: manualCourier,
        consignmentId: manualConsignment.trim(),
        trackingCode: manualTracking.trim() || null,
        deliveryCharge: manualCharge.trim() || null,
        note: manualNote.trim() || null,
      }),
    onSuccess: () => {
      setManualOpen(false)
      setManualConsignment('')
      setManualTracking('')
      setManualCharge('')
      setManualNote('')
      setManualError(null)
      invalidateShipping()
      toast({ title: 'Manual consignment recorded', tone: 'success' })
    },
  })

  const refreshMutation = useMutation({
    mutationFn: () => refreshShipment(primaryShipment!.shipmentId),
    onSuccess: (updated) => {
      invalidateShipping()
      toast({ title: `Courier status refreshed: ${updated.status}`, tone: 'success' })
    },
  })

  const cancelMutation = useMutation({
    mutationFn: () =>
      cancelShipment(primaryShipment!.shipmentId, {
        cancelledInCourierPanel: cancelledInPanel,
        note: cancelNote.trim() || null,
      }),
    onSuccess: (res) => {
      setCancelOpen(false)
      setCancelNote('')
      setCancelError(null)
      invalidateShipping()
      toast({ title: res.message, tone: 'info' })
    },
  })

  const overrideMutation = useMutation({
    mutationFn: () =>
      overrideShipmentStatus(primaryShipment!.shipmentId, {
        status: overrideStatus,
        reason: overrideReason.trim(),
        collectedAmount: overrideCollected.trim() || null,
        deliveryCharge: overrideCharge.trim() || null,
        note: overrideNote.trim() || null,
      }),
    onSuccess: (updated) => {
      setOverrideOpen(false)
      setOverrideReason('')
      setOverrideCollected('')
      setOverrideCharge('')
      setOverrideNote('')
      setOverrideError(null)
      invalidateShipping()
      toast({ title: `Status overridden to ${updated.status}`, tone: 'success' })
    },
  })

  const partialMutation = useMutation({
    mutationFn: () => {
      const returnedLines = order.lines
        .map((line) => ({
          orderLineId: line.id,
          quantity: Number(partialQtys[line.id] ?? '0') || 0,
        }))
        .filter((l) => l.quantity > 0)
      return resolvePartialDelivery(primaryShipment!.shipmentId, {
        collectedAmount: partialCollected.trim() || '0.00',
        returnedLines,
        note: partialNote.trim() || null,
      })
    },
    onSuccess: (res) => {
      setPartialOpen(false)
      setPartialError(null)
      invalidateShipping()
      toast({
        title: `Partial delivery resolved · Expected return: ${res.expectedReturnQuantity} unit(s)`,
        tone: 'success',
      })
    },
  })

  const returnMutation = useMutation({
    mutationFn: () => {
      if (returnMode === 'CLOSE_SHORT') {
        return closeShipmentReturnShort(primaryShipment!.shipmentId, { note: returnNote.trim() })
      }
      const progressLines = detailQuery.data?.returnProgress.lines ?? []
      const lines = progressLines
        .map((l) => ({
          orderLineId: l.orderLineId,
          quantity: Number(returnQtys[l.orderLineId] ?? '0') || 0,
        }))
        .filter((l) => l.quantity > 0)
      return receiveShipmentReturn(primaryShipment!.shipmentId, {
        lines,
        note: returnNote.trim() || null,
      })
    },
    onSuccess: (progress) => {
      setReturnOpen(false)
      setReturnNote('')
      setReturnError(null)
      invalidateShipping()
      toast({
        title: progress.closedShort
          ? 'Return closed short'
          : progress.complete
            ? 'All return units received into inspection'
            : `Return receipt recorded (${progress.totalRemaining} remaining)`,
        tone: 'success',
      })
    },
  })

  if (!canView) {
    return null
  }

  const detail: ShipmentDetailView | undefined = detailQuery.data
  const position = order.shipmentPosition
  const hasActive = Boolean(order.activeShipment ?? position?.hasActiveShipment)
  const latestStatus = detail?.events[detail.events.length - 1]?.status ?? primaryShipment?.status
  const canMarkReady = order.status === 'CONFIRMED' && !hasActive && canBook
  const canBookNow = order.status === 'READY_TO_SHIP' && !hasActive && canBook
  const canCancelActive =
    hasActive &&
    canUpdate &&
    (latestStatus === 'BOOKED' || latestStatus === 'PICKUP_PENDING')
  const returnProgress = detail?.returnProgress
  const hasReturnOpen = Boolean(returnProgress && returnProgress.totalExpected > 0 && !returnProgress.complete)

  function openBookingDrawer() {
    setBookingIdempotencyKey(newIdempotencyKey())
    setCheckResult(null)
    setBookingOpen(true)
  }

  function openResolvePartialModal() {
    const map: Record<string, string> = {}
    for (const l of order.lines) {
      map[l.id] = '0'
    }
    setPartialQtys(map)
    setPartialCollected(primaryShipment?.codAmount ?? order.codAmount)
    setPartialNote('')
    setPartialError(null)
    partialMutation.reset()
    setPartialOpen(true)
  }

  function openReturnModal(mode: 'RECEIVE' | 'CLOSE_SHORT') {
    const map: Record<string, string> = {}
    for (const l of returnProgress?.lines ?? []) {
      map[l.orderLineId] = String(l.remainingQuantity)
    }
    setReturnQtys(map)
    setReturnMode(mode)
    setReturnNote('')
    setReturnError(null)
    returnMutation.reset()
    setReturnOpen(true)
  }

  function submitManual(e: FormEvent) {
    e.preventDefault()
    if (!manualConsignment.trim()) {
      setManualError('Enter the consignment ID from the courier portal.')
      return
    }
    setManualError(null)
    manualMutation.mutate()
  }

  function submitCancel(e: FormEvent) {
    e.preventDefault()
    if (!detail?.supportsCancel && !cancelledInPanel) {
      setCancelError('Confirm that you cancelled this parcel in the courier panel first.')
      return
    }
    if (!detail?.supportsCancel && !cancelNote.trim()) {
      setCancelError('Enter a reason note when recording panel cancellation.')
      return
    }
    setCancelError(null)
    cancelMutation.mutate()
  }

  function submitOverride(e: FormEvent) {
    e.preventDefault()
    if (!overrideReason.trim()) {
      setOverrideError('A reason is required for every manual status override.')
      return
    }
    setOverrideError(null)
    overrideMutation.mutate()
  }

  function submitPartial(e: FormEvent) {
    e.preventDefault()
    const totalRet = order.lines.reduce(
      (sum, l) => sum + (Number(partialQtys[l.id] ?? '0') || 0),
      0,
    )
    if (totalRet <= 0) {
      setPartialError('Specify at least one returned unit quantity.')
      return
    }
    setPartialError(null)
    partialMutation.mutate()
  }

  function submitReturn(e: FormEvent) {
    e.preventDefault()
    if (returnMode === 'CLOSE_SHORT') {
      if (!returnNote.trim()) {
        setReturnError('Enter an explanation note to close this return short.')
        return
      }
    } else {
      const total = (returnProgress?.lines ?? []).reduce(
        (sum, l) => sum + (Number(returnQtys[l.orderLineId] ?? '0') || 0),
        0,
      )
      if (total <= 0) {
        setReturnError('Enter at least 1 returned unit quantity to receive into inspection.')
        return
      }
    }
    setReturnError(null)
    returnMutation.mutate()
  }

  return (
    <section
      aria-labelledby="order-shipping-heading"
      className="rounded-xl border border-slate-200 bg-white p-5 shadow-xs space-y-4"
    >
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h2 id="order-shipping-heading" className="text-sm font-semibold text-slate-900">
            Shipping &amp; courier parcel
          </h2>
          <p className="text-xs text-slate-500">
            Ready check, Pathao/Steadfast booking, tracking, and return-to-origin inspection.
          </p>
        </div>

        <div className="flex flex-wrap items-center gap-2">
          {canMarkReady ? (
            <Button
              size="sm"
              onClick={() => readyMutation.mutate()}
              isLoading={readyMutation.isPending}
            >
              Mark ready to ship
            </Button>
          ) : null}

          {canBookNow ? (
            <>
              <Button size="sm" onClick={openBookingDrawer}>
                Book courier
              </Button>
              <Button
                size="sm"
                variant="outline"
                onClick={() => {
                  setManualError(null)
                  manualMutation.reset()
                  setManualOpen(true)
                }}
              >
                Enter manual consignment
              </Button>
              {shipments.length === 0 ? (
                <Button
                  size="sm"
                  variant="ghost"
                  onClick={() => unreadyMutation.mutate()}
                  isLoading={unreadyMutation.isPending}
                >
                  Unmark ready
                </Button>
              ) : null}
            </>
          ) : null}

          {detail ? (
            <Button size="sm" variant="outline" onClick={() => setSlipOpen(true)}>
              Packing slip
            </Button>
          ) : null}
        </div>
      </div>

      {readyMutation.isError ? (
        <ErrorState title="Could not mark order ready" error={readyMutation.error} />
      ) : null}
      {unreadyMutation.isError ? (
        <ErrorState title="Could not unmark order" error={unreadyMutation.error} />
      ) : null}
      {refreshMutation.isError ? (
        <ErrorState title="Courier refresh refused" error={refreshMutation.error} />
      ) : null}

      {order.status === 'CONFIRMED' &&
      order.paymentPosition &&
      !order.paymentPosition.readyForShipment ? (
        <div className="rounded-lg border border-amber-200 bg-amber-50 px-3 py-2 text-xs text-amber-900">
          Prepayment shortfall of <MoneyText amount={order.paymentPosition.shortfall} /> remaining.
          Verify advance payment before marking ready to ship.
        </div>
      ) : null}

      {position?.latestAttemptState === 'UNKNOWN' && !hasActive ? (
        <div
          role="alert"
          className="flex flex-wrap items-center justify-between gap-3 rounded-lg border border-amber-300 bg-amber-50 px-4 py-3 text-xs text-amber-950"
        >
          <div>
            <p className="font-semibold">Previous booking outcome is unknown</p>
            <p className="text-amber-900">
              {position.latestAttemptErrorMessage ||
                'The courier timed out during booking. Check with the courier before retrying so no duplicate parcel is created.'}
            </p>
          </div>
          {canBook ? (
            <Button
              size="sm"
              onClick={() => checkBookingMutation.mutate()}
              isLoading={checkBookingMutation.isPending}
            >
              Check with courier
            </Button>
          ) : null}
        </div>
      ) : null}

      {position?.latestAttemptState === 'FAILED' && !hasActive ? (
        <div className="rounded-lg border border-rose-200 bg-rose-50 px-4 py-2.5 text-xs text-rose-900">
          Last booking attempt failed ({position.latestAttemptErrorCode ?? 'FAILED'}):{' '}
          {position.latestAttemptErrorMessage}
        </div>
      ) : null}

      {checkBookingMutation.isError ? (
        <ErrorState title="Could not check booking" error={checkBookingMutation.error} />
      ) : null}

      {checkResult && !checkResult.resolved ? (
        <div className="rounded-lg border border-slate-200 bg-slate-50 px-4 py-2 text-xs text-slate-700">
          {checkResult.message}
        </div>
      ) : null}

      {shipmentsQuery.isPending ? (
        <Skeleton className="h-24 w-full rounded-lg" />
      ) : primaryShipment ? (
        <div className="space-y-4">
          <div className="rounded-lg border border-slate-200 bg-slate-50 p-4 space-y-3 text-xs">
            <div className="flex flex-wrap items-start justify-between gap-3">
              <div>
                <div className="flex flex-wrap items-center gap-2">
                  <span className="font-mono text-sm font-bold text-slate-900">
                    {primaryShipment.shipmentNumber}
                  </span>
                  <Badge tone="neutral">{primaryShipment.courier}</Badge>
                  <StatusPill status={latestStatus ?? primaryShipment.status} />
                  {primaryShipment.rawStatus ? (
                    <span className="text-slate-500">({primaryShipment.rawStatus})</span>
                  ) : null}
                  {detail?.stale ? <Badge tone="danger">Stale</Badge> : null}
                  {detail?.needsReview ? <Badge tone="warning">Needs review</Badge> : null}
                  {detail?.collectedMismatch ? (
                    <Badge tone="danger">COD mismatch</Badge>
                  ) : null}
                </div>
                <p className="mt-1 font-mono text-slate-700">
                  Consignment: <strong>{primaryShipment.consignmentId}</strong>
                  {primaryShipment.trackingCode ? ` · Tracking: ${primaryShipment.trackingCode}` : ''}
                </p>
                <p className="mt-0.5 text-slate-600">
                  Server COD:{' '}
                  <MoneyText
                    amount={primaryShipment.codAmount}
                    className="font-semibold text-slate-900"
                  />{' '}
                  · Weight: {primaryShipment.weightKg} kg · Source: {primaryShipment.source}
                </p>
                {primaryShipment.cityName ? (
                  <p className="text-slate-500">
                    Pathao hub:{' '}
                    {[
                      primaryShipment.cityName,
                      primaryShipment.zoneName,
                      primaryShipment.areaName,
                    ]
                      .filter(Boolean)
                      .join(' → ')}
                  </p>
                ) : null}
              </div>

              {canUpdate ? (
                <div className="flex flex-wrap gap-2">
                  {latestStatus !== 'CANCELLED' && latestStatus !== 'RETURNED_TO_SENDER' ? (
                    <Button
                      size="sm"
                      variant="outline"
                      onClick={() => refreshMutation.mutate()}
                      isLoading={refreshMutation.isPending}
                    >
                      Refresh status
                    </Button>
                  ) : null}
                  {latestStatus !== 'CANCELLED' ? (
                    <Button
                      size="sm"
                      variant="outline"
                      onClick={() => {
                        setOverrideError(null)
                        overrideMutation.reset()
                        setOverrideOpen(true)
                      }}
                    >
                      Update status
                    </Button>
                  ) : null}
                  {canCancelActive ? (
                    <Button
                      size="sm"
                      variant="outline"
                      className="text-rose-700 hover:bg-rose-50"
                      onClick={() => {
                        setCancelledInPanel(false)
                        setCancelNote('')
                        setCancelError(null)
                        cancelMutation.reset()
                        setCancelOpen(true)
                      }}
                    >
                      Cancel parcel
                    </Button>
                  ) : null}
                </div>
              ) : null}
            </div>

            {latestStatus === 'PARTIAL_DELIVERED' ? (
              <div className="flex flex-wrap items-center justify-between gap-2 rounded-lg border border-amber-300 bg-amber-50 px-3 py-2 text-amber-950">
                <span>
                  Partial delivery reported. Record delivered COD and specify which units are
                  returning to warehouse inspection.
                </span>
                {canUpdate ? (
                  <Button size="sm" onClick={openResolvePartialModal}>
                    Resolve partial delivery
                  </Button>
                ) : null}
              </div>
            ) : null}

            {returnProgress && returnProgress.totalExpected > 0 ? (
              <div className="rounded-lg border border-slate-200 bg-white p-3 space-y-2">
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <p className="font-semibold text-slate-900">
                    Return to origin ({returnProgress.totalReceived}/{returnProgress.totalExpected}{' '}
                    received to inspection
                    {returnProgress.closedShort ? ' · Closed short' : ''})
                  </p>
                  {hasReturnOpen && canUpdate ? (
                    <div className="flex flex-wrap gap-2">
                      <Button size="sm" onClick={() => openReturnModal('RECEIVE')}>
                        Receive return
                      </Button>
                      <Button
                        size="sm"
                        variant="outline"
                        onClick={() => openReturnModal('CLOSE_SHORT')}
                      >
                        Close short
                      </Button>
                    </div>
                  ) : null}
                </div>
                <ul className="space-y-1 text-[11px] text-slate-600">
                  {returnProgress.lines.map((line) => (
                    <li key={line.orderLineId} className="flex justify-between gap-2">
                      <span>
                        <span className="font-mono">{line.sku}</span> · {line.productName}
                      </span>
                      <span className="tabular-nums">
                        Received {line.receivedQuantity}/{line.expectedQuantity} (remaining{' '}
                        {line.remainingQuantity})
                      </span>
                    </li>
                  ))}
                </ul>
                {returnProgress.closureNote ? (
                  <p className="text-[11px] text-rose-700">
                    Short closure note: {returnProgress.closureNote}
                  </p>
                ) : null}
                {returnProgress.totalReceived > 0 ? (
                  <Link
                    to="/inventory/inspections"
                    className="inline-block text-[11px] font-semibold text-merqo-700 hover:underline"
                  >
                    Open warehouse inspections &rarr;
                  </Link>
                ) : null}
              </div>
            ) : null}
          </div>

          {detail && detail.events.length > 0 ? (
            <div>
              <h3 className="text-xs font-semibold tracking-wide text-slate-500 uppercase">
                Parcel event timeline
              </h3>
              <ul className="mt-2 space-y-1.5 text-xs">
                {detail.events.map((ev) => (
                  <li
                    key={ev.id}
                    className="flex flex-wrap items-center justify-between gap-2 rounded-lg border border-slate-100 bg-slate-50 px-3 py-2"
                  >
                    <div className="space-y-0.5">
                      <div className="flex flex-wrap items-center gap-1.5">
                        <StatusPill status={ev.status} />
                        {ev.rawStatus ? (
                          <span className="text-slate-600">({ev.rawStatus})</span>
                        ) : null}
                        <Badge tone="neutral">{ev.source}</Badge>
                        {ev.needsReview ? <Badge tone="warning">Review</Badge> : null}
                        {ev.actorUsername ? (
                          <span className="text-slate-500">by {ev.actorUsername}</span>
                        ) : null}
                      </div>
                      {ev.reportedCollected != null ? (
                        <p className="text-slate-600">
                          Courier reported COD: <MoneyText amount={ev.reportedCollected} />
                        </p>
                      ) : null}
                      {ev.reason || ev.note ? (
                        <p className="text-slate-600">
                          {[ev.reason, ev.note].filter(Boolean).join(' — ')}
                        </p>
                      ) : null}
                    </div>
                    <DateText value={ev.occurredAt ?? ev.recordedAt} withTime className="text-slate-500" />
                  </li>
                ))}
              </ul>
            </div>
          ) : null}

          {shipments.length > 1 ? (
            <p className="text-[11px] text-slate-500">
              Total parcel bookings on this order: {shipments.length} (older cancelled bookings kept
              for audit history).
            </p>
          ) : null}
        </div>
      ) : (
        <p className="text-xs text-slate-500">
          {order.status === 'READY_TO_SHIP'
            ? 'Ready for booking. Choose Book courier or Enter manual consignment.'
            : 'No courier parcel booked yet.'}
        </p>
      )}

      {/* Booking Drawer */}
      <Drawer
        open={bookingOpen}
        onClose={() => setBookingOpen(false)}
        title={`Book courier for ${order.orderNumber}`}
        description="Recipient details may be adjusted for delivery. COD is computed strictly by the server."
      >
        <div className="space-y-4">
          <FormField label="Courier" required>
            <Select
              aria-label="Booking courier"
              value={selectedCourier}
              onChange={(e) => {
                setSelectedCourier(e.target.value as CourierPartner)
                setBookingIdempotencyKey(newIdempotencyKey())
              }}
            >
              {(couriersQuery.data ?? [
                { courier: 'PATHAO' as CourierPartner, displayName: 'Pathao', needsLocationIds: true, supportsCancel: false, mode: 'mock', configured: true },
                { courier: 'STEADFAST' as CourierPartner, displayName: 'Steadfast', needsLocationIds: false, supportsCancel: false, mode: 'mock', configured: true },
              ]).map((c) => (
                <option key={c.courier} value={c.courier}>
                  {c.displayName} ({c.mode}
                  {c.configured ? '' : ' — unconfigured'})
                </option>
              ))}
            </Select>
          </FormField>

          {prefillQuery.isPending ? (
            <Skeleton className="h-48 w-full rounded-lg" />
          ) : prefillQuery.error ? (
            <ErrorState title="Could not load booking prefill" error={prefillQuery.error} />
          ) : prefillQuery.data ? (
            <BookingForm
              key={`${prefillQuery.data.courier}-${prefillQuery.data.orderId}`}
              orderId={order.id}
              prefill={prefillQuery.data}
              needsLocationIds={
                couriersQuery.data?.find((c) => c.courier === prefillQuery.data.courier)
                  ?.needsLocationIds ?? prefillQuery.data.courier === 'PATHAO'
              }
              idempotencyKey={bookingIdempotencyKey}
              onBooked={() => {
                setBookingOpen(false)
                invalidateShipping()
                toast({ title: 'Parcel booked with courier', tone: 'success' })
              }}
              onCheckBooking={() => checkBookingMutation.mutateAsync()}
              onClose={() => setBookingOpen(false)}
            />
          ) : null}
        </div>
      </Drawer>

      {/* Manual Consignment Modal */}
      <Modal
        open={manualOpen}
        onClose={() => setManualOpen(false)}
        title="Enter manual consignment"
        size="md"
      >
        <form onSubmit={submitManual} className="space-y-3">
          <FormField label="Courier" required>
            <Select
              aria-label="Manual courier"
              value={manualCourier}
              onChange={(e) => setManualCourier(e.target.value as CourierPartner)}
            >
              <option value="STEADFAST">Steadfast</option>
              <option value="PATHAO">Pathao</option>
            </Select>
          </FormField>
          <FormField label="Consignment ID" required>
            <Input
              aria-label="Manual consignment ID"
              value={manualConsignment}
              onChange={(e) => setManualConsignment(e.target.value)}
              placeholder="e.g. SF-123456"
            />
          </FormField>
          <div className="grid gap-3 sm:grid-cols-2">
            <FormField label="Tracking code (optional)">
              <Input
                aria-label="Manual tracking code"
                value={manualTracking}
                onChange={(e) => setManualTracking(e.target.value)}
              />
            </FormField>
            <FormField label="Delivery charge (BDT, optional)">
              <Input
                aria-label="Manual delivery charge"
                type="number"
                step="0.01"
                value={manualCharge}
                onChange={(e) => setManualCharge(e.target.value)}
              />
            </FormField>
          </div>
          <FormField label="Note">
            <Textarea
              aria-label="Manual consignment note"
              value={manualNote}
              onChange={(e) => setManualNote(e.target.value)}
            />
          </FormField>
          {manualError ? (
            <p role="alert" className="text-xs font-medium text-rose-700">
              {manualError}
            </p>
          ) : null}
          {manualMutation.isError ? (
            <ErrorState title="Could not save consignment" error={manualMutation.error} />
          ) : null}
          <div className="flex justify-end gap-2 pt-2">
            <Button variant="outline" onClick={() => setManualOpen(false)}>
              Cancel
            </Button>
            <Button type="submit" isLoading={manualMutation.isPending}>
              Record consignment
            </Button>
          </div>
        </form>
      </Modal>

      {/* Cancel Parcel Modal */}
      <Modal
        open={cancelOpen}
        onClose={() => setCancelOpen(false)}
        title="Cancel parcel before pickup"
        size="sm"
      >
        <form onSubmit={submitCancel} className="space-y-3">
          {!detail?.supportsCancel ? (
            <label className="flex items-start gap-2 rounded-lg border border-amber-200 bg-amber-50 p-3 text-xs text-amber-950">
              <input
                type="checkbox"
                checked={cancelledInPanel}
                onChange={(e) => setCancelledInPanel(e.target.checked)}
                className="mt-0.5"
              />
              <span>
                This courier does not support API cancellation. I confirm I cancelled this parcel in
                the courier merchant panel.
              </span>
            </label>
          ) : null}
          <FormField label="Cancellation note" required={!detail?.supportsCancel}>
            <Textarea
              aria-label="Cancel parcel note"
              value={cancelNote}
              onChange={(e) => setCancelNote(e.target.value)}
              placeholder="Explain why the parcel is being cancelled..."
            />
          </FormField>
          {cancelError ? (
            <p role="alert" className="text-xs font-medium text-rose-700">
              {cancelError}
            </p>
          ) : null}
          {cancelMutation.isError ? (
            <ErrorState title="Could not cancel parcel" error={cancelMutation.error} />
          ) : null}
          <div className="flex justify-end gap-2 pt-2">
            <Button variant="outline" onClick={() => setCancelOpen(false)}>
              Back
            </Button>
            <Button type="submit" variant="danger" isLoading={cancelMutation.isPending}>
              Confirm cancellation
            </Button>
          </div>
        </form>
      </Modal>

      {/* Manual Override Modal */}
      <Modal
        open={overrideOpen}
        onClose={() => setOverrideOpen(false)}
        title="Manual shipment status override"
        size="md"
      >
        <form onSubmit={submitOverride} className="space-y-3">
          <FormField label="New status" required>
            <Select
              aria-label="Override status"
              value={overrideStatus}
              onChange={(e) => setOverrideStatus(e.target.value as ShipmentStatus)}
            >
              {OVERRIDE_STATUS_OPTIONS.map((opt) => (
                <option key={opt.value} value={opt.value}>
                  {opt.label}
                </option>
              ))}
            </Select>
          </FormField>
          <FormField label="Reason" required>
            <Input
              aria-label="Override reason"
              value={overrideReason}
              onChange={(e) => setOverrideReason(e.target.value)}
              placeholder="e.g. Confirmed via Pathao support ticket"
            />
          </FormField>
          <div className="grid gap-3 sm:grid-cols-2">
            <FormField label="Collected COD (BDT, optional)">
              <Input
                aria-label="Override collected amount"
                type="number"
                step="0.01"
                value={overrideCollected}
                onChange={(e) => setOverrideCollected(e.target.value)}
              />
            </FormField>
            <FormField label="Delivery charge (optional)">
              <Input
                aria-label="Override delivery charge"
                type="number"
                step="0.01"
                value={overrideCharge}
                onChange={(e) => setOverrideCharge(e.target.value)}
              />
            </FormField>
          </div>
          <FormField label="Note (optional)">
            <Textarea
              aria-label="Override note"
              value={overrideNote}
              onChange={(e) => setOverrideNote(e.target.value)}
            />
          </FormField>
          {overrideError ? (
            <p role="alert" className="text-xs font-medium text-rose-700">
              {overrideError}
            </p>
          ) : null}
          {overrideMutation.isError ? (
            <ErrorState title="Status override failed" error={overrideMutation.error} />
          ) : null}
          <div className="flex justify-end gap-2 pt-2">
            <Button variant="outline" onClick={() => setOverrideOpen(false)}>
              Cancel
            </Button>
            <Button type="submit" isLoading={overrideMutation.isPending}>
              Apply override
            </Button>
          </div>
        </form>
      </Modal>

      {/* Resolve Partial Delivery Modal */}
      <Modal
        open={partialOpen}
        onClose={() => setPartialOpen(false)}
        title="Resolve partial delivery"
        size="md"
      >
        <form onSubmit={submitPartial} className="space-y-3">
          <FormField label="COD collected for delivered items (BDT)" required>
            <Input
              aria-label="Partial collected COD"
              type="number"
              step="0.01"
              value={partialCollected}
              onChange={(e) => setPartialCollected(e.target.value)}
            />
          </FormField>
          <div className="space-y-2 rounded-lg border border-slate-200 p-3 text-xs">
            <p className="font-semibold text-slate-800">Units returning to warehouse</p>
            {order.lines.map((line) => (
              <div key={line.id} className="flex items-center justify-between gap-2">
                <div>
                  <p className="font-medium text-slate-900">{line.productName}</p>
                  <p className="font-mono text-[11px] text-slate-500">
                    {line.sku} · Ordered {line.quantity}
                  </p>
                </div>
                <Input
                  aria-label={`Return qty ${line.sku}`}
                  type="number"
                  min="0"
                  max={line.quantity}
                  className="w-24"
                  value={partialQtys[line.id] ?? '0'}
                  onChange={(e) =>
                    setPartialQtys((prev) => ({ ...prev, [line.id]: e.target.value }))
                  }
                />
              </div>
            ))}
          </div>
          <FormField label="Note (optional)">
            <Textarea
              aria-label="Partial delivery note"
              value={partialNote}
              onChange={(e) => setPartialNote(e.target.value)}
            />
          </FormField>
          {partialError ? (
            <p role="alert" className="text-xs font-medium text-rose-700">
              {partialError}
            </p>
          ) : null}
          {partialMutation.isError ? (
            <ErrorState title="Could not resolve partial delivery" error={partialMutation.error} />
          ) : null}
          <div className="flex justify-end gap-2 pt-2">
            <Button variant="outline" onClick={() => setPartialOpen(false)}>
              Cancel
            </Button>
            <Button type="submit" isLoading={partialMutation.isPending}>
              Confirm partial delivery
            </Button>
          </div>
        </form>
      </Modal>

      {/* Receive / Close Return Modal */}
      <Modal
        open={returnOpen}
        onClose={() => setReturnOpen(false)}
        title={returnMode === 'CLOSE_SHORT' ? 'Close return short' : 'Receive returned units'}
        size="md"
      >
        <form onSubmit={submitReturn} className="space-y-3">
          {returnMode === 'RECEIVE' ? (
            <div className="space-y-2 rounded-lg border border-slate-200 p-3 text-xs">
              <p className="font-semibold text-slate-800">
                Received quantities move into Phase 3 warehouse inspection
              </p>
              {(returnProgress?.lines ?? []).map((line) => (
                <div key={line.orderLineId} className="flex items-center justify-between gap-2">
                  <div>
                    <p className="font-medium text-slate-900">{line.productName}</p>
                    <p className="font-mono text-[11px] text-slate-500">
                      {line.sku} · Remaining {line.remainingQuantity}
                    </p>
                  </div>
                  <Input
                    aria-label={`Receive return ${line.sku}`}
                    type="number"
                    min="0"
                    max={line.remainingQuantity}
                    className="w-24"
                    value={returnQtys[line.orderLineId] ?? '0'}
                    onChange={(e) =>
                      setReturnQtys((prev) => ({ ...prev, [line.orderLineId]: e.target.value }))
                    }
                  />
                </div>
              ))}
            </div>
          ) : (
            <p className="rounded-lg border border-amber-200 bg-amber-50 p-3 text-xs text-amber-950">
              Closing short records missing courier units permanently without adding them to stock.
            </p>
          )}
          <FormField label="Note" required={returnMode === 'CLOSE_SHORT'}>
            <Textarea
              aria-label="Return receipt note"
              value={returnNote}
              onChange={(e) => setReturnNote(e.target.value)}
            />
          </FormField>
          {returnError ? (
            <p role="alert" className="text-xs font-medium text-rose-700">
              {returnError}
            </p>
          ) : null}
          {returnMutation.isError ? (
            <ErrorState title="Could not update return" error={returnMutation.error} />
          ) : null}
          <div className="flex justify-end gap-2 pt-2">
            <Button variant="outline" onClick={() => setReturnOpen(false)}>
              Cancel
            </Button>
            <Button
              type="submit"
              variant={returnMode === 'CLOSE_SHORT' ? 'danger' : 'primary'}
              isLoading={returnMutation.isPending}
            >
              {returnMode === 'CLOSE_SHORT' ? 'Close return short' : 'Receive into inspection'}
            </Button>
          </div>
        </form>
      </Modal>

      {/* Packing Slip Print Modal */}
      <Modal
        open={slipOpen}
        onClose={() => setSlipOpen(false)}
        title={`Packing slip — ${order.orderNumber}`}
        size="lg"
      >
        {detail ? (
          <div className="space-y-4">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <div className="flex items-center gap-2">
                <Button
                  size="sm"
                  variant={slipFormat === '80mm' ? 'primary' : 'outline'}
                  onClick={() => setSlipFormat('80mm')}
                >
                  80 mm roll
                </Button>
                <Button
                  size="sm"
                  variant={slipFormat === 'A4' ? 'primary' : 'outline'}
                  onClick={() => setSlipFormat('A4')}
                >
                  A4 sheet
                </Button>
              </div>
              <Button size="sm" onClick={() => window.print()}>
                Print packing slip
              </Button>
            </div>
            <PackingSlip
              businessName={statusQuery.data?.businessName?.trim() || 'Merqo'}
              detail={detail}
              format={slipFormat}
            />
          </div>
        ) : null}
      </Modal>
    </section>
  )
}

const WARNING_LABELS: Record<string, string> = {
  INVALID_PHONE: 'Recipient phone could not be normalized to 01XXXXXXXXX.',
  HIGH_RISK: 'Customer phone has prior delivery refusals or returns (High Risk).',
  PAYMENT_NOT_READY: 'Required advance payment has not been fully verified yet.',
  UNMATCHED_LOCATION: 'Address could not be matched cleanly — please confirm Pathao city and zone.',
}

function BookingForm({
  orderId,
  prefill,
  needsLocationIds,
  idempotencyKey,
  onBooked,
  onCheckBooking,
  onClose,
}: {
  orderId: string
  prefill: BookingPrefillView
  needsLocationIds: boolean
  idempotencyKey: string
  onBooked: () => void
  onCheckBooking: () => Promise<BookingCheckView>
  onClose: () => void
}) {
  const autoCity = prefill.cities.find((c) => c.selected)?.externalId ?? prefill.cities[0]?.externalId ?? ''
  const autoZone = prefill.zones.find((z) => z.selected)?.externalId ?? prefill.zones[0]?.externalId ?? ''
  const autoArea = prefill.areas.find((a) => a.selected)?.externalId ?? ''

  const [recipientName, setRecipientName] = useState(prefill.recipientName)
  const [recipientPhone, setRecipientPhone] = useState(prefill.recipientPhone)
  const [recipientAddress, setRecipientAddress] = useState(prefill.recipientAddress)
  const [itemSummary, setItemSummary] = useState(prefill.itemSummary)
  const [weightKg, setWeightKg] = useState(String(prefill.weightKg))
  const [note, setNote] = useState(prefill.note ?? '')

  const [cityId, setCityId] = useState(autoCity)
  const [zoneId, setZoneId] = useState(autoZone)
  const [areaId, setAreaId] = useState(autoArea)
  const [cityConfirmed, setCityConfirmed] = useState(
    Boolean(prefill.cities.find((c) => c.selected && !c.guessed)),
  )
  const [zoneConfirmed, setZoneConfirmed] = useState(
    Boolean(prefill.zones.find((z) => z.selected && !z.guessed)),
  )

  const zonesQuery = useQuery({
    queryKey: ['shipping', 'zones', prefill.courier, cityId],
    queryFn: () => fetchCourierZones(prefill.courier, cityId),
    enabled: needsLocationIds && Boolean(cityId),
  })

  const areasQuery = useQuery({
    queryKey: ['shipping', 'areas', prefill.courier, zoneId],
    queryFn: () => fetchCourierAreas(prefill.courier, zoneId),
    enabled: needsLocationIds && Boolean(zoneId),
  })

  const bookMutation = useMutation({
    mutationFn: () =>
      bookOrderShipment(orderId, {
        courier: prefill.courier,
        recipientName: recipientName.trim(),
        recipientPhone: recipientPhone.trim(),
        recipientAddress: recipientAddress.trim(),
        cityId: needsLocationIds ? cityId || null : null,
        zoneId: needsLocationIds ? zoneId || null : null,
        areaId: needsLocationIds ? areaId || null : null,
        itemSummary: itemSummary.trim(),
        weightKg: Number(weightKg) || prefill.weightKg,
        note: note.trim() || null,
        idempotencyKey,
      }),
    onSuccess: onBooked,
  })

  const checkMutation = useMutation({
    mutationFn: onCheckBooking,
  })

  const cityCand = prefill.cities.find((c) => c.externalId === cityId)
  const zoneCand = prefill.zones.find((z) => z.externalId === zoneId)
  const cityNeedsConfirmation =
    needsLocationIds && !cityConfirmed && (!cityCand || !cityCand.selected || cityCand.guessed)
  const zoneNeedsConfirmation =
    needsLocationIds && !zoneConfirmed && (!zoneCand || !zoneCand.selected || zoneCand.guessed)

  const apiError = bookMutation.error instanceof ApiError ? bookMutation.error : null
  const isOutcomeUnknown = apiError?.errorCode === 'BOOKING_OUTCOME_UNKNOWN'

  function submitBooking(e: FormEvent) {
    e.preventDefault()
    bookMutation.mutate()
  }

  return (
    <form onSubmit={submitBooking} className="space-y-3 text-sm">
      {prefill.warnings.length > 0 ? (
        <div className="space-y-1 rounded-lg border border-amber-200 bg-amber-50 p-3 text-xs text-amber-950">
          {prefill.warnings.map((w) => (
            <p key={w}>
              <strong>{w}:</strong> {WARNING_LABELS[w] ?? w}
            </p>
          ))}
        </div>
      ) : null}

      <div className="grid gap-3 sm:grid-cols-2">
        <FormField label="Recipient name" required>
          <Input
            aria-label="Recipient name"
            value={recipientName}
            onChange={(e) => setRecipientName(e.target.value)}
          />
        </FormField>
        <FormField label="Recipient phone" required>
          <Input
            aria-label="Recipient phone"
            value={recipientPhone}
            onChange={(e) => setRecipientPhone(e.target.value)}
          />
        </FormField>
      </div>

      <FormField label="Delivery address" required>
        <Textarea
          aria-label="Delivery address"
          value={recipientAddress}
          onChange={(e) => setRecipientAddress(e.target.value)}
        />
      </FormField>

      {needsLocationIds ? (
        <div className="space-y-2 rounded-lg border border-slate-200 bg-slate-50 p-3">
          <div className="flex items-center justify-between gap-2">
            <p className="text-xs font-semibold text-slate-800">Pathao delivery area</p>
            {cityNeedsConfirmation || zoneNeedsConfirmation ? (
              <Badge tone="warning">Please confirm</Badge>
            ) : null}
          </div>
          <div className="grid gap-2 sm:grid-cols-3">
            <FormField label="City" required>
              <Select
                aria-label="Pathao city"
                value={cityId}
                onChange={(e) => {
                  setCityId(e.target.value)
                  setZoneId('')
                  setAreaId('')
                  setCityConfirmed(true)
                  setZoneConfirmed(false)
                }}
              >
                <option value="">Select city...</option>
                {prefill.cities.map((c) => (
                  <option key={c.externalId} value={c.externalId}>
                    {c.name}
                    {!c.selected || c.guessed ? ' (please confirm)' : ''}
                  </option>
                ))}
              </Select>
            </FormField>
            <FormField label="Zone" required>
              <Select
                aria-label="Pathao zone"
                value={zoneId}
                onChange={(e) => {
                  setZoneId(e.target.value)
                  setAreaId('')
                  setZoneConfirmed(true)
                }}
              >
                <option value="">Select zone...</option>
                {(zonesQuery.data ?? prefill.zones).map((z) => (
                  <option key={z.externalId} value={z.externalId}>
                    {z.name}
                  </option>
                ))}
              </Select>
            </FormField>
            <FormField label="Area (optional)">
              <Select
                aria-label="Pathao area"
                value={areaId}
                onChange={(e) => setAreaId(e.target.value)}
              >
                <option value="">None / optional</option>
                {(areasQuery.data ?? prefill.areas).map((a) => (
                  <option key={a.externalId} value={a.externalId}>
                    {a.name}
                  </option>
                ))}
              </Select>
            </FormField>
          </div>
          {cityNeedsConfirmation || zoneNeedsConfirmation ? (
            <p className="text-[11px] text-amber-800">
              Please confirm the matched Pathao city and zone before booking.
            </p>
          ) : null}
        </div>
      ) : null}

      <div className="grid gap-3 sm:grid-cols-3">
        <FormField label="Item summary">
          <Input
            aria-label="Item summary"
            value={itemSummary}
            onChange={(e) => setItemSummary(e.target.value)}
          />
        </FormField>
        <FormField label="Weight (kg)" required>
          <Input
            aria-label="Parcel weight kg"
            type="number"
            step="0.1"
            min="0.1"
            max="30"
            value={weightKg}
            onChange={(e) => setWeightKg(e.target.value)}
          />
        </FormField>
        <FormField label="COD amount (server-set)" hint="Computed from order & verified payments">
          <Input
            aria-label="Server COD amount"
            value={prefill.codAmount}
            readOnly
            disabled
          />
        </FormField>
      </div>

      <FormField label="Rider note (optional)">
        <Input aria-label="Booking note" value={note} onChange={(e) => setNote(e.target.value)} />
      </FormField>

      {bookMutation.isError ? (
        <div className="space-y-2">
          <ErrorState title="Booking could not complete" error={bookMutation.error} />
          {isOutcomeUnknown ? (
            <Button
              type="button"
              size="sm"
              variant="outline"
              onClick={() => checkMutation.mutate()}
              isLoading={checkMutation.isPending}
            >
              Check with courier
            </Button>
          ) : null}
        </div>
      ) : null}

      <div className="flex flex-wrap items-center justify-between gap-2 border-t border-slate-100 pt-3">
        <span className="font-mono text-[10px] text-slate-400">
          Key: {idempotencyKey.slice(0, 12)}…
        </span>
        <div className="flex gap-2">
          <Button type="button" variant="outline" onClick={onClose}>
            Cancel
          </Button>
          <Button type="submit" isLoading={bookMutation.isPending}>
            {bookMutation.isError ? 'Retry booking' : 'Book parcel'}
          </Button>
        </div>
      </div>
    </form>
  )
}
