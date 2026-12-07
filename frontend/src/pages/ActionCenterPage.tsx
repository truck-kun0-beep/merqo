import { useMemo, useState } from 'react'
import { Link } from 'react-router-dom'
import { useQuery } from '@tanstack/react-query'
import { fetchLocations } from '../api/business'
import {
  fetchActionCenter,
  type InsightSeverity,
  type InsightType,
} from '../api/finance'
import {
  Badge,
  EmptyState,
  ErrorState,
  FormField,
  PageHeader,
  Select,
  Skeleton,
} from '../components/ui'
import { formatDateTime } from '../lib/format'
import { useSession } from '../session/sessionContext'

const ALL_INSIGHT_TYPES: Array<{ value: InsightType; label: string; costGated?: boolean }> = [
  { value: 'RESTOCK_NOW', label: 'Restock needed' },
  { value: 'DEAD_STOCK', label: 'Dead stock' },
  { value: 'UNUSUAL_ADJUSTMENT', label: 'Unusual stock adjustment' },
  { value: 'BELOW_COST_PRICE', label: 'Priced below cost', costGated: true },
  { value: 'MARGIN_DROPPING', label: 'Margin dropping', costGated: true },
  { value: 'WEAK_BRANCH', label: 'Weak branch profit', costGated: true },
  { value: 'ORDER_FOLLOW_UP', label: 'Order follow-up overdue' },
  { value: 'HIGH_REFUSAL_RISK', label: 'High refusal risk' },
  { value: 'PAYMENT_OVERDUE', label: 'Payment verification overdue' },
  { value: 'COD_GAP', label: 'COD settlement overdue' },
  { value: 'SHIPPING_EXCEPTION', label: 'Shipping exception' },
  { value: 'REFUND_DUE', label: 'Refund due' },
  { value: 'SUPPLIER_PRICE_RISE', label: 'Supplier price rise', costGated: true },
  { value: 'SUPPLIER_OVERDUE', label: 'Supplier balance overdue' },
  { value: 'PO_AWAITING_APPROVAL', label: 'PO awaiting approval' },
]

function severityTone(sev: InsightSeverity): 'danger' | 'warning' | 'neutral' {
  if (sev === 'HIGH') return 'danger'
  if (sev === 'MEDIUM') return 'warning'
  return 'neutral'
}

/**
 * Full Phase 8 Action Center page with Type, Severity, and Scoped Location filters.
 */
export default function ActionCenterPage() {
  const { user, can } = useSession()
  const isOwner = user?.accountType === 'OWNER'
  const canSeeCosts = Boolean(user && (isOwner || can('COST_VIEW')))

  const [typeFilter, setTypeFilter] = useState<string>('')
  const [severityFilter, setSeverityFilter] = useState<string>('')
  const [locationId, setLocationId] = useState<string>('')

  const locationsQuery = useQuery({
    queryKey: ['locations'],
    queryFn: fetchLocations,
    enabled: Boolean(user),
  })

  const scopedLocations = useMemo(() => {
    const all = Array.isArray(locationsQuery.data) ? locationsQuery.data : []
    if (!user) return []
    if (isOwner) return all.filter((l) => l.isActive)
    const allowedIds = new Set((user.locations ?? []).map((l) => l.id))
    return all.filter((l) => l.isActive && allowedIds.has(l.id))
  }, [locationsQuery.data, user, isOwner])

  const actionCenterQuery = useQuery({
    queryKey: ['finance', 'action-center', 'full', typeFilter, severityFilter, locationId],
    queryFn: () =>
      fetchActionCenter({
        type: (typeFilter || undefined) as InsightType | undefined,
        severity: (severityFilter || undefined) as InsightSeverity | undefined,
        locationId: locationId || undefined,
      }),
  })

  const typeOptions = useMemo(
    () => ALL_INSIGHT_TYPES.filter((t) => canSeeCosts || !t.costGated),
    [canSeeCosts],
  )

  return (
    <div className="space-y-6">
      <PageHeader
        title="Action center"
        description="Rules-based operational and profitability alerts sorted by severity."
        breadcrumbs={[{ label: 'Overview', to: '/' }, { label: 'Action center' }]}
      />

      <section className="rounded-xl border border-slate-200 bg-white p-4 shadow-xs">
        <div className="grid gap-3 sm:grid-cols-3">
          <FormField label="Alert type">
            <Select value={typeFilter} onChange={(e) => setTypeFilter(e.target.value)}>
              <option value="">All alert types</option>
              {typeOptions.map((opt) => (
                <option key={opt.value} value={opt.value}>
                  {opt.label}
                </option>
              ))}
            </Select>
          </FormField>

          <FormField label="Severity">
            <Select value={severityFilter} onChange={(e) => setSeverityFilter(e.target.value)}>
              <option value="">All severities</option>
              <option value="HIGH">High</option>
              <option value="MEDIUM">Medium</option>
              <option value="LOW">Low</option>
            </Select>
          </FormField>

          <FormField label="Location">
            <Select value={locationId} onChange={(e) => setLocationId(e.target.value)}>
              <option value="">
                {isOwner ? 'All locations' : 'All assigned locations'}
              </option>
              {scopedLocations.map((loc) => (
                <option key={loc.id} value={loc.id}>
                  {loc.name} ({loc.code})
                </option>
              ))}
            </Select>
          </FormField>
        </div>

        {actionCenterQuery.data ? (
          <div className="mt-3 flex flex-wrap gap-2 text-xs">
            <Badge tone="neutral">{actionCenterQuery.data.totalCount} total</Badge>
            <Badge tone="danger">{actionCenterQuery.data.highCount} High</Badge>
            <Badge tone="warning">{actionCenterQuery.data.mediumCount} Medium</Badge>
            <Badge tone="neutral">{actionCenterQuery.data.lowCount} Low</Badge>
          </div>
        ) : null}
      </section>

      {actionCenterQuery.isPending ? (
        <Skeleton className="h-56 w-full rounded-xl" />
      ) : actionCenterQuery.isError ? (
        <ErrorState
          title="Could not load Action Center alerts."
          error={actionCenterQuery.error}
          onRetry={() => void actionCenterQuery.refetch()}
        />
      ) : !actionCenterQuery.data || actionCenterQuery.data.items.length === 0 ? (
        typeFilter || severityFilter || locationId ? (
          <EmptyState
            title="No alerts match your filters"
            description="Try selecting All alert types, All severities, or clearing filters."
            action={
              <button
                type="button"
                onClick={() => {
                  setTypeFilter('')
                  setSeverityFilter('')
                  setLocationId('')
                }}
                className="inline-flex h-8 items-center rounded-md border border-slate-300 bg-white px-3 text-xs font-medium text-slate-700 shadow-xs hover:bg-slate-50"
              >
                Clear filters
              </button>
            }
          />
        ) : (
          <EmptyState
            title="All clear"
            description="No active alerts yet. Alerts appear automatically as sales, stock movements, and orders occur."
            action={
              <Link
                to="/"
                className="inline-flex h-8 items-center rounded-md border border-slate-300 bg-white px-3 text-xs font-medium text-slate-700 shadow-xs hover:bg-slate-50"
              >
                Back to Overview
              </Link>
            }
          />
        )
      ) : (
        <div className="space-y-3">
          {actionCenterQuery.data.items.map((item, idx) => (
            <article
              key={`${item.type}-${item.entityId ?? idx}`}
              className="flex flex-col justify-between gap-3 rounded-xl border border-slate-200 bg-white p-4 shadow-xs sm:flex-row sm:items-center"
            >
              <div className="space-y-1">
                <div className="flex flex-wrap items-center gap-2">
                  <Badge tone={severityTone(item.severity)}>{item.severity}</Badge>
                  <span className="text-xs font-mono text-slate-500">{item.type}</span>
                  {item.locationCode ? <Badge tone="neutral">{item.locationCode}</Badge> : null}
                </div>
                <h2 className="text-sm font-semibold text-slate-900">{item.title}</h2>
                <p className="text-xs text-slate-600">{item.detail}</p>
                <p className="text-[11px] text-slate-400">{formatDateTime(item.occurredAt)}</p>
              </div>
              <Link
                to={item.targetRoute}
                className="inline-flex min-h-9 shrink-0 items-center rounded-lg border border-merqo-300 bg-merqo-50 px-3 py-1.5 text-xs font-semibold text-merqo-800 hover:bg-merqo-100"
              >
                Open record →
              </Link>
            </article>
          ))}
        </div>
      )}
    </div>
  )
}
