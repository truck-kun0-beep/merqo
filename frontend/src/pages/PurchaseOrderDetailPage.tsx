import { useState, type FormEvent } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Link, useParams } from 'react-router-dom'
import {
  approvePurchaseOrder,
  cancelPurchaseOrder,
  closeShortPurchaseOrder,
  fetchPurchaseOrder,
  fetchPurchaseOrderMessage,
  fetchPurchaseOrderReceipts,
  markPurchaseOrderSent,
  type GoodsReceiptDto,
  type PurchaseOrderLineDto,
  type SentVia,
} from '../api/procurement'
import { formatDate, formatDateTime, formatMoney, formatQuantity } from '../lib/format'
import { canSeePurchaseMoney } from '../lib/procurementVisibility'
import { hasLocationPermission } from '../lib/scopes'
import { containsCardNumberLikeText } from '../lib/validation'
import { useSession } from '../session/sessionContext'
import {
  Badge,
  Button,
  DataTable,
  ErrorState,
  FormField,
  Modal,
  PageHeader,
  Select,
  Skeleton,
  StatusPill,
  Textarea,
  useToast,
  type DataTableColumn,
} from '../components/ui'

/**
 * Purchase order detail screen: line breakdown, status timeline, approval,
 * WhatsApp/call message dialog, mark sent, cancel, close short, and receipts list.
 */
export default function PurchaseOrderDetailPage() {
  const { id } = useParams<{ id: string }>()
  const { user, can } = useSession()
  const queryClient = useQueryClient()
  const { toast } = useToast()

  const showMoney = canSeePurchaseMoney(user)
  const isOwner = user?.accountType === 'OWNER'
  const canCreate = can('PO_CREATE')
  const canApprove = isOwner || can('PO_APPROVE')
  const canViewMessage = can('SUPPLIER_VIEW') || canCreate || canApprove

  const [messageOpen, setMessageOpen] = useState(false)
  const [includePrices, setIncludePrices] = useState(false)
  const [markSentOpen, setMarkSentOpen] = useState(false)
  const [sentVia, setSentVia] = useState<SentVia>('WHATSAPP')
  const [sentNote, setSentNote] = useState('')
  const [cancelOpen, setCancelOpen] = useState(false)
  const [cancelReason, setCancelReason] = useState('')
  const [cancelNote, setCancelNote] = useState('')
  const [closeShortOpen, setCloseShortOpen] = useState(false)
  const [closeShortNote, setCloseShortNote] = useState('')
  const [modalError, setModalError] = useState<string | null>(null)

  const poQuery = useQuery({
    queryKey: ['procurement', 'purchase-order', id],
    queryFn: () => fetchPurchaseOrder(id!),
    enabled: Boolean(id),
  })

  const receiptsQuery = useQuery({
    queryKey: ['procurement', 'purchase-order-receipts', id],
    queryFn: () => fetchPurchaseOrderReceipts(id!),
    enabled: Boolean(id),
  })

  const messageQuery = useQuery({
    queryKey: ['procurement', 'purchase-order-message', id, includePrices],
    queryFn: () => fetchPurchaseOrderMessage(id!, showMoney && includePrices),
    enabled: Boolean(id) && messageOpen,
  })

  const approveMutation = useMutation({
    mutationFn: () => approvePurchaseOrder(id!),
    onSuccess: (updated) => {
      queryClient.setQueryData(['procurement', 'purchase-order', id], updated)
      queryClient.invalidateQueries({ queryKey: ['procurement', 'purchase-orders'] })
      toast({ title: `${updated.poNumber} approved`, tone: 'success' })
    },
  })

  const markSentMutation = useMutation({
    mutationFn: () => markPurchaseOrderSent(id!, { via: sentVia, note: sentNote.trim() || null }),
    onSuccess: (updated) => {
      queryClient.setQueryData(['procurement', 'purchase-order', id], updated)
      queryClient.invalidateQueries({ queryKey: ['procurement', 'purchase-orders'] })
      setMarkSentOpen(false)
      setSentNote('')
      toast({ title: `${updated.poNumber} marked as sent`, tone: 'success' })
    },
  })

  const cancelMutation = useMutation({
    mutationFn: () =>
      cancelPurchaseOrder(id!, {
        reason: cancelReason.trim(),
        note: cancelNote.trim() || null,
      }),
    onSuccess: (updated) => {
      queryClient.setQueryData(['procurement', 'purchase-order', id], updated)
      queryClient.invalidateQueries({ queryKey: ['procurement', 'purchase-orders'] })
      setCancelOpen(false)
      setCancelReason('')
      setCancelNote('')
      toast({ title: `${updated.poNumber} cancelled`, tone: 'info' })
    },
  })

  const closeShortMutation = useMutation({
    mutationFn: () => closeShortPurchaseOrder(id!, { note: closeShortNote.trim() }),
    onSuccess: (updated) => {
      queryClient.setQueryData(['procurement', 'purchase-order', id], updated)
      queryClient.invalidateQueries({ queryKey: ['procurement', 'purchase-orders'] })
      setCloseShortOpen(false)
      setCloseShortNote('')
      toast({ title: `${updated.poNumber} closed short`, tone: 'info' })
    },
  })

  if (poQuery.isPending) {
    return (
      <div role="status" aria-label="Loading purchase order" className="space-y-4">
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

  const lines = po.lines ?? []
  const hasMoneyFields = po.totalAmount !== undefined || lines.some((l) => l.unitCost !== undefined)
  const canReceiveHere =
    po.isReceivable && hasLocationPermission(user, 'PO_RECEIVE', po.destinationLocationId)

  const lineColumns: DataTableColumn<PurchaseOrderLineDto>[] = [
    {
      key: 'sku',
      header: 'Item',
      render: (l) => (
        <div>
          <span className="font-semibold text-slate-900">{l.productName}</span>
          <span className="block font-mono text-xs text-slate-500">
            {l.sku}
            {l.variantLabel ? ` · ${l.variantLabel}` : ''}
          </span>
        </div>
      ),
    },
    {
      key: 'ordered',
      header: 'Ordered',
      align: 'right',
      render: (l) => <span className="tabular-nums">{formatQuantity(l.quantityOrdered)}</span>,
    },
    {
      key: 'received',
      header: 'Received',
      align: 'right',
      render: (l) => <span className="tabular-nums">{formatQuantity(l.quantityReceived)}</span>,
    },
    {
      key: 'outstanding',
      header: 'Outstanding',
      align: 'right',
      render: (l) => (
        <span className="font-semibold text-slate-900 tabular-nums">
          {formatQuantity(l.quantityOutstanding)}
        </span>
      ),
    },
    ...(hasMoneyFields
      ? [
          {
            key: 'unitCost',
            header: 'Unit cost',
            align: 'right' as const,
            render: (l: PurchaseOrderLineDto) => (
              <span className="tabular-nums">{formatMoney(l.unitCost)}</span>
            ),
          },
          {
            key: 'lineTotal',
            header: 'Line total',
            align: 'right' as const,
            render: (l: PurchaseOrderLineDto) => (
              <span className="font-medium tabular-nums">{formatMoney(l.lineTotal)}</span>
            ),
          },
        ]
      : []),
  ]

  const receiptColumns: DataTableColumn<GoodsReceiptDto>[] = [
    {
      key: 'receiptNumber',
      header: 'Receipt #',
      render: (r) => <span className="font-mono text-xs font-semibold">{r.receiptNumber}</span>,
    },
    {
      key: 'receivedAt',
      header: 'Received at',
      render: (r) => <span className="text-xs text-slate-700">{formatDateTime(r.receivedAt)}</span>,
    },
    {
      key: 'challanNumber',
      header: 'Challan',
      render: (r) => <span className="font-mono text-xs">{r.challanNumber ?? '-'}</span>,
    },
    {
      key: 'totalQuantity',
      header: 'Quantity',
      align: 'right',
      render: (r) => <span className="tabular-nums">{formatQuantity(r.totalQuantity)}</span>,
    },
    ...(hasMoneyFields
      ? [
          {
            key: 'totalValue',
            header: 'Total value',
            align: 'right' as const,
            render: (r: GoodsReceiptDto) => (
              <span className="font-semibold tabular-nums">{formatMoney(r.totalValue)}</span>
            ),
          },
        ]
      : []),
  ]

  async function handleCopyMessage() {
    const text = messageQuery.data?.text
    if (!text || typeof navigator === 'undefined' || !navigator.clipboard) return
    await navigator.clipboard.writeText(text)
    toast({ title: 'Message copied to clipboard', tone: 'success' })
  }

  function handleMarkSentSubmit(event: FormEvent) {
    event.preventDefault()
    if (sentNote && containsCardNumberLikeText(sentNote)) {
      setModalError('Do not enter a full card number in notes.')
      return
    }
    setModalError(null)
    markSentMutation.mutate()
  }

  function handleCancelSubmit(event: FormEvent) {
    event.preventDefault()
    if (!cancelReason.trim()) {
      setModalError('Cancellation reason is required.')
      return
    }
    if (
      containsCardNumberLikeText(cancelReason) ||
      (cancelNote && containsCardNumberLikeText(cancelNote))
    ) {
      setModalError('Do not enter a full card number in reason or note.')
      return
    }
    setModalError(null)
    cancelMutation.mutate()
  }

  function handleCloseShortSubmit(event: FormEvent) {
    event.preventDefault()
    if (!closeShortNote.trim()) {
      setModalError('An explanatory note is required to close short.')
      return
    }
    if (containsCardNumberLikeText(closeShortNote)) {
      setModalError('Do not enter a full card number in note.')
      return
    }
    setModalError(null)
    closeShortMutation.mutate()
  }

  return (
    <div className="space-y-6">
      <PageHeader
        breadcrumbs={[{ label: 'Purchase orders', to: '/purchase-orders' }, { label: po.poNumber }]}
        title={po.poNumber}
        description={[
          po.supplierName,
          po.destinationLocationName
            ? `To ${po.destinationLocationName} (${po.destinationLocationCode})`
            : null,
          po.expectedDate ? `Expected ${formatDate(po.expectedDate)}` : null,
        ]
          .filter(Boolean)
          .join(' · ')}
        actions={
          <div className="flex flex-wrap items-center gap-2">
            <StatusPill status={po.status} />
            {po.isEditable && canCreate ? (
              <Link
                to={`/purchase-orders/${po.id}/edit`}
                className="inline-flex h-9 items-center rounded-md border border-slate-300 bg-white px-3 text-sm font-medium text-slate-700 hover:bg-slate-50"
              >
                Edit draft
              </Link>
            ) : null}
            {po.status === 'DRAFT' && canApprove ? (
              <Button
                size="sm"
                isLoading={approveMutation.isPending}
                onClick={() => approveMutation.mutate()}
              >
                Approve
              </Button>
            ) : null}
            {po.status !== 'CANCELLED' && canViewMessage ? (
              <Button variant="outline" size="sm" onClick={() => setMessageOpen(true)}>
                Message supplier
              </Button>
            ) : null}
            {po.status === 'APPROVED' && (canCreate || canApprove) ? (
              <Button
                variant="outline"
                size="sm"
                onClick={() => {
                  setModalError(null)
                  setMarkSentOpen(true)
                }}
              >
                Mark as sent
              </Button>
            ) : null}
            {canReceiveHere ? (
              <Link
                to={`/purchase-orders/${po.id}/receive`}
                className="inline-flex h-9 items-center rounded-md bg-emerald-700 px-3 text-sm font-medium text-white hover:bg-emerald-800"
              >
                Receive goods
              </Link>
            ) : null}
            {po.status === 'PARTIALLY_RECEIVED' && canApprove ? (
              <Button
                variant="outline"
                size="sm"
                onClick={() => {
                  setModalError(null)
                  setCloseShortOpen(true)
                }}
              >
                Close short
              </Button>
            ) : null}
            {po.isCancellable &&
            (canApprove || (po.status === 'DRAFT' && canCreate)) ? (
              <Button
                variant="outline"
                size="sm"
                className="text-rose-700"
                onClick={() => {
                  setModalError(null)
                  setCancelOpen(true)
                }}
              >
                Cancel PO
              </Button>
            ) : null}
          </div>
        }
      />

      {approveMutation.isError ? (
        <ErrorState title="Could not approve purchase order" error={approveMutation.error} />
      ) : null}

      <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-4">
        <InfoTile label="Source" value={po.source} />
        <InfoTile
          label="Ordered / Received"
          value={`${formatQuantity(po.totalReceivedQuantity)} / ${formatQuantity(po.totalOrderedQuantity)}`}
        />
        {hasMoneyFields ? (
          <InfoTile label="Order total" value={formatMoney(po.totalAmount)} />
        ) : null}
        <InfoTile
          label="Created"
          value={formatDateTime(po.createdAt)}
          sub={po.createdByUsername ? `By ${po.createdByUsername}` : undefined}
        />
      </div>

      {po.note ? (
        <p className="rounded-xl border border-slate-200 bg-white px-4 py-3 text-sm text-slate-700">
          <span className="font-semibold text-slate-900">Note:</span> {po.note}
        </p>
      ) : null}

      <section className="space-y-3">
        <h2 className="text-base font-semibold text-slate-900">Order lines</h2>
        <DataTable columns={lineColumns} rows={lines} getRowKey={(l) => l.id} />
      </section>

      <div className="grid gap-6 lg:grid-cols-2">
        <section className="space-y-3">
          <h2 className="text-base font-semibold text-slate-900">Goods receipts</h2>
          {receiptsQuery.error ? (
            <ErrorState title="Could not load receipts" error={receiptsQuery.error} />
          ) : (
            <DataTable
              columns={receiptColumns}
              rows={receiptsQuery.data ?? []}
              getRowKey={(r) => r.id}
              isLoading={receiptsQuery.isPending}
              emptyTitle="No receipts yet"
              emptyDescription="Goods receipts recorded against this order will appear here."
            />
          )}
        </section>

        <section className="space-y-3 rounded-xl border border-slate-200 bg-white p-5 shadow-xs">
          <h2 className="text-base font-semibold text-slate-900">Status timeline</h2>
          {(po.statusHistory ?? []).length === 0 ? (
            <p className="text-xs text-slate-500">No status history recorded.</p>
          ) : (
            <ol className="space-y-3">
              {(po.statusHistory ?? []).map((item) => (
                <li
                  key={item.id}
                  className="flex flex-wrap items-start justify-between gap-2 border-b border-slate-100 pb-2 text-xs last:border-none"
                >
                  <div>
                    <div className="flex items-center gap-1.5">
                      {item.fromStatus ? (
                        <>
                          <Badge tone="neutral">{item.fromStatus}</Badge>
                          <span className="text-slate-400">→</span>
                        </>
                      ) : null}
                      <StatusPill status={item.toStatus} />
                    </div>
                    {item.reason || item.note ? (
                      <p className="mt-1 text-slate-600">
                        {[item.reason, item.note].filter(Boolean).join(' · ')}
                      </p>
                    ) : null}
                  </div>
                  <div className="text-right text-slate-500">
                    <span>{formatDateTime(item.createdAt)}</span>
                    {item.changedByUsername ? (
                      <span className="block">{item.changedByUsername}</span>
                    ) : null}
                  </div>
                </li>
              ))}
            </ol>
          )}
        </section>
      </div>

      {messageOpen ? (
        <Modal open onClose={() => setMessageOpen(false)} title="Supplier order message">
          <div className="space-y-4">
            {showMoney ? (
              <label className="inline-flex items-center gap-2 text-sm text-slate-700">
                <input
                  type="checkbox"
                  checked={includePrices}
                  onChange={(e) => setIncludePrices(e.target.checked)}
                  className="h-4 w-4 accent-merqo-700"
                />
                Include unit prices in message
              </label>
            ) : null}

            {messageQuery.isPending ? <Skeleton className="h-32 w-full" /> : null}
            {messageQuery.error ? (
              <ErrorState title="Could not generate message" error={messageQuery.error} />
            ) : null}

            {messageQuery.data ? (
              <>
                <Textarea
                  readOnly
                  rows={8}
                  value={messageQuery.data.text}
                  aria-label="Supplier message preview"
                />
                {messageQuery.data.truncated ? (
                  <p className="text-xs text-amber-700">
                    Message item list was truncated to keep the WhatsApp URL under 1,800 characters.
                  </p>
                ) : null}
                {!messageQuery.data.hasWhatsapp ? (
                  <p className="text-xs text-slate-600">
                    No valid mobile WhatsApp number is configured for this supplier; copy the
                    message or use Call supplier instead.
                  </p>
                ) : null}
                <div className="flex flex-wrap justify-end gap-2 pt-2">
                  <Button variant="outline" onClick={handleCopyMessage}>
                    Copy message
                  </Button>
                  {messageQuery.data.callUrl ? (
                    <a
                      href={messageQuery.data.callUrl}
                      className="inline-flex h-9 items-center rounded-md border border-slate-300 bg-white px-4 text-sm font-medium text-slate-700 hover:bg-slate-50"
                    >
                      Call supplier
                    </a>
                  ) : null}
                  {messageQuery.data.whatsappUrl ? (
                    <a
                      href={messageQuery.data.whatsappUrl}
                      target="_blank"
                      rel="noopener noreferrer"
                      className="inline-flex h-9 items-center rounded-md bg-emerald-700 px-4 text-sm font-medium text-white hover:bg-emerald-800"
                    >
                      Open WhatsApp
                    </a>
                  ) : null}
                </div>
              </>
            ) : null}
          </div>
        </Modal>
      ) : null}

      {markSentOpen ? (
        <Modal open onClose={() => setMarkSentOpen(false)} title="Mark purchase order as sent">
          <form onSubmit={handleMarkSentSubmit} className="space-y-4">
            <FormField label="Sent via">
              <Select
                aria-label="Sent via"
                value={sentVia}
                onChange={(e) => setSentVia(e.target.value as SentVia)}
              >
                <option value="WHATSAPP">WhatsApp</option>
                <option value="CALL">Phone call</option>
                <option value="OTHER">Other</option>
              </Select>
            </FormField>
            <FormField label="Note (optional)">
              <Textarea value={sentNote} onChange={(e) => setSentNote(e.target.value)} />
            </FormField>
            {modalError ? <ErrorState title="Check input" message={modalError} /> : null}
            {markSentMutation.isError ? (
              <ErrorState title="Could not mark as sent" error={markSentMutation.error} />
            ) : null}
            <div className="flex justify-end gap-2">
              <Button variant="outline" onClick={() => setMarkSentOpen(false)}>
                Cancel
              </Button>
              <Button type="submit" isLoading={markSentMutation.isPending}>
                Confirm sent
              </Button>
            </div>
          </form>
        </Modal>
      ) : null}

      {cancelOpen ? (
        <Modal open onClose={() => setCancelOpen(false)} title="Cancel purchase order">
          <form onSubmit={handleCancelSubmit} className="space-y-4">
            <FormField label="Cancellation reason" required>
              <Textarea value={cancelReason} onChange={(e) => setCancelReason(e.target.value)} />
            </FormField>
            <FormField label="Additional note">
              <Textarea value={cancelNote} onChange={(e) => setCancelNote(e.target.value)} />
            </FormField>
            {modalError ? <ErrorState title="Check input" message={modalError} /> : null}
            {cancelMutation.isError ? (
              <ErrorState title="Could not cancel PO" error={cancelMutation.error} />
            ) : null}
            <div className="flex justify-end gap-2">
              <Button variant="outline" onClick={() => setCancelOpen(false)}>
                Back
              </Button>
              <Button type="submit" isLoading={cancelMutation.isPending}>
                Cancel PO
              </Button>
            </div>
          </form>
        </Modal>
      ) : null}

      {closeShortOpen ? (
        <Modal open onClose={() => setCloseShortOpen(false)} title="Close purchase order short">
          <form onSubmit={handleCloseShortSubmit} className="space-y-4">
            <FormField label="Closure note" required>
              <Textarea
                value={closeShortNote}
                placeholder="Explain why remaining units will not be delivered..."
                onChange={(e) => setCloseShortNote(e.target.value)}
              />
            </FormField>
            {modalError ? <ErrorState title="Check input" message={modalError} /> : null}
            {closeShortMutation.isError ? (
              <ErrorState title="Could not close short" error={closeShortMutation.error} />
            ) : null}
            <div className="flex justify-end gap-2">
              <Button variant="outline" onClick={() => setCloseShortOpen(false)}>
                Back
              </Button>
              <Button type="submit" isLoading={closeShortMutation.isPending}>
                Close short
              </Button>
            </div>
          </form>
        </Modal>
      ) : null}
    </div>
  )
}

function InfoTile({ label, value, sub }: { label: string; value: string; sub?: string }) {
  return (
    <div className="rounded-xl border border-slate-200 bg-white px-4 py-3 shadow-xs">
      <p className="text-[11px] font-semibold tracking-wider text-slate-500 uppercase">{label}</p>
      <p className="mt-1 text-sm font-semibold text-slate-900">{value}</p>
      {sub ? <p className="mt-0.5 text-xs text-slate-500">{sub}</p> : null}
    </div>
  )
}
