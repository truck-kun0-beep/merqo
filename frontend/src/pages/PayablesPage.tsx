import { useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { Link } from 'react-router-dom'
import { fetchSupplierPayables, type SupplierPayableRow } from '../api/procurement'
import { formatDate, formatMoney } from '../lib/format'
import {
  DataTable,
  ErrorState,
  FormField,
  Input,
  PageHeader,
  Skeleton,
  StatusPill,
  type DataTableColumn,
} from '../components/ui'

/**
 * Supplier payables and 4-bucket FIFO aging summary screen.
 */
export default function PayablesPage() {
  const [q, setQ] = useState('')
  const [overdueOnly, setOverdueOnly] = useState(false)

  const payablesQuery = useQuery({
    queryKey: ['procurement', 'payables', overdueOnly, q],
    queryFn: () =>
      fetchSupplierPayables({
        overdueOnly,
        q: q.trim() || undefined,
      }),
  })

  const data = payablesQuery.data

  const columns: DataTableColumn<SupplierPayableRow>[] = [
    {
      key: 'supplierName',
      header: 'Supplier',
      sortable: true,
      sortValue: (r) => r.supplierName,
      render: (r) => (
        <div className="flex items-center gap-2">
          <Link
            to={`/suppliers/${r.supplierId}?tab=ledger`}
            className="font-semibold text-merqo-700 hover:underline"
          >
            {r.supplierName}
          </Link>
          {!r.isActive ? <StatusPill status="INACTIVE" /> : null}
        </div>
      ),
    },
    {
      key: 'terms',
      header: 'Terms',
      render: (r) => (
        <span className="text-xs text-slate-600">
          {r.paymentTermsDays !== null ? `${r.paymentTermsDays}d` : '0d'}
        </span>
      ),
    },
    {
      key: 'oldestUnpaidBillDate',
      header: 'Oldest bill',
      render: (r) => (
        <span className="text-xs text-slate-700">
          {r.oldestUnpaidBillDate ? formatDate(r.oldestUnpaidBillDate) : '-'}
        </span>
      ),
    },
    {
      key: 'notDue',
      header: 'Not due',
      align: 'right',
      render: (r) => <span className="tabular-nums">{formatMoney(r.notDue)}</span>,
    },
    {
      key: 'overdue1To30',
      header: '1–30d',
      align: 'right',
      render: (r) => <span className="tabular-nums">{formatMoney(r.overdue1To30)}</span>,
    },
    {
      key: 'overdue31To60',
      header: '31–60d',
      align: 'right',
      render: (r) => <span className="tabular-nums">{formatMoney(r.overdue31To60)}</span>,
    },
    {
      key: 'overdue61Plus',
      header: '61+d',
      align: 'right',
      render: (r) => <span className="tabular-nums">{formatMoney(r.overdue61Plus)}</span>,
    },
    {
      key: 'overdue',
      header: 'Overdue',
      align: 'right',
      render: (r) => (
        <span
          className={`font-semibold tabular-nums ${
            r.overdue > 0 ? 'text-rose-700' : 'text-slate-600'
          }`}
        >
          {formatMoney(r.overdue)}
        </span>
      ),
    },
    {
      key: 'advance',
      header: 'Advance',
      align: 'right',
      render: (r) => (
        <span
          className={`tabular-nums ${r.advance > 0 ? 'font-medium text-emerald-700' : 'text-slate-500'}`}
        >
          {formatMoney(r.advance)}
        </span>
      ),
    },
  ]

  return (
    <div className="space-y-6">
      <PageHeader
        breadcrumbs={[{ label: 'Suppliers', to: '/suppliers' }, { label: 'Payables' }]}
        title="Supplier payables"
        description={
          data
            ? `FIFO aging as of ${formatDate(data.asOfDate)} across ${data.totals.supplierCount} suppliers with open balances.`
            : 'Derived supplier payables, advances, and aging buckets.'
        }
      />

      {payablesQuery.isPending ? (
        <div role="status" aria-label="Loading payables" className="grid gap-3 sm:grid-cols-4">
          <Skeleton className="h-20 w-full rounded-xl" />
          <Skeleton className="h-20 w-full rounded-xl" />
          <Skeleton className="h-20 w-full rounded-xl" />
          <Skeleton className="h-20 w-full rounded-xl" />
        </div>
      ) : null}

      {data ? (
        <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-4">
          <SummaryCard
            label="Total payable"
            value={formatMoney(data.totals.payable)}
            sub={`Net: ${formatMoney(data.totals.netBalance)}`}
          />
          <SummaryCard
            label="Total overdue"
            value={formatMoney(data.totals.overdue)}
            sub={`${data.totals.overdueSupplierCount} suppliers overdue`}
            tone={data.totals.overdue > 0 ? 'danger' : 'default'}
          />
          <SummaryCard
            label="Total advance"
            value={formatMoney(data.totals.advance)}
            tone={data.totals.advance > 0 ? 'success' : 'default'}
          />
          <SummaryCard
            label="Aging breakdown"
            value={formatMoney(data.totals.notDue)}
            sub={`Not due · 1-30d ${formatMoney(data.totals.overdue1To30)} · 31-60d ${formatMoney(data.totals.overdue31To60)} · 61+d ${formatMoney(data.totals.overdue61Plus)}`}
          />
        </div>
      ) : null}

      <div className="flex flex-wrap items-end gap-4 rounded-xl border border-slate-200 bg-white p-4 shadow-xs">
        <FormField label="Filter supplier" className="w-full sm:min-w-[220px] sm:flex-1">
          <Input
            type="search"
            value={q}
            placeholder="Supplier name, business, or contact..."
            onChange={(e) => setQ(e.target.value)}
          />
        </FormField>
        <label className="inline-flex h-9 items-center gap-2 text-sm text-slate-700">
          <input
            type="checkbox"
            checked={overdueOnly}
            onChange={(e) => setOverdueOnly(e.target.checked)}
            className="h-4 w-4 rounded border-slate-300 accent-merqo-700"
          />
          Overdue only
        </label>
      </div>

      {payablesQuery.error ? (
        <ErrorState
          title="Could not load payables"
          error={payablesQuery.error}
          onRetry={() => payablesQuery.refetch()}
        />
      ) : data ? (
        <DataTable
          columns={columns}
          rows={data.suppliers}
          getRowKey={(r) => r.supplierId}
          emptyTitle="No matching supplier balances"
          emptyDescription="Suppliers with unpaid bills or advance balances will appear here."
        />
      ) : null}
    </div>
  )
}

function SummaryCard({
  label,
  value,
  sub,
  tone = 'default',
}: {
  label: string
  value: string
  sub?: string
  tone?: 'default' | 'danger' | 'success'
}) {
  const valueClass =
    tone === 'danger'
      ? 'text-rose-700'
      : tone === 'success'
        ? 'text-emerald-700'
        : 'text-slate-900'
  return (
    <div className="rounded-xl border border-slate-200 bg-white p-4 shadow-xs">
      <p className="text-[11px] font-semibold tracking-wider text-slate-500 uppercase">{label}</p>
      <p className={`mt-1 text-lg font-bold tabular-nums ${valueClass}`}>{value}</p>
      {sub ? <p className="mt-0.5 text-xs text-slate-500">{sub}</p> : null}
    </div>
  )
}
