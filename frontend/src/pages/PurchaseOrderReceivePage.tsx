import { useState, type FormEvent } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Link, useParams } from 'react-router-dom'
import { fetchSettings } from '../api/business'
import {
  fetchPurchaseOrder,
  receivePurchaseOrder,
  type GoodsReceiptDto,
  type PurchaseOrderDto,
} from '../api/procurement'
import { formatDateTime, formatMoney, formatQuantity } from '../lib/format'
import { exceedsPriceVarianceThreshold, maxReceivableForLine } from '../lib/poMath'
import { containsCardNumberLikeText } from '../lib/validation'
import { useSession } from '../session/sessionContext'
import { ScanInput } from '../components/ScanInput'
import {
  Badge,
  Button,
  ErrorState,
  FormField,
  Input,
  PageHeader,
  Skeleton,
  StatusPill,
  useToast,
} from '../components/ui'

interface LineReceiveState {
  quantity: number
  unitCost: string
  note: string
}

/**
 * Goods receiving screen for a single purchase order (`/purchase-orders/:id/receive`).
 * Supports barcode scan-to-line increment, over-receipt tolerance checks, PO_APPROVE-gated
 * cost overrides with variance-note prompts, and retry-safe idempotency keys.
 */
export default function PurchaseOrderReceivePage() {
  const { id } = useParams<{ id: string }>()
  const { user, can } = useSession()

  const poQuery = useQuery({
    queryKey: ['procurement', 'purchase-order', id],
    queryFn: () => fetchPurchaseOrder(id!),
    enabled: Boolean(id),
  })

  const canViewSettings = can('SETTINGS_VIEW')
  const settingsQuery = useQuery({
    queryKey: ['settings'],
    queryFn: fetchSettings,
    enabled: Boolean(user && canViewSettings),
  })

  if (poQuery.isPending) {
    return (
      <div role="status" aria-label="Loading purchase order for receiving" className="space-y-4">
        <Skeleton className="h-16 w-full rounded-xl" />
        <Skeleton className="h-64 w-full rounded-xl" />
      </div>
    )
  }

  if (poQuery.error) {
    return (
      <ErrorState
        title="Could not load purchase order"
        error={poQuery.error}
        onRetry={() => poQuery.refetch()}
      />
    )
  }

  const po = poQuery.data
  if (!po) return null

  const settingsFlat = settingsQuery.data?.groups
    ? Object.values(settingsQuery.data.groups).flat()
    : []
  const toleranceSetting = settingsFlat.find(
    (s) => s.key === 'procurement.over_receipt_tolerance_percent',
  )?.value
  const varianceSetting = settingsFlat.find(
    (s) => s.key === 'procurement.price_variance_percent',
  )?.value

  const tolerancePercent = toleranceSetting ? Number(toleranceSetting) : 10
  const variancePercent = varianceSetting ? Number(varianceSetting) : 5

  return (
    <ReceiveForm
      key={po.id}
      po={po}
      tolerancePercent={Number.isNaN(tolerancePercent) ? 10 : tolerancePercent}
      variancePercent={Number.isNaN(variancePercent) ? 5 : variancePercent}
    />
  )
}

function ReceiveForm({
  po,
  tolerancePercent,
  variancePercent,
}: {
  po: PurchaseOrderDto
  tolerancePercent: number
  variancePercent: number
}) {
  const { user, can } = useSession()
  const queryClient = useQueryClient()
  const { toast } = useToast()

  const canOverrideCost = user?.accountType === 'OWNER' || can('PO_APPROVE')

  const [lineStates, setLineStates] = useState<Record<string, LineReceiveState>>(() => {
    const initial: Record<string, LineReceiveState> = {}
    for (const line of po.lines ?? []) {
      initial[line.id] = {
        quantity: 0,
        unitCost: line.unitCost !== undefined ? String(line.unitCost) : '',
        note: '',
      }
    }
    return initial
  })
  const [highlightedLineId, setHighlightedLineId] = useState<string | null>(null)
  const [challanNumber, setChallanNumber] = useState('')
  const [note, setNote] = useState('')
  const [idempotencyKey, setIdempotencyKey] = useState(() => crypto.randomUUID())
  const [validationError, setValidationError] = useState<string | null>(null)
  const [confirmation, setConfirmation] = useState<GoodsReceiptDto | null>(null)

  const lines = po.lines ?? []
  const showMoney = lines.some((l) => l.unitCost !== undefined)

  const receiveMutation = useMutation({
    mutationFn: () => {
      const payloadLines = lines
        .map((line) => {
          const st = lineStates[line.id] ?? { quantity: 0, unitCost: '', note: '' }
          if (st.quantity <= 0) return null
          return {
            poLineId: line.id,
            quantity: st.quantity,
            ...(canOverrideCost && st.unitCost.trim() !== ''
              ? { unitCost: Number(st.unitCost.trim()) }
              : {}),
            note: st.note.trim() || null,
          }
        })
        .filter((x): x is NonNullable<typeof x> => x !== null)

      return receivePurchaseOrder(
        po.id,
        {
          challanNumber: challanNumber.trim() || null,
          note: note.trim() || null,
          lines: payloadLines,
        },
        idempotencyKey,
      )
    },
    onSuccess: (receipt) => {
      setConfirmation(receipt)
      setIdempotencyKey(crypto.randomUUID())
      queryClient.invalidateQueries({ queryKey: ['procurement', 'purchase-order', po.id] })
      queryClient.invalidateQueries({ queryKey: ['procurement', 'purchase-orders'] })
      toast({ title: `Goods receipt ${receipt.receiptNumber} recorded`, tone: 'success' })
    },
  })

  function updateLine(lineId: string, patch: Partial<LineReceiveState>) {
    setLineStates((prev) => ({
      ...prev,
      [lineId]: { ...(prev[lineId] ?? { quantity: 0, unitCost: '', note: '' }), ...patch },
    }))
    setIdempotencyKey(crypto.randomUUID())
  }

  function handleFillRemaining() {
    setValidationError(null)
    setLineStates((prev) => {
      const next = { ...prev }
      for (const line of lines) {
        const cur = next[line.id] ?? { quantity: 0, unitCost: '', note: '' }
        next[line.id] = { ...cur, quantity: line.quantityOutstanding }
      }
      return next
    })
    setIdempotencyKey(crypto.randomUUID())
  }

  async function handleBarcodeScan(code: string) {
    const normalized = code.trim().toLowerCase()
    const match = lines.find(
      (l) =>
        (l.barcode && l.barcode.toLowerCase() === normalized) ||
        l.sku.toLowerCase() === normalized,
    )
    if (!match) {
      throw new Error(`No PO line matches barcode or SKU "${code}".`)
    }
    const maxAllowed = maxReceivableForLine(
      match.quantityOrdered,
      match.quantityReceived,
      tolerancePercent,
    )
    const currentQty = lineStates[match.id]?.quantity ?? 0
    if (currentQty + 1 > maxAllowed) {
      throw new Error(
        `Cannot receive more than ${maxAllowed} for ${match.sku} (exceeds ${tolerancePercent}% over-receipt tolerance).`,
      )
    }
    setHighlightedLineId(match.id)
    setValidationError(null)
    updateLine(match.id, { quantity: currentQty + 1 })
    return match
  }

  function handleSubmit(event: FormEvent) {
    event.preventDefault()
    if (containsCardNumberLikeText(challanNumber) || containsCardNumberLikeText(note)) {
      setValidationError('Do not enter a full card number in challan or note.')
      return
    }
    const activeLines = lines.filter((l) => (lineStates[l.id]?.quantity ?? 0) > 0)
    if (activeLines.length === 0) {
      setValidationError('Enter a positive received quantity on at least one line.')
      return
    }

    for (const line of activeLines) {
      const st = lineStates[line.id]!
      const maxAllowed = maxReceivableForLine(
        line.quantityOrdered,
        line.quantityReceived,
        tolerancePercent,
      )
      if (st.quantity > maxAllowed) {
        setValidationError(
          `Quantity for ${line.sku} (${st.quantity}) exceeds maximum allowed (${maxAllowed}, including ${tolerancePercent}% tolerance).`,
        )
        return
      }
      if (st.quantity > line.quantityOutstanding && !st.note.trim()) {
        setValidationError(
          `Over-receipt for ${line.sku} (${st.quantity} > ${line.quantityOutstanding} outstanding) requires an explanatory line note.`,
        )
        return
      }
      if (
        canOverrideCost &&
        exceedsPriceVarianceThreshold(line.unitCost, st.unitCost, variancePercent) &&
        !st.note.trim()
      ) {
        setValidationError(
          `Price variance on ${line.sku} exceeds ${variancePercent}%. Add an explanatory line note.`,
        )
        return
      }
      if (st.note && containsCardNumberLikeText(st.note)) {
        setValidationError('Do not enter a full card number in line notes.')
        return
      }
    }

    setValidationError(null)
    receiveMutation.mutate()
  }

  if (confirmation) {
    return (
      <div className="space-y-6">
        <PageHeader
          breadcrumbs={[
            { label: 'Purchase orders', to: '/purchase-orders' },
            { label: po.poNumber, to: `/purchase-orders/${po.id}` },
            { label: 'Receipt recorded' },
          ]}
          title={`Receipt ${confirmation.receiptNumber} recorded`}
        />
        <div className="space-y-3 rounded-xl border border-emerald-200 bg-emerald-50 p-5">
          <div className="flex flex-wrap items-center gap-2">
            <StatusPill status={confirmation.poStatus ?? 'RECEIVED'} />
            <span className="text-sm font-semibold text-emerald-900">
              {formatQuantity(confirmation.totalQuantity)} units received at{' '}
              {confirmation.locationName ?? confirmation.locationCode}
            </span>
          </div>
          <p className="text-xs text-emerald-800">
            Recorded at {formatDateTime(confirmation.receivedAt)}
            {confirmation.challanNumber ? ` · Challan: ${confirmation.challanNumber}` : ''}
            {confirmation.totalValue !== undefined
              ? ` · Total value: ${formatMoney(confirmation.totalValue)}`
              : ''}
          </p>
          <div className="pt-2">
            <Link
              to={`/purchase-orders/${po.id}`}
              className="inline-flex h-9 items-center rounded-md bg-emerald-700 px-4 text-sm font-medium text-white hover:bg-emerald-800"
            >
              Back to {po.poNumber}
            </Link>
          </div>
        </div>
      </div>
    )
  }

  return (
    <div className="space-y-6">
      <PageHeader
        breadcrumbs={[
          { label: 'Purchase orders', to: '/purchase-orders' },
          { label: po.poNumber, to: `/purchase-orders/${po.id}` },
          { label: 'Receive goods' },
        ]}
        title={`Receive · ${po.poNumber}`}
        description={`${po.supplierName ?? 'Supplier'} → ${po.destinationLocationName ?? po.destinationLocationCode}`}
        actions={
          <Button type="button" variant="outline" size="sm" onClick={handleFillRemaining}>
            Fill all outstanding
          </Button>
        }
      />

      <div className="rounded-xl border border-slate-200 bg-white p-4 shadow-xs">
        <ScanInput
          label="Scan barcode or SKU to add 1 to its line"
          placeholder="Scan barcode and press Enter..."
          onScan={handleBarcodeScan}
          restoreFocusWhen={false}
        />
      </div>

      <form onSubmit={handleSubmit} className="space-y-6">
        <div className="grid gap-4 rounded-xl border border-slate-200 bg-white p-4 shadow-xs sm:grid-cols-2">
          <FormField label="Supplier challan / invoice #">
            <Input
              value={challanNumber}
              placeholder="Optional challan number"
              onChange={(e) => {
                setChallanNumber(e.target.value)
                setIdempotencyKey(crypto.randomUUID())
              }}
            />
          </FormField>
          <FormField label="Receipt note">
            <Input
              value={note}
              placeholder="Optional delivery note"
              onChange={(e) => {
                setNote(e.target.value)
                setIdempotencyKey(crypto.randomUUID())
              }}
            />
          </FormField>
        </div>

        <div className="overflow-x-auto rounded-xl border border-slate-200 bg-white shadow-xs">
          <table className="min-w-full divide-y divide-slate-200 text-sm">
            <thead className="bg-slate-50 text-xs font-semibold text-slate-500 uppercase">
              <tr>
                <th className="px-4 py-3 text-left">Item</th>
                <th className="px-4 py-3 text-right">Ordered / Recv</th>
                <th className="px-4 py-3 text-right">Outstanding</th>
                <th className="px-4 py-3 text-right">Receive qty</th>
                {canOverrideCost && showMoney ? (
                  <th className="px-4 py-3 text-right">Unit cost</th>
                ) : null}
                <th className="px-4 py-3 text-left">Line note</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-100">
              {lines.map((line) => {
                const st = lineStates[line.id] ?? { quantity: 0, unitCost: '', note: '' }
                const maxAllowed = maxReceivableForLine(
                  line.quantityOrdered,
                  line.quantityReceived,
                  tolerancePercent,
                )
                const isOverOutstanding = st.quantity > line.quantityOutstanding
                const isOverMax = st.quantity > maxAllowed
                const isVariancePrompt =
                  canOverrideCost &&
                  st.quantity > 0 &&
                  exceedsPriceVarianceThreshold(line.unitCost, st.unitCost, variancePercent)
                const isHighlighted = highlightedLineId === line.id

                return (
                  <tr
                    key={line.id}
                    className={isHighlighted ? 'bg-merqo-50/70' : undefined}
                  >
                    <td className="px-4 py-3">
                      <div className="flex flex-wrap items-center gap-1.5">
                        <span className="font-mono text-xs font-semibold text-slate-900">
                          {line.sku}
                        </span>
                        {isHighlighted ? <Badge tone="info">Scanned</Badge> : null}
                      </div>
                      <span className="block text-xs text-slate-600">{line.productName}</span>
                      {line.barcode ? (
                        <span className="block font-mono text-[11px] text-slate-400">
                          {line.barcode}
                        </span>
                      ) : null}
                    </td>
                    <td className="px-4 py-3 text-right text-xs text-slate-600 tabular-nums">
                      {formatQuantity(line.quantityOrdered)} / {formatQuantity(line.quantityReceived)}
                    </td>
                    <td className="px-4 py-3 text-right font-semibold text-slate-900 tabular-nums">
                      {formatQuantity(line.quantityOutstanding)}
                      <span className="block text-[11px] font-normal text-slate-400">
                        Max {formatQuantity(maxAllowed)}
                      </span>
                    </td>
                    <td className="px-4 py-3 text-right">
                      <Input
                        aria-label={`Receive qty ${line.sku}`}
                        type="number"
                        min="0"
                        step="1"
                        invalid={isOverMax}
                        value={st.quantity}
                        onChange={(e) => {
                          const qty = Math.max(0, Number.parseInt(e.target.value, 10) || 0)
                          updateLine(line.id, { quantity: qty })
                        }}
                        className="ml-auto w-24 text-right tabular-nums"
                      />
                      {isOverMax ? (
                        <span className="mt-1 block text-[11px] text-rose-700">
                          Exceeds max {maxAllowed}
                        </span>
                      ) : isOverOutstanding ? (
                        <span className="mt-1 block text-[11px] text-amber-700">
                          Over-receipt note needed
                        </span>
                      ) : null}
                    </td>
                    {canOverrideCost && showMoney ? (
                      <td className="px-4 py-3 text-right">
                        <Input
                          aria-label={`Unit cost ${line.sku}`}
                          type="number"
                          step="0.01"
                          min="0"
                          value={st.unitCost}
                          onChange={(e) => updateLine(line.id, { unitCost: e.target.value })}
                          className="ml-auto w-28 text-right tabular-nums"
                        />
                        {isVariancePrompt ? (
                          <span className="mt-1 block text-[11px] text-amber-700">
                            Variance &gt; {variancePercent}% — note required
                          </span>
                        ) : null}
                      </td>
                    ) : null}
                    <td className="px-4 py-3">
                      <Input
                        aria-label={`Line note ${line.sku}`}
                        value={st.note}
                        placeholder={
                          isVariancePrompt || isOverOutstanding
                            ? 'Required note...'
                            : 'Optional note'
                        }
                        invalid={(isVariancePrompt || isOverOutstanding) && !st.note.trim()}
                        onChange={(e) => updateLine(line.id, { note: e.target.value })}
                      />
                    </td>
                  </tr>
                )
              })}
            </tbody>
          </table>
        </div>

        {validationError ? <ErrorState title="Check receiving quantities" message={validationError} /> : null}
        {receiveMutation.isError ? (
          <ErrorState
            title="Could not record receipt"
            error={receiveMutation.error}
            onRetry={() => receiveMutation.mutate()}
          />
        ) : null}

        <div className="flex justify-end gap-2">
          <Link
            to={`/purchase-orders/${po.id}`}
            className="inline-flex h-9 items-center rounded-md border border-slate-300 bg-white px-4 text-sm font-medium text-slate-700 hover:bg-slate-50"
          >
            Cancel
          </Link>
          <Button type="submit" isLoading={receiveMutation.isPending} loadingText="Receiving...">
            Record receipt
          </Button>
        </div>
      </form>
    </div>
  )
}
