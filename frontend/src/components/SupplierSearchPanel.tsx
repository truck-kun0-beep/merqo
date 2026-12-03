import { useState, type FormEvent } from 'react'
import { useQuery } from '@tanstack/react-query'
import { Link } from 'react-router-dom'
import {
  fetchVariantPurchaseHistory,
  searchSuppliersByProduct,
  type SupplierSearchComparison,
  type SupplierSearchVariantResult,
} from '../api/procurement'
import { formatDate, formatMoney, formatQuantity } from '../lib/format'
import { PriceTrendChart } from './PriceTrendChart'
import { SupplierContactLinks } from './SupplierContactLinks'
import { Badge, Button, EmptyState, ErrorState, FormField, Input, Skeleton } from './ui'

/**
 * Reusable "Who supplies this?" product-to-supplier comparison search box.
 * Accepts typed or barcode-scanner input (code, name, SKU, or barcode; min 2 characters)
 * and renders supplier comparisons with money columns hidden whenever absent from the API.
 */
export function SupplierSearchPanel({ compact = false }: { compact?: boolean }) {
  const [queryText, setQueryText] = useState('')
  const [submittedQuery, setSubmittedQuery] = useState('')
  const [validationError, setValidationError] = useState<string | null>(null)
  const [trendVariantId, setTrendVariantId] = useState<string | null>(null)

  const searchQuery = useQuery({
    queryKey: ['procurement', 'supplier-search', submittedQuery],
    queryFn: () => searchSuppliersByProduct(submittedQuery),
    enabled: submittedQuery.length >= 2,
  })

  const trendQuery = useQuery({
    queryKey: ['procurement', 'variant-trend', trendVariantId],
    queryFn: () => fetchVariantPurchaseHistory(trendVariantId!, { size: 50 }),
    enabled: Boolean(trendVariantId),
  })

  function handleSubmit(event: FormEvent) {
    event.preventDefault()
    const trimmed = queryText.trim()
    if (trimmed.length < 2) {
      setValidationError('Enter at least 2 characters (product code, name, SKU, or barcode).')
      return
    }
    setValidationError(null)
    setTrendVariantId(null)
    setSubmittedQuery(trimmed)
  }

  return (
    <div className="space-y-4">
      <form
        onSubmit={handleSubmit}
        className="flex flex-wrap items-end gap-2 rounded-xl border border-slate-200 bg-white p-4 shadow-xs"
      >
        <FormField
          label={compact ? 'Who supplies this?' : 'Search by product, SKU, or barcode'}
          error={validationError ?? undefined}
          className="min-w-[220px] flex-1"
        >
          <Input
            type="search"
            value={queryText}
            placeholder="Scan barcode or type TE-100, Everyday Tee, SKU..."
            invalid={Boolean(validationError)}
            onChange={(e) => {
              setQueryText(e.target.value)
              if (validationError) setValidationError(null)
            }}
          />
        </FormField>
        <Button type="submit" isLoading={searchQuery.isFetching}>
          Find suppliers
        </Button>
      </form>

      {searchQuery.isPending && submittedQuery.length >= 2 ? (
        <div role="status" aria-label="Searching suppliers" className="space-y-3">
          <Skeleton className="h-28 w-full rounded-xl" />
        </div>
      ) : null}

      {searchQuery.error ? (
        <ErrorState
          title="Could not search suppliers"
          error={searchQuery.error}
          onRetry={() => searchQuery.refetch()}
        />
      ) : null}

      {searchQuery.data && searchQuery.data.variants.length === 0 ? (
        <EmptyState
          title="No matching variants"
          description={`Nothing matched "${searchQuery.data.query}". Try a product code, name, SKU, or exact barcode.`}
        />
      ) : null}

      {searchQuery.data?.variants.map((variant) => (
        <VariantSuppliersCard
          key={variant.variantId}
          variant={variant}
          trendOpen={trendVariantId === variant.variantId}
          onToggleTrend={() =>
            setTrendVariantId((prev) => (prev === variant.variantId ? null : variant.variantId))
          }
          trendData={
            trendVariantId === variant.variantId ? trendQuery.data?.trend : undefined
          }
          trendLoading={trendVariantId === variant.variantId && trendQuery.isPending}
          trendError={trendVariantId === variant.variantId ? trendQuery.error : null}
        />
      ))}
    </div>
  )
}

function VariantSuppliersCard({
  variant,
  trendOpen,
  onToggleTrend,
  trendData,
  trendLoading,
  trendError,
}: {
  variant: SupplierSearchVariantResult
  trendOpen: boolean
  onToggleTrend: () => void
  trendData?: {
    date: string
    receivedAt: string
    unitCost: number
    quantity: number
    supplierId: string
    supplierName: string | null
    receiptNumber: string
  }[]
  trendLoading: boolean
  trendError: unknown
}) {
  const showMoney = variant.suppliers.some(
    (s) =>
      s.lastUnitCost !== undefined ||
      s.agreedUnitCost !== undefined ||
      s.weightedAverageCost !== undefined,
  )

  return (
    <section className="space-y-3 rounded-xl border border-slate-200 bg-white p-4 shadow-xs">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div>
          <div className="flex flex-wrap items-center gap-2">
            <Link
              to={`/catalog/products/${variant.productId}?variant=${variant.variantId}`}
              className="text-sm font-semibold text-merqo-700 hover:underline"
            >
              {variant.productName || variant.sku}
            </Link>
            <Badge tone="primary">{variant.sku}</Badge>
            {variant.variantLabel ? (
              <span className="text-xs text-slate-600">{variant.variantLabel}</span>
            ) : null}
            {!variant.variantActive ? <Badge tone="neutral">Inactive variant</Badge> : null}
          </div>
          {variant.productCode ? (
            <p className="font-mono text-xs text-slate-500">Code: {variant.productCode}</p>
          ) : null}
        </div>
        {showMoney ? (
          <Button variant="outline" size="sm" onClick={onToggleTrend}>
            {trendOpen ? 'Hide trend' : 'Price trend'}
          </Button>
        ) : null}
      </div>

      {variant.suppliers.length === 0 ? (
        <p className="text-xs text-slate-500">
          No supplier links or past purchases recorded for this variant yet.
        </p>
      ) : (
        <div className="overflow-x-auto">
          <table className="min-w-full divide-y divide-slate-200 text-left text-xs">
            <thead className="bg-slate-50 text-[11px] font-semibold tracking-wider text-slate-500 uppercase">
              <tr>
                <th className="px-3 py-2">Supplier</th>
                <th className="px-3 py-2">Last purchase</th>
                <th className="px-3 py-2 text-right">Qty (last / total)</th>
                {showMoney ? (
                  <>
                    <th className="px-3 py-2 text-right">Agreed</th>
                    <th className="px-3 py-2 text-right">Last cost</th>
                    <th className="px-3 py-2 text-right">Min / Max</th>
                    <th className="px-3 py-2 text-right">Weighted avg</th>
                    <th className="px-3 py-2 text-right">Change</th>
                  </>
                ) : null}
                <th className="px-3 py-2">Contact</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-100 bg-white">
              {variant.suppliers.map((sup) => (
                <SupplierComparisonRow
                  key={sup.supplierId}
                  sup={sup}
                  showMoney={showMoney}
                />
              ))}
            </tbody>
          </table>
        </div>
      )}

      {trendOpen && showMoney ? (
        <div>
          {trendLoading ? <Skeleton className="h-36 w-full rounded-xl" /> : null}
          {trendError ? <ErrorState title="Could not load price trend" error={trendError} /> : null}
          {trendData ? (
            <PriceTrendChart points={trendData} title={`Price trend · ${variant.sku}`} />
          ) : null}
        </div>
      ) : null}
    </section>
  )
}

function SupplierComparisonRow({
  sup,
  showMoney,
}: {
  sup: SupplierSearchComparison
  showMoney: boolean
}) {
  const change = sup.lastPriceChangePercent
  const arrow =
    change !== null && change !== undefined
      ? change > 0
        ? `↑ +${change.toFixed(2)}%`
        : change < 0
          ? `↓ ${change.toFixed(2)}%`
          : '0.00%'
      : '-'

  return (
    <tr className="hover:bg-slate-50/70">
      <td className="px-3 py-2.5">
        <div className="flex flex-wrap items-center gap-1.5">
          <Link
            to={`/suppliers/${sup.supplierId}`}
            className="font-semibold text-merqo-700 hover:underline"
          >
            {sup.supplierName}
          </Link>
          {sup.isPreferred ? <Badge tone="success">Preferred</Badge> : null}
          {!sup.isActive ? <Badge tone="neutral">Inactive</Badge> : null}
        </div>
        {sup.supplierSku ? (
          <span className="block font-mono text-[11px] text-slate-400">
            Sup SKU: {sup.supplierSku}
          </span>
        ) : null}
      </td>
      <td className="px-3 py-2.5 text-slate-700">
        {sup.statusLabel ? (
          <Badge tone="neutral">{sup.statusLabel}</Badge>
        ) : (
          <span>{formatDate(sup.lastPurchaseDate)}</span>
        )}
      </td>
      <td className="px-3 py-2.5 text-right tabular-nums text-slate-700">
        {sup.purchaseCount > 0
          ? `${formatQuantity(sup.lastQuantity)} / ${formatQuantity(sup.totalQuantity)} (${sup.purchaseCount}x)`
          : '-'}
      </td>
      {showMoney ? (
        <>
          <td className="px-3 py-2.5 text-right tabular-nums text-slate-700">
            {sup.agreedUnitCost !== null && sup.agreedUnitCost !== undefined
              ? formatMoney(sup.agreedUnitCost)
              : '-'}
          </td>
          <td className="px-3 py-2.5 text-right tabular-nums font-semibold text-slate-900">
            {sup.lastUnitCost !== null && sup.lastUnitCost !== undefined
              ? formatMoney(sup.lastUnitCost)
              : '-'}
          </td>
          <td className="px-3 py-2.5 text-right tabular-nums text-slate-600">
            {sup.minUnitCost !== null && sup.minUnitCost !== undefined
              ? `${formatMoney(sup.minUnitCost)} / ${formatMoney(sup.maxUnitCost)}`
              : '-'}
          </td>
          <td className="px-3 py-2.5 text-right tabular-nums text-slate-700">
            {sup.weightedAverageCost !== null && sup.weightedAverageCost !== undefined
              ? formatMoney(sup.weightedAverageCost)
              : '-'}
          </td>
          <td className="px-3 py-2.5 text-right">
            <div className="inline-flex items-center gap-1.5">
              <span
                className={`font-medium tabular-nums ${
                  change && change > 0
                    ? 'text-rose-700'
                    : change && change < 0
                      ? 'text-emerald-700'
                      : 'text-slate-500'
                }`}
              >
                {arrow}
              </span>
              {sup.priceRiseFlag ? <Badge tone="danger">Price rise</Badge> : null}
            </div>
          </td>
        </>
      ) : null}
      <td className="px-3 py-2.5">
        <SupplierContactLinks callUrl={sup.callUrl} whatsappUrl={sup.whatsappUrl} compact />
      </td>
    </tr>
  )
}
