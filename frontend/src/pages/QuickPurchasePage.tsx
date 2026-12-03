import { useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useNavigate } from 'react-router-dom'
import { fetchLocations } from '../api/business'
import { fetchVariants, lookupBarcode } from '../api/catalog'
import type { LookupResult } from '../api/models'
import { fetchSuppliers, quickPurchase } from '../api/procurement'
import { formatMoney } from '../lib/format'
import { computePoLineTotalMinor, computePoOrderTotalMinor, formatMinorAsDecimal } from '../lib/poMath'
import { filterLocationsByPermission } from '../lib/scopes'
import { containsCardNumberLikeText } from '../lib/validation'
import { useSession } from '../session/sessionContext'
import { ScanInput } from '../components/ScanInput'
import {
  Button,
  ErrorState,
  FormField,
  Input,
  PageHeader,
  Select,
  useToast,
} from '../components/ui'

interface QuickLine {
  variantId: string
  sku: string
  label: string
  quantity: number
  unitCost: string
}

/**
 * Quick purchase form (`/purchase-orders/quick`): creates, approves, and receives a PO
 * atomically in a single transaction with retry-safe idempotency key.
 */
export default function QuickPurchasePage() {
  const { user } = useSession()
  const navigate = useNavigate()
  const queryClient = useQueryClient()
  const { toast } = useToast()

  const [supplierId, setSupplierId] = useState('')
  const [destinationLocationId, setDestinationLocationId] = useState('')
  const [expectedDate, setExpectedDate] = useState('')
  const [challanNumber, setChallanNumber] = useState('')
  const [note, setNote] = useState('')
  const [lines, setLines] = useState<QuickLine[]>([])
  const [variantSearch, setVariantSearch] = useState('')
  const [pickVariantId, setPickVariantId] = useState('')
  const [idempotencyKey, setIdempotencyKey] = useState(() => crypto.randomUUID())
  const [validationError, setValidationError] = useState<string | null>(null)

  const suppliersQuery = useQuery({
    queryKey: ['procurement', 'suppliers', 'active'],
    queryFn: () => fetchSuppliers({ active: true }),
  })

  const locationsQuery = useQuery({
    queryKey: ['locations'],
    queryFn: fetchLocations,
  })

  const variantsQuery = useQuery({
    queryKey: ['catalog', 'variants-qp', variantSearch],
    queryFn: () =>
      fetchVariants({ q: variantSearch.trim() || undefined, activeOnly: true, size: 25 }),
  })

  const receiveLocations = filterLocationsByPermission(
    user,
    'PO_RECEIVE',
    (locationsQuery.data ?? []).filter((l) => l.isActive),
  )

  const mutation = useMutation({
    mutationFn: () =>
      quickPurchase(
        {
          supplierId,
          destinationLocationId,
          expectedDate: expectedDate || null,
          challanNumber: challanNumber.trim() || null,
          note: note.trim() || null,
          lines: lines.map((l) => ({
            variantId: l.variantId,
            quantity: l.quantity,
            unitCost: Number(l.unitCost.trim()),
          })),
        },
        idempotencyKey,
      ),
    onSuccess: (res) => {
      setIdempotencyKey(crypto.randomUUID())
      queryClient.invalidateQueries({ queryKey: ['procurement', 'purchase-orders'] })
      toast({
        title: `Quick purchase ${res.purchaseOrder.poNumber} & ${res.goodsReceipt.receiptNumber} recorded`,
        tone: 'success',
      })
      navigate(`/purchase-orders/${res.purchaseOrder.id}`)
    },
  })

  function addOrIncrementVariant(
    variantId: string,
    sku: string,
    label: string,
    cost?: string | number | null,
  ) {
    setValidationError(null)
    setIdempotencyKey(crypto.randomUUID())
    setLines((prev) => {
      const idx = prev.findIndex((l) => l.variantId === variantId)
      if (idx >= 0) {
        const next = [...prev]
        next[idx] = { ...next[idx], quantity: next[idx].quantity + 1 }
        return next
      }
      return [
        ...prev,
        {
          variantId,
          sku,
          label,
          quantity: 1,
          unitCost: cost !== undefined && cost !== null ? String(cost) : '0',
        },
      ]
    })
  }

  function handleAddVariant() {
    if (!pickVariantId) return
    const variant = variantsQuery.data?.items.find((v) => v.id === pickVariantId)
    if (!variant) return
    addOrIncrementVariant(
      variant.id,
      variant.sku,
      [variant.color, variant.size].filter(Boolean).join(' · '),
      variant.costPrice,
    )
    setPickVariantId('')
  }

  function submitQuickPurchase() {
    if (!supplierId) {
      setValidationError('Select an active supplier.')
      return
    }
    if (!destinationLocationId) {
      setValidationError('Select a destination location.')
      return
    }
    if (lines.length === 0) {
      setValidationError('Add at least one line.')
      return
    }
    if (containsCardNumberLikeText(challanNumber) || containsCardNumberLikeText(note)) {
      setValidationError('Do not enter a full card number in challan or note.')
      return
    }
    for (const line of lines) {
      if (!Number.isInteger(line.quantity) || line.quantity <= 0) {
        setValidationError(`Quantity for ${line.sku} must be a positive whole number.`)
        return
      }
      const c = Number(line.unitCost)
      if (line.unitCost.trim() === '' || Number.isNaN(c) || c < 0) {
        setValidationError(`Unit cost for ${line.sku} must be 0 or greater.`)
        return
      }
    }
    setValidationError(null)
    mutation.mutate()
  }

  const totalMinor = computePoOrderTotalMinor(lines)

  return (
    <div className="space-y-6">
      <PageHeader
        breadcrumbs={[
          { label: 'Purchase orders', to: '/purchase-orders' },
          { label: 'Quick purchase' },
        ]}
        title="Quick purchase"
        description="Record a direct cash or credit purchase: creates, approves, and receives stock and ledger entry in one step."
      />

      <div className="space-y-6">
        <div className="grid gap-4 rounded-xl border border-slate-200 bg-white p-5 shadow-xs sm:grid-cols-2 lg:grid-cols-5">
          <FormField label="Supplier" required>
            <Select
              aria-label="Supplier"
              value={supplierId}
              onChange={(e) => {
                setSupplierId(e.target.value)
                setIdempotencyKey(crypto.randomUUID())
              }}
            >
              <option value="">Select supplier...</option>
              {(suppliersQuery.data ?? []).map((s) => (
                <option key={s.id} value={s.id}>
                  {s.name}
                </option>
              ))}
            </Select>
          </FormField>

          <FormField label="Destination" required>
            <Select
              aria-label="Destination"
              value={destinationLocationId}
              onChange={(e) => {
                setDestinationLocationId(e.target.value)
                setIdempotencyKey(crypto.randomUUID())
              }}
            >
              <option value="">Select location...</option>
              {receiveLocations.map((loc) => (
                <option key={loc.id} value={loc.id}>
                  {loc.name} ({loc.code})
                </option>
              ))}
            </Select>
          </FormField>

          <FormField label="Expected date">
            <Input
              type="date"
              value={expectedDate}
              onChange={(e) => {
                setExpectedDate(e.target.value)
                setIdempotencyKey(crypto.randomUUID())
              }}
            />
          </FormField>

          <FormField label="Challan #">
            <Input
              value={challanNumber}
              placeholder="Optional invoice/challan"
              onChange={(e) => {
                setChallanNumber(e.target.value)
                setIdempotencyKey(crypto.randomUUID())
              }}
            />
          </FormField>

          <FormField label="Note">
            <Input
              value={note}
              placeholder="Optional note"
              onChange={(e) => {
                setNote(e.target.value)
                setIdempotencyKey(crypto.randomUUID())
              }}
            />
          </FormField>
        </div>

        <div className="grid gap-4 rounded-xl border border-slate-200 bg-white p-5 shadow-xs lg:grid-cols-2">
          <ScanInput<LookupResult>
            label="Scan barcode to add line"
            placeholder="Scan barcode and press Enter..."
            onScan={(code) => lookupBarcode(code)}
            onSuccess={(hit) =>
              addOrIncrementVariant(
                hit.variant.id,
                hit.variant.sku,
                [hit.variant.productName, hit.variant.color, hit.variant.size]
                  .filter(Boolean)
                  .join(' · '),
                hit.cost,
              )
            }
            restoreFocusWhen={false}
          />
          <FormField label="Or search variant">
            <div className="flex flex-wrap gap-2">
              <Input
                value={variantSearch}
                placeholder="Filter by SKU..."
                onChange={(e) => setVariantSearch(e.target.value)}
                className="min-w-[140px] flex-1"
              />
              <Select
                aria-label="Pick variant"
                value={pickVariantId}
                onChange={(e) => setPickVariantId(e.target.value)}
                className="min-w-[180px] flex-1"
              >
                <option value="">Select variant...</option>
                {(variantsQuery.data?.items ?? []).map((v) => (
                  <option key={v.id} value={v.id}>
                    {v.sku}
                    {v.color || v.size ? ` (${[v.color, v.size].filter(Boolean).join(' / ')})` : ''}
                  </option>
                ))}
              </Select>
              <Button type="button" variant="outline" onClick={handleAddVariant}>
                Add line
              </Button>
            </div>
          </FormField>
        </div>

        <section className="overflow-hidden rounded-xl border border-slate-200 bg-white shadow-xs">
          <div className="overflow-x-auto">
            <table className="min-w-full divide-y divide-slate-200 text-sm">
              <thead className="bg-slate-50 text-xs font-semibold text-slate-500 uppercase">
                <tr>
                  <th className="px-4 py-3 text-left">Item</th>
                  <th className="px-4 py-3 text-right">Quantity</th>
                  <th className="px-4 py-3 text-right">Unit cost</th>
                  <th className="px-4 py-3 text-right">Line total</th>
                  <th className="px-4 py-3 text-right">Action</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100">
                {lines.length === 0 ? (
                  <tr>
                    <td colSpan={5} className="px-4 py-8 text-center text-xs text-slate-500">
                      Add lines by scanning or picking variants above.
                    </td>
                  </tr>
                ) : (
                  lines.map((line, index) => {
                    const lineMinor = computePoLineTotalMinor(line.unitCost, line.quantity)
                    return (
                      <tr key={line.variantId}>
                        <td className="px-4 py-3">
                          <span className="font-mono text-xs font-semibold">{line.sku}</span>
                          {line.label ? (
                            <span className="block text-xs text-slate-500">{line.label}</span>
                          ) : null}
                        </td>
                        <td className="px-4 py-3 text-right">
                          <Input
                            aria-label={`Quantity ${line.sku}`}
                            type="number"
                            min="1"
                            step="1"
                            value={line.quantity}
                            onChange={(e) => {
                              const nextQty = Number.parseInt(e.target.value, 10) || 0
                              setLines((prev) =>
                                prev.map((it, i) =>
                                  i === index ? { ...it, quantity: nextQty } : it,
                                ),
                              )
                              setIdempotencyKey(crypto.randomUUID())
                            }}
                            className="ml-auto w-24 text-right tabular-nums"
                          />
                        </td>
                        <td className="px-4 py-3 text-right">
                          <Input
                            aria-label={`Unit cost ${line.sku}`}
                            type="number"
                            step="0.01"
                            min="0"
                            value={line.unitCost}
                            onChange={(e) => {
                              const nextCost = e.target.value
                              setLines((prev) =>
                                prev.map((it, i) =>
                                  i === index ? { ...it, unitCost: nextCost } : it,
                                ),
                              )
                              setIdempotencyKey(crypto.randomUUID())
                            }}
                            className="ml-auto w-28 text-right tabular-nums"
                          />
                        </td>
                        <td className="px-4 py-3 text-right font-semibold tabular-nums">
                          {formatMoney(formatMinorAsDecimal(lineMinor))}
                        </td>
                        <td className="px-4 py-3 text-right">
                          <button
                            type="button"
                            onClick={() => {
                              setLines((prev) => prev.filter((_, i) => i !== index))
                              setIdempotencyKey(crypto.randomUUID())
                            }}
                            className="text-xs font-medium text-rose-700 hover:underline"
                          >
                            Remove
                          </button>
                        </td>
                      </tr>
                    )
                  })
                )}
              </tbody>
            </table>
          </div>
          {lines.length > 0 ? (
            <div className="flex items-center justify-end gap-4 border-t border-slate-200 bg-slate-50 px-4 py-3 text-sm">
              <span className="text-slate-600">Total purchase value:</span>
              <span className="text-base font-bold text-slate-900 tabular-nums">
                {formatMoney(formatMinorAsDecimal(totalMinor))}
              </span>
            </div>
          ) : null}
        </section>

        {validationError ? <ErrorState title="Check quick purchase" message={validationError} /> : null}
        {mutation.isError ? (
          <ErrorState
            title="Could not record quick purchase"
            error={mutation.error}
            onRetry={() => mutation.mutate()}
          />
        ) : null}

        <div className="flex justify-end gap-2">
          <Button type="button" variant="outline" onClick={() => navigate('/purchase-orders')}>
            Cancel
          </Button>
          <Button
            type="button"
            isLoading={mutation.isPending}
            loadingText="Recording..."
            onClick={submitQuickPurchase}
          >
            Complete quick purchase
          </Button>
        </div>
      </div>
    </div>
  )
}
