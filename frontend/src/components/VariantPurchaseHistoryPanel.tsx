import { useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { Link } from 'react-router-dom'
import type { VariantSummary } from '../api/models'
import { fetchVariantPurchaseHistory, type PurchaseHistoryRow } from '../api/procurement'
import { formatDate, formatMoney, formatQuantity } from '../lib/format'
import { PriceTrendChart } from './PriceTrendChart'
import {
  Badge,
  DataTable,
  ErrorState,
  Select,
  Skeleton,
  type DataTableColumn,
} from './ui'

/**
 * Purchase history panel rendered on ProductDetailPage when caller holds `SUPPLIER_VIEW`.
 * Money stats, trend chart, and unit cost columns appear only when present in the API response.
 */
export function VariantPurchaseHistoryPanel({
  variants,
  initialVariantId,
}: {
  variants: VariantSummary[]
  initialVariantId?: string | null
}) {
  const defaultVariantId =
    initialVariantId && variants.some((v) => v.id === initialVariantId)
      ? initialVariantId
      : (variants[0]?.id ?? '')
  const [selectedVariantId, setSelectedVariantId] = useState(defaultVariantId)
  const [page, setPage] = useState(0)

  const activeVariantId =
    selectedVariantId && variants.some((v) => v.id === selectedVariantId)
      ? selectedVariantId
      : (variants[0]?.id ?? '')

  const historyQuery = useQuery({
    queryKey: ['procurement', 'variant-history', activeVariantId, page],
    queryFn: () => fetchVariantPurchaseHistory(activeVariantId, { page, size: 10 }),
    enabled: Boolean(activeVariantId),
  })

  if (variants.length === 0) {
    return null
  }

  const data = historyQuery.data
  const items = data?.items ?? []
  const showMoney = Boolean(data?.stats) || items.some((r) => r.unitCost !== undefined)

  const columns: DataTableColumn<PurchaseHistoryRow>[] = [
    {
      key: 'purchaseDate',
      header: 'Date',
      render: (r) => <span className="text-slate-700">{formatDate(r.purchaseDate)}</span>,
    },
    {
      key: 'supplierName',
      header: 'Supplier',
      render: (r) => (
        <Link
          to={`/suppliers/${r.supplierId}`}
          className="font-medium text-merqo-700 hover:underline"
        >
          {r.supplierName ?? 'Supplier'}
        </Link>
      ),
    },
    {
      key: 'poNumber',
      header: 'PO / Receipt',
      render: (r) => (
        <span className="font-mono text-xs text-slate-600">
          {r.poNumber ? `${r.poNumber} · ` : ''}
          {r.receiptNumber}
        </span>
      ),
    },
    {
      key: 'quantity',
      header: 'Qty',
      align: 'right',
      render: (r) => <span className="tabular-nums">{formatQuantity(r.quantity)}</span>,
    },
    ...(showMoney
      ? [
          {
            key: 'unitCost',
            header: 'Unit cost',
            align: 'right' as const,
            render: (r: PurchaseHistoryRow) => (
              <MoneyTextOrDash amount={r.unitCost} className="font-semibold text-slate-900" />
            ),
          },
          {
            key: 'change',
            header: 'Change',
            align: 'right' as const,
            render: (r: PurchaseHistoryRow) => (
              <div className="inline-flex items-center gap-1.5">
                {r.changePercent !== null && r.changePercent !== undefined ? (
                  <span
                    className={`text-xs font-medium tabular-nums ${
                      r.changePercent > 0
                        ? 'text-rose-700'
                        : r.changePercent < 0
                          ? 'text-emerald-700'
                          : 'text-slate-500'
                    }`}
                  >
                    {r.changePercent > 0 ? `+${r.changePercent.toFixed(2)}%` : `${r.changePercent.toFixed(2)}%`}
                  </span>
                ) : (
                  <span className="text-xs text-slate-400">-</span>
                )}
                {r.priceRiseFlag ? <Badge tone="danger">Rise</Badge> : null}
              </div>
            ),
          },
        ]
      : []),
  ]

  return (
    <section className="space-y-4 rounded-xl border border-slate-200 bg-white p-5 shadow-xs">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h2 className="text-base font-semibold text-slate-900">Purchase history</h2>
          <p className="text-xs text-slate-500">
            Historical supplier receipts and cost trend for the selected variant.
          </p>
        </div>
        <Select
          aria-label="Select variant for purchase history"
          value={activeVariantId}
          onChange={(e) => {
            setSelectedVariantId(e.target.value)
            setPage(0)
          }}
          className="w-full sm:w-64"
        >
          {variants.map((v) => (
            <option key={v.id} value={v.id}>
              {v.sku}
              {[v.color, v.size].filter(Boolean).length
                ? ` (${[v.color, v.size].filter(Boolean).join(' / ')})`
                : ''}
            </option>
          ))}
        </Select>
      </div>

      {historyQuery.isPending ? <Skeleton className="h-32 w-full rounded-xl" /> : null}

      {historyQuery.error ? (
        <ErrorState
          title="Could not load purchase history"
          error={historyQuery.error}
          onRetry={() => historyQuery.refetch()}
        />
      ) : null}

      {data?.stats ? (
        <div className="grid gap-3 sm:grid-cols-4">
          <StatTile
            label="Last purchase"
            value={formatMoney(data.stats.lastUnitCost) || '-'}
            sub={
              data.stats.lastPurchaseDate
                ? `${formatDate(data.stats.lastPurchaseDate)}${
                    data.stats.lastSupplierName ? ` · ${data.stats.lastSupplierName}` : ''
                  }`
                : undefined
            }
          />
          <StatTile
            label="Weighted avg"
            value={formatMoney(data.stats.weightedAverageCost) || '-'}
            sub={`${formatQuantity(data.stats.totalQuantity)} units (${data.stats.purchaseCount} receipts)`}
          />
          <StatTile label="Min cost" value={formatMoney(data.stats.minUnitCost) || '-'} />
          <StatTile label="Max cost" value={formatMoney(data.stats.maxUnitCost) || '-'} />
        </div>
      ) : null}

      {data?.trend && data.trend.length > 0 ? <PriceTrendChart points={data.trend} /> : null}

      {data ? (
        <DataTable
          columns={columns}
          rows={items}
          getRowKey={(r) => r.id}
          emptyTitle="No purchases recorded"
          emptyDescription="Receipts for this variant will appear here once goods are received."
          pagination={{
            page: data.page,
            totalPages: data.totalPages,
            totalItems: data.totalItems,
            pageSize: data.size,
            onPageChange: setPage,
          }}
        />
      ) : null}
    </section>
  )
}

function MoneyTextOrDash({
  amount,
  className,
}: {
  amount: number | undefined
  className?: string
}) {
  if (amount === undefined || amount === null) {
    return <span className="text-slate-400">-</span>
  }
  return <span className={`tabular-nums ${className ?? ''}`}>{formatMoney(amount)}</span>
}

function StatTile({ label, value, sub }: { label: string; value: string; sub?: string }) {
  return (
    <div className="rounded-lg border border-slate-200 bg-slate-50 px-3.5 py-2.5">
      <p className="text-[11px] font-semibold tracking-wider text-slate-500 uppercase">{label}</p>
      <p className="mt-0.5 text-sm font-bold text-slate-900 tabular-nums">{value}</p>
      {sub ? <p className="mt-0.5 text-[11px] text-slate-500">{sub}</p> : null}
    </div>
  )
}
