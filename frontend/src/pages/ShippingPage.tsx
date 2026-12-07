import { useState } from 'react'
import { Link, useSearchParams } from 'react-router-dom'
import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { fetchOrders, type OrderSummaryView } from '../api/orders'
import {
  fetchShippingExceptions,
  fetchShippingSummary,
  fetchShipments,
  markOrderReady,
  refreshCourierLocations,
  refreshShipment,
  type CourierPartner,
  type ShipmentListItemView,
  type ShipmentQueueGroup,
  type ShippingExceptionItemView,
} from '../api/shipping'
import {
  Badge,
  Button,
  DataTable,
  DateText,
  EmptyState,
  ErrorState,
  Input,
  MoneyText,
  PageHeader,
  Pagination,
  Select,
  Skeleton,
  StatusPill,
  useToast,
  type DataTableColumn,
} from '../components/ui'
import { useSession } from '../session/sessionContext'

type ShippingTabKey = 'ready' | 'in_transit' | 'delivered' | 'returns' | 'exceptions'

const TAB_LABELS: Array<{ key: ShippingTabKey; label: string }> = [
  { key: 'ready', label: 'Ready to ship' },
  { key: 'in_transit', label: 'In transit' },
  { key: 'delivered', label: 'Delivered' },
  { key: 'returns', label: 'Returns' },
  { key: 'exceptions', label: 'Exceptions' },
]

function normalizeTab(raw: string | null): ShippingTabKey {
  if (raw === 'in_transit' || raw === 'delivered' || raw === 'returns' || raw === 'exceptions') {
    return raw
  }
  return 'ready'
}

export default function ShippingPage() {
  const { user, can } = useSession()
  const [searchParams, setSearchParams] = useSearchParams()
  const queryClient = useQueryClient()
  const { toast } = useToast()

  const activeTab = normalizeTab(searchParams.get('tab'))
  const isOwner = user?.accountType === 'OWNER'

  const summaryQuery = useQuery({
    queryKey: ['shipping', 'summary'],
    queryFn: fetchShippingSummary,
  })

  const refreshHubsMutation = useMutation({
    mutationFn: () => refreshCourierLocations('PATHAO'),
    onSuccess: (res) => {
      queryClient.invalidateQueries({ queryKey: ['shipping'] })
      toast({
        title: `Pathao location cache refreshed (${res.written} entries)`,
        tone: 'success',
      })
    },
  })

  const summary = summaryQuery.data

  function selectTab(tab: ShippingTabKey) {
    setSearchParams({ tab })
  }

  return (
    <div className="space-y-6">
      <PageHeader
        title="Shipping"
        description="Warehouse dispatch queue, Pathao & Steadfast parcel tracking, returns to origin, and exceptions."
        actions={
          isOwner ? (
            <Button
              size="sm"
              variant="outline"
              onClick={() => refreshHubsMutation.mutate()}
              isLoading={refreshHubsMutation.isPending}
            >
              Refresh Pathao hubs
            </Button>
          ) : null
        }
      />

      {refreshHubsMutation.isError ? (
        <ErrorState title="Could not refresh Pathao locations" error={refreshHubsMutation.error} />
      ) : null}

      <section aria-label="Shipping summary metrics" className="grid gap-3 sm:grid-cols-3 lg:grid-cols-6">
        <MetricCard label="Confirmed" value={summary?.confirmedOrders} />
        <MetricCard label="Ready to ship" value={summary?.readyToShipOrders} />
        <MetricCard label="In transit" value={summary?.inTransitShipments} />
        <MetricCard label="Delivered" value={summary?.deliveredShipments} />
        <MetricCard label="Returns open" value={summary?.returnsAwaitingReceipt} />
        <MetricCard
          label="Exceptions"
          value={summary?.exceptionsCount}
          hint={summary?.staleCount ? `${summary.staleCount} stale` : undefined}
          highlight={Boolean(summary && summary.exceptionsCount > 0)}
        />
      </section>

      <div role="tablist" aria-label="Shipping queues" className="flex flex-wrap gap-1.5 border-b border-slate-200 pb-2">
        {TAB_LABELS.map((t) => {
          const selected = activeTab === t.key
          return (
            <button
              key={t.key}
              type="button"
              role="tab"
              aria-selected={selected}
              onClick={() => selectTab(t.key)}
              className={[
                'rounded-lg px-3.5 py-2 text-xs font-semibold transition-colors',
                selected
                  ? 'bg-merqo-700 text-white'
                  : 'bg-white text-slate-600 hover:bg-slate-100 hover:text-slate-900',
              ].join(' ')}
            >
              {t.label}
              {t.key === 'ready' && summary ? ` (${summary.readyToShipOrders})` : ''}
              {t.key === 'in_transit' && summary ? ` (${summary.inTransitShipments})` : ''}
              {t.key === 'delivered' && summary ? ` (${summary.deliveredShipments})` : ''}
              {t.key === 'returns' && summary ? ` (${summary.returnsAwaitingReceipt})` : ''}
              {t.key === 'exceptions' && summary ? ` (${summary.exceptionsCount})` : ''}
            </button>
          )
        })}
      </div>

      {activeTab === 'ready' ? <ReadyQueueTab canBook={can('SHIPMENT_BOOK')} /> : null}
      {activeTab === 'in_transit' ? (
        <ShipmentGroupTab group="IN_TRANSIT" canUpdate={can('SHIPMENT_UPDATE')} />
      ) : null}
      {activeTab === 'delivered' ? (
        <ShipmentGroupTab group="DELIVERED" canUpdate={can('SHIPMENT_UPDATE')} />
      ) : null}
      {activeTab === 'returns' ? (
        <ShipmentGroupTab group="RETURNS" canUpdate={can('SHIPMENT_UPDATE')} />
      ) : null}
      {activeTab === 'exceptions' ? <ExceptionsTab /> : null}
    </div>
  )
}

function MetricCard({
  label,
  value,
  hint,
  highlight = false,
}: {
  label: string
  value: number | undefined
  hint?: string
  highlight?: boolean
}) {
  return (
    <div
      className={[
        'rounded-xl border bg-white p-4 shadow-xs',
        highlight ? 'border-amber-300 bg-amber-50/40' : 'border-slate-200',
      ].join(' ')}
    >
      <p className="text-[11px] font-semibold tracking-wide text-slate-500 uppercase">{label}</p>
      <p className="mt-1 text-xl font-bold text-slate-900 tabular-nums">{value ?? '—'}</p>
      {hint ? <p className="mt-0.5 text-[11px] text-amber-800">{hint}</p> : null}
    </div>
  )
}

function ReadyQueueTab({ canBook }: { canBook: boolean }) {
  const queryClient = useQueryClient()
  const { toast } = useToast()
  const [statusFilter, setStatusFilter] = useState<'READY_TO_SHIP' | 'CONFIRMED'>('READY_TO_SHIP')
  const [q, setQ] = useState('')
  const [page, setPage] = useState(0)

  const ordersQuery = useQuery({
    queryKey: ['shipping', 'ready-orders', statusFilter, q, page],
    queryFn: () => fetchOrders({ status: statusFilter, q, page, size: 20 }),
    placeholderData: keepPreviousData,
  })

  const markReadyMutation = useMutation({
    mutationFn: (orderId: string) => markOrderReady(orderId),
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ['shipping'] })
      queryClient.invalidateQueries({ queryKey: ['orders'] })
      toast({ title: 'Order marked ready to ship', tone: 'success' })
    },
  })

  const rows = ordersQuery.data?.items ?? []

  const columns: DataTableColumn<OrderSummaryView>[] = [
    {
      key: 'orderNumber',
      header: 'Order',
      render: (row) => (
        <div>
          <Link
            to={`/orders/${row.id}`}
            className="font-mono text-xs font-semibold text-merqo-700 hover:underline"
          >
            {row.orderNumber}
          </Link>
          <p className="text-xs text-slate-500">
            <DateText value={row.createdAt} withTime />
          </p>
        </div>
      ),
    },
    {
      key: 'customer',
      header: 'Recipient',
      render: (row) => (
        <div className="text-xs">
          <p className="font-medium text-slate-900">{row.customerName}</p>
          <p className="font-mono text-slate-500">{row.phoneNormalized ?? row.phoneRaw}</p>
          {row.district ? <p className="text-slate-500">{row.district}</p> : null}
        </div>
      ),
    },
    {
      key: 'status',
      header: 'Status',
      render: (row) => <StatusPill status={row.status} />,
    },
    {
      key: 'payment',
      header: 'COD / Mode',
      align: 'right',
      render: (row) => (
        <div className="text-xs">
          <MoneyText amount={row.codAmount} className="font-semibold text-slate-900" />
          <p className="text-[11px] text-slate-500">{row.paymentMode}</p>
        </div>
      ),
    },
    {
      key: 'action',
      header: 'Action',
      align: 'right',
      render: (row) => (
        <div className="flex justify-end gap-2">
          {row.status === 'CONFIRMED' && canBook ? (
            <Button
              size="sm"
              variant="outline"
              onClick={() => markReadyMutation.mutate(row.id)}
              isLoading={markReadyMutation.isPending && markReadyMutation.variables === row.id}
            >
              Mark ready
            </Button>
          ) : null}
          <Link
            to={`/orders/${row.id}`}
            className="inline-flex items-center rounded-lg border border-slate-200 bg-white px-2.5 py-1.5 text-xs font-semibold text-slate-700 hover:bg-slate-50"
          >
            {row.status === 'READY_TO_SHIP' ? 'Book / Open' : 'Open order'}
          </Link>
        </div>
      ),
    },
  ]

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center gap-3 rounded-xl border border-slate-200 bg-white p-4 shadow-xs">
        <Select
          aria-label="Ready queue status"
          value={statusFilter}
          onChange={(e) => {
            setStatusFilter(e.target.value as 'READY_TO_SHIP' | 'CONFIRMED')
            setPage(0)
          }}
        >
          <option value="READY_TO_SHIP">Ready to ship</option>
          <option value="CONFIRMED">Confirmed (awaiting ready)</option>
        </Select>
        <Input
          aria-label="Search ready orders"
          value={q}
          onChange={(e) => {
            setQ(e.target.value)
            setPage(0)
          }}
          placeholder="Search order #, customer, phone..."
          className="max-w-xs"
        />
      </div>

      {markReadyMutation.isError ? (
        <ErrorState title="Could not mark order ready" error={markReadyMutation.error} />
      ) : null}

      {ordersQuery.isPending ? (
        <Skeleton className="h-48 w-full rounded-xl" />
      ) : ordersQuery.error ? (
        <ErrorState
          title="Could not load ready queue"
          error={ordersQuery.error}
          onRetry={() => ordersQuery.refetch()}
        />
      ) : rows.length === 0 ? (
        <EmptyState
          title="No orders in this queue"
          description={
            statusFilter === 'READY_TO_SHIP'
              ? 'Confirmed orders appear here once marked ready to ship.'
              : 'No confirmed orders awaiting dispatch preparation.'
          }
          action={
            <Link
              to="/orders"
              className="inline-flex h-8 items-center rounded-md border border-slate-300 bg-white px-3 text-xs font-medium text-slate-700 shadow-xs hover:bg-slate-50"
            >
              Open Online orders
            </Link>
          }
        />
      ) : (
        <>
          <DataTable columns={columns} rows={rows} getRowKey={(r) => r.id} />
          <Pagination
            page={ordersQuery.data?.page ?? 0}
            totalPages={ordersQuery.data?.totalPages ?? 1}
            totalItems={ordersQuery.data?.totalItems ?? rows.length}
            onPageChange={setPage}
          />
        </>
      )}
    </div>
  )
}

function ShipmentGroupTab({
  group,
  canUpdate,
}: {
  group: ShipmentQueueGroup
  canUpdate: boolean
}) {
  const queryClient = useQueryClient()
  const { toast } = useToast()

  const [courier, setCourier] = useState<CourierPartner | ''>('')
  const [orderNumber, setOrderNumber] = useState('')
  const [consignmentId, setConsignmentId] = useState('')
  const [phone, setPhone] = useState('')
  const [staleOnly, setStaleOnly] = useState(false)
  const [fromDate, setFromDate] = useState('')
  const [toDate, setToDate] = useState('')
  const [page, setPage] = useState(0)

  const listQuery = useQuery({
    queryKey: [
      'shipments',
      'list',
      group,
      courier,
      orderNumber,
      consignmentId,
      phone,
      staleOnly,
      fromDate,
      toDate,
      page,
    ],
    queryFn: () =>
      fetchShipments({
        group,
        courier,
        orderNumber,
        consignmentId,
        phone,
        staleOnly,
        fromDate,
        toDate,
        page,
        size: 20,
      }),
    placeholderData: keepPreviousData,
  })

  const refreshMutation = useMutation({
    mutationFn: (shipmentId: string) => refreshShipment(shipmentId),
    onSuccess: (updated) => {
      queryClient.invalidateQueries({ queryKey: ['shipments'] })
      queryClient.invalidateQueries({ queryKey: ['shipping'] })
      toast({ title: `${updated.shipmentNumber} refreshed: ${updated.status}`, tone: 'success' })
    },
  })

  const rows = listQuery.data?.items ?? []

  const columns: DataTableColumn<ShipmentListItemView>[] = [
    {
      key: 'shipment',
      header: 'Parcel',
      render: (row) => (
        <div className="text-xs">
          <div className="flex flex-wrap items-center gap-1.5">
            <span className="font-mono font-semibold text-slate-900">{row.shipmentNumber}</span>
            <Badge tone="neutral">{row.courier}</Badge>
          </div>
          <p className="font-mono text-slate-600">{row.consignmentId}</p>
        </div>
      ),
    },
    {
      key: 'order',
      header: 'Order & Recipient',
      render: (row) => (
        <div className="text-xs">
          <Link
            to={`/orders/${row.orderId}`}
            className="font-mono font-semibold text-merqo-700 hover:underline"
          >
            {row.orderNumber}
          </Link>
          <p className="text-slate-700">{row.recipientName}</p>
          <p className="font-mono text-slate-500">{row.recipientPhone}</p>
        </div>
      ),
    },
    {
      key: 'status',
      header: 'Status',
      render: (row) => (
        <div className="space-y-1 text-xs">
          <div className="flex flex-wrap items-center gap-1">
            {row.status ? <StatusPill status={row.status} /> : null}
            <StatusPill status={row.orderStatus} />
          </div>
          <div className="flex flex-wrap gap-1">
            {row.stale ? <Badge tone="danger">Stale</Badge> : null}
            {row.needsReview ? <Badge tone="warning">Review</Badge> : null}
            {row.collectedMismatch ? <Badge tone="danger">COD mismatch</Badge> : null}
            {row.returnPending ? (
              <Badge tone="warning">{row.outstandingReturnQuantity} unit(s) return open</Badge>
            ) : null}
          </div>
        </div>
      ),
    },
    {
      key: 'cod',
      header: 'Server COD',
      align: 'right',
      render: (row) => <MoneyText amount={row.codAmount} className="text-xs font-semibold" />,
    },
    {
      key: 'updated',
      header: 'Latest event',
      render: (row) => (
        <DateText value={row.latestEventAt} withTime className="text-xs text-slate-600" />
      ),
    },
    {
      key: 'actions',
      header: 'Actions',
      align: 'right',
      render: (row) => (
        <div className="flex justify-end gap-2">
          {canUpdate && group === 'IN_TRANSIT' ? (
            <Button
              size="sm"
              variant="outline"
              onClick={() => refreshMutation.mutate(row.shipmentId)}
              isLoading={refreshMutation.isPending && refreshMutation.variables === row.shipmentId}
            >
              Refresh
            </Button>
          ) : null}
          {group === 'DELIVERED' && Number(row.codAmount) > 0 ? (
            <Link
              to="/payments?tab=cod"
              className="inline-flex items-center rounded-lg border border-slate-200 bg-white px-2.5 py-1.5 text-xs font-semibold text-slate-700 hover:bg-slate-50"
            >
              COD settle
            </Link>
          ) : null}
          <Link
            to={`/orders/${row.orderId}`}
            className="inline-flex items-center rounded-lg border border-slate-200 bg-white px-2.5 py-1.5 text-xs font-semibold text-merqo-700 hover:bg-slate-50"
          >
            {group === 'RETURNS' && row.returnPending ? 'Receive return' : 'View'}
          </Link>
        </div>
      ),
    },
  ]

  return (
    <div className="space-y-4">
      <div className="grid gap-3 rounded-xl border border-slate-200 bg-white p-4 shadow-xs sm:grid-cols-6">
        <Select
          aria-label="Filter courier"
          value={courier}
          onChange={(e) => {
            setCourier(e.target.value as CourierPartner | '')
            setPage(0)
          }}
        >
          <option value="">All couriers</option>
          <option value="PATHAO">Pathao</option>
          <option value="STEADFAST">Steadfast</option>
        </Select>
        <Input
          aria-label="Filter order number"
          value={orderNumber}
          onChange={(e) => {
            setOrderNumber(e.target.value)
            setPage(0)
          }}
          placeholder="Order #..."
        />
        <Input
          aria-label="Filter consignment ID"
          value={consignmentId}
          onChange={(e) => {
            setConsignmentId(e.target.value)
            setPage(0)
          }}
          placeholder="Consignment ID..."
        />
        <Input
          aria-label="Filter recipient phone"
          value={phone}
          onChange={(e) => {
            setPhone(e.target.value)
            setPage(0)
          }}
          placeholder="Phone..."
        />
        <Input
          aria-label="Booked from date"
          type="date"
          value={fromDate}
          onChange={(e) => {
            setFromDate(e.target.value)
            setPage(0)
          }}
        />
        <Input
          aria-label="Booked to date"
          type="date"
          value={toDate}
          onChange={(e) => {
            setToDate(e.target.value)
            setPage(0)
          }}
        />
        {group === 'IN_TRANSIT' ? (
          <label className="flex items-center gap-2 text-xs font-medium text-slate-700 sm:col-span-2">
            <input
              type="checkbox"
              checked={staleOnly}
              onChange={(e) => {
                setStaleOnly(e.target.checked)
                setPage(0)
              }}
            />
            Show stale parcels only
          </label>
        ) : null}
      </div>

      {refreshMutation.isError ? (
        <ErrorState title="Could not refresh parcel" error={refreshMutation.error} />
      ) : null}

      {listQuery.isPending ? (
        <Skeleton className="h-56 w-full rounded-xl" />
      ) : listQuery.error ? (
        <ErrorState
          title="Could not load shipments"
          error={listQuery.error}
          onRetry={() => listQuery.refetch()}
        />
      ) : rows.length === 0 ? (
        <EmptyState
          title="No shipments in this tab"
          description="Book parcels from Confirmed / Ready orders or adjust filters."
          action={
            courier || orderNumber || consignmentId || phone || staleOnly || fromDate || toDate ? (
              <Button
                size="sm"
                variant="outline"
                onClick={() => {
                  setCourier('')
                  setOrderNumber('')
                  setConsignmentId('')
                  setPhone('')
                  setStaleOnly(false)
                  setFromDate('')
                  setToDate('')
                  setPage(0)
                }}
              >
                Clear filters
              </Button>
            ) : (
              <Link
                to="/orders"
                className="inline-flex h-8 items-center rounded-md border border-slate-300 bg-white px-3 text-xs font-medium text-slate-700 shadow-xs hover:bg-slate-50"
              >
                Open Online orders
              </Link>
            )
          }
        />
      ) : (
        <>
          <DataTable columns={columns} rows={rows} getRowKey={(r) => r.shipmentId} />
          <Pagination
            page={listQuery.data?.page ?? 0}
            totalPages={listQuery.data?.totalPages ?? 1}
            totalItems={listQuery.data?.totalItems ?? rows.length}
            onPageChange={setPage}
          />
        </>
      )}
    </div>
  )
}

function ExceptionsTab() {
  const exceptionsQuery = useQuery({
    queryKey: ['shipping', 'exceptions'],
    queryFn: fetchShippingExceptions,
  })

  if (exceptionsQuery.isPending) {
    return <Skeleton className="h-64 w-full rounded-xl" />
  }

  if (exceptionsQuery.error || !exceptionsQuery.data) {
    return (
      <ErrorState
        title="Could not load shipping exceptions"
        error={exceptionsQuery.error}
        onRetry={() => exceptionsQuery.refetch()}
      />
    )
  }

  const data = exceptionsQuery.data
  if (data.totalCount === 0) {
    return (
      <EmptyState
        title="No shipping exceptions"
        description="No uncertain bookings, stale parcels, partial deliveries, COD mismatches, or pending returns need attention."
      />
    )
  }

  const sections: Array<{ title: string; items: ShippingExceptionItemView[] }> = [
    { title: 'Failed or unknown courier bookings', items: data.failedOrUnknownBookings },
    { title: 'Needs review / partial delivery', items: data.needsReviewShipments },
    { title: 'Collected COD mismatches', items: data.collectedMismatchShipments },
    { title: 'Unknown courier status', items: data.unknownStatusShipments },
    { title: 'Stale active parcels', items: data.staleShipments },
    { title: 'Refused / partial returns awaiting warehouse receipt', items: data.awaitingReturnReceipts },
  ].filter((s) => s.items.length > 0)

  return (
    <div className="space-y-4">
      {sections.map((section) => (
        <section
          key={section.title}
          className="overflow-hidden rounded-xl border border-slate-200 bg-white shadow-xs"
        >
          <div className="flex items-center justify-between border-b border-slate-100 bg-slate-50 px-5 py-3">
            <h2 className="text-sm font-semibold text-slate-900">{section.title}</h2>
            <Badge tone="warning">{section.items.length}</Badge>
          </div>
          <ul className="divide-y divide-slate-100 text-xs">
            {section.items.map((item, idx) => (
              <li
                key={`${item.type}-${item.orderId}-${item.shipmentId ?? idx}`}
                className="flex flex-wrap items-center justify-between gap-3 px-5 py-3"
              >
                <div className="space-y-0.5">
                  <div className="flex flex-wrap items-center gap-2">
                    <Link
                      to={`/orders/${item.orderId}`}
                      className="font-mono font-semibold text-merqo-700 hover:underline"
                    >
                      {item.orderNumber}
                    </Link>
                    <Badge tone="neutral">{item.courier}</Badge>
                    {item.shipmentStatus ? <StatusPill status={item.shipmentStatus} /> : null}
                    {item.rawStatus ? (
                      <span className="text-slate-500">({item.rawStatus})</span>
                    ) : null}
                  </div>
                  <p className="text-slate-600">
                    {item.shipmentNumber ? `${item.shipmentNumber} · ` : ''}
                    {item.consignmentId ? `Consignment ${item.consignmentId} · ` : ''}
                    {item.errorMessage ?? item.errorCode ?? item.type}
                    {item.outstandingReturnQuantity > 0
                      ? ` · ${item.outstandingReturnQuantity} unit(s) pending inspection receipt`
                      : ''}
                  </p>
                </div>
                <div className="flex items-center gap-3">
                  <DateText value={item.occurredAt} withTime className="text-slate-500" />
                  <Link
                    to={`/orders/${item.orderId}`}
                    className="rounded-lg border border-slate-200 px-2.5 py-1.5 font-semibold text-merqo-700 hover:bg-slate-50"
                  >
                    Handle &rarr;
                  </Link>
                </div>
              </li>
            ))}
          </ul>
        </section>
      ))}
    </div>
  )
}
