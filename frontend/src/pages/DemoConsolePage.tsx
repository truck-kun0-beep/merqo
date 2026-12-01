import { useState } from 'react'
import { Link } from 'react-router-dom'
import { useMutation, useQuery } from '@tanstack/react-query'
import { fetchAuthStatus } from '../api/auth'
import {
  fetchSimulatorInfo,
  simulateDemoOrder,
  type SimulateOrderResponse,
} from '../api/orders'
import {
  simulateDemoPayment,
  type OnlinePaymentMethod,
  type SimulatePaymentResponse,
} from '../api/payments'
import {
  fetchShipments,
  simulateDemoCourierStatus,
  type SimulateCourierStatusResponse,
} from '../api/shipping'
import {
  Badge,
  Button,
  ErrorState,
  FormField,
  Input,
  PageHeader,
  Select,
  Skeleton,
} from '../components/ui'

export default function DemoConsolePage() {
  const infoQuery = useQuery({
    queryKey: ['demo', 'simulator-info'],
    queryFn: fetchSimulatorInfo,
  })
  const authStatusQuery = useQuery({
    queryKey: ['auth', 'status'],
    queryFn: fetchAuthStatus,
    staleTime: 60_000,
  })
  const shipmentsQuery = useQuery({
    queryKey: ['shipments', 'demo-console'],
    queryFn: () => fetchShipments({ page: 0, size: 50 }),
  })

  const [preset, setPreset] = useState('STANDARD_COD')
  const [sku, setSku] = useState('')
  const [quantity, setQuantity] = useState('1')
  const [lastResult, setLastResult] = useState<SimulateOrderResponse | null>(null)

  const [payMethod, setPayMethod] = useState<OnlinePaymentMethod>('BKASH')
  const [payRef, setPayRef] = useState('SIMBK9901')
  const [payAmount, setPayAmount] = useState('810.00')
  const [paySender, setPaySender] = useState('01700000099')
  const [payVariant, setPayVariant] = useState<'MATCH' | 'WRONG_AMOUNT' | 'ALREADY_CLAIMED'>('MATCH')
  const [lastPaymentResult, setLastPaymentResult] = useState<SimulatePaymentResponse | null>(null)

  const [courierConsignment, setCourierConsignment] = useState('')
  const [courierRawStatus, setCourierRawStatus] = useState('In Transit')
  const [courierCollected, setCourierCollected] = useState('')
  const [courierCharge, setCourierCharge] = useState('')
  const [lastCourierResult, setLastCourierResult] =
    useState<SimulateCourierStatusResponse | null>(null)

  const simulateMutation = useMutation({
    mutationFn: (overridePreset?: string) =>
      simulateDemoOrder({
        preset: overridePreset ?? preset,
        sku: sku || undefined,
        quantity: Number(quantity) || 1,
      }),
    onSuccess: (res) => {
      setLastResult(res)
    },
  })

  const simulatePayMutation = useMutation({
    mutationFn: () =>
      simulateDemoPayment({
        method: payMethod,
        reference: payRef.trim().toUpperCase(),
        amount: payAmount.trim(),
        senderHint: paySender.trim() || undefined,
        variant: payVariant,
      }),
    onSuccess: (res) => {
      setLastPaymentResult(res)
    },
  })

  const simulateCourierMutation = useMutation({
    mutationFn: (advanceNext: boolean) =>
      simulateDemoCourierStatus({
        consignmentId: courierConsignment.trim(),
        rawStatus: advanceNext ? undefined : courierRawStatus,
        collectedAmount: courierCollected.trim() ? courierCollected.trim() : null,
        deliveryCharge: courierCharge.trim() ? courierCharge.trim() : null,
        advanceNext,
      }),
    onSuccess: (res) => {
      setLastCourierResult(res)
    },
  })

  if (infoQuery.isPending) {
    return <Skeleton className="h-64 w-full rounded-xl" />
  }

  if (infoQuery.error || !infoQuery.data) {
    return (
      <ErrorState
        title="Demo simulator unavailable"
        error={infoQuery.error}
        onRetry={() => infoQuery.refetch()}
      />
    )
  }

  const info = infoQuery.data

  return (
    <div className="space-y-6">
      <PageHeader
        title="Demo Console"
        description={`Owner-only signed webhook & mock payment simulator (WEBSITE_MODE=${info.websiteMode}, PAYMENT_MODE=${info.paymentMode ?? 'manual'}).`}
      />

      <section className="rounded-xl border border-slate-200 bg-white p-5 shadow-xs space-y-2 text-xs">
        <h2 className="text-sm font-semibold text-slate-900">Demo integration credentials</h2>
        <p className="font-mono">
          <code>X-Merqo-Key</code>: <strong>{info.demoClient.keyId}</strong>
        </p>
        <p className="font-mono break-all">
          HMAC Secret: <strong>{info.demoClient.secret}</strong>
        </p>
        <pre className="mt-2 overflow-x-auto rounded-lg bg-slate-900 p-3 text-[11px] text-slate-100">
{`node tools/website-simulator/send-order.mjs --sku ${info.sampleSkus[0]?.sku ?? 'TE-100-BLK'} --qty 1 --price ${info.sampleSkus[0]?.onlinePrice ?? '750.00'}`}
        </pre>
      </section>

      <section className="rounded-xl border border-slate-200 bg-white p-5 shadow-xs space-y-4">
        <h2 className="text-sm font-semibold text-slate-900">Fire simulated order webhook</h2>
        <div className="grid gap-3 sm:grid-cols-3">
          <FormField label="Preset">
            <Select
              aria-label="Simulator preset"
              value={preset}
              onChange={(e) => setPreset(e.target.value)}
            >
              {info.presets.map((p) => (
                <option key={p} value={p}>
                  {p.replaceAll('_', ' ')}
                </option>
              ))}
            </Select>
          </FormField>
          <FormField label="SKU (optional override)">
            <Select aria-label="Simulator SKU" value={sku} onChange={(e) => setSku(e.target.value)}>
              <option value="">Default preset SKU</option>
              {info.sampleSkus.map((s) => (
                <option key={s.variantId} value={s.sku}>
                  {s.sku} · {s.productName} (৳ {s.onlinePrice})
                </option>
              ))}
            </Select>
          </FormField>
          <FormField label="Quantity">
            <Input
              aria-label="Simulator quantity"
              type="number"
              min="1"
              value={quantity}
              onChange={(e) => setQuantity(e.target.value)}
            />
          </FormField>
        </div>

        <div className="flex flex-wrap gap-2">
          <Button
            onClick={() => simulateMutation.mutate(undefined)}
            isLoading={simulateMutation.isPending}
          >
            Send signed webhook
          </Button>
          {info.presets.map((p) => (
            <Button
              key={p}
              size="sm"
              variant="outline"
              disabled={simulateMutation.isPending}
              onClick={() => {
                setPreset(p)
                simulateMutation.mutate(p)
              }}
            >
              {p}
            </Button>
          ))}
        </div>

        {simulateMutation.isError ? (
          <ErrorState title="Simulation failed" error={simulateMutation.error} />
        ) : null}
      </section>

      {lastResult ? (
        <section className="rounded-xl border border-slate-200 bg-white p-5 shadow-xs space-y-3 text-xs">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <div className="flex items-center gap-2">
              <Badge tone={lastResult.accepted ? 'success' : 'danger'}>
                HTTP {lastResult.httpStatus}
              </Badge>
              <span className="font-mono font-semibold">{lastResult.externalOrderId}</span>
              {lastResult.order ? (
                <Link
                  to={`/orders/${lastResult.order.orderId}`}
                  className="font-semibold text-merqo-700 hover:underline"
                >
                  Open {lastResult.order.orderNumber} &rarr;
                </Link>
              ) : null}
            </div>
            {lastResult.errorCode ? (
              <span className="font-mono text-rose-700">
                {lastResult.errorCode}: {lastResult.errorMessage}
              </span>
            ) : null}
          </div>
          <pre className="overflow-x-auto rounded-lg bg-slate-50 p-3 text-[11px] text-slate-800">
            {JSON.stringify(lastResult, null, 2)}
          </pre>
        </section>
      ) : null}

      <section className="rounded-xl border border-slate-200 bg-white p-5 shadow-xs space-y-4">
        <div>
          <h2 className="text-sm font-semibold text-slate-900">Simulate provider payment</h2>
          <p className="text-xs text-slate-500">
            Seeds a mock bKash / Nagad / Card / Bank transaction record that{' '}
            <code>PAYMENT_MODE=mock</code> can verify via Check with provider.
          </p>
        </div>
        <div className="grid gap-3 sm:grid-cols-5">
          <FormField label="Method">
            <Select
              aria-label="Simulated payment method"
              value={payMethod}
              onChange={(e) => setPayMethod(e.target.value as OnlinePaymentMethod)}
            >
              <option value="BKASH">BKASH</option>
              <option value="NAGAD">NAGAD</option>
              <option value="CARD">CARD</option>
              <option value="BANK">BANK</option>
            </Select>
          </FormField>
          <FormField label="Reference / TrxID">
            <Input
              aria-label="Simulated payment reference"
              value={payRef}
              onChange={(e) => setPayRef(e.target.value)}
            />
          </FormField>
          <FormField label="Amount (BDT)">
            <Input
              aria-label="Simulated payment amount"
              type="number"
              step="0.01"
              value={payAmount}
              onChange={(e) => setPayAmount(e.target.value)}
            />
          </FormField>
          <FormField label="Sender hint">
            <Input
              aria-label="Simulated sender hint"
              value={paySender}
              onChange={(e) => setPaySender(e.target.value)}
            />
          </FormField>
          <FormField label="Variant">
            <Select
              aria-label="Simulated payment variant"
              value={payVariant}
              onChange={(e) =>
                setPayVariant(e.target.value as 'MATCH' | 'WRONG_AMOUNT' | 'ALREADY_CLAIMED')
              }
            >
              <option value="MATCH">MATCH</option>
              <option value="WRONG_AMOUNT">WRONG_AMOUNT</option>
              <option value="ALREADY_CLAIMED">ALREADY_CLAIMED</option>
            </Select>
          </FormField>
        </div>

        <Button
          onClick={() => simulatePayMutation.mutate()}
          isLoading={simulatePayMutation.isPending}
        >
          Simulate provider payment
        </Button>

        {simulatePayMutation.isError ? (
          <ErrorState title="Payment simulation failed" error={simulatePayMutation.error} />
        ) : null}

        {lastPaymentResult ? (
          <div className="rounded-lg bg-slate-50 p-3 text-xs space-y-1">
            <p className="font-semibold text-slate-900">
              Seeded {lastPaymentResult.method} · {lastPaymentResult.reference} (৳{' '}
              {lastPaymentResult.amount}, {lastPaymentResult.variant})
            </p>
            <p className="text-slate-600">
              Already claimed in Merqo: {lastPaymentResult.alreadyClaimed ? 'Yes' : 'No'}
            </p>
          </div>
        ) : null}
      </section>

      <section className="rounded-xl border border-slate-200 bg-white p-5 shadow-xs space-y-4">
        <div>
          <h2 className="text-sm font-semibold text-slate-900">
            Simulate courier parcel status ({authStatusQuery.data?.courierMode ?? 'mock'})
          </h2>
          <p className="text-xs text-slate-500">
            Updates mock courier state for Pathao or Steadfast parcels. Click Refresh on the parcel
            or order afterwards so Merqo picks up the transition through its single tracking pipeline.
          </p>
        </div>

        <div className="grid gap-3 sm:grid-cols-4">
          <FormField label="Select existing parcel">
            <Select
              aria-label="Simulated courier parcel"
              value={courierConsignment}
              onChange={(e) => setCourierConsignment(e.target.value)}
            >
              <option value="">Choose parcel or enter ID...</option>
              {(shipmentsQuery.data?.items ?? []).map((s) => (
                <option key={s.shipmentId} value={s.consignmentId}>
                  {s.consignmentId} · {s.courier} · {s.orderNumber} ({s.status})
                </option>
              ))}
            </Select>
          </FormField>
          <FormField label="Consignment ID" required>
            <Input
              aria-label="Courier consignment ID"
              value={courierConsignment}
              onChange={(e) => setCourierConsignment(e.target.value)}
              placeholder="MOCK-... or MOCK-SF-..."
            />
          </FormField>
          <FormField label="Target courier status">
            <Select
              aria-label="Simulated courier status"
              value={courierRawStatus}
              onChange={(e) => setCourierRawStatus(e.target.value)}
            >
              <option value="Assigned">Assigned (Pickup pending)</option>
              <option value="Picked">Picked (Picked up)</option>
              <option value="In Transit">In Transit</option>
              <option value="Out for Delivery">Out for Delivery</option>
              <option value="On Hold">On Hold</option>
              <option value="Delivered">Delivered</option>
              <option value="Partial Delivered">Partial Delivered</option>
              <option value="Delivery Failed">Delivery Failed</option>
              <option value="Returning">Returning</option>
              <option value="Returned">Returned</option>
              <option value="Cancelled">Cancelled</option>
            </Select>
          </FormField>
          <FormField label="Collected COD (optional)">
            <Input
              aria-label="Simulated courier collected amount"
              type="number"
              step="0.01"
              value={courierCollected}
              onChange={(e) => setCourierCollected(e.target.value)}
              placeholder="e.g. 610.00"
            />
          </FormField>
        </div>

        <div className="grid gap-3 sm:grid-cols-4">
          <FormField label="Delivery charge (optional)">
            <Input
              aria-label="Simulated courier delivery charge"
              type="number"
              step="0.01"
              value={courierCharge}
              onChange={(e) => setCourierCharge(e.target.value)}
              placeholder="70.00"
            />
          </FormField>
        </div>

        <div className="flex flex-wrap gap-2">
          <Button
            onClick={() => simulateCourierMutation.mutate(false)}
            disabled={!courierConsignment.trim()}
            isLoading={simulateCourierMutation.isPending}
          >
            Simulate status
          </Button>
          <Button
            variant="outline"
            onClick={() => simulateCourierMutation.mutate(true)}
            disabled={!courierConsignment.trim()}
            isLoading={simulateCourierMutation.isPending}
          >
            Advance next step
          </Button>
        </div>

        {simulateCourierMutation.isError ? (
          <ErrorState title="Courier simulation failed" error={simulateCourierMutation.error} />
        ) : null}

        {lastCourierResult ? (
          <div className="rounded-lg bg-slate-50 p-3 text-xs space-y-1">
            <p className="font-semibold text-slate-900">
              {lastCourierResult.consignmentId} ({lastCourierResult.courier}) &rarr;{' '}
              {lastCourierResult.rawStatus} ({lastCourierResult.mappedStatus})
            </p>
            <p className="text-slate-600">
              Open{' '}
              <Link to="/shipping?tab=in_transit" className="font-semibold text-merqo-700 hover:underline">
                Shipping &rarr; In transit
              </Link>{' '}
              and click Refresh to pull this status.
            </p>
          </div>
        ) : null}
      </section>
    </div>
  )
}
