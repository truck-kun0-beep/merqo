import { useState, type FormEvent } from 'react'
import { useQuery } from '@tanstack/react-query'
import { Link, useSearchParams } from 'react-router-dom'
import { fetchLocations } from '../api/business'
import {
  fetchPurchaseOrders,
  fetchSuppliers,
  type PurchaseOrderDto,
  type PurchaseOrderStatus,
} from '../api/procurement'
import { formatDate, formatMoney, formatQuantity } from '../lib/format'
import { hasLocationPermission } from '../lib/scopes'
import { useSession } from '../session/sessionContext'
import {
  Button,
  DataTable,
  ErrorState,
  FormField,
  Input,
  PageHeader,
  Select,
  StatusPill,
  type DataTableColumn,
} from '../components/ui'

const STATUS_TABS: { value: '' | PurchaseOrderStatus; label: string }[] = [
  { value: '', label: 'All' },
  { value: 'DRAFT', label: 'Draft' },
  { value: 'APPROVED', label: 'Approved' },
  { value: 'SENT', label: 'Sent' },
  { value: 'PARTIALLY_RECEIVED', label: 'Partially received' },
  { value: 'RECEIVED', label: 'Received' },
  { value: 'CLOSED_SHORT', label: 'Closed short' },
  { value: 'CANCELLED', label: 'Cancelled' },
]

/**
 * Purchase orders list screen with status tabs, supplier/destination/date filters,
 * and permission-aware money columns (receive-only users see no money).
 */
export default function PurchaseOrdersPage() {
  const { user, can } = useSession()
  const [searchParams, setSearchParams] = useSearchParams()

  const initialStatus = (searchParams.get('status') ?? '') as '' | PurchaseOrderStatus
  const [status, setStatus] = useState<'' | PurchaseOrderStatus>(initialStatus)
  const [search, setSearch] = useState('')
  const [appliedSearch, setAppliedSearch] = useState('')
  const [supplierId, setSupplierId] = useState('')
  const [destinationId, setDestinationId] = useState('')
  const [fromDate, setFromDate] = useState('')
  const [toDate, setToDate] = useState('')

  const canViewSuppliers = can('SUPPLIER_VIEW')
  const canCreatePo = can('PO_CREATE')
  const canQuickPurchase =
    user?.accountType === 'OWNER' ||
    (can('PO_CREATE') && can('PO_APPROVE') && hasLocationPermission(user, 'PO_RECEIVE'))

  const posQuery = useQuery({
    queryKey: [
      'procurement',
      'purchase-orders',
      status,
      supplierId,
      destinationId,
      appliedSearch,
      fromDate,
      toDate,
    ],
    queryFn: () =>
      fetchPurchaseOrders({
        status: status || undefined,
        supplierId: supplierId || undefined,
        destinationLocationId: destinationId || undefined,
        q: appliedSearch || undefined,
        fromDate: fromDate || undefined,
        toDate: toDate || undefined,
      }),
  })

  const suppliersQuery = useQuery({
    queryKey: ['procurement', 'suppliers', 'filter'],
    queryFn: () => fetchSuppliers({}),
    enabled: canViewSuppliers,
  })

  const locationsQuery = useQuery({
    queryKey: ['locations'],
    queryFn: fetchLocations,
    enabled: Boolean(user),
  })

  const rows = posQuery.data ?? []
  const showMoney = rows.some((r) => r.totalAmount !== undefined)

  function handleStatusSelect(next: '' | PurchaseOrderStatus) {
    setStatus(next)
    if (next) {
      setSearchParams({ status: next })
    } else {
      setSearchParams({})
    }
  }

  function handleSearchSubmit(event: FormEvent) {
    event.preventDefault()
    setAppliedSearch(search.trim())
  }

  const columns: DataTableColumn<PurchaseOrderDto>[] = [
    {
      key: 'poNumber',
      header: 'PO #',
      sortable: true,
      sortValue: (po) => po.poNumber,
      render: (po) => (
        <div>
          <Link
            to={`/purchase-orders/${po.id}`}
            className="font-mono text-xs font-semibold text-merqo-700 hover:underline"
          >
            {po.poNumber}
          </Link>
          <span className="block text-[11px] text-slate-400">{po.source}</span>
        </div>
      ),
    },
    {
      key: 'supplierName',
      header: 'Supplier',
      render: (po) => <span className="font-medium text-slate-900">{po.supplierName ?? '-'}</span>,
    },
    {
      key: 'destination',
      header: 'Destination',
      render: (po) => (
        <span className="text-xs text-slate-700">
          {po.destinationLocationName ?? po.destinationLocationCode ?? '-'}
        </span>
      ),
    },
    {
      key: 'status',
      header: 'Status',
      render: (po) => <StatusPill status={po.status} />,
    },
    {
      key: 'qty',
      header: 'Received / Ordered',
      align: 'right',
      render: (po) => (
        <span className="tabular-nums text-xs text-slate-700">
          {formatQuantity(po.totalReceivedQuantity)} / {formatQuantity(po.totalOrderedQuantity)}
        </span>
      ),
    },
    ...(showMoney
      ? [
          {
            key: 'totalAmount',
            header: 'Total',
            align: 'right' as const,
            render: (po: PurchaseOrderDto) => (
              <span className="tabular-nums font-semibold text-slate-900">
                {formatMoney(po.totalAmount)}
              </span>
            ),
          },
        ]
      : []),
    {
      key: 'expectedDate',
      header: 'Expected / Created',
      render: (po) => (
        <div className="text-xs text-slate-600">
          {po.expectedDate ? <span>Due {formatDate(po.expectedDate)}</span> : null}
          <span className="block text-[11px] text-slate-400">{formatDate(po.createdAt)}</span>
        </div>
      ),
    },
    {
      key: 'actions',
      header: 'Actions',
      render: (po) => (
        <div className="flex items-center gap-2">
          <Link
            to={`/purchase-orders/${po.id}`}
            className="text-xs font-semibold text-merqo-700 hover:underline"
          >
            Open
          </Link>
          {po.isReceivable && hasLocationPermission(user, 'PO_RECEIVE', po.destinationLocationId) ? (
            <Link
              to={`/purchase-orders/${po.id}/receive`}
              className="text-xs font-semibold text-emerald-700 hover:underline"
            >
              Receive
            </Link>
          ) : null}
        </div>
      ),
    },
  ]

  return (
    <div className="space-y-6">
      <PageHeader
        title="Purchase orders"
        description="Create, approve, send, and receive supplier purchase orders."
        actions={
          <div className="flex flex-wrap items-center gap-2">
            {canCreatePo ? (
              <Link
                to="/procurement/restock-suggestions"
                className="inline-flex h-9 items-center rounded-md border border-slate-300 bg-white px-4 text-sm font-medium text-slate-700 shadow-xs hover:bg-slate-50"
              >
                Restock suggestions
              </Link>
            ) : null}
            {canQuickPurchase ? (
              <Link
                to="/purchase-orders/quick"
                className="inline-flex h-9 items-center rounded-md border border-slate-300 bg-white px-4 text-sm font-medium text-slate-700 shadow-xs hover:bg-slate-50"
              >
                Quick purchase
              </Link>
            ) : null}
            {canCreatePo ? (
              <Link
                to="/purchase-orders/new"
                className="inline-flex h-9 items-center rounded-md bg-merqo-700 px-4 text-sm font-medium text-white shadow-xs hover:bg-merqo-800"
              >
                New purchase order
              </Link>
            ) : null}
          </div>
        }
      />

      <div className="flex flex-wrap gap-1 border-b border-slate-200 pb-2">
        {STATUS_TABS.map((tab) => {
          const active = status === tab.value
          return (
            <button
              key={tab.label}
              type="button"
              onClick={() => handleStatusSelect(tab.value)}
              className={`rounded-lg px-3 py-1.5 text-xs font-medium transition-colors ${
                active
                  ? 'bg-merqo-700 text-white'
                  : 'bg-white text-slate-600 hover:bg-slate-100 hover:text-slate-900'
              }`}
            >
              {tab.label}
            </button>
          )
        })}
      </div>

      <div className="flex flex-wrap items-end gap-3 rounded-xl border border-slate-200 bg-white p-4 shadow-xs">
        <form onSubmit={handleSearchSubmit} className="flex w-full min-w-0 flex-wrap items-end gap-2 sm:min-w-[220px] sm:flex-1">
          <FormField label="Search PO or product" className="flex-1">
            <Input
              type="search"
              value={search}
              placeholder="PO-000001, product name, or SKU..."
              onChange={(e) => setSearch(e.target.value)}
            />
          </FormField>
          <Button type="submit" variant="outline">
            Search
          </Button>
        </form>

        {canViewSuppliers ? (
          <FormField label="Supplier" className="w-full sm:w-48">
            <Select value={supplierId} onChange={(e) => setSupplierId(e.target.value)}>
              <option value="">All suppliers</option>
              {(suppliersQuery.data ?? []).map((s) => (
                <option key={s.id} value={s.id}>
                  {s.name}
                </option>
              ))}
            </Select>
          </FormField>
        ) : null}

        <FormField label="Destination" className="w-full sm:w-44">
          <Select value={destinationId} onChange={(e) => setDestinationId(e.target.value)}>
            <option value="">All locations</option>
            {(locationsQuery.data ?? []).map((loc) => (
              <option key={loc.id} value={loc.id}>
                {loc.name}
              </option>
            ))}
          </Select>
        </FormField>

        <FormField label="From">
          <Input type="date" value={fromDate} onChange={(e) => setFromDate(e.target.value)} />
        </FormField>

        <FormField label="To">
          <Input type="date" value={toDate} onChange={(e) => setToDate(e.target.value)} />
        </FormField>
      </div>

      {posQuery.error ? (
        <ErrorState
          title="Could not load purchase orders"
          error={posQuery.error}
          onRetry={() => posQuery.refetch()}
        />
      ) : (
        <DataTable
          columns={columns}
          rows={rows}
          getRowKey={(po) => po.id}
          isLoading={posQuery.isPending}
          emptyTitle="No purchase orders"
          emptyDescription={
            status || appliedSearch || supplierId || destinationId || fromDate || toDate
              ? 'No purchase orders match the active filters.'
              : 'Create a purchase order or check restock suggestions to replenish stock.'
          }
          emptyAction={
            status || appliedSearch || supplierId || destinationId || fromDate || toDate ? (
              <Button
                variant="outline"
                onClick={() => {
                  handleStatusSelect('')
                  setSearch('')
                  setAppliedSearch('')
                  setSupplierId('')
                  setDestinationId('')
                  setFromDate('')
                  setToDate('')
                }}
              >
                Clear filters
              </Button>
            ) : canCreatePo ? (
              <Link
                to="/purchase-orders/new"
                className="inline-flex h-9 items-center rounded-md bg-merqo-700 px-4 text-sm font-medium text-white shadow-xs hover:bg-merqo-800"
              >
                New purchase order
              </Link>
            ) : (
              <Link
                to="/suppliers"
                className="inline-flex h-9 items-center rounded-md border border-slate-300 bg-white px-4 text-sm font-medium text-slate-700 shadow-xs hover:bg-slate-50"
              >
                View suppliers
              </Link>
            )
          }
        />
      )}
    </div>
  )
}
