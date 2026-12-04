import { useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useNavigate, useParams } from 'react-router-dom'
import { fetchLocations } from '../api/business'
import {
  createPurchaseOrder,
  fetchPurchaseOrder,
  fetchSupplierProducts,
  fetchSuppliers,
  updatePurchaseOrder,
  type PurchaseOrderDto,
} from '../api/procurement'
import { formatMoney } from '../lib/format'
import { computePoLineTotalMinor, computePoOrderTotalMinor, formatMinorAsDecimal } from '../lib/poMath'
import { canSeePurchaseMoney } from '../lib/procurementVisibility'
import { containsCardNumberLikeText, toFormString } from '../lib/validation'
import { useSuppliedVariantIds } from '../lib/useSuppliedVariantIds'
import { useSession } from '../session/sessionContext'
import ProcurementVariantPicker from '../components/ProcurementVariantPicker'
import {
  Badge,
  Button,
  ErrorState,
  FormField,
  Input,
  PageHeader,
  Select,
  Skeleton,
  Textarea,
  useToast,
} from '../components/ui'

interface EditorLine {
  variantId: string
  sku: string
  label: string
  quantity: number
  unitCost: string
}

/**
 * Purchase order draft creator & editor (`/purchase-orders/new` and `/purchase-orders/:id/edit`).
 * Computes live line and grand totals in integer minor units and hides unit costs unless permitted.
 */
export default function PurchaseOrderEditorPage() {
  const { id } = useParams<{ id: string }>()
  const isEditing = Boolean(id)

  const poQuery = useQuery({
    queryKey: ['procurement', 'purchase-order', id],
    queryFn: () => fetchPurchaseOrder(id!),
    enabled: isEditing,
  })

  if (isEditing && poQuery.isPending) {
    return (
      <div role="status" aria-label="Loading purchase order" className="space-y-4">
        <Skeleton className="h-16 w-full rounded-xl" />
        <Skeleton className="h-64 w-full rounded-xl" />
      </div>
    )
  }

  if (isEditing && poQuery.error) {
    return (
      <ErrorState
        title="Could not load purchase order"
        error={poQuery.error}
        onRetry={() => poQuery.refetch()}
      />
    )
  }

  return <PurchaseOrderEditorForm key={poQuery.data?.id ?? 'new'} existingPo={poQuery.data} />
}

function PurchaseOrderEditorForm({ existingPo }: { existingPo?: PurchaseOrderDto }) {
  const { user } = useSession()
  const navigate = useNavigate()
  const queryClient = useQueryClient()
  const { toast } = useToast()

  const showMoney = canSeePurchaseMoney(user)

  const [supplierId, setSupplierId] = useState(existingPo?.supplierId ?? '')
  const [destinationLocationId, setDestinationLocationId] = useState(
    existingPo?.destinationLocationId ?? '',
  )
  const [expectedDate, setExpectedDate] = useState(existingPo?.expectedDate ?? '')
  const [note, setNote] = useState(existingPo?.note ?? '')
  const [lines, setLines] = useState<EditorLine[]>(() =>
    (existingPo?.lines ?? []).map((l) => ({
      variantId: l.variantId,
      sku: l.sku,
      label: [l.productName, l.variantLabel].filter(Boolean).join(' · '),
      quantity: l.quantityOrdered,
      unitCost: toFormString(l.unitCost),
    })),
  )
  const [validationError, setValidationError] = useState<string | null>(null)
  const { suppliedIds, hasSupplierHistoryData } = useSuppliedVariantIds(supplierId)

  const suppliersQuery = useQuery({
    queryKey: ['procurement', 'suppliers', 'active'],
    queryFn: () => fetchSuppliers({ active: true }),
  })

  const locationsQuery = useQuery({
    queryKey: ['locations'],
    queryFn: fetchLocations,
  })

  const supplierProductsQuery = useQuery({
    queryKey: ['procurement', 'supplier-products', supplierId],
    queryFn: () => fetchSupplierProducts(supplierId),
    enabled: Boolean(supplierId),
  })

  const saveMutation = useMutation({
    mutationFn: () => {
      const payload = {
        supplierId,
        destinationLocationId,
        expectedDate: expectedDate || null,
        note: note.trim() || null,
        lines: lines.map((l) => ({
          variantId: l.variantId,
          quantity: l.quantity,
          ...(showMoney && l.unitCost.trim() !== ''
            ? { unitCost: Number(l.unitCost.trim()) }
            : {}),
        })),
      }
      return existingPo
        ? updatePurchaseOrder(existingPo.id, payload)
        : createPurchaseOrder(payload)
    },
    onSuccess: (saved) => {
      queryClient.invalidateQueries({ queryKey: ['procurement', 'purchase-orders'] })
      queryClient.setQueryData(['procurement', 'purchase-order', saved.id], saved)
      toast({
        title: existingPo ? `Draft ${saved.poNumber} updated` : `Draft ${saved.poNumber} created`,
        tone: 'success',
      })
      navigate(`/purchase-orders/${saved.id}`)
    },
  })

  function resolvePrefillCost(variantId: string, fallbackCost?: string | number | null): string {
    if (!showMoney) return ''
    const links = Array.isArray(supplierProductsQuery.data) ? supplierProductsQuery.data : []
    const link = links.find((l) => l.variantId === variantId)
    if (link?.agreedUnitCost !== null && link?.agreedUnitCost !== undefined) {
      return toFormString(link.agreedUnitCost)
    }
    return toFormString(fallbackCost)
  }

  function addOrIncrementVariant(
    variantId: string,
    sku: string,
    label: string,
    fallbackCost?: string | number | null,
  ) {
    setValidationError(null)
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
          unitCost: resolvePrefillCost(variantId, fallbackCost),
        },
      ]
    })
  }

  function submitDraft() {
    if (!supplierId) {
      setValidationError('Select an active supplier.')
      return
    }
    if (!destinationLocationId) {
      setValidationError('Select a destination location.')
      return
    }
    if (lines.length === 0) {
      setValidationError('Add at least one product line.')
      return
    }
    if (note && containsCardNumberLikeText(note)) {
      setValidationError('Do not enter a full card number in notes.')
      return
    }
    for (const line of lines) {
      if (!Number.isInteger(line.quantity) || line.quantity <= 0) {
        setValidationError(`Quantity for ${line.sku} must be a positive whole number.`)
        return
      }
      if (showMoney && line.unitCost.trim() !== '') {
        const cost = Number(line.unitCost)
        if (Number.isNaN(cost) || cost < 0) {
          setValidationError(`Unit cost for ${line.sku} cannot be negative.`)
          return
        }
      }
    }
    setValidationError(null)
    saveMutation.mutate()
  }

  const orderTotalMinor = computePoOrderTotalMinor(lines)
  const activeLocations = (locationsQuery.data ?? []).filter((l) => l.isActive)

  return (
    <div className="space-y-6">
      <PageHeader
        breadcrumbs={[
          { label: 'Purchase orders', to: '/purchase-orders' },
          { label: existingPo ? `Edit ${existingPo.poNumber}` : 'New purchase order' },
        ]}
        title={existingPo ? `Edit ${existingPo.poNumber}` : 'New draft purchase order'}
        description="Draft purchase orders remain editable until approved."
      />

      <div className="space-y-6">
        <div className="grid gap-4 rounded-xl border border-slate-200 bg-white p-5 shadow-xs sm:grid-cols-2 lg:grid-cols-4">
          <FormField label="Supplier" required>
            <Select
              aria-label="Supplier"
              value={supplierId}
              onChange={(e) => setSupplierId(e.target.value)}
            >
              <option value="">Select supplier...</option>
              {(suppliersQuery.data ?? []).map((s) => (
                <option key={s.id} value={s.id}>
                  {s.name}
                </option>
              ))}
            </Select>
          </FormField>

          <FormField label="Destination location" required>
            <Select
              aria-label="Destination location"
              value={destinationLocationId}
              onChange={(e) => setDestinationLocationId(e.target.value)}
            >
              <option value="">Select location...</option>
              {activeLocations.map((loc) => (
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
              onChange={(e) => setExpectedDate(e.target.value)}
            />
          </FormField>

          <FormField label="Order note">
            <Textarea
              value={note}
              rows={1}
              placeholder="Optional delivery or packing note"
              onChange={(e) => setNote(e.target.value)}
            />
          </FormField>
        </div>

        <ProcurementVariantPicker
          supplierId={supplierId}
          suppliedIds={suppliedIds}
          hasSupplierHistoryData={hasSupplierHistoryData}
          showMoney={showMoney}
          resolvePrefillCost={resolvePrefillCost}
          onAddVariant={(v) =>
            addOrIncrementVariant(v.id, v.sku, v.label, v.suggestedCost ?? null)
          }
        />

        <section className="rounded-xl border border-slate-200 bg-white shadow-xs">
          <div className="overflow-x-auto">
            <table className="min-w-full divide-y divide-slate-200 text-sm">
              <thead className="bg-slate-50 text-xs font-semibold text-slate-500 uppercase">
                <tr>
                  <th className="px-4 py-3 text-left">Item</th>
                  <th className="px-4 py-3 text-right">Quantity</th>
                  {showMoney ? (
                    <>
                      <th className="px-4 py-3 text-right">Unit cost</th>
                      <th className="px-4 py-3 text-right">Line total</th>
                    </>
                  ) : null}
                  <th className="px-4 py-3 text-right">Action</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100">
                {lines.length === 0 ? (
                  <tr>
                    <td
                      colSpan={showMoney ? 5 : 3}
                      className="px-4 py-8 text-center text-xs text-slate-500"
                    >
                      No lines added yet. Scan a barcode or select a variant above.
                    </td>
                  </tr>
                ) : (
                  lines.map((line, index) => {
                    const lineMinor = computePoLineTotalMinor(line.unitCost, line.quantity)
                    return (
                      <tr key={line.variantId}>
                        <td className="px-4 py-3">
                          <span className="font-mono text-xs font-semibold text-slate-900">
                            {line.sku}
                          </span>
                          {line.label ? (
                            <span className="block text-xs text-slate-500">{line.label}</span>
                          ) : null}
                          {supplierId &&
                          hasSupplierHistoryData &&
                          !suppliedIds.has(line.variantId) ? (
                            <Badge tone="warning" className="mt-1">
                              Not previously supplied
                            </Badge>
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
                                prev.map((item, i) =>
                                  i === index ? { ...item, quantity: nextQty } : item,
                                ),
                              )
                            }}
                            className="ml-auto w-24 text-right tabular-nums"
                          />
                        </td>
                        {showMoney ? (
                          <>
                            <td className="px-4 py-3 text-right">
                              <Input
                                aria-label={`Unit cost ${line.sku}`}
                                type="number"
                                step="0.01"
                                min="0"
                                placeholder="Auto"
                                value={line.unitCost}
                                onChange={(e) => {
                                  const nextCost = e.target.value
                                  setLines((prev) =>
                                    prev.map((item, i) =>
                                      i === index ? { ...item, unitCost: nextCost } : item,
                                    ),
                                  )
                                }}
                                className="ml-auto w-28 text-right tabular-nums"
                              />
                            </td>
                            <td className="px-4 py-3 text-right font-medium text-slate-900 tabular-nums">
                              {line.unitCost.trim() !== ''
                                ? formatMoney(formatMinorAsDecimal(lineMinor))
                                : 'Auto'}
                            </td>
                          </>
                        ) : null}
                        <td className="px-4 py-3 text-right">
                          <button
                            type="button"
                            onClick={() =>
                              setLines((prev) => prev.filter((_, i) => i !== index))
                            }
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

          {showMoney && lines.length > 0 ? (
            <div className="flex items-center justify-end gap-4 border-t border-slate-200 bg-slate-50 px-4 py-3 text-sm">
              <span className="text-slate-600">Estimated draft total:</span>
              <span className="text-base font-bold text-slate-900 tabular-nums">
                {formatMoney(formatMinorAsDecimal(orderTotalMinor))}
              </span>
            </div>
          ) : null}
        </section>

        {validationError ? <ErrorState title="Check draft fields" message={validationError} /> : null}
        {saveMutation.isError ? (
          <ErrorState title="Could not save purchase order" error={saveMutation.error} />
        ) : null}

        <div className="flex justify-end gap-2">
          <Button type="button" variant="outline" onClick={() => navigate('/purchase-orders')}>
            Cancel
          </Button>
          <Button
            type="button"
            isLoading={saveMutation.isPending}
            loadingText="Saving..."
            onClick={submitDraft}
          >
            Save draft
          </Button>
        </div>
      </div>
    </div>
  )
}
