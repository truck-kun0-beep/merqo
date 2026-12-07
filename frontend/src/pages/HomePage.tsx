import { useContext, useMemo, useState } from 'react'
import { Link } from 'react-router-dom'
import { useQuery } from '@tanstack/react-query'
import { fetchLocations } from '../api/business'
import {
  fetchActionCenter,
  fetchBranchesReport,
  fetchDebtsReport,
  fetchDefinitions,
  fetchInvestmentReport,
  fetchOrdersPerformance,
  fetchOverview,
  fetchProductsReport,
  fetchStockReport,
  type BranchSortMetric,
  type ComparisonView,
  type DefinitionView,
  type InsightSeverity,
} from '../api/finance'
import { fetchOrderCounts } from '../api/orders'
import { fetchPendingPayments } from '../api/payments'
import { fetchCurrentCashSession, fetchSales } from '../api/pos'
import { fetchProcurementSummary } from '../api/procurement'
import { fetchShippingSummary } from '../api/shipping'
import HealthPanel from '../components/HealthPanel'
import ServerWakingUp from '../components/ServerWakingUp'
import {
  Badge,
  Button,
  DateText,
  EmptyState,
  ErrorState,
  FormField,
  MoneyText,
  PageHeader,
  Select,
  Skeleton,
  StatusPill,
} from '../components/ui'
import { useBackendHealth } from '../hooks/useBackendHealth'
import {
  buildReportFilter,
  dhakaTodayIso,
  FINANCE_CHART_HEIGHT,
  FINANCE_CHART_PAD_X,
  FINANCE_CHART_PAD_Y,
  FINANCE_CHART_WIDTH,
  mapFinanceTrendPoints,
  shiftIsoDate,
  type PeriodOption,
} from '../lib/financeTrend'
import { formatDate, formatMoney, formatQuantity } from '../lib/format'
import { filterLocationsByPermission } from '../lib/scopes'
import { SessionContext } from '../session/sessionContext'

const PERIOD_OPTIONS: Array<{ value: PeriodOption; label: string }> = [
  { value: 'TODAY', label: 'Today' },
  { value: 'YESTERDAY', label: 'Yesterday' },
  { value: 'LAST_7_DAYS', label: 'Last 7 days' },
  { value: 'LAST_30_DAYS', label: 'Last 30 days' },
  { value: 'THIS_MONTH', label: 'This month' },
  { value: 'LAST_MONTH', label: 'Last month' },
  { value: 'CUSTOM', label: 'Custom range' },
]

function severityTone(sev: InsightSeverity): 'danger' | 'warning' | 'neutral' {
  if (sev === 'HIGH') return 'danger'
  if (sev === 'MEDIUM') return 'warning'
  return 'neutral'
}

function formatPct(value: number | string | null | undefined): string {
  if (value === null || value === undefined || value === '') return ''
  const num = Number(value)
  if (Number.isNaN(num)) return ''
  return `${num.toFixed(1)}%`
}

function ComparisonDelta({
  comparison,
  invertGood = false,
}: {
  comparison: ComparisonView
  invertGood?: boolean
}) {
  const delta = Number(comparison.delta ?? 0)
  const pct = comparison.percentChange
  const isZero = Math.abs(delta) < 0.005
  const positive = delta > 0
  const arrow = isZero ? '•' : positive ? '▲' : '▼'
  const favorable = isZero ? null : invertGood ? !positive : positive
  const toneClass =
    favorable === null
      ? 'text-slate-500'
      : favorable
        ? 'text-emerald-700'
        : 'text-rose-700'

  return (
    <p className={`mt-1 flex flex-wrap items-center gap-1.5 text-xs font-medium tabular-nums ${toneClass}`}>
      <span aria-hidden="true">{arrow}</span>
      <span>{isZero ? 'No change vs prior' : `${delta > 0 ? '+' : ''}${formatMoney(delta)}`}</span>
      {pct !== null && pct !== undefined ? <span>({Number(pct) > 0 ? '+' : ''}{Number(pct).toFixed(1)}%)</span> : null}
    </p>
  )
}

function KpiCard({
  label,
  comparison,
  subtitle,
  definitionId,
  onOpenDefinition,
  invertDelta = false,
}: {
  label: string
  comparison: ComparisonView
  subtitle?: string
  definitionId: string
  onOpenDefinition: (id: string) => void
  invertDelta?: boolean
}) {
  return (
    <div className="rounded-xl border border-slate-200 bg-white p-4 shadow-xs">
      <div className="flex items-center justify-between gap-2">
        <p className="text-xs font-medium tracking-wide text-slate-500 uppercase">{label}</p>
        <button
          type="button"
          onClick={() => onOpenDefinition(definitionId)}
          aria-label={`Definition for ${label}`}
          title="View formula and definition"
          className="inline-flex h-6 w-6 items-center justify-center rounded-full border border-slate-200 text-xs font-semibold text-slate-500 transition hover:border-merqo-400 hover:text-merqo-700"
        >
          ?
        </button>
      </div>
      <p className="mt-2 text-2xl font-semibold text-slate-900 tabular-nums">
        {formatMoney(comparison.current)}
      </p>
      <ComparisonDelta comparison={comparison} invertGood={invertDelta} />
      {subtitle ? <p className="mt-1 text-xs text-slate-500">{subtitle}</p> : null}
    </div>
  )
}

/**
 * Phase 8 Executive Overview dashboard:
 * - Period selector & scoped location filter
 * - Permission-gated KPI cards (never showing 0 for unauthorized profit/cost fields)
 * - Zero-dependency SVG Sales vs Operating Profit trend chart
 * - Sortable Branch ranking & Top Products tables
 * - Debts, Investment (owner), Stock, and Orders performance panels
 * - Prioritized Action Center feed with direct links & Cashier "Today at my branch" strip
 */
export default function HomePage() {
  const { isLoading, isWakingUp, report, error } = useBackendHealth()
  const sessionCtx = useContext(SessionContext)
  const user = sessionCtx?.user
  const can = sessionCtx?.can ?? (() => false)

  const todayIso = useMemo(() => dhakaTodayIso(), [])
  const [periodOption, setPeriodOption] = useState<PeriodOption>('THIS_MONTH')
  const [customFrom, setCustomFrom] = useState(() => shiftIsoDate(todayIso, -29))
  const [customTo, setCustomTo] = useState(() => todayIso)
  const [selectedLocationId, setSelectedLocationId] = useState('')
  const [branchSort, setBranchSort] = useState<BranchSortMetric>('OPERATING_PROFIT')
  const [branchAsc, setBranchAsc] = useState(false)
  const [activeDefId, setActiveDefId] = useState<string | null>(null)
  const [hoverTrendIndex, setHoverTrendIndex] = useState<number | null>(null)

  const isCashierView = Boolean(user && (can('POS_SELL') || can('POS_CASH_SESSION')))
  const isOwner = user?.accountType === 'OWNER'
  const canViewFinance = Boolean(user && (isOwner || can('FINANCE_REPORT_VIEW')))
  const canViewBranchRank = Boolean(
    user && (isOwner || can('DASHBOARD_BRANCH_RANK_VIEW') || can('FINANCE_REPORT_VIEW')),
  )
  const canViewDebts = Boolean(
    user &&
      (isOwner ||
        can('SUPPLIER_VIEW') ||
        can('PAYMENT_VIEW') ||
        can('COD_SETTLEMENT_MANAGE')),
  )
  const canViewStock = Boolean(
    user && (isOwner || can('FINANCE_REPORT_VIEW') || can('INVENTORY_VIEW')),
  )
  const canViewOrdersPerf = Boolean(
    user && (isOwner || can('FINANCE_REPORT_VIEW') || can('ORDER_VIEW')),
  )
  const canViewActionCenter = Boolean(
    user &&
      (isOwner ||
        can('ACTION_CENTER_VIEW') ||
        can('INVENTORY_VIEW') ||
        can('ORDER_VIEW') ||
        can('PAYMENT_VERIFY') ||
        can('SHIPMENT_VIEW') ||
        can('SUPPLIER_VIEW') ||
        can('PO_APPROVE')),
  )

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

  const effectiveFilter = useMemo(
    () => buildReportFilter(periodOption, customFrom, customTo, selectedLocationId || undefined),
    [periodOption, customFrom, customTo, selectedLocationId],
  )

  const myBranch = useMemo(() => {
    const all = Array.isArray(locationsQuery.data) ? locationsQuery.data : []
    const posBranches = filterLocationsByPermission(user, 'POS_SELL', all).filter(
      (loc) => loc.locationType === 'BRANCH',
    )
    if (posBranches.length > 0) return posBranches[0]
    const sessionBranches = filterLocationsByPermission(user, 'POS_CASH_SESSION', all).filter(
      (loc) => loc.locationType === 'BRANCH',
    )
    return sessionBranches[0] ?? null
  }, [user, locationsQuery.data])

  const branchSessionQuery = useQuery({
    queryKey: ['pos', 'session', myBranch?.id, 'overview'],
    queryFn: () => fetchCurrentCashSession(myBranch!.id),
    enabled: Boolean(isCashierView && myBranch?.id),
  })

  const lastBranchSaleQuery = useQuery({
    queryKey: ['pos', 'sales', 'overview-last', myBranch?.id],
    queryFn: () => fetchSales({ locationId: myBranch!.id, page: 0, size: 1 }),
    enabled: Boolean(isCashierView && myBranch?.id),
  })

  const overviewQuery = useQuery({
    queryKey: ['finance', 'overview', effectiveFilter],
    queryFn: () => fetchOverview(effectiveFilter),
    enabled: canViewFinance && (periodOption !== 'CUSTOM' || Boolean(customFrom && customTo)),
  })

  const definitionsQuery = useQuery({
    queryKey: ['finance', 'definitions'],
    queryFn: fetchDefinitions,
    enabled: canViewFinance,
    staleTime: 300_000,
  })

  const branchesQuery = useQuery({
    queryKey: ['finance', 'branches', effectiveFilter, branchSort, branchAsc],
    queryFn: () =>
      fetchBranchesReport({
        ...effectiveFilter,
        sort: branchSort,
        asc: branchAsc,
      }),
    enabled: canViewBranchRank && (periodOption !== 'CUSTOM' || Boolean(customFrom && customTo)),
  })

  const canSeeProfit = overviewQuery.data?.permissions?.canSeeProfit ?? false

  const productsQuery = useQuery({
    queryKey: ['finance', 'products', 'top', effectiveFilter, canSeeProfit],
    queryFn: () =>
      fetchProductsReport({
        ...effectiveFilter,
        sort: canSeeProfit ? 'GROSS_PROFIT' : 'NET_SALES',
        asc: false,
        limit: 8,
      }),
    enabled: canViewFinance && (periodOption !== 'CUSTOM' || Boolean(customFrom && customTo)),
  })

  const orderCountsQuery = useQuery({
    queryKey: ['orders', 'counts', 'overview'],
    queryFn: fetchOrderCounts,
    enabled: Boolean(user && can('ORDER_VIEW')),
  })

  const pendingPaymentsQuery = useQuery({
    queryKey: ['payments', 'pending', 'overview'],
    queryFn: fetchPendingPayments,
    enabled: Boolean(user && can('PAYMENT_VERIFY')),
  })

  const shippingSummaryQuery = useQuery({
    queryKey: ['shipping', 'summary', 'overview'],
    queryFn: fetchShippingSummary,
    enabled: Boolean(user && can('SHIPMENT_VIEW')),
  })

  const canFetchProcurementSummary = Boolean(
    user &&
      (user.accountType === 'OWNER' ||
        can('SUPPLIER_VIEW') ||
        can('PO_CREATE') ||
        can('PO_APPROVE') ||
        can('PO_RECEIVE') ||
        can('SUPPLIER_PAYMENT_RECORD')),
  )

  const procurementSummaryQuery = useQuery({
    queryKey: ['procurement', 'summary', 'overview'],
    queryFn: fetchProcurementSummary,
    enabled: canFetchProcurementSummary,
  })

  const debtsQuery = useQuery({
    queryKey: ['finance', 'debts'],
    queryFn: fetchDebtsReport,
    enabled: canViewDebts,
  })

  const investmentQuery = useQuery({
    queryKey: ['finance', 'investment', effectiveFilter],
    queryFn: () => fetchInvestmentReport(effectiveFilter),
    enabled: Boolean(isOwner) && (periodOption !== 'CUSTOM' || Boolean(customFrom && customTo)),
  })

  const stockQuery = useQuery({
    queryKey: ['finance', 'stock', effectiveFilter],
    queryFn: () => fetchStockReport(effectiveFilter),
    enabled: canViewStock && (periodOption !== 'CUSTOM' || Boolean(customFrom && customTo)),
  })

  const ordersPerfQuery = useQuery({
    queryKey: ['finance', 'orders-performance', effectiveFilter],
    queryFn: () => fetchOrdersPerformance(effectiveFilter),
    enabled: canViewOrdersPerf && (periodOption !== 'CUSTOM' || Boolean(customFrom && customTo)),
  })

  const actionCenterQuery = useQuery({
    queryKey: ['finance', 'action-center', selectedLocationId],
    queryFn: () =>
      fetchActionCenter({
        locationId: selectedLocationId || undefined,
      }),
    enabled: canViewActionCenter,
  })

  const activeSession = branchSessionQuery.data?.session ?? null
  const lastSale = lastBranchSaleQuery.data?.items?.[0] ?? null
  const overview = overviewQuery.data?.kpis?.netSales ? overviewQuery.data : undefined

  const overviewTrend = overview?.trend
  const chartData = useMemo(
    () => mapFinanceTrendPoints(Array.isArray(overviewTrend) ? overviewTrend : []),
    [overviewTrend],
  )
  const inspectedPoint =
    hoverTrendIndex !== null
      ? chartData.mapped[hoverTrendIndex]
      : chartData.mapped[chartData.mapped.length - 1] ?? null

  const definitionRows = definitionsQuery.data
  const activeDefinition: DefinitionView | undefined = useMemo(
    () =>
      Array.isArray(definitionRows)
        ? definitionRows.find((d) => d.id === activeDefId)
        : undefined,
    [definitionRows, activeDefId],
  )

  function toggleBranchSort(metric: BranchSortMetric) {
    if (branchSort === metric) {
      setBranchAsc((prev) => !prev)
    } else {
      setBranchSort(metric)
      setBranchAsc(false)
    }
  }

  return (
    <div className="space-y-6">
      <PageHeader
        title="Overview"
        description="Executive business performance, branch comparison, stock valuation, and prioritized alerts."
        actions={
          canViewFinance ? (
            <div className="flex flex-wrap gap-2">
              <Link
                to="/reports"
                className="inline-flex min-h-9 items-center rounded-lg border border-slate-300 bg-white px-3 py-1.5 text-xs font-semibold text-slate-700 hover:bg-slate-50"
              >
                Full reports
              </Link>
              <Link
                to="/reports/definitions"
                className="inline-flex min-h-9 items-center rounded-lg border border-slate-300 bg-white px-3 py-1.5 text-xs font-semibold text-slate-700 hover:bg-slate-50"
              >
                Definitions
              </Link>
            </div>
          ) : null
        }
      />

      {isCashierView && myBranch ? (
        <section
          aria-labelledby="today-branch-heading"
          className="rounded-xl border border-slate-200 bg-white p-4 shadow-xs"
        >
          <div className="flex flex-wrap items-center justify-between gap-2 border-b border-slate-100 pb-3">
            <div>
              <h2 id="today-branch-heading" className="text-sm font-semibold text-slate-900">
                Today at my branch
              </h2>
              <p className="text-xs text-slate-500">
                {myBranch.name} ({myBranch.code})
              </p>
            </div>
            <Link to="/pos" className="text-xs font-semibold text-merqo-700 hover:underline">
              Open register
            </Link>
          </div>

          <div className="mt-3 grid gap-3 sm:grid-cols-2">
            <div className="rounded-lg border border-slate-200 bg-slate-50 p-3">
              <p className="text-xs font-medium text-slate-500 uppercase">Cash session</p>
              {branchSessionQuery.isPending ? (
                <Skeleton className="mt-2 h-6 w-32" />
              ) : activeSession ? (
                <div className="mt-1.5 flex flex-wrap items-center gap-2">
                  <StatusPill status="ACTIVE" label="Open" />
                  <span className="font-mono text-xs text-slate-700">
                    {activeSession.sessionNumber}
                  </span>
                  <span className="text-xs text-slate-500">
                    · {activeSession.saleCount} sale(s)
                  </span>
                </div>
              ) : (
                <div className="mt-1.5 flex items-center gap-2">
                  <Badge tone="warning">No open session</Badge>
                </div>
              )}
            </div>

            <div className="rounded-lg border border-slate-200 bg-slate-50 p-3">
              <p className="text-xs font-medium text-slate-500 uppercase">Last receipt</p>
              {lastBranchSaleQuery.isPending ? (
                <Skeleton className="mt-2 h-6 w-40" />
              ) : lastSale ? (
                <div className="mt-1.5 flex flex-wrap items-center justify-between gap-2 text-xs">
                  <div>
                    <Link
                      to="/pos/sales"
                      className="font-mono font-semibold text-merqo-700 hover:underline"
                    >
                      {lastSale.receiptNumber}
                    </Link>
                    <p className="text-slate-500">
                      <DateText value={lastSale.createdAt} withTime />
                    </p>
                  </div>
                  <MoneyText
                    amount={lastSale.total}
                    className="text-sm font-semibold text-slate-900"
                  />
                </div>
              ) : (
                <p className="mt-1.5 text-xs text-slate-500">No sales recorded yet.</p>
              )}
            </div>
          </div>
        </section>
      ) : null}

      {(canViewFinance || canViewActionCenter) && user ? (
        <section
          aria-label="Dashboard filters"
          className="rounded-xl border border-slate-200 bg-white p-4 shadow-xs"
        >
          <div className="flex flex-col gap-3 md:flex-row md:flex-wrap md:items-end">
            <div className="w-full sm:w-48">
              <FormField label="Period">
                <Select
                  value={periodOption}
                  onChange={(e) => setPeriodOption(e.target.value as PeriodOption)}
                >
                  {PERIOD_OPTIONS.map((opt) => (
                    <option key={opt.value} value={opt.value}>
                      {opt.label}
                    </option>
                  ))}
                </Select>
              </FormField>
            </div>

            {periodOption === 'CUSTOM' ? (
              <div className="grid w-full grid-cols-1 gap-2 sm:w-auto sm:grid-cols-2">
                <label className="block text-xs font-medium text-slate-600">
                  From
                  <input
                    type="date"
                    value={customFrom}
                    onChange={(e) => setCustomFrom(e.target.value)}
                    className="mt-1 block min-h-10 w-full rounded-lg border border-slate-300 bg-white px-2.5 text-sm text-slate-900"
                  />
                </label>
                <label className="block text-xs font-medium text-slate-600">
                  To
                  <input
                    type="date"
                    value={customTo}
                    onChange={(e) => setCustomTo(e.target.value)}
                    className="mt-1 block min-h-10 w-full rounded-lg border border-slate-300 bg-white px-2.5 text-sm text-slate-900"
                  />
                </label>
              </div>
            ) : null}

            {scopedLocations.length > 0 ? (
              <div className="w-full sm:w-56">
                <FormField label="Location scope">
                  <Select
                    value={selectedLocationId}
                    onChange={(e) => setSelectedLocationId(e.target.value)}
                  >
                    <option value="">
                      {isOwner ? 'All locations (Company)' : 'All assigned locations'}
                    </option>
                    {scopedLocations.map((loc) => (
                      <option key={loc.id} value={loc.id}>
                        {loc.name} ({loc.code})
                      </option>
                    ))}
                  </Select>
                </FormField>
              </div>
            ) : null}

            {overview?.range ? (
              <div className="text-xs text-slate-500 md:ml-auto md:text-right">
                <p className="font-medium text-slate-700">
                  {formatDate(overview.range.from)} – {formatDate(overview.range.to)} (
                  {overview.range.days}d)
                </p>
                <p>
                  Compared to {formatDate(overview.range.previousFrom)} –{' '}
                  {formatDate(overview.range.previousTo)}
                </p>
              </div>
            ) : null}
          </div>

          {overview?.unconfirmedCostsPresent ? (
            <div className="mt-3 flex flex-wrap items-center justify-between gap-2 rounded-lg border border-amber-200 bg-amber-50 px-3 py-2 text-xs text-amber-900">
              <span>
                Some scheduled monthly costs in this window are not yet confirmed with actual entries.
              </span>
              {can('COST_VIEW') ? (
                <Link to="/costs" className="font-semibold underline">
                  Review monthly costs
                </Link>
              ) : null}
            </div>
          ) : null}
        </section>
      ) : null}

      {canViewFinance ? (
        <section aria-labelledby="metrics-heading" className="space-y-4">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <h2 id="metrics-heading" className="text-sm font-semibold text-slate-700">
              Financial summary
            </h2>
            {overview?.employeePayExcluded ? (
              <Badge tone="neutral">Employee pay excluded</Badge>
            ) : null}
          </div>

          {overviewQuery.isPending ? (
            <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 xl:grid-cols-4">
              <Skeleton className="h-32 w-full rounded-xl" />
              <Skeleton className="h-32 w-full rounded-xl" />
              <Skeleton className="h-32 w-full rounded-xl" />
              <Skeleton className="h-32 w-full rounded-xl" />
            </div>
          ) : overviewQuery.isError ? (
            <ErrorState
              title="Could not load financial summary."
              error={overviewQuery.error}
              onRetry={() => void overviewQuery.refetch()}
            />
          ) : overview ? (
            <>
              <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 xl:grid-cols-4">
                <KpiCard
                  label="Sales"
                  comparison={overview.kpis.netSales}
                  subtitle={`${formatQuantity(overview.kpis.posSalesCount)} POS · ${formatQuantity(overview.kpis.onlineOrdersShippedCount)} Online delivered`}
                  definitionId="net_sales"
                  onOpenDefinition={setActiveDefId}
                />

                {overview.kpis.grossProfit ? (
                  <KpiCard
                    label="Gross profit"
                    comparison={overview.kpis.grossProfit}
                    subtitle={
                      overview.kpis.grossMarginPercent !== null &&
                      overview.kpis.grossMarginPercent !== undefined
                        ? `Gross margin: ${formatPct(overview.kpis.grossMarginPercent)}`
                        : 'Gross margin: —'
                    }
                    definitionId="gross_profit"
                    onOpenDefinition={setActiveDefId}
                  />
                ) : null}

                {overview.kpis.operatingProfit ? (
                  <KpiCard
                    label="Operating profit"
                    comparison={overview.kpis.operatingProfit}
                    subtitle={
                      overview.kpis.operatingMarginPercent !== null &&
                      overview.kpis.operatingMarginPercent !== undefined
                        ? `Op. margin: ${formatPct(overview.kpis.operatingMarginPercent)}`
                        : 'After costs, shrinkage & courier fees'
                    }
                    definitionId="operating_profit"
                    onOpenDefinition={setActiveDefId}
                  />
                ) : null}

                <KpiCard
                  label="Cash received"
                  comparison={overview.kpis.cashReceived}
                  subtitle="Excludes expense payouts"
                  definitionId="cash_received"
                  onOpenDefinition={setActiveDefId}
                />
              </div>

              {Number(overview.kpis.netSales.current) === 0 &&
              overview.kpis.posSalesCount === 0 &&
              overview.kpis.onlineOrdersShippedCount === 0 ? (
                scopedLocations.length === 0 && isOwner ? (
                  <EmptyState
                    title="No locations or sales yet"
                    description="Create a warehouse and branch in Locations, then import or add products to start selling."
                    action={
                      <Link
                        to="/locations"
                        className="inline-flex h-9 items-center rounded-md border border-slate-300 bg-white px-4 text-sm font-medium text-slate-700 shadow-xs hover:bg-slate-50"
                      >
                        Go to Locations
                      </Link>
                    }
                  />
                ) : (
                  <EmptyState
                    title="No sales yet"
                    description="No sales yet. Open a cash session in Point of sale to make the first sale, or choose another period."
                    action={
                      can('POS_SELL') || can('POS_CASH_SESSION') || isOwner ? (
                        <Link
                          to="/pos"
                          className="inline-flex h-9 items-center rounded-md border border-slate-300 bg-white px-4 text-sm font-medium text-slate-700 shadow-xs hover:bg-slate-50"
                        >
                          Open Point of sale
                        </Link>
                      ) : can('ORDER_VIEW') ? (
                        <Link
                          to="/orders"
                          className="inline-flex h-9 items-center rounded-md border border-slate-300 bg-white px-4 text-sm font-medium text-slate-700 shadow-xs hover:bg-slate-50"
                        >
                          Open Online orders
                        </Link>
                      ) : undefined
                    }
                  />
                )
              ) : null}

              {/* Zero-dependency SVG Sales & Profit Trend Chart */}
              <div className="rounded-xl border border-slate-200 bg-white p-4 shadow-xs">
                <div className="flex flex-wrap items-center justify-between gap-2 pb-3">
                  <div>
                    <h3 className="text-sm font-semibold text-slate-900">Sales & profit trend</h3>
                    <p className="text-xs text-slate-500">
                      {overview.range.weeklyTrend ? 'Weekly totals' : 'Daily totals'} across
                      selected scope
                    </p>
                  </div>
                  <div className="flex flex-wrap items-center gap-3 text-xs">
                    <span className="inline-flex items-center gap-1.5 text-slate-700">
                      <span className="h-2.5 w-2.5 rounded-full bg-emerald-700" />
                      Net sales
                    </span>
                    {chartData.hasProfitSeries ? (
                      <span className="inline-flex items-center gap-1.5 text-slate-700">
                        <span className="h-2.5 w-2.5 rounded-full bg-sky-700" />
                        Operating profit
                      </span>
                    ) : null}
                  </div>
                </div>

                {chartData.mapped.length === 0 ? (
                  <EmptyState
                    title="No trend points"
                    description="No transactions fall inside this period."
                  />
                ) : (
                  <>
                    <div className="overflow-x-auto">
                      <svg
                        viewBox={`0 0 ${FINANCE_CHART_WIDTH} ${FINANCE_CHART_HEIGHT}`}
                        role="img"
                        aria-label="Sales and profit trend chart"
                        className="h-48 w-full min-w-[300px]"
                      >
                        <line
                          x1={FINANCE_CHART_PAD_X}
                          y1={FINANCE_CHART_HEIGHT - FINANCE_CHART_PAD_Y}
                          x2={FINANCE_CHART_WIDTH - FINANCE_CHART_PAD_X}
                          y2={FINANCE_CHART_HEIGHT - FINANCE_CHART_PAD_Y}
                          stroke="#e2e8f0"
                          strokeWidth="1"
                        />
                        <polyline
                          fill="none"
                          stroke="#047857"
                          strokeWidth="2.5"
                          strokeLinejoin="round"
                          strokeLinecap="round"
                          points={chartData.mapped.map((p) => `${p.x},${p.salesY}`).join(' ')}
                        />
                        {chartData.hasProfitSeries ? (
                          <polyline
                            fill="none"
                            stroke="#0369a1"
                            strokeWidth="2"
                            strokeDasharray="5 3"
                            strokeLinejoin="round"
                            strokeLinecap="round"
                            points={chartData.mapped
                              .filter((p) => p.profitY !== null)
                              .map((p) => `${p.x},${p.profitY}`)
                              .join(' ')}
                          />
                        ) : null}
                        {chartData.mapped.map((pt, idx) => (
                          <g key={pt.date}>
                            <circle
                              cx={pt.x}
                              cy={pt.salesY}
                              r={hoverTrendIndex === idx ? 5 : 3}
                              fill="#047857"
                              onMouseEnter={() => setHoverTrendIndex(idx)}
                              onFocus={() => setHoverTrendIndex(idx)}
                            />
                            {pt.profitY !== null ? (
                              <circle
                                cx={pt.x}
                                cy={pt.profitY}
                                r={hoverTrendIndex === idx ? 4.5 : 2.5}
                                fill="#0369a1"
                                onMouseEnter={() => setHoverTrendIndex(idx)}
                              />
                            ) : null}
                          </g>
                        ))}
                      </svg>
                    </div>
                    {inspectedPoint ? (
                      <div className="mt-2 flex flex-wrap items-center justify-between gap-2 rounded-lg bg-slate-50 px-3 py-2 text-xs text-slate-700">
                        <span className="font-semibold">{formatDate(inspectedPoint.date)}</span>
                        <div className="flex flex-wrap gap-4 tabular-nums">
                          <span>Net sales: {formatMoney(inspectedPoint.netSales)}</span>
                          {inspectedPoint.operatingProfit !== null ? (
                            <span>
                              Operating profit: {formatMoney(inspectedPoint.operatingProfit)}
                            </span>
                          ) : null}
                        </div>
                      </div>
                    ) : null}
                  </>
                )}
              </div>
            </>
          ) : null}

          {activeDefId ? (
            <div
              role="dialog"
              aria-modal="false"
              aria-label={activeDefinition ? activeDefinition.term : 'Metric definition'}
              className="rounded-xl border border-merqo-200 bg-merqo-50/70 p-4 shadow-xs"
            >
              <div className="flex items-start justify-between gap-3">
                <div className="space-y-1">
                  <p className="text-sm font-semibold text-slate-900">
                    {activeDefinition?.term ?? activeDefId}
                  </p>
                  {activeDefinition ? (
                    <>
                      <p className="text-xs text-slate-800">
                        <span className="font-semibold">Formula:</span> {activeDefinition.formula}
                      </p>
                      <p className="text-xs text-slate-700">
                        <span className="font-semibold">Timing:</span>{' '}
                        {activeDefinition.recognitionTiming}
                      </p>
                      <p className="text-xs text-slate-600">{activeDefinition.scopeNote}</p>
                    </>
                  ) : (
                    <p className="text-xs text-slate-600">Loading definition details...</p>
                  )}
                </div>
                <div className="flex items-center gap-2">
                  <Link
                    to="/reports/definitions"
                    className="text-xs font-semibold text-merqo-700 hover:underline"
                  >
                    All definitions
                  </Link>
                  <Button size="sm" variant="secondary" onClick={() => setActiveDefId(null)}>
                    Close
                  </Button>
                </div>
              </div>
            </div>
          ) : null}
        </section>
      ) : null}

      {procurementSummaryQuery.data &&
      (procurementSummaryQuery.data.drafts !== undefined ||
        procurementSummaryQuery.data.suppliersOverdue !== undefined) ? (
        <section aria-labelledby="procurement-counts-heading" className="space-y-3">
          <h2 id="procurement-counts-heading" className="text-sm font-semibold text-slate-700">
            Procurement
          </h2>
          <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 xl:grid-cols-4">
            {procurementSummaryQuery.data.drafts !== undefined ? (
              <Link
                to="/purchase-orders?status=DRAFT"
                className="rounded-xl border border-slate-200 bg-white p-4 shadow-xs transition hover:border-merqo-300"
              >
                <p className="text-xs font-medium tracking-wide text-slate-500 uppercase">
                  Purchase orders awaiting approval
                </p>
                <p className="mt-2 text-xl font-semibold text-slate-900 tabular-nums">
                  {procurementSummaryQuery.data.drafts}
                </p>
                <p className="mt-1 text-xs text-slate-500">Draft POs waiting for approval</p>
              </Link>
            ) : null}
            {procurementSummaryQuery.data.suppliersOverdue !== undefined ? (
              <Link
                to="/suppliers/payables"
                className="rounded-xl border border-slate-200 bg-white p-4 shadow-xs transition hover:border-merqo-300"
              >
                <p className="text-xs font-medium tracking-wide text-slate-500 uppercase">
                  Suppliers overdue
                </p>
                <p className="mt-2 text-xl font-semibold text-slate-900 tabular-nums">
                  {procurementSummaryQuery.data.suppliersOverdue}
                </p>
                <p className="mt-1 text-xs text-slate-500">
                  Suppliers with balances older than 30 days
                </p>
              </Link>
            ) : null}
          </div>
        </section>
      ) : null}

      <div className="grid grid-cols-1 gap-6 xl:grid-cols-[minmax(0,2fr)_minmax(0,1fr)]">
        <div className="min-w-0 space-y-6">
          {canViewBranchRank ? (
            <section aria-labelledby="branch-comparison-heading" className="min-w-0 space-y-3">
              <h2 id="branch-comparison-heading" className="text-sm font-semibold text-slate-700">
                Branch ranking
              </h2>
              {branchesQuery.isPending ? (
                <Skeleton className="h-48 w-full rounded-xl" />
              ) : branchesQuery.isError ? (
                <ErrorState title="Could not load branch ranking." error={branchesQuery.error} />
              ) : !Array.isArray(branchesQuery.data?.branches) ||
                branchesQuery.data.branches.length === 0 ? (
                <EmptyState
                  title="No branches in this range"
                  description="Add a branch or adjust the date range and location scope to compare active locations."
                  action={
                    isOwner ? (
                      <Link
                        to="/locations"
                        className="inline-flex h-8 items-center rounded-md border border-slate-300 bg-white px-3 text-xs font-medium text-slate-700 shadow-xs hover:bg-slate-50"
                      >
                        Manage locations
                      </Link>
                    ) : undefined
                  }
                />
              ) : (
                <div className="overflow-x-auto rounded-xl border border-slate-200 bg-white shadow-xs">
                  <table className="min-w-full divide-y divide-slate-200 text-sm">
                    <thead className="bg-slate-50 text-xs font-medium text-slate-500 uppercase">
                      <tr>
                        <th scope="col" className="px-4 py-3 text-left">
                          Branch
                        </th>
                        <th
                          scope="col"
                          aria-sort={branchSort === 'NET_SALES' ? (branchAsc ? 'ascending' : 'descending') : 'none'}
                          className="px-4 py-3 text-right"
                        >
                          <button
                            type="button"
                            onClick={() => toggleBranchSort('NET_SALES')}
                            className="font-semibold hover:text-slate-900"
                          >
                            Net sales {branchSort === 'NET_SALES' ? (branchAsc ? '↑' : '↓') : ''}
                          </button>
                        </th>
                        {branchesQuery.data.canSeeProfit ? (
                          <>
                            <th
                              scope="col"
                              aria-sort={branchSort === 'GROSS_PROFIT' ? (branchAsc ? 'ascending' : 'descending') : 'none'}
                              className="px-4 py-3 text-right"
                            >
                              <button
                                type="button"
                                onClick={() => toggleBranchSort('GROSS_PROFIT')}
                                className="font-semibold hover:text-slate-900"
                              >
                                Gross profit{' '}
                                {branchSort === 'GROSS_PROFIT' ? (branchAsc ? '↑' : '↓') : ''}
                              </button>
                            </th>
                            <th
                              scope="col"
                              aria-sort={branchSort === 'OPERATING_PROFIT' ? (branchAsc ? 'ascending' : 'descending') : 'none'}
                              className="px-4 py-3 text-right"
                            >
                              <button
                                type="button"
                                onClick={() => toggleBranchSort('OPERATING_PROFIT')}
                                className="font-semibold hover:text-slate-900"
                              >
                                Operating profit{' '}
                                {branchSort === 'OPERATING_PROFIT' ? (branchAsc ? '↑' : '↓') : ''}
                              </button>
                            </th>
                            <th
                              scope="col"
                              aria-sort={branchSort === 'MARGIN' ? (branchAsc ? 'ascending' : 'descending') : 'none'}
                              className="px-4 py-3 text-right"
                            >
                              <button
                                type="button"
                                onClick={() => toggleBranchSort('MARGIN')}
                                className="font-semibold hover:text-slate-900"
                              >
                                Op. margin % {branchSort === 'MARGIN' ? (branchAsc ? '↑' : '↓') : ''}
                              </button>
                            </th>
                          </>
                        ) : null}
                        <th
                          scope="col"
                          aria-sort={branchSort === 'SALES_PER_EMPLOYEE' ? (branchAsc ? 'ascending' : 'descending') : 'none'}
                          className="px-4 py-3 text-right"
                        >
                          <button
                            type="button"
                            onClick={() => toggleBranchSort('SALES_PER_EMPLOYEE')}
                            className="font-semibold hover:text-slate-900"
                          >
                            Sales/staff{' '}
                            {branchSort === 'SALES_PER_EMPLOYEE' ? (branchAsc ? '↑' : '↓') : ''}
                          </button>
                        </th>
                      </tr>
                    </thead>
                    <tbody className="divide-y divide-slate-100">
                      {branchesQuery.data.branches.map((row) => (
                        <tr key={row.locationId} className="hover:bg-slate-50">
                          <td className="px-4 py-3 font-medium text-slate-900">
                            {row.locationName}{' '}
                            <span className="text-xs text-slate-500">({row.locationCode})</span>
                          </td>
                          <td className="px-4 py-3 text-right tabular-nums">
                            {formatMoney(row.netSales)}
                          </td>
                          {branchesQuery.data?.canSeeProfit ? (
                            <>
                              <td className="px-4 py-3 text-right tabular-nums">
                                {formatMoney(row.grossProfit)}
                              </td>
                              <td className="px-4 py-3 text-right font-medium tabular-nums">
                                {formatMoney(row.operatingProfit)}
                              </td>
                              <td className="px-4 py-3 text-right tabular-nums">
                                {formatPct(row.operatingMarginPercent) || '—'}
                              </td>
                            </>
                          ) : null}
                          <td className="px-4 py-3 text-right tabular-nums">
                            {formatMoney(row.salesPerEmployee)}
                          </td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
              )}
            </section>
          ) : null}

          {canViewFinance && Array.isArray(productsQuery.data?.products) ? (
            <section aria-labelledby="top-products-heading" className="min-w-0 space-y-3">
              <div className="flex items-center justify-between gap-2">
                <h2 id="top-products-heading" className="text-sm font-semibold text-slate-700">
                  Top products
                </h2>
                <Link to="/reports" className="text-xs font-semibold text-merqo-700 hover:underline">
                  View all products
                </Link>
              </div>
              {productsQuery.data.products.length === 0 ? (
                <EmptyState
                  title="No product sales in this range"
                  description="Product performance appears here once POS sales or delivered online orders exist in range."
                  action={
                    can('PRODUCT_CREATE') || isOwner ? (
                      <Link
                        to="/catalog"
                        className="inline-flex h-8 items-center rounded-md border border-slate-300 bg-white px-3 text-xs font-medium text-slate-700 shadow-xs hover:bg-slate-50"
                      >
                        Go to Catalog
                      </Link>
                    ) : undefined
                  }
                />
              ) : (
                <div className="overflow-x-auto rounded-xl border border-slate-200 bg-white shadow-xs">
                  <table className="min-w-full divide-y divide-slate-200 text-sm">
                    <thead className="bg-slate-50 text-xs font-medium text-slate-500 uppercase">
                      <tr>
                        <th scope="col" className="px-4 py-3 text-left">
                          Product
                        </th>
                        <th scope="col" className="px-4 py-3 text-right">
                          Units
                        </th>
                        <th scope="col" className="px-4 py-3 text-right">
                          Net sales
                        </th>
                        {productsQuery.data.canSeeProfit ? (
                          <>
                            <th scope="col" className="px-4 py-3 text-right">
                              Gross profit
                            </th>
                            <th scope="col" className="px-4 py-3 text-right">
                              Margin
                            </th>
                          </>
                        ) : null}
                      </tr>
                    </thead>
                    <tbody className="divide-y divide-slate-100">
                      {productsQuery.data.products.map((p) => (
                        <tr key={p.variantId} className="hover:bg-slate-50">
                          <td className="px-4 py-2.5">
                            <p className="font-medium text-slate-900">{p.productName}</p>
                            <p className="font-mono text-xs text-slate-500">
                              {p.sku}
                              {p.variantLabel ? ` · ${p.variantLabel}` : ''}
                            </p>
                          </td>
                          <td className="px-4 py-2.5 text-right tabular-nums">
                            {formatQuantity(p.units)}
                          </td>
                          <td className="px-4 py-2.5 text-right tabular-nums">
                            {formatMoney(p.netSales)}
                          </td>
                          {productsQuery.data?.canSeeProfit ? (
                            <>
                              <td className="px-4 py-2.5 text-right font-medium tabular-nums">
                                {formatMoney(p.grossProfit)}
                              </td>
                              <td className="px-4 py-2.5 text-right tabular-nums">
                                {formatPct(p.marginPercent) || '—'}
                              </td>
                            </>
                          ) : null}
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
              )}
            </section>
          ) : null}
        </div>

        {canViewActionCenter ? (
          <section aria-labelledby="action-center-heading" className="min-w-0 space-y-3">
            <div className="flex items-center justify-between gap-2">
              <h2 id="action-center-heading" className="text-sm font-semibold text-slate-700">
                Action center
              </h2>
              <Link
                to="/action-center"
                className="text-xs font-semibold text-merqo-700 hover:underline"
              >
                View all alerts
              </Link>
            </div>
            <div className="rounded-xl border border-slate-200 bg-white p-4 shadow-xs space-y-4">
              {actionCenterQuery.isPending ? (
                <div className="space-y-3">
                  <Skeleton className="h-14 w-full" />
                  <Skeleton className="h-14 w-full" />
                  <Skeleton className="h-14 w-full" />
                </div>
              ) : actionCenterQuery.isError ? (
                <ErrorState title="Could not load alerts." error={actionCenterQuery.error} />
              ) : !Array.isArray(actionCenterQuery.data?.items) ||
                actionCenterQuery.data.items.length === 0 ? (
                <EmptyState
                  title="All clear"
                  description="No active alerts match your assigned locations right now."
                />
              ) : (
                <>
                  <div className="mb-3 flex flex-wrap gap-2 border-b border-slate-100 pb-3 text-xs">
                    <Badge tone="danger">{actionCenterQuery.data.highCount} High</Badge>
                    <Badge tone="warning">{actionCenterQuery.data.mediumCount} Medium</Badge>
                    <Badge tone="neutral">{actionCenterQuery.data.lowCount} Low</Badge>
                  </div>
                  <ul className="divide-y divide-slate-100">
                    {actionCenterQuery.data.items.slice(0, 8).map((item, idx) => (
                      <li
                        key={`${item.type}-${item.entityId ?? idx}`}
                        className="flex flex-col gap-1.5 py-3 first:pt-0 last:pb-0"
                      >
                        <div className="flex flex-wrap items-center justify-between gap-2">
                          <div className="flex flex-wrap items-center gap-1.5">
                            <Badge tone={severityTone(item.severity)}>{item.severity}</Badge>
                            {item.locationCode ? (
                              <Badge tone="neutral">{item.locationCode}</Badge>
                            ) : null}
                          </div>
                          <Link
                            to={item.targetRoute}
                            className="text-xs font-semibold text-merqo-700 hover:underline"
                          >
                            Review →
                          </Link>
                        </div>
                        <p className="text-sm font-medium text-slate-900">{item.title}</p>
                        <p className="text-xs text-slate-600">{item.detail}</p>
                      </li>
                    ))}
                  </ul>
                </>
              )}

              {(can('ORDER_VIEW') || can('SHIPMENT_VIEW') || can('PAYMENT_VERIFY')) && (
                <ul className="divide-y divide-slate-100 border-t border-slate-100 pt-3">
                  {can('ORDER_VIEW') ? (
                    <li className="flex items-center justify-between gap-3 py-2 text-xs">
                      <Link
                        to="/orders?needsAction=true"
                        className="font-medium text-slate-800 hover:text-merqo-700 hover:underline"
                      >
                        Orders awaiting confirmation
                      </Link>
                      <span className="font-semibold text-slate-700 tabular-nums">
                        {orderCountsQuery.data?.needsAction ?? '—'}
                      </span>
                    </li>
                  ) : null}
                  {can('SHIPMENT_VIEW') ? (
                    <>
                      <li className="flex items-center justify-between gap-3 py-2 text-xs">
                        <Link
                          to="/shipping?tab=ready"
                          className="font-medium text-slate-800 hover:text-merqo-700 hover:underline"
                        >
                          Ready to ship
                        </Link>
                        <span className="font-semibold text-slate-700 tabular-nums">
                          {shippingSummaryQuery.data?.readyToShipOrders ?? '—'}
                        </span>
                      </li>
                      <li className="flex items-center justify-between gap-3 py-2 text-xs">
                        <Link
                          to="/shipping?tab=exceptions"
                          className="font-medium text-slate-800 hover:text-merqo-700 hover:underline"
                        >
                          Shipping exceptions
                        </Link>
                        <span className="font-semibold text-slate-700 tabular-nums">
                          {shippingSummaryQuery.data?.exceptionsCount ?? '—'}
                        </span>
                      </li>
                    </>
                  ) : null}
                  {can('PAYMENT_VERIFY') ? (
                    <li className="flex items-center justify-between gap-3 py-2 text-xs">
                      <Link
                        to="/payments?tab=pending"
                        className="font-medium text-slate-800 hover:text-merqo-700 hover:underline"
                      >
                        Payments awaiting verification
                      </Link>
                      <span className="font-semibold text-slate-700 tabular-nums">
                        {Array.isArray(pendingPaymentsQuery.data)
                          ? pendingPaymentsQuery.data.length
                          : '—'}
                      </span>
                    </li>
                  ) : null}
                </ul>
              )}
            </div>
          </section>
        ) : null}
      </div>

      {/* Gated Operational & Capital Panels: each panel only renders when its response has permitted sections */}
      {(canViewDebts || isOwner || canViewStock || canViewOrdersPerf) && user ? (
        <section
          aria-label="Position, stock, and fulfillment panels"
          className="grid grid-cols-1 gap-4 md:grid-cols-2"
        >
          {canViewDebts &&
          debtsQuery.data &&
          (debtsQuery.data.supplierPayables || debtsQuery.data.courierReceivables) ? (
            <div className="rounded-xl border border-slate-200 bg-white p-4 shadow-xs space-y-3">
              <div className="flex items-center justify-between">
                <h2 className="text-sm font-semibold text-slate-900">Debts & receivables</h2>
                <Link
                  to="/payments"
                  className="text-xs font-semibold text-merqo-700 hover:underline"
                >
                  Open payments
                </Link>
              </div>
              <div className="grid gap-3 sm:grid-cols-2 text-xs">
                {debtsQuery.data.supplierPayables ? (
                  <div className="rounded-lg bg-slate-50 p-3">
                    <p className="font-medium text-slate-500 uppercase">Supplier payables</p>
                    <p className="mt-1 text-base font-semibold text-slate-900 tabular-nums">
                      {formatMoney(debtsQuery.data.supplierPayables.totalPayable)}
                    </p>
                    <p className="mt-0.5 text-slate-600">
                      {debtsQuery.data.supplierPayables.suppliersWithPayableCount} supplier(s) due ·
                      Advances: {formatMoney(debtsQuery.data.supplierPayables.totalAdvance)}
                    </p>
                  </div>
                ) : null}
                {debtsQuery.data.courierReceivables ? (
                  <div className="rounded-lg bg-slate-50 p-3">
                    <p className="font-medium text-slate-500 uppercase">Courier COD balance</p>
                    <p className="mt-1 text-base font-semibold text-slate-900 tabular-nums">
                      {formatMoney(debtsQuery.data.courierReceivables.totalWithCourier)}
                    </p>
                    <p className="mt-0.5 text-slate-600">
                      {debtsQuery.data.courierReceivables.unsettledOrdersCount} unsettled COD ·{' '}
                      {debtsQuery.data.courierReceivables.unverifiedOnlinePaymentsCount} unverified
                      payments
                    </p>
                  </div>
                ) : null}
              </div>
            </div>
          ) : null}

          {isOwner && investmentQuery.data && investmentQuery.data.netInvestedCapital !== undefined ? (
            <div className="rounded-xl border border-slate-200 bg-white p-4 shadow-xs space-y-3">
              <div className="flex items-center justify-between">
                <h2 className="text-sm font-semibold text-slate-900">Capital & investment</h2>
                <Link
                  to="/capital"
                  className="text-xs font-semibold text-merqo-700 hover:underline"
                >
                  Capital ledger
                </Link>
              </div>
              <div className="grid grid-cols-2 gap-3 text-xs">
                <div>
                  <p className="text-slate-500 uppercase">Net invested capital</p>
                  <p className="mt-0.5 text-base font-semibold text-slate-900 tabular-nums">
                    {formatMoney(investmentQuery.data.netInvestedCapital)}
                  </p>
                </div>
                <div>
                  <p className="text-slate-500 uppercase">Est. net assets</p>
                  <p className="mt-0.5 text-base font-semibold text-slate-900 tabular-nums">
                    {formatMoney(investmentQuery.data.estimatedNetBusinessAssets)}
                  </p>
                </div>
                <div>
                  <p className="text-slate-500 uppercase">Stock at cost</p>
                  <p className="mt-0.5 font-medium text-slate-800 tabular-nums">
                    {formatMoney(investmentQuery.data.currentStockValueAtCost)}
                  </p>
                </div>
                <div>
                  <p className="text-slate-500 uppercase">Return on stock</p>
                  <p className="mt-0.5 font-medium text-slate-800 tabular-nums">
                    {formatPct(investmentQuery.data.periodReturnOnStockPercent) || '—'}
                  </p>
                </div>
              </div>
            </div>
          ) : null}

          {canViewStock && stockQuery.data && stockQuery.data.onHandUnits !== undefined ? (
            <div className="rounded-xl border border-slate-200 bg-white p-4 shadow-xs space-y-3">
              <div className="flex items-center justify-between">
                <h2 className="text-sm font-semibold text-slate-900">Stock valuation & health</h2>
                <Link
                  to="/inventory"
                  className="text-xs font-semibold text-merqo-700 hover:underline"
                >
                  Open inventory
                </Link>
              </div>
              <div className="grid grid-cols-2 gap-3 text-xs sm:grid-cols-4">
                <div>
                  <p className="text-slate-500 uppercase">On hand</p>
                  <p className="mt-0.5 text-sm font-semibold text-slate-900 tabular-nums">
                    {formatQuantity(stockQuery.data.onHandUnits)} pcs
                  </p>
                  {stockQuery.data.stockValueAtCost !== undefined ? (
                    <p className="text-slate-600 tabular-nums">
                      {formatMoney(stockQuery.data.stockValueAtCost)}
                    </p>
                  ) : null}
                </div>
                <div>
                  <p className="text-slate-500 uppercase">With couriers</p>
                  <p className="mt-0.5 text-sm font-semibold text-slate-900 tabular-nums">
                    {formatQuantity(stockQuery.data.unitsWithCouriers)} pcs
                  </p>
                </div>
                <div>
                  <p className="text-slate-500 uppercase">Dead stock SKUs</p>
                  <p className="mt-0.5 text-sm font-semibold text-amber-800 tabular-nums">
                    {stockQuery.data.deadStockCount}
                  </p>
                </div>
                <div>
                  <p className="text-slate-500 uppercase">Overstocked</p>
                  <p className="mt-0.5 text-sm font-semibold text-slate-900 tabular-nums">
                    {stockQuery.data.overstockedCount}
                  </p>
                </div>
              </div>
            </div>
          ) : null}

          {canViewOrdersPerf &&
          ordersPerfQuery.data &&
          ordersPerfQuery.data.totalCreated !== undefined ? (
            <div className="rounded-xl border border-slate-200 bg-white p-4 shadow-xs space-y-3">
              <div className="flex items-center justify-between">
                <h2 className="text-sm font-semibold text-slate-900">Online orders performance</h2>
                <Link
                  to="/orders"
                  className="text-xs font-semibold text-merqo-700 hover:underline"
                >
                  Open orders
                </Link>
              </div>
              <div className="grid grid-cols-2 gap-3 text-xs sm:grid-cols-4">
                <div>
                  <p className="text-slate-500 uppercase">Created</p>
                  <p className="mt-0.5 text-sm font-semibold text-slate-900 tabular-nums">
                    {ordersPerfQuery.data.totalCreated}
                  </p>
                </div>
                <div>
                  <p className="text-slate-500 uppercase">Delivered</p>
                  <p className="mt-0.5 text-sm font-semibold text-emerald-700 tabular-nums">
                    {ordersPerfQuery.data.delivered} (
                    {formatPct(ordersPerfQuery.data.deliverySuccessRatePercent) || '—'})
                  </p>
                </div>
                <div>
                  <p className="text-slate-500 uppercase">Refused</p>
                  <p className="mt-0.5 text-sm font-semibold text-rose-700 tabular-nums">
                    {ordersPerfQuery.data.refused} (
                    {formatPct(ordersPerfQuery.data.refusalRatePercent) || '—'})
                  </p>
                </div>
                <div>
                  <p className="text-slate-500 uppercase">Cancelled</p>
                  <p className="mt-0.5 text-sm font-semibold text-slate-700 tabular-nums">
                    {ordersPerfQuery.data.cancelled} (
                    {formatPct(ordersPerfQuery.data.cancellationRatePercent) || '—'})
                  </p>
                </div>
              </div>
            </div>
          ) : null}
        </section>
      ) : null}

      {isLoading ? (
        <div
          role="status"
          aria-label="Checking the backend"
          className="grid gap-3 sm:grid-cols-2 lg:grid-cols-4"
        >
          <Skeleton className="h-24 w-full rounded-xl" />
          <Skeleton className="h-24 w-full rounded-xl" />
          <Skeleton className="h-24 w-full rounded-xl" />
          <Skeleton className="h-24 w-full rounded-xl" />
        </div>
      ) : null}

      {isWakingUp ? <ServerWakingUp /> : null}

      {!isLoading && !isWakingUp && error && !report ? (
        <ErrorState title="The backend could not be reached." error={error} />
      ) : null}

      {report ? <HealthPanel report={report} /> : null}
    </div>
  )
}
