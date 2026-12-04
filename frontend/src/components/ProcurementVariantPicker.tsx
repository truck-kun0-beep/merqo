import { useEffect, useMemo, useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { fetchVariants, lookupBarcode } from '../api/catalog'
import { fetchSupplierOrderableVariants, type OrderableVariantDto } from '../api/procurement'
import type { LookupResult, VariantSummary } from '../api/models'
import { ScanInput } from './ScanInput'
import { Badge, Button, Select } from './ui'

export interface SelectedProcurementVariant {
  id: string
  sku: string
  label: string
  productName?: string | null
  productCode?: string | null
  suggestedCost?: string | number | null
  suppliedBySupplier?: boolean
}

function formatVariantLabel(v: {
  productName?: string | null
  productCode?: string | null
  color?: string | null
  size?: string | null
  otherAttribute?: string | null
  sku: string
}): string {
  const attrs = [v.color, v.size, v.otherAttribute].filter(Boolean).join(' / ')
  const prefix = v.productName
    ? v.productCode
      ? `${v.productName} (${v.productCode})`
      : v.productName
    : ''
  return [prefix, v.sku, attrs].filter(Boolean).join(' · ')
}

export default function ProcurementVariantPicker({
  supplierId,
  suppliedIds,
  hasSupplierHistoryData,
  showMoney,
  resolvePrefillCost,
  onAddVariant,
  scanLabel = 'Scan barcode to add line',
}: {
  supplierId: string
  suppliedIds: Set<string>
  hasSupplierHistoryData: boolean
  showMoney: boolean
  resolvePrefillCost: (variantId: string, fallbackCost?: string | number | null) => string
  onAddVariant: (variant: SelectedProcurementVariant) => void
  scanLabel?: string
}) {
  const [searchText, setSearchText] = useState('')
  const [debouncedQ, setDebouncedQ] = useState('')
  const [showAllProducts, setShowAllProducts] = useState(false)
  const [dropdownOpen, setDropdownOpen] = useState(false)
  const [highlightedIndex, setHighlightedIndex] = useState(0)
  const [pickedVariantId, setPickedVariantId] = useState('')

  useEffect(() => {
    const handle = window.setTimeout(() => {
      setDebouncedQ(searchText.trim())
    }, 200)
    return () => window.clearTimeout(handle)
  }, [searchText])

  const useSupplierFilter = Boolean(supplierId) && !showAllProducts

  const supplierOrderableQuery = useQuery({
    queryKey: ['procurement', 'orderable-variants', supplierId, debouncedQ],
    queryFn: () =>
      fetchSupplierOrderableVariants(supplierId, {
        q: debouncedQ || undefined,
        includeAll: false,
        size: 50,
      }),
    enabled: Boolean(supplierId),
  })

  const hasValidSupplierPage = Array.isArray(supplierOrderableQuery.data?.items)

  const catalogVariantsQuery = useQuery({
    queryKey: ['catalog', 'variants', 'procurement-picker', debouncedQ],
    queryFn: () =>
      fetchVariants({
        q: debouncedQ || undefined,
        activeOnly: true,
        size: 50,
      }),
    enabled: !useSupplierFilter || (supplierOrderableQuery.isFetched && !hasValidSupplierPage),
  })

  const candidates = useMemo<SelectedProcurementVariant[]>(() => {
    if (useSupplierFilter && hasValidSupplierPage && supplierOrderableQuery.data) {
      return supplierOrderableQuery.data.items.map((item: OrderableVariantDto) => {
        const rawCost = showMoney
          ? (item.agreedUnitCost ?? item.lastUnitCost ?? item.costPrice ?? null)
          : null
        return {
          id: item.id,
          sku: item.sku,
          label: formatVariantLabel(item),
          productName: item.productName,
          productCode: item.productCode,
          suggestedCost: resolvePrefillCost(item.id, rawCost),
          suppliedBySupplier: item.suppliedBySupplier,
        }
      })
    }

    const items = catalogVariantsQuery.data?.items ?? []
    return items.map((v: VariantSummary) => {
      const supplied = !supplierId || !hasSupplierHistoryData || suppliedIds.has(v.id)
      return {
        id: v.id,
        sku: v.sku,
        label: formatVariantLabel(v),
        productName: v.productName ?? null,
        productCode: v.productCode ?? null,
        suggestedCost: showMoney ? resolvePrefillCost(v.id, v.costPrice ?? null) : '',
        suppliedBySupplier: supplied,
      }
    })
  }, [
    useSupplierFilter,
    hasValidSupplierPage,
    supplierOrderableQuery.data,
    catalogVariantsQuery.data,
    showMoney,
    resolvePrefillCost,
    supplierId,
    hasSupplierHistoryData,
    suppliedIds,
  ])

  const filteredEmptyForSupplier =
    useSupplierFilter &&
    hasValidSupplierPage &&
    !supplierOrderableQuery.isLoading &&
    candidates.length === 0 &&
    !debouncedQ

  const safePickedVariantId = candidates.some((v) => v.id === pickedVariantId)
    ? pickedVariantId
    : ''
  const safeHighlightIndex = candidates.length > 0 ? highlightedIndex % candidates.length : 0

  function selectCandidate(candidate: SelectedProcurementVariant) {
    onAddVariant(candidate)
    setSearchText('')
    setDebouncedQ('')
    setDropdownOpen(false)
    setHighlightedIndex(0)
  }

  return (
    <div className="space-y-4 rounded-xl border border-slate-200 bg-white p-5 shadow-xs">
      <div className="grid gap-4 lg:grid-cols-12">
        <div className="lg:col-span-5">
          <ScanInput<LookupResult>
            label={scanLabel}
            placeholder="Scan barcode and press Enter..."
            onScan={(code) => lookupBarcode(code)}
            onSuccess={(hit) =>
              onAddVariant({
                id: hit.variant.id,
                sku: hit.variant.sku,
                label: [hit.variant.productName, hit.variant.color, hit.variant.size]
                  .filter(Boolean)
                  .join(' · '),
                productName: hit.variant.productName,
                suggestedCost: hit.cost ?? null,
                suppliedBySupplier:
                  !supplierId || !hasSupplierHistoryData || suppliedIds.has(hit.variant.id),
              })
            }
            restoreFocusWhen={false}
          />
        </div>

        <div className="relative lg:col-span-7">
          <div className="mb-1.5 flex items-center justify-between gap-2">
            <label
              htmlFor="procurement-product-search"
              className="block text-sm font-medium text-slate-700"
            >
              Search products
            </label>
            {supplierId ? (
              <label className="inline-flex cursor-pointer items-center gap-1.5 text-xs font-medium text-slate-700">
                <input
                  type="checkbox"
                  checked={showAllProducts}
                  onChange={(e) => {
                    setShowAllProducts(e.target.checked)
                    setHighlightedIndex(0)
                  }}
                  className="h-3.5 w-3.5 rounded border-slate-300 text-merqo-600 focus:ring-merqo-500"
                />
                Show all products
              </label>
            ) : null}
          </div>

          <input
            id="procurement-product-search"
            role="combobox"
            aria-expanded={dropdownOpen && candidates.length > 0}
            aria-controls="procurement-product-search-listbox"
            aria-autocomplete="list"
            type="text"
            value={searchText}
            onFocus={() => setDropdownOpen(true)}
            onBlur={() => {
              window.setTimeout(() => setDropdownOpen(false), 150)
            }}
            onChange={(e) => {
              setSearchText(e.target.value)
              setDropdownOpen(true)
              setHighlightedIndex(0)
            }}
            onKeyDown={(e) => {
              if (e.key === 'ArrowDown') {
                e.preventDefault()
                setDropdownOpen(true)
                if (candidates.length > 0) {
                  setHighlightedIndex((prev) => (prev + 1) % candidates.length)
                }
              } else if (e.key === 'ArrowUp') {
                e.preventDefault()
                setDropdownOpen(true)
                if (candidates.length > 0) {
                  setHighlightedIndex((prev) => (prev - 1 + candidates.length) % candidates.length)
                }
              } else if (e.key === 'Enter' && dropdownOpen && candidates[safeHighlightIndex]) {
                e.preventDefault()
                selectCandidate(candidates[safeHighlightIndex])
              } else if (e.key === 'Escape') {
                setDropdownOpen(false)
              }
            }}
            placeholder="Search by product name, code, SKU, or barcode..."
            className="w-full rounded-md border border-slate-300 bg-white px-3 py-2 text-sm text-slate-900 placeholder:text-slate-400 outline-none focus:border-merqo-500 focus:ring-2 focus:ring-merqo-100"
          />

          {dropdownOpen && (searchText.trim().length > 0 || candidates.length > 0) ? (
            <div
              id="procurement-product-search-listbox"
              role="listbox"
              className="absolute z-20 mt-1 max-h-64 w-full overflow-y-auto rounded-lg border border-slate-200 bg-white shadow-lg"
            >
              {candidates.length === 0 ? (
                <div className="px-3 py-2.5 text-xs text-slate-500">
                  {filteredEmptyForSupplier
                    ? 'No products linked to or received from this supplier yet. Enable "Show all products" to browse the full catalog.'
                    : 'No matching active variants found.'}
                </div>
              ) : (
                candidates.map((c, idx) => (
                  <button
                    key={c.id}
                    type="button"
                    role="option"
                    aria-selected={idx === safeHighlightIndex}
                    onMouseDown={(e) => {
                      e.preventDefault()
                      selectCandidate(c)
                    }}
                    className={`flex w-full items-center justify-between gap-2 px-3 py-2 text-left text-sm transition-colors ${
                      idx === safeHighlightIndex
                        ? 'bg-merqo-50 text-merqo-900'
                        : 'text-slate-700 hover:bg-slate-50'
                    }`}
                  >
                    <span className="min-w-0 truncate">{c.label}</span>
                    {supplierId && hasSupplierHistoryData && !c.suppliedBySupplier ? (
                      <Badge tone="warning">Not previously supplied</Badge>
                    ) : null}
                  </button>
                ))
              )}
            </div>
          ) : null}
        </div>
      </div>

      <div className="flex flex-wrap items-end gap-2">
        <div className="min-w-64 flex-1">
          <label
            htmlFor="procurement-pick-variant"
            className="mb-1 block text-xs font-medium text-slate-600"
          >
            {useSupplierFilter && hasValidSupplierPage
              ? 'Supplier products'
              : 'All active variants'}
          </label>
          <Select
            id="procurement-pick-variant"
            aria-label="Pick variant"
            value={safePickedVariantId}
            onChange={(e) => setPickedVariantId(e.target.value)}
            className="w-full"
          >
            <option value="">Select variant...</option>
            {candidates.map((v) => (
              <option key={v.id} value={v.id}>
                {v.label}
                {supplierId && hasSupplierHistoryData && !v.suppliedBySupplier
                  ? ' [Not previously supplied]'
                  : ''}
              </option>
            ))}
          </Select>
        </div>
        <Button
          type="button"
          variant="outline"
          onClick={() => {
            if (!safePickedVariantId) return
            const selected = candidates.find((v) => v.id === safePickedVariantId)
            if (!selected) return
            onAddVariant(selected)
            setPickedVariantId('')
          }}
        >
          Add line
        </Button>
      </div>

      {filteredEmptyForSupplier ? (
        <p className="text-xs text-slate-500">
          This supplier has no linked or previously received products yet. Check{' '}
          <span className="font-medium text-slate-700">Show all products</span> above to pick from
          the full catalog.
        </p>
      ) : null}
    </div>
  )
}
