import { useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Link } from 'react-router-dom'
import { fetchLocations } from '../api/business'
import {
  createPurchaseOrder,
  fetchRestockSuggestions,
  type PurchaseOrderDto,
  type RestockSuggestionGroup,
} from '../api/procurement'
import { formatMoney, formatQuantity } from '../lib/format'
import { filterLocationsByPermission } from '../lib/scopes'
import { useSession } from '../session/sessionContext'
import {
  Badge,
  Button,
  EmptyState,
  ErrorState,
  FormField,
  PageHeader,
  Select,
  Skeleton,
  useToast,
} from '../components/ui'

/**
 * Deterministic restock suggestions page (`/procurement/restock-suggestions`).
 * Groups low-stock variants by suggested supplier and creates one draft PO per supplier.
 */
export default function RestockSuggestionsPage() {
  const { user } = useSession()
  const queryClient = useQueryClient()
  const { toast } = useToast()

  const locationsQuery = useQuery({
    queryKey: ['locations'],
    queryFn: fetchLocations,
  })

  const scopedLocations = filterLocationsByPermission(
    user,
    'INVENTORY_VIEW',
    (locationsQuery.data ?? []).filter((l) => l.isActive),
  )

  const [selectedLocationId, setSelectedLocationId] = useState('')
  const effectiveLocationId =
    selectedLocationId && scopedLocations.some((l) => l.id === selectedLocationId)
      ? selectedLocationId
      : (scopedLocations[0]?.id ?? '')

  const [selectedBySupplier, setSelectedBySupplier] = useState<Record<string, Set<string>>>({})
  const [createdPos, setCreatedPos] = useState<PurchaseOrderDto[]>([])

  const suggestionsQuery = useQuery({
    queryKey: ['procurement', 'restock-suggestions', effectiveLocationId],
    queryFn: () => fetchRestockSuggestions(effectiveLocationId),
    enabled: Boolean(effectiveLocationId),
  })

  const createDraftsMutation = useMutation({
    mutationFn: async (groups: RestockSuggestionGroup[]) => {
      const results: PurchaseOrderDto[] = []
      for (const group of groups) {
        const chosenIds = selectedBySupplier[group.supplierId]
        const chosenItems = group.items.filter((item) => chosenIds?.has(item.variantId))
        if (chosenItems.length === 0) continue

        const created = await createPurchaseOrder({
          supplierId: group.supplierId,
          destinationLocationId: effectiveLocationId,
          source: 'SUGGESTION',
          note: 'Generated from restock suggestions',
          lines: chosenItems.map((item) => ({
            variantId: item.variantId,
            quantity: item.suggestedQuantity,
            ...(item.lastUnitCost !== undefined && item.lastUnitCost !== null
              ? { unitCost: item.lastUnitCost }
              : {}),
          })),
        })
        results.push(created)
      }
      return results
    },
    onSuccess: (created) => {
      setCreatedPos(created)
      setSelectedBySupplier({})
      queryClient.invalidateQueries({ queryKey: ['procurement', 'purchase-orders'] })
      queryClient.invalidateQueries({ queryKey: ['procurement', 'restock-suggestions'] })
      if (created.length > 0) {
        toast({
          title: `Created ${created.length} draft purchase order${created.length > 1 ? 's' : ''}`,
          tone: 'success',
        })
      }
    },
  })

  const data = suggestionsQuery.data
  const totalSelectedCount = Object.values(selectedBySupplier).reduce(
    (sum, set) => sum + set.size,
    0,
  )

  function toggleItem(supplierId: string, variantId: string, checked: boolean) {
    setSelectedBySupplier((prev) => {
      const next = { ...prev }
      const set = new Set(next[supplierId] ?? [])
      if (checked) {
        set.add(variantId)
      } else {
        set.delete(variantId)
      }
      next[supplierId] = set
      return next
    })
  }

  function toggleSupplierGroup(group: RestockSuggestionGroup, checked: boolean) {
    setSelectedBySupplier((prev) => ({
      ...prev,
      [group.supplierId]: checked ? new Set(group.items.map((i) => i.variantId)) : new Set(),
    }))
  }

  return (
    <div className="space-y-6">
      <PageHeader
        breadcrumbs={[
          { label: 'Purchase orders', to: '/purchase-orders' },
          { label: 'Restock suggestions' },
        ]}
        title="Restock suggestions"
        description="Deterministic reorder suggestions accounting for available stock and open on-order PO quantities."
        actions={
          <Button
            disabled={totalSelectedCount === 0 || !data}
            isLoading={createDraftsMutation.isPending}
            onClick={() => data && createDraftsMutation.mutate(data.groups)}
          >
            Create draft orders ({totalSelectedCount})
          </Button>
        }
      />

      <div className="flex flex-wrap items-end justify-between gap-4 rounded-xl border border-slate-200 bg-white p-4 shadow-xs">
        <FormField label="Location" className="w-full sm:w-64">
          <Select
            aria-label="Restock location"
            value={effectiveLocationId}
            onChange={(e) => {
              setSelectedLocationId(e.target.value)
              setSelectedBySupplier({})
              setCreatedPos([])
            }}
          >
            {scopedLocations.map((loc) => (
              <option key={loc.id} value={loc.id}>
                {loc.name} ({loc.code})
              </option>
            ))}
          </Select>
        </FormField>
        {data ? (
          <p className="text-xs text-slate-600">
            Default reorder point: {formatQuantity(data.defaultReorderPoint)} ·{' '}
            {formatQuantity(data.totalItems)} variants needing restock
          </p>
        ) : null}
      </div>

      {createdPos.length > 0 ? (
        <div className="space-y-2 rounded-xl border border-emerald-200 bg-emerald-50 p-4">
          <p className="text-sm font-semibold text-emerald-900">
            Draft purchase orders created:
          </p>
          <div className="flex flex-wrap gap-2">
            {createdPos.map((po) => (
              <Link
                key={po.id}
                to={`/purchase-orders/${po.id}`}
                className="inline-flex items-center rounded-md border border-emerald-300 bg-white px-3 py-1 font-mono text-xs font-semibold text-emerald-800 hover:bg-emerald-100"
              >
                {po.poNumber} · {po.supplierName}
              </Link>
            ))}
          </div>
        </div>
      ) : null}

      {createDraftsMutation.isError ? (
        <ErrorState title="Could not create draft orders" error={createDraftsMutation.error} />
      ) : null}

      {suggestionsQuery.isPending ? (
        <Skeleton className="h-48 w-full rounded-xl" />
      ) : suggestionsQuery.error ? (
        <ErrorState
          title="Could not load restock suggestions"
          error={suggestionsQuery.error}
          onRetry={() => suggestionsQuery.refetch()}
        />
      ) : data && data.groups.length === 0 && data.unassignedItems.length === 0 ? (
        <EmptyState
          title="No restock needed"
          description="All active variants at this location are above their reorder points."
        />
      ) : data ? (
        <div className="space-y-6">
          {data.groups.map((group) => {
            const selectedSet = selectedBySupplier[group.supplierId] ?? new Set<string>()
            const allSelected =
              group.items.length > 0 && group.items.every((i) => selectedSet.has(i.variantId))
            const showMoney = group.items.some((i) => i.lastUnitCost !== undefined)

            return (
              <section
                key={group.supplierId}
                className="overflow-hidden rounded-xl border border-slate-200 bg-white shadow-xs"
              >
                <div className="flex flex-wrap items-center justify-between gap-2 border-b border-slate-200 bg-slate-50 px-4 py-3">
                  <div className="flex items-center gap-2">
                    <Link
                      to={`/suppliers/${group.supplierId}`}
                      className="text-sm font-semibold text-merqo-700 hover:underline"
                    >
                      {group.supplierName ?? 'Supplier'}
                    </Link>
                    <Badge tone="neutral">{group.items.length} items</Badge>
                  </div>
                  <label className="inline-flex items-center gap-2 text-xs font-medium text-slate-700">
                    <input
                      type="checkbox"
                      checked={allSelected}
                      onChange={(e) => toggleSupplierGroup(group, e.target.checked)}
                      className="h-4 w-4 accent-merqo-700"
                    />
                    Select all for {group.supplierName}
                  </label>
                </div>

                <div className="overflow-x-auto">
                  <table className="min-w-full divide-y divide-slate-100 text-xs">
                    <thead className="bg-white text-[11px] font-semibold text-slate-500 uppercase">
                      <tr>
                        <th className="px-4 py-2 text-left">Pick</th>
                        <th className="px-4 py-2 text-left">Variant</th>
                        <th className="px-4 py-2 text-right">Available</th>
                        <th className="px-4 py-2 text-right">On order</th>
                        <th className="px-4 py-2 text-right">Reorder / Target</th>
                        <th className="px-4 py-2 text-right">Suggested qty</th>
                        {showMoney ? <th className="px-4 py-2 text-right">Last cost</th> : null}
                      </tr>
                    </thead>
                    <tbody className="divide-y divide-slate-100">
                      {group.items.map((item) => (
                        <tr key={item.variantId} className="hover:bg-slate-50/70">
                          <td className="px-4 py-2.5">
                            <input
                              type="checkbox"
                              aria-label={`Select ${item.sku}`}
                              checked={selectedSet.has(item.variantId)}
                              onChange={(e) =>
                                toggleItem(group.supplierId, item.variantId, e.target.checked)
                              }
                              className="h-4 w-4 accent-merqo-700"
                            />
                          </td>
                          <td className="px-4 py-2.5">
                            <span className="font-semibold text-slate-900">
                              {item.productName ?? item.sku}
                            </span>
                            <span className="block font-mono text-[11px] text-slate-500">
                              {item.sku}
                              {item.variantLabel ? ` · ${item.variantLabel}` : ''}
                            </span>
                          </td>
                          <td className="px-4 py-2.5 text-right tabular-nums">
                            {formatQuantity(item.available)}
                          </td>
                          <td className="px-4 py-2.5 text-right tabular-nums">
                            {formatQuantity(item.onOrder)}
                          </td>
                          <td className="px-4 py-2.5 text-right text-slate-600 tabular-nums">
                            {formatQuantity(item.reorderPoint)} / {formatQuantity(item.targetStock)}
                          </td>
                          <td className="px-4 py-2.5 text-right font-semibold text-merqo-700 tabular-nums">
                            {formatQuantity(item.suggestedQuantity)}
                          </td>
                          {showMoney ? (
                            <td className="px-4 py-2.5 text-right tabular-nums">
                              {item.lastUnitCost !== null && item.lastUnitCost !== undefined
                                ? formatMoney(item.lastUnitCost)
                                : '-'}
                            </td>
                          ) : null}
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
              </section>
            )
          })}

          {data.unassignedItems.length > 0 ? (
            <section className="overflow-hidden rounded-xl border border-amber-200 bg-amber-50/40">
              <div className="flex items-center justify-between border-b border-amber-200 bg-amber-50 px-4 py-3">
                <div className="flex items-center gap-2">
                  <span className="text-sm font-semibold text-amber-900">
                    Unassigned items (no supplier linked)
                  </span>
                  <Badge tone="warning">No supplier</Badge>
                </div>
                <span className="text-xs text-amber-800">
                  Link a supplier before creating a draft PO
                </span>
              </div>
              <div className="overflow-x-auto">
                <table className="min-w-full divide-y divide-amber-100 text-xs">
                  <thead>
                    <tr className="text-[11px] font-semibold text-amber-900 uppercase">
                      <th className="px-4 py-2 text-left">Variant</th>
                      <th className="px-4 py-2 text-right">Available</th>
                      <th className="px-4 py-2 text-right">On order</th>
                      <th className="px-4 py-2 text-right">Suggested qty</th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-amber-100 bg-white">
                    {data.unassignedItems.map((item) => (
                      <tr key={item.variantId}>
                        <td className="px-4 py-2.5">
                          <span className="font-semibold text-slate-900">
                            {item.productName ?? item.sku}
                          </span>
                          <span className="block font-mono text-[11px] text-slate-500">
                            {item.sku}
                          </span>
                        </td>
                        <td className="px-4 py-2.5 text-right tabular-nums">
                          {formatQuantity(item.available)}
                        </td>
                        <td className="px-4 py-2.5 text-right tabular-nums">
                          {formatQuantity(item.onOrder)}
                        </td>
                        <td className="px-4 py-2.5 text-right font-semibold tabular-nums">
                          {formatQuantity(item.suggestedQuantity)}
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            </section>
          ) : null}
        </div>
      ) : null}
    </div>
  )
}
