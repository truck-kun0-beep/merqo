import { useContext, useMemo, useState } from 'react'
import { Link, useSearchParams } from 'react-router-dom'
import { useQuery } from '@tanstack/react-query'
import { fetchLocations } from '../api/business'
import {
  downloadProductsCsv,
  downloadProfitCsv,
  fetchBranchesReport,
  fetchProductsReport,
  fetchProfitLoss,
  fetchStaffReport,
  fetchStockReport,
  type BranchSortMetric,
  type ProductSortMetric,
} from '../api/finance'
import {
  Badge,
  Button,
  EmptyState,
  ErrorState,
  FormField,
  Input,
  PageHeader,
  Select,
  Skeleton,
} from '../components/ui'
import {
  buildReportFilter,
  dhakaTodayIso,
  shiftIsoDate,
  type PeriodOption,
} from '../lib/financeTrend'
import { formatDate, formatMoney, formatQuantity } from '../lib/format'
import { SessionContext } from '../session/sessionContext'

type ReportTab = 'pnl' | 'products' | 'branches' | 'staff' | 'stock'

const PERIOD_OPTIONS: Array<{ value: PeriodOption; label: string }> = [
  { value: 'TODAY', label: 'Today' },
  { value: 'YESTERDAY', label: 'Yesterday' },
  { value: 'LAST_7_DAYS', label: 'Last 7 days' },
  { value: 'LAST_30_DAYS', label: 'Last 30 days' },
  { value: 'THIS_MONTH', label: 'This month' },
  { value: 'LAST_MONTH', label: 'Last month' },
  { value: 'CUSTOM', label: 'Custom range' },
]

function triggerCsvDownload(filename: string, csvText: string) {
  const blob = new Blob([csvText], { type: 'text/csv;charset=utf-8;' })
  const url = URL.createObjectURL(blob)
  const link = document.createElement('a')
  link.href = url
  link.setAttribute('download', filename)
  document.body.appendChild(link)
  link.click()
  document.body.removeChild(link)
  URL.revokeObjectURL(url)
}

function pctText(val: number | string | null | undefined): string {
  if (val === null || val === undefined || val === '') return '—'
  const num = Number(val)
  return Number.isNaN(num) ? '—' : `${num.toFixed(1)}%`
}

/**
 * Full Phase 8 Finance & Operations Reports suite (`P&L`, `Products`, `Branches`, `Staff`, `Stock`).
 */
export default function ReportsPage() {
  const [searchParams, setSearchParams] = useSearchParams()
  const rawTab = (searchParams.get('tab') ?? 'pnl').toLowerCase()
  const activeTab: ReportTab =
    rawTab === 'products' ||
    rawTab === 'branches' ||
    rawTab === 'staff' ||
    rawTab === 'stock'
      ? rawTab
      : 'pnl'

  const sessionCtx = useContext(SessionContext)
  const user = sessionCtx?.user
  const can = sessionCtx?.can ?? (() => false)
  const isOwner = user?.accountType === 'OWNER'
  const canSeeCosts = Boolean(user && (isOwner || can('COST_VIEW')))

  const todayIso = useMemo(() => dhakaTodayIso(), [])
  const [periodOption, setPeriodOption] = useState<PeriodOption>('THIS_MONTH')
  const [customFrom, setCustomFrom] = useState(() => shiftIsoDate(todayIso, -29))
  const [customTo, setCustomTo] = useState(() => todayIso)
  const [selectedLocationId, setSelectedLocationId] = useState('')
  const [productSearch, setProductSearch] = useState('')
  const [productSort, setProductSort] = useState<ProductSortMetric>('NET_SALES')
  const [productAsc, setProductAsc] = useState(false)
  const [branchSort, setBranchSort] = useState<BranchSortMetric>('NET_SALES')
  const [branchAsc, setBranchAsc] = useState(false)
  const [exportError, setExportError] = useState<string | null>(null)
  const [exportBusy, setExportBusy] = useState(false)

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
  const ready = periodOption !== 'CUSTOM' || Boolean(customFrom && customTo)

  const pnlQuery = useQuery({
    queryKey: ['finance', 'reports', 'pnl', effectiveFilter],
    queryFn: () => fetchProfitLoss(effectiveFilter),
    enabled: ready && activeTab === 'pnl',
  })

  const productsQuery = useQuery({
    queryKey: ['finance', 'reports', 'products', effectiveFilter, productSearch, productSort, productAsc],
    queryFn: () =>
      fetchProductsReport({
        ...effectiveFilter,
        q: productSearch.trim() || undefined,
        sort: productSort,
        asc: productAsc,
        limit: 100,
      }),
    enabled: ready && activeTab === 'products',
  })

  const branchesQuery = useQuery({
    queryKey: ['finance', 'reports', 'branches', effectiveFilter, branchSort, branchAsc],
    queryFn: () =>
      fetchBranchesReport({
        ...effectiveFilter,
        sort: branchSort,
        asc: branchAsc,
      }),
    enabled: ready && activeTab === 'branches',
  })

  const staffQuery = useQuery({
    queryKey: ['finance', 'reports', 'staff', effectiveFilter],
    queryFn: () => fetchStaffReport(effectiveFilter),
    enabled: ready && activeTab === 'staff',
  })

  const stockQuery = useQuery({
    queryKey: ['finance', 'reports', 'stock', effectiveFilter],
    queryFn: () => fetchStockReport(effectiveFilter),
    enabled: ready && activeTab === 'stock',
  })

  function selectTab(tab: ReportTab) {
    setExportError(null)
    setSearchParams({ tab })
  }

  async function handleExportProfitCsv() {
    setExportError(null)
    setExportBusy(true)
    try {
      const csv = await downloadProfitCsv(effectiveFilter)
      triggerCsvDownload(`merqo-profit-${effectiveFilter.preset ?? 'custom'}.csv`, csv)
    } catch (err) {
      setExportError(err instanceof Error ? err.message : 'Failed to export P&L CSV.')
    } finally {
      setExportBusy(false)
    }
  }

  async function handleExportProductsCsv() {
    setExportError(null)
    setExportBusy(true)
    try {
      const csv = await downloadProductsCsv({
        ...effectiveFilter,
        q: productSearch.trim() || undefined,
        sort: productSort,
        asc: productAsc,
      })
      triggerCsvDownload(`merqo-products-${effectiveFilter.preset ?? 'custom'}.csv`, csv)
    } catch (err) {
      setExportError(err instanceof Error ? err.message : 'Failed to export Products CSV.')
    } finally {
      setExportBusy(false)
    }
  }

  return (
    <div className="space-y-6">
      <PageHeader
        title="Financial & operational reports"
        description="Profit & Loss, product profitability, branch comparison, staff activity, and stock valuation."
        breadcrumbs={[{ label: 'Overview', to: '/' }, { label: 'Reports' }]}
        actions={
          <Link
            to="/reports/definitions"
            className="inline-flex min-h-9 items-center rounded-lg border border-slate-300 bg-white px-3 py-1.5 text-xs font-semibold text-slate-700 hover:bg-slate-50"
          >
            Definitions
          </Link>
        }
      />

      {/* Navigation Tabs */}
      <div className="flex flex-wrap gap-2 border-b border-slate-200 pb-3" role="tablist">
        {(
          [
            { id: 'pnl', label: 'Profit & Loss' },
            { id: 'products', label: 'Products' },
            { id: 'branches', label: 'Branches' },
            { id: 'staff', label: 'Staff' },
            { id: 'stock', label: 'Stock' },
          ] as Array<{ id: ReportTab; label: string }>
        ).map((tab) => (
          <button
            key={tab.id}
            type="button"
            role="tab"
            aria-selected={activeTab === tab.id}
            onClick={() => selectTab(tab.id)}
            className={[
              'min-h-9 rounded-lg px-3.5 py-1.5 text-sm font-medium transition-colors',
              activeTab === tab.id
                ? 'bg-merqo-700 text-white'
                : 'border border-slate-200 bg-white text-slate-700 hover:bg-slate-50',
            ].join(' ')}
          >
            {tab.label}
          </button>
        ))}
      </div>

      {/* Filters */}
      <section className="rounded-xl border border-slate-200 bg-white p-4 shadow-xs">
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
              <FormField label="From">
                <Input
                  type="date"
                  value={customFrom}
                  onChange={(e) => setCustomFrom(e.target.value)}
                />
              </FormField>
              <FormField label="To">
                <Input type="date" value={customTo} onChange={(e) => setCustomTo(e.target.value)} />
              </FormField>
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

          {activeTab === 'pnl' && pnlQuery.data?.permissions?.canSeeProfit ? (
            <div className="md:ml-auto">
              <Button size="sm" variant="secondary" isLoading={exportBusy} onClick={handleExportProfitCsv}>
                Export P&L CSV
              </Button>
            </div>
          ) : null}
          {activeTab === 'products' && productsQuery.data ? (
            <div className="md:ml-auto">
              <Button
                size="sm"
                variant="secondary"
                isLoading={exportBusy}
                onClick={handleExportProductsCsv}
              >
                Export Products CSV
              </Button>
            </div>
          ) : null}
        </div>
        {exportError ? (
          <p role="alert" className="mt-2 text-xs text-rose-700">
            {exportError}
          </p>
        ) : null}
      </section>

      {/* P&L Tab */}
      {activeTab === 'pnl' ? (
        pnlQuery.isPending ? (
          <Skeleton className="h-64 w-full rounded-xl" />
        ) : pnlQuery.isError ? (
          <ErrorState title="Could not load Profit & Loss." error={pnlQuery.error} />
        ) : pnlQuery.data ? (
          <div className="space-y-6">
            <section className="overflow-x-auto rounded-xl border border-slate-200 bg-white shadow-xs">
              <table className="min-w-full divide-y divide-slate-200 text-sm">
                <thead className="bg-slate-50 text-xs font-medium text-slate-500 uppercase">
                  <tr>
                    <th className="px-4 py-3 text-left">Line item</th>
                    <th className="px-4 py-3 text-right">
                      Current ({formatDate(pnlQuery.data.range.from)} –{' '}
                      {formatDate(pnlQuery.data.range.to)})
                    </th>
                    <th className="px-4 py-3 text-right">
                      Previous ({formatDate(pnlQuery.data.range.previousFrom)} –{' '}
                      {formatDate(pnlQuery.data.range.previousTo)})
                    </th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-100 tabular-nums">
                  <tr>
                    <td className="px-4 py-3 font-medium text-slate-900">Net sales</td>
                    <td className="px-4 py-3 text-right font-semibold">
                      {formatMoney(pnlQuery.data.current.netSales)}
                    </td>
                    <td className="px-4 py-3 text-right text-slate-600">
                      {formatMoney(pnlQuery.data.previous.netSales)}
                    </td>
                  </tr>
                  <tr>
                    <td className="px-4 py-3 text-slate-700">Delivery income</td>
                    <td className="px-4 py-3 text-right">
                      {formatMoney(pnlQuery.data.current.deliveryIncome)}
                    </td>
                    <td className="px-4 py-3 text-right text-slate-600">
                      {formatMoney(pnlQuery.data.previous.deliveryIncome)}
                    </td>
                  </tr>
                  {pnlQuery.data.permissions.canSeeProfit ? (
                    <>
                      <tr>
                        <td className="px-4 py-3 text-slate-700">Cost of goods sold (COGS)</td>
                        <td className="px-4 py-3 text-right">
                          {formatMoney(pnlQuery.data.current.cogs)}
                        </td>
                        <td className="px-4 py-3 text-right text-slate-600">
                          {formatMoney(pnlQuery.data.previous.cogs)}
                        </td>
                      </tr>
                      <tr className="bg-slate-50/70">
                        <td className="px-4 py-3 font-semibold text-slate-900">
                          Gross profit ({pctText(pnlQuery.data.current.grossMarginPercent)})
                        </td>
                        <td className="px-4 py-3 text-right font-semibold text-slate-900">
                          {formatMoney(pnlQuery.data.current.grossProfit)}
                        </td>
                        <td className="px-4 py-3 text-right text-slate-600">
                          {formatMoney(pnlQuery.data.previous.grossProfit)}
                        </td>
                      </tr>
                      <tr>
                        <td className="px-4 py-3 text-slate-700">Inventory shrinkage</td>
                        <td className="px-4 py-3 text-right">
                          {formatMoney(pnlQuery.data.current.shrinkage)}
                        </td>
                        <td className="px-4 py-3 text-right text-slate-600">
                          {formatMoney(pnlQuery.data.previous.shrinkage)}
                        </td>
                      </tr>
                      <tr>
                        <td className="px-4 py-3 text-slate-700">Courier fees</td>
                        <td className="px-4 py-3 text-right">
                          {formatMoney(pnlQuery.data.current.courierFees)}
                        </td>
                        <td className="px-4 py-3 text-right text-slate-600">
                          {formatMoney(pnlQuery.data.previous.courierFees)}
                        </td>
                      </tr>
                      <tr>
                        <td className="px-4 py-3 text-slate-700">Direct location costs</td>
                        <td className="px-4 py-3 text-right">
                          {formatMoney(pnlQuery.data.current.directCostsTotal)}
                        </td>
                        <td className="px-4 py-3 text-right text-slate-600">
                          {formatMoney(pnlQuery.data.previous.directCostsTotal)}
                        </td>
                      </tr>
                      <tr>
                        <td className="px-4 py-3 text-slate-700">Allocated central share</td>
                        <td className="px-4 py-3 text-right">
                          {formatMoney(pnlQuery.data.current.allocatedCentralCosts)}
                        </td>
                        <td className="px-4 py-3 text-right text-slate-600">
                          {formatMoney(pnlQuery.data.previous.allocatedCentralCosts)}
                        </td>
                      </tr>
                      <tr>
                        <td className="px-4 py-3 font-medium text-slate-900">Operating expenses</td>
                        <td className="px-4 py-3 text-right font-medium">
                          {formatMoney(pnlQuery.data.current.operatingExpenses)}
                        </td>
                        <td className="px-4 py-3 text-right text-slate-600">
                          {formatMoney(pnlQuery.data.previous.operatingExpenses)}
                        </td>
                      </tr>
                      <tr className="bg-emerald-50/50">
                        <td className="px-4 py-3 font-semibold text-slate-900">
                          Operating profit ({pctText(pnlQuery.data.current.operatingMarginPercent)})
                        </td>
                        <td className="px-4 py-3 text-right font-bold text-slate-900">
                          {formatMoney(pnlQuery.data.current.operatingProfit)}
                        </td>
                        <td className="px-4 py-3 text-right font-medium text-slate-700">
                          {formatMoney(pnlQuery.data.previous.operatingProfit)}
                        </td>
                      </tr>
                    </>
                  ) : null}
                  <tr>
                    <td className="px-4 py-3 font-medium text-slate-900">
                      Net cash received <span className="text-xs text-slate-500">(excludes expenses)</span>
                    </td>
                    <td className="px-4 py-3 text-right font-semibold">
                      {formatMoney(pnlQuery.data.current.cashMovements.netCashReceived)}
                    </td>
                    <td className="px-4 py-3 text-right text-slate-600">
                      {formatMoney(pnlQuery.data.previous.cashMovements.netCashReceived)}
                    </td>
                  </tr>
                </tbody>
              </table>
            </section>

            {pnlQuery.data.costLines && pnlQuery.data.costLines.length > 0 ? (
              <section className="rounded-xl border border-slate-200 bg-white p-4 shadow-xs space-y-3">
                <h2 className="text-sm font-semibold text-slate-900">Operating cost lines breakdown</h2>
                <div className="divide-y divide-slate-100 text-sm">
                  {pnlQuery.data.costLines.map((line) => (
                    <div
                      key={`${line.categoryId}-${line.allocatedCentral ? 'c' : 'd'}`}
                      className="flex items-center justify-between py-2"
                    >
                      <div className="flex flex-wrap items-center gap-2">
                        <span className="font-medium text-slate-900">{line.label}</span>
                        <Badge tone={line.kind === 'FIXED' ? 'neutral' : 'info'}>{line.kind}</Badge>
                        {line.allocatedCentral ? <Badge tone="warning">Central share</Badge> : null}
                      </div>
                      <span className="font-semibold text-slate-900 tabular-nums">
                        {formatMoney(line.amount)}
                      </span>
                    </div>
                  ))}
                </div>
              </section>
            ) : null}
          </div>
        ) : null
      ) : null}

      {/* Products Tab */}
      {activeTab === 'products' ? (
        <div className="space-y-4">
          <div className="flex flex-col gap-3 sm:flex-row sm:items-end">
            <div className="w-full sm:max-w-xs">
              <FormField label="Search SKU or product">
                <Input
                  value={productSearch}
                  onChange={(e) => setProductSearch(e.target.value)}
                  placeholder="SKU or name..."
                />
              </FormField>
            </div>
            <div className="w-full sm:w-48">
              <FormField label="Sort by">
                <Select
                  value={productSort}
                  onChange={(e) => setProductSort(e.target.value as ProductSortMetric)}
                >
                  <option value="NET_SALES">Net sales</option>
                  <option value="UNITS">Units sold</option>
                  {canSeeCosts ? <option value="GROSS_PROFIT">Gross profit</option> : null}
                  {canSeeCosts ? <option value="MARGIN">Margin %</option> : null}
                  <option value="RETURN_RATE">Return rate %</option>
                  <option value="DISCOUNT_PERCENT">Discount %</option>
                </Select>
              </FormField>
            </div>
            <Button size="sm" variant="secondary" onClick={() => setProductAsc((v) => !v)}>
              {productAsc ? 'Ascending ↑' : 'Descending ↓'}
            </Button>
          </div>

          {productsQuery.isPending ? (
            <Skeleton className="h-56 w-full rounded-xl" />
          ) : productsQuery.isError ? (
            <ErrorState title="Could not load product report." error={productsQuery.error} />
          ) : !productsQuery.data || productsQuery.data.products.length === 0 ? (
            <EmptyState
              title="No matching product rows"
              description="Open Point of sale to record sales, or adjust the date range and search query."
              action={
                <Link
                  to="/pos"
                  className="inline-flex h-8 items-center rounded-md border border-slate-300 bg-white px-3 text-xs font-medium text-slate-700 shadow-xs hover:bg-slate-50"
                >
                  Open Point of sale
                </Link>
              }
            />
          ) : (
            <div className="overflow-x-auto rounded-xl border border-slate-200 bg-white shadow-xs">
              <table className="min-w-full divide-y divide-slate-200 text-sm">
                <thead className="bg-slate-50 text-xs font-medium text-slate-500 uppercase">
                  <tr>
                    <th className="px-4 py-3 text-left">Product / SKU</th>
                    <th className="px-4 py-3 text-right">Units</th>
                    <th className="px-4 py-3 text-right">Returns</th>
                    <th className="px-4 py-3 text-right">Discount</th>
                    <th className="px-4 py-3 text-right">Net sales</th>
                    {productsQuery.data.canSeeProfit ? (
                      <>
                        <th className="px-4 py-3 text-right">COGS</th>
                        <th className="px-4 py-3 text-right">Gross profit</th>
                        <th className="px-4 py-3 text-right">Margin %</th>
                      </>
                    ) : null}
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-100 tabular-nums">
                  {productsQuery.data.products.map((row) => (
                    <tr key={row.variantId} className="hover:bg-slate-50">
                      <td className="px-4 py-2.5">
                        <p className="font-medium text-slate-900">{row.productName}</p>
                        <p className="font-mono text-xs text-slate-500">
                          {row.sku}
                          {row.variantLabel ? ` · ${row.variantLabel}` : ''}
                        </p>
                      </td>
                      <td className="px-4 py-2.5 text-right">{formatQuantity(row.units)}</td>
                      <td className="px-4 py-2.5 text-right">
                        {formatQuantity(row.unitsReturned)} ({pctText(row.returnRatePercent)})
                      </td>
                      <td className="px-4 py-2.5 text-right">
                        {formatMoney(row.discountGiven)} ({pctText(row.discountPercentOfList)})
                      </td>
                      <td className="px-4 py-2.5 text-right font-semibold">
                        {formatMoney(row.netSales)}
                      </td>
                      {productsQuery.data?.canSeeProfit ? (
                        <>
                          <td className="px-4 py-2.5 text-right">{formatMoney(row.cogs)}</td>
                          <td className="px-4 py-2.5 text-right font-medium">
                            {formatMoney(row.grossProfit)}
                          </td>
                          <td className="px-4 py-2.5 text-right">{pctText(row.marginPercent)}</td>
                        </>
                      ) : null}
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
        </div>
      ) : null}

      {/* Branches Tab */}
      {activeTab === 'branches' ? (
        branchesQuery.isPending ? (
          <Skeleton className="h-56 w-full rounded-xl" />
        ) : branchesQuery.isError ? (
          <ErrorState title="Could not load branch comparison." error={branchesQuery.error} />
        ) : !branchesQuery.data || branchesQuery.data.branches.length === 0 ? (
          <EmptyState
            title="No branches in range"
            description="Create a branch or adjust filters to compare branches."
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
          <div className="space-y-3">
            <div className="flex flex-wrap items-center gap-2">
              <div className="w-52">
                <FormField label="Rank by">
                  <Select
                    value={branchSort}
                    onChange={(e) => setBranchSort(e.target.value as BranchSortMetric)}
                  >
                    <option value="NET_SALES">Net sales</option>
                    {branchesQuery.data.canSeeProfit ? (
                      <>
                        <option value="GROSS_PROFIT">Gross profit</option>
                        <option value="OPERATING_PROFIT">Operating profit</option>
                        <option value="MARGIN">Operating margin %</option>
                      </>
                    ) : null}
                    <option value="SALES_PER_EMPLOYEE">Sales per staff</option>
                    <option value="CANCELLATION_RATE">Cancellation rate %</option>
                  </Select>
                </FormField>
              </div>
              <Button size="sm" variant="secondary" onClick={() => setBranchAsc((v) => !v)} className="mt-5">
                {branchAsc ? 'Ascending ↑' : 'Descending ↓'}
              </Button>
            </div>
            <div className="overflow-x-auto rounded-xl border border-slate-200 bg-white shadow-xs">
              <table className="min-w-full divide-y divide-slate-200 text-sm">
                <thead className="bg-slate-50 text-xs font-medium text-slate-500 uppercase">
                  <tr>
                    <th className="px-4 py-3 text-left">Location</th>
                    <th className="px-4 py-3 text-right">Net sales</th>
                    {branchesQuery.data.canSeeProfit ? (
                      <>
                        <th className="px-4 py-3 text-right">Gross profit</th>
                        <th className="px-4 py-3 text-right">Operating profit</th>
                        <th className="px-4 py-3 text-right">Margin %</th>
                      </>
                    ) : null}
                    <th className="px-4 py-3 text-right">Staff</th>
                    <th className="px-4 py-3 text-right">Sales/staff</th>
                    <th className="px-4 py-3 text-right">Orders (Cancelled %)</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-100 tabular-nums">
                  {branchesQuery.data.branches.map((b) => (
                    <tr key={b.locationId}>
                      <td className="px-4 py-3 font-medium text-slate-900">
                        {b.locationName} ({b.locationCode})
                      </td>
                      <td className="px-4 py-3 text-right">{formatMoney(b.netSales)}</td>
                      {branchesQuery.data?.canSeeProfit ? (
                        <>
                          <td className="px-4 py-3 text-right">{formatMoney(b.grossProfit)}</td>
                          <td className="px-4 py-3 text-right font-semibold">
                            {formatMoney(b.operatingProfit)}
                          </td>
                          <td className="px-4 py-3 text-right">{pctText(b.operatingMarginPercent)}</td>
                        </>
                      ) : null}
                      <td className="px-4 py-3 text-right">{b.activeEmployees}</td>
                      <td className="px-4 py-3 text-right">{formatMoney(b.salesPerEmployee)}</td>
                      <td className="px-4 py-3 text-right">
                        {b.orderCount} ({pctText(b.cancellationRatePercent)})
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          </div>
        )
      ) : null}

      {/* Staff Tab */}
      {activeTab === 'staff' ? (
        staffQuery.isPending ? (
          <Skeleton className="h-56 w-full rounded-xl" />
        ) : staffQuery.isError ? (
          <ErrorState title="Could not load staff report." error={staffQuery.error} />
        ) : !staffQuery.data || staffQuery.data.staff.length === 0 ? (
          <EmptyState
            title="No staff activity"
            description="No recorded sales or order actions in this period."
            action={
              <Link
                to="/pos"
                className="inline-flex h-8 items-center rounded-md border border-slate-300 bg-white px-3 text-xs font-medium text-slate-700 shadow-xs hover:bg-slate-50"
              >
                Open Point of sale
              </Link>
            }
          />
        ) : (
          <div className="overflow-x-auto rounded-xl border border-slate-200 bg-white shadow-xs">
            <table className="min-w-full divide-y divide-slate-200 text-sm">
              <thead className="bg-slate-50 text-xs font-medium text-slate-500 uppercase">
                <tr>
                  <th className="px-4 py-3 text-left">Staff member</th>
                  <th className="px-4 py-3 text-right">POS sales</th>
                  <th className="px-4 py-3 text-right">POS net sales</th>
                  <th className="px-4 py-3 text-right">Avg ticket</th>
                  <th className="px-4 py-3 text-right">Discounts given</th>
                  <th className="px-4 py-3 text-right">Returns</th>
                  <th className="px-4 py-3 text-right">Calls / Confirmed</th>
                  <th className="px-4 py-3 text-right">Shipments</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100 tabular-nums">
                {staffQuery.data.staff.map((st) => (
                  <tr key={st.userId}>
                    <td className="px-4 py-3">
                      <p className="font-medium text-slate-900">{st.fullName ?? st.username}</p>
                      <p className="text-xs text-slate-500">
                        {st.username} · {st.accountType}
                      </p>
                    </td>
                    <td className="px-4 py-3 text-right">{st.posSalesCount}</td>
                    <td className="px-4 py-3 text-right font-semibold">{formatMoney(st.posNetSales)}</td>
                    <td className="px-4 py-3 text-right">{formatMoney(st.avgTicket) || '—'}</td>
                    <td className="px-4 py-3 text-right">{formatMoney(st.manualDiscountTotal)}</td>
                    <td className="px-4 py-3 text-right">{st.posReturnsCount}</td>
                    <td className="px-4 py-3 text-right">
                      {st.callAttemptsCount} / {st.ordersConfirmedCount}
                    </td>
                    <td className="px-4 py-3 text-right">{st.shipmentsBookedCount}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )
      ) : null}

      {/* Stock Tab */}
      {activeTab === 'stock' ? (
        stockQuery.isPending ? (
          <Skeleton className="h-56 w-full rounded-xl" />
        ) : stockQuery.isError ? (
          <ErrorState title="Could not load stock report." error={stockQuery.error} />
        ) : stockQuery.data ? (
          <div className="space-y-6">
            <div className="grid grid-cols-2 gap-3 sm:grid-cols-4">
              <div className="rounded-xl border border-slate-200 bg-white p-4 shadow-xs">
                <p className="text-xs text-slate-500 uppercase">On hand</p>
                <p className="mt-1 text-lg font-semibold text-slate-900 tabular-nums">
                  {formatQuantity(stockQuery.data.onHandUnits)} pcs
                </p>
                {stockQuery.data.canSeeCosts ? (
                  <p className="text-xs text-slate-600 tabular-nums">
                    {formatMoney(stockQuery.data.stockValueAtCost)}
                  </p>
                ) : null}
              </div>
              <div className="rounded-xl border border-slate-200 bg-white p-4 shadow-xs">
                <p className="text-xs text-slate-500 uppercase">With couriers</p>
                <p className="mt-1 text-lg font-semibold text-slate-900 tabular-nums">
                  {formatQuantity(stockQuery.data.unitsWithCouriers)} pcs
                </p>
                {stockQuery.data.canSeeCosts ? (
                  <p className="text-xs text-slate-600 tabular-nums">
                    {formatMoney(stockQuery.data.withCouriersValue)}
                  </p>
                ) : null}
              </div>
              <div className="rounded-xl border border-slate-200 bg-white p-4 shadow-xs">
                <p className="text-xs text-slate-500 uppercase">Dead stock SKUs</p>
                <p className="mt-1 text-lg font-semibold text-amber-800 tabular-nums">
                  {stockQuery.data.deadStockCount}
                </p>
              </div>
              <div className="rounded-xl border border-slate-200 bg-white p-4 shadow-xs">
                <p className="text-xs text-slate-500 uppercase">Overstocked SKUs</p>
                <p className="mt-1 text-lg font-semibold text-slate-900 tabular-nums">
                  {stockQuery.data.overstockedCount}
                </p>
              </div>
            </div>

            {stockQuery.data.flaggedItems.length > 0 ? (
              <div className="overflow-x-auto rounded-xl border border-slate-200 bg-white shadow-xs">
                <table className="min-w-full divide-y divide-slate-200 text-sm">
                  <thead className="bg-slate-50 text-xs font-medium text-slate-500 uppercase">
                    <tr>
                      <th className="px-4 py-3 text-left">Location</th>
                      <th className="px-4 py-3 text-left">SKU / Product</th>
                      <th className="px-4 py-3 text-right">On hand</th>
                      <th className="px-4 py-3 text-right">30d sold</th>
                      <th className="px-4 py-3 text-left">Flag</th>
                      {stockQuery.data.canSeeCosts ? (
                        <th className="px-4 py-3 text-right">Value at cost</th>
                      ) : null}
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-slate-100 tabular-nums">
                    {stockQuery.data.flaggedItems.map((it) => (
                      <tr key={`${it.locationId}-${it.variantId}`}>
                        <td className="px-4 py-2.5 font-medium">{it.locationCode}</td>
                        <td className="px-4 py-2.5">
                          <p className="font-medium text-slate-900">{it.productName}</p>
                          <p className="font-mono text-xs text-slate-500">{it.sku}</p>
                        </td>
                        <td className="px-4 py-2.5 text-right">{it.onHand}</td>
                        <td className="px-4 py-2.5 text-right">{it.unitsSoldLast30Days}</td>
                        <td className="px-4 py-2.5">
                          <div className="flex gap-1">
                            {it.deadStock ? <Badge tone="warning">Dead stock</Badge> : null}
                            {it.overstocked ? <Badge tone="info">Overstock</Badge> : null}
                          </div>
                        </td>
                        {stockQuery.data?.canSeeCosts ? (
                          <td className="px-4 py-2.5 text-right font-medium">
                            {formatMoney(it.valueAtCost)}
                          </td>
                        ) : null}
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            ) : stockQuery.data.onHandUnits === 0 && stockQuery.data.byLocation.length === 0 ? (
              <EmptyState
                title="No stock on hand yet"
                description="Add a location and import products or receive a purchase order to track stock valuation."
                action={
                  <Link
                    to="/inventory"
                    className="inline-flex h-8 items-center rounded-md border border-slate-300 bg-white px-3 text-xs font-medium text-slate-700 shadow-xs hover:bg-slate-50"
                  >
                    Open Inventory
                  </Link>
                }
              />
            ) : (
              <EmptyState
                title="No dead or overstocked SKUs"
                description="All active SKUs in this scope are moving normally."
              />
            )}
          </div>
        ) : null
      ) : null}
    </div>
  )
}
