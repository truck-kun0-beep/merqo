import { useEffect, useMemo, useState } from 'react'
import { Link } from 'react-router-dom'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import {
  createCostCategory,
  fetchCostCategories,
  fetchCostGrid,
  fetchCostHistory,
  previewCostImpact,
  setCostEntry,
  setCostSchedule,
  updateCostCategory,
  type CostCategoryView,
  type CostGridRowView,
  type CostKind,
  type CostPreviewView,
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
import { HelpHint } from '../components/help/HelpHint'
import {
  costCategoryFormSchema,
  dhakaCurrentMonth,
  validateCostModalSubmission,
} from '../lib/financeValidation'
import { formatDateTime, formatMoney, readErrorDetails } from '../lib/format'
import { useSession } from '../session/sessionContext'

interface CostRowGroup {
  groupKey: string
  categoryLabel: string
  categoryCode: string
  kind: CostKind
  employeePay: boolean
  employeeName: string | null
  cellsByScopeKey: Map<string, CostGridRowView>
}

function scopeKey(locationId: string | null): string {
  return locationId ?? 'CENTRAL'
}

/**
 * Phase 8 Monthly Operating Costs page:
 * - Month picker & scoped location filter
 * - Grid (categories + owner-only employee pay rows across locations & Central)
 * - Unconfirmed scheduled cost indicators
 * - Inline Edit Modal switching Entry ("this month only") vs Schedule ("effective from month onward")
 *   with Zod old-month / >50% note checks and debounced live What-If profit impact preview
 * - Version History drawer & Owner/fixed-edit Category manager
 */
export default function CostsPage() {
  const { user, can } = useSession()
  const queryClient = useQueryClient()
  const currentMonth = useMemo(() => dhakaCurrentMonth(), [])

  const [month, setMonth] = useState(currentMonth)
  const [selectedScope, setSelectedScope] = useState('') // '' | 'CENTRAL' | locationId
  const [showHistory, setShowHistory] = useState(false)
  const [showCategories, setShowCategories] = useState(false)

  // Inline Edit Modal state
  const [editingCell, setEditingCell] = useState<CostGridRowView | null>(null)
  const [writeMode, setWriteMode] = useState<'ENTRY' | 'SCHEDULE'>('ENTRY')
  const [amountInput, setAmountInput] = useState('')
  const [noteInput, setNoteInput] = useState('')
  const [modalError, setModalError] = useState<string | null>(null)
  const [previewData, setPreviewData] = useState<CostPreviewView | null>(null)
  const [previewLoading, setPreviewLoading] = useState(false)
  const [saveBanner, setSaveBanner] = useState<string | null>(null)

  // Category creation state
  const [catCode, setCatCode] = useState('')
  const [catLabel, setCatLabel] = useState('')
  const [catKind, setCatKind] = useState<CostKind>('VARIABLE')
  const [catSortOrder, setCatSortOrder] = useState('150')
  const [catError, setCatError] = useState<string | null>(null)

  const canEditFixed = Boolean(user && (user.accountType === 'OWNER' || can('COST_EDIT_FIXED')))
  const isCompanyViewer = Boolean(
    user && (user.accountType === 'OWNER' || can('DASHBOARD_COMPANY_VIEW')),
  )

  const gridFilter = useMemo(() => {
    if (selectedScope === 'CENTRAL') return { month, centralOnly: true }
    if (selectedScope) return { month, locationId: selectedScope }
    return { month }
  }, [month, selectedScope])

  const gridQuery = useQuery({
    queryKey: ['finance', 'costs', 'grid', gridFilter],
    queryFn: () => fetchCostGrid(gridFilter),
  })

  const historyQuery = useQuery({
    queryKey: ['finance', 'costs', 'history', selectedScope],
    queryFn: () =>
      fetchCostHistory(
        selectedScope === 'CENTRAL'
          ? { centralOnly: true }
          : selectedScope
            ? { locationId: selectedScope }
            : {},
      ),
    enabled: showHistory,
  })

  const categoriesQuery = useQuery({
    queryKey: ['finance', 'costs', 'categories'],
    queryFn: () => fetchCostCategories(false),
    enabled: showCategories && canEditFixed,
  })

  function openEditModal(cell: CostGridRowView) {
    setEditingCell(cell)
    setWriteMode(cell.source === 'SCHEDULE' ? 'SCHEDULE' : 'ENTRY')
    setAmountInput(String(cell.amount ?? '0'))
    setNoteInput('')
    setModalError(null)
    setPreviewData(null)
    setSaveBanner(null)
  }

  // Debounced live profit what-if simulation as user edits amount inside modal
  useEffect(() => {
    if (!editingCell || !/^\d{4}-\d{2}$/.test(month)) return
    const trimmed = amountInput.trim()
    if (!/^\d+(\.\d{1,2})?$/.test(trimmed)) {
      return
    }
    const numeric = Number(trimmed)
    if (numeric < 0 || numeric > 99_999_999.99) {
      return
    }
    const timer = setTimeout(async () => {
      setPreviewLoading(true)
      try {
        const lastDay = new Date(Number(month.slice(0, 4)), Number(month.slice(5, 7)), 0).getDate()
        const res = await previewCostImpact({
          from: `${month}-01`,
          to: `${month}-${String(lastDay).padStart(2, '0')}`,
          locationId: editingCell.locationId,
          categoryId: editingCell.categoryId,
          employeeId: editingCell.employeeId,
          month,
          amount: numeric,
        })
        setPreviewData(res)
      } catch {
        setPreviewData(null)
      } finally {
        setPreviewLoading(false)
      }
    }, 250)
    return () => clearTimeout(timer)
  }, [editingCell, amountInput, month])

  const writeCostMutation = useMutation({
    mutationFn: async () => {
      if (!editingCell) throw new Error('No cost cell selected.')
      const validation = validateCostModalSubmission({
        amount: amountInput,
        note: noteInput,
        writeMode,
        month,
        previousAmount: editingCell.amount,
        currentMonth,
      })
      if (!validation.ok) {
        throw new Error(validation.fieldError)
      }
      if (writeMode === 'ENTRY') {
        return setCostEntry({
          locationId: editingCell.locationId,
          categoryId: editingCell.categoryId,
          employeeId: editingCell.employeeId,
          month,
          amount: validation.amount,
          note: validation.note,
        })
      }
      return setCostSchedule({
        locationId: editingCell.locationId,
        categoryId: editingCell.categoryId,
        employeeId: editingCell.employeeId,
        effectiveMonth: month,
        amount: validation.amount,
        note: validation.note,
      })
    },
    onSuccess: async (res) => {
      setSaveBanner(
        res.unchanged
          ? `${res.row.categoryLabel} (${res.row.locationCode}) was already ${formatMoney(res.row.amount)}.`
          : `Saved ${res.writeKind.toLowerCase()} for ${res.row.categoryLabel} (${res.row.locationCode}) at ${formatMoney(res.row.amount)}.`,
      )
      setEditingCell(null)
      await queryClient.invalidateQueries({ queryKey: ['finance', 'costs'] })
      await queryClient.invalidateQueries({ queryKey: ['finance', 'overview'] })
    },
    onError: (err) => {
      setModalError(readErrorDetails(err).message)
    },
  })

  const createCategoryMutation = useMutation({
    mutationFn: async () => {
      const parsed = costCategoryFormSchema.safeParse({
        code: catCode,
        label: catLabel,
        kind: catKind,
        sortOrder: catSortOrder,
      })
      if (!parsed.success) {
        throw new Error(parsed.error.issues[0]?.message ?? 'Invalid category fields.')
      }
      return createCostCategory({
        code: parsed.data.code.toUpperCase(),
        label: parsed.data.label,
        kind: parsed.data.kind,
        sortOrder: parsed.data.sortOrder ? Number(parsed.data.sortOrder) : 150,
      })
    },
    onSuccess: async () => {
      setCatCode('')
      setCatLabel('')
      setCatError(null)
      await queryClient.invalidateQueries({ queryKey: ['finance', 'costs'] })
    },
    onError: (err) => {
      setCatError(readErrorDetails(err).message)
    },
  })

  const toggleCategoryActiveMutation = useMutation({
    mutationFn: (cat: CostCategoryView) =>
      updateCostCategory(cat.id, {
        label: cat.label,
        kind: cat.kind,
        active: !cat.active,
        sortOrder: cat.sortOrder,
      }),
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: ['finance', 'costs'] })
    },
  })

  const groupedRows = useMemo(() => {
    const rows = gridQuery.data?.rows ?? []
    const map = new Map<string, CostRowGroup>()
    for (const r of rows) {
      const gKey = `${r.categoryId}::${r.employeeId ?? 'NONE'}`
      let group = map.get(gKey)
      if (!group) {
        group = {
          groupKey: gKey,
          categoryLabel: r.categoryLabel,
          categoryCode: r.categoryCode,
          kind: r.kind,
          employeePay: r.employeePay,
          employeeName: r.employeeName,
          cellsByScopeKey: new Map(),
        }
        map.set(gKey, group)
      }
      group.cellsByScopeKey.set(scopeKey(r.locationId), r)
    }
    return Array.from(map.values())
  }, [gridQuery.data?.rows])

  return (
    <div className="space-y-6">
      <PageHeader
        title="Monthly costs"
        description="Manage branch and shared operating costs with monthly actual entries or effective-dated schedules."
        breadcrumbs={[{ label: 'Overview', to: '/' }, { label: 'Costs' }]}
        actions={
          <div className="flex flex-wrap gap-2">
            {isCompanyViewer ? (
              <Link
                to="/costs/allocation"
                className="inline-flex min-h-9 items-center rounded-lg border border-slate-300 bg-white px-3 py-1.5 text-xs font-semibold text-slate-700 hover:bg-slate-50"
              >
                Allocation rules
              </Link>
            ) : null}
            {canEditFixed ? (
              <Button
                size="sm"
                variant={showCategories ? 'primary' : 'secondary'}
                onClick={() => setShowCategories((v) => !v)}
              >
                {showCategories ? 'Hide categories' : 'Manage categories'}
              </Button>
            ) : null}
            <Button
              size="sm"
              variant={showHistory ? 'primary' : 'secondary'}
              onClick={() => setShowHistory((v) => !v)}
            >
              {showHistory ? 'Hide history' : 'Version history'}
            </Button>
          </div>
        }
      />

      {saveBanner ? (
        <div
          role="status"
          className="rounded-lg border border-emerald-200 bg-emerald-50 px-4 py-2.5 text-sm text-emerald-900"
        >
          {saveBanner}
        </div>
      ) : null}

      <section className="rounded-xl border border-slate-200 bg-white p-4 shadow-xs">
        <div className="flex flex-col gap-3 sm:flex-row sm:flex-wrap sm:items-end">
          <div className="w-full sm:w-44">
            <FormField label="Billing month">
              <Input type="month" value={month} onChange={(e) => setMonth(e.target.value)} />
            </FormField>
          </div>

          <div className="w-full sm:w-60">
            <FormField label="Scope">
              <Select value={selectedScope} onChange={(e) => setSelectedScope(e.target.value)}>
                <option value="">All visible scopes</option>
                {(gridQuery.data?.scopes ?? []).map((sc) => (
                  <option key={scopeKey(sc.id)} value={sc.central ? 'CENTRAL' : sc.id ?? ''}>
                    {sc.name} ({sc.code})
                  </option>
                ))}
              </Select>
            </FormField>
          </div>

          {gridQuery.data ? (
            <div className="flex flex-wrap gap-4 sm:ml-auto">
              <div>
                <p className="text-[11px] font-medium text-slate-500 uppercase">Total effective</p>
                <p className="text-base font-semibold text-slate-900 tabular-nums">
                  {formatMoney(gridQuery.data.totalEffective)}
                </p>
              </div>
              <div>
                <p className="text-[11px] font-medium text-slate-500 uppercase">Confirmed entries</p>
                <p className="text-base font-semibold text-slate-900 tabular-nums">
                  {formatMoney(gridQuery.data.totalConfirmed)}
                </p>
              </div>
              <div>
                <p className="text-[11px] font-medium text-slate-500 uppercase">Unconfirmed</p>
                <p className="text-base font-semibold text-amber-800 tabular-nums">
                  {gridQuery.data.unconfirmedCount} cell(s)
                </p>
              </div>
            </div>
          ) : null}
        </div>
      </section>

      {showCategories && canEditFixed ? (
        <section
          aria-label="Cost category manager"
          className="rounded-xl border border-slate-200 bg-white p-4 shadow-xs space-y-4"
        >
          <h2 className="text-sm font-semibold text-slate-900">Cost categories</h2>
          {catError ? (
            <p role="alert" className="rounded-lg bg-rose-50 px-3 py-2 text-xs text-rose-800">
              {catError}
            </p>
          ) : null}
          <form
            className="grid gap-3 sm:grid-cols-4 sm:items-end"
            onSubmit={(e) => {
              e.preventDefault()
              setCatError(null)
              createCategoryMutation.mutate()
            }}
          >
            <FormField label="Code">
              <Input
                placeholder="PACKAGING_EXTRA"
                value={catCode}
                onChange={(e) => setCatCode(e.target.value)}
              />
            </FormField>
            <FormField label="Label">
              <Input
                placeholder="Courier Poly & Tape"
                value={catLabel}
                onChange={(e) => setCatLabel(e.target.value)}
              />
            </FormField>
            <FormField label="Kind">
              <Select value={catKind} onChange={(e) => setCatKind(e.target.value as CostKind)}>
                <option value="VARIABLE">Variable</option>
                <option value="FIXED">Fixed</option>
              </Select>
            </FormField>
            <div className="flex gap-2">
              <FormField label="Order">
                <Input value={catSortOrder} onChange={(e) => setCatSortOrder(e.target.value)} />
              </FormField>
              <Button type="submit" isLoading={createCategoryMutation.isPending} className="self-end">
                Add
              </Button>
            </div>
          </form>

          {categoriesQuery.data ? (
            <div className="flex flex-wrap gap-2 pt-2">
              {categoriesQuery.data.map((c) => (
                <div
                  key={c.id}
                  className="inline-flex items-center gap-2 rounded-lg border border-slate-200 bg-slate-50 px-3 py-1.5 text-xs"
                >
                  <span className="font-semibold text-slate-800">{c.label}</span>
                  <Badge tone={c.kind === 'FIXED' ? 'neutral' : 'info'}>{c.kind}</Badge>
                  {!c.system ? (
                    <button
                      type="button"
                      onClick={() => toggleCategoryActiveMutation.mutate(c)}
                      className="font-semibold text-merqo-700 hover:underline"
                    >
                      {c.active ? 'Deactivate' : 'Reactivate'}
                    </button>
                  ) : null}
                </div>
              ))}
            </div>
          ) : null}
        </section>
      ) : null}

      {gridQuery.isPending ? (
        <Skeleton className="h-64 w-full rounded-xl" />
      ) : gridQuery.isError ? (
        <ErrorState
          title="Could not load cost grid."
          error={gridQuery.error}
          onRetry={() => void gridQuery.refetch()}
        />
      ) : !gridQuery.data || groupedRows.length === 0 ? (
        <EmptyState
          title="No cost rows in scope"
          description="No editable or visible cost categories match the current filter."
        />
      ) : (
        <section
          aria-label="Monthly costs matrix"
          className="overflow-x-auto rounded-xl border border-slate-200 bg-white shadow-xs"
        >
          <table className="min-w-full divide-y divide-slate-200 text-sm">
            <thead className="bg-slate-50 text-xs font-medium text-slate-500 uppercase">
              <tr>
                <th scope="col" className="px-4 py-3 text-left">
                  Category
                </th>
                {gridQuery.data.scopes.map((sc) => (
                  <th key={scopeKey(sc.id)} scope="col" className="px-4 py-3 text-right">
                    {sc.code}
                  </th>
                ))}
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-100">
              {groupedRows.map((group) => (
                <tr key={group.groupKey} className="hover:bg-slate-50/70">
                  <td className="px-4 py-3 align-top">
                    <div className="flex flex-wrap items-center gap-1.5">
                      <span className="font-medium text-slate-900">
                        {group.categoryLabel}
                        {group.employeeName ? ` · ${group.employeeName}` : ''}
                      </span>
                      <Badge tone={group.kind === 'FIXED' ? 'neutral' : 'info'}>{group.kind}</Badge>
                    </div>
                    <p className="font-mono text-xs text-slate-500">{group.categoryCode}</p>
                  </td>
                  {gridQuery.data!.scopes.map((sc) => {
                    const cell = group.cellsByScopeKey.get(scopeKey(sc.id))
                    if (!cell) {
                      return (
                        <td
                          key={scopeKey(sc.id)}
                          className="px-4 py-3 text-right text-xs text-slate-400"
                        >
                          —
                        </td>
                      )
                    }
                    return (
                      <td key={scopeKey(sc.id)} className="px-4 py-3 text-right align-top">
                        <p className="font-semibold text-slate-900 tabular-nums">
                          {formatMoney(cell.amount)}
                        </p>
                        <div className="mt-1 flex flex-wrap items-center justify-end gap-1">
                          <Badge tone={cell.source === 'ENTRY' ? 'success' : 'neutral'}>
                            {cell.source}
                          </Badge>
                          {cell.unconfirmed ? <Badge tone="warning">Unconfirmed</Badge> : null}
                          {cell.editable ? (
                            <button
                              type="button"
                              onClick={() => openEditModal(cell)}
                              aria-label={`Edit ${cell.categoryLabel}${cell.employeeName ? ` ${cell.employeeName}` : ''} at ${cell.locationCode}`}
                              className="ml-1 text-xs font-semibold text-merqo-700 hover:underline"
                            >
                              Edit
                            </button>
                          ) : null}
                        </div>
                      </td>
                    )
                  })}
                </tr>
              ))}
            </tbody>
          </table>
        </section>
      )}

      {showHistory ? (
        <section
          aria-label="Cost version history"
          className="rounded-xl border border-slate-200 bg-white p-4 shadow-xs space-y-3"
        >
          <h2 className="text-sm font-semibold text-slate-900">Append-only version history</h2>
          {historyQuery.isPending ? (
            <Skeleton className="h-32 w-full" />
          ) : historyQuery.isError ? (
            <ErrorState title="Could not load history." error={historyQuery.error} />
          ) : !historyQuery.data || historyQuery.data.length === 0 ? (
            <EmptyState title="No cost changes recorded" description="Cost versions appear here." />
          ) : (
            <div className="overflow-x-auto">
              <table className="min-w-full divide-y divide-slate-200 text-xs">
                <thead className="bg-slate-50 font-medium text-slate-500 uppercase">
                  <tr>
                    <th className="px-3 py-2 text-left">When</th>
                    <th className="px-3 py-2 text-left">Type</th>
                    <th className="px-3 py-2 text-left">Scope</th>
                    <th className="px-3 py-2 text-left">Category</th>
                    <th className="px-3 py-2 text-left">Month</th>
                    <th className="px-3 py-2 text-right">Amount</th>
                    <th className="px-3 py-2 text-left">Note</th>
                    <th className="px-3 py-2 text-left">By</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-100">
                  {historyQuery.data.slice(0, 50).map((item) => (
                    <tr key={item.id}>
                      <td className="px-3 py-2 text-slate-600">{formatDateTime(item.when)}</td>
                      <td className="px-3 py-2">
                        <Badge tone={item.writeKind === 'SCHEDULE' ? 'info' : 'neutral'}>
                          {item.writeKind}
                        </Badge>
                      </td>
                      <td className="px-3 py-2 font-medium">{item.locationCode}</td>
                      <td className="px-3 py-2">
                        {item.categoryLabel}
                        {item.employeeName ? ` · ${item.employeeName}` : ''}
                      </td>
                      <td className="px-3 py-2 font-mono">{item.month}</td>
                      <td className="px-3 py-2 text-right font-semibold tabular-nums">
                        {formatMoney(item.amount)}
                      </td>
                      <td className="px-3 py-2 text-slate-600">{item.note ?? '—'}</td>
                      <td className="px-3 py-2 text-slate-700">
                        {item.whoName ?? item.whoUsername ?? '—'}
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
        </section>
      ) : null}

      {editingCell ? (
        <div
          className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/50 p-4"
          role="dialog"
          aria-modal="true"
          aria-label={`Edit ${editingCell.categoryLabel}`}
        >
          <div className="w-full max-w-lg rounded-xl bg-white p-5 shadow-xl space-y-4">
            <div className="flex items-start justify-between gap-3">
              <div>
                <h2 className="text-base font-semibold text-slate-900">
                  {editingCell.categoryLabel}
                  {editingCell.employeeName ? ` · ${editingCell.employeeName}` : ''}
                </h2>
                <p className="text-xs text-slate-500">
                  {editingCell.locationName} ({editingCell.locationCode}) · Month {month}
                </p>
              </div>
              <Button size="sm" variant="secondary" onClick={() => setEditingCell(null)}>
                Close
              </Button>
            </div>

            {modalError ? (
              <div role="alert" className="rounded-lg bg-rose-50 px-3 py-2 text-xs text-rose-800">
                {modalError}
              </div>
            ) : null}

            <form
              className="space-y-3"
              onSubmit={(e) => {
                e.preventDefault()
                setModalError(null)
                writeCostMutation.mutate()
              }}
            >
              <div className="grid grid-cols-1 gap-2 sm:grid-cols-2">
                <label className="flex cursor-pointer items-center gap-2 rounded-lg border border-slate-200 p-2.5 text-xs">
                  <input
                    type="radio"
                    name="writeMode"
                    value="ENTRY"
                    checked={writeMode === 'ENTRY'}
                    onChange={() => setWriteMode('ENTRY')}
                  />
                  <span>
                    <strong className="block text-slate-900">This month only</strong>
                    <span className="text-slate-500">Confirm actual monthly entry</span>
                  </span>
                </label>
                <label className="flex cursor-pointer items-center gap-2 rounded-lg border border-slate-200 p-2.5 text-xs">
                  <input
                    type="radio"
                    name="writeMode"
                    value="SCHEDULE"
                    checked={writeMode === 'SCHEDULE'}
                    onChange={() => setWriteMode('SCHEDULE')}
                  />
                  <span>
                    <strong className="block text-slate-900">Effective from this month onward</strong>
                    <HelpHint
                      text={`Recurring schedule starting ${month}.`}
                      topicId="monthly-costs-guide"
                      className="text-slate-500"
                    />
                  </span>
                </label>
              </div>

              <FormField label="Amount (BDT)">
                <Input
                  value={amountInput}
                  onChange={(e) => setAmountInput(e.target.value)}
                  placeholder="0.00"
                />
              </FormField>

              <FormField label="Note (required for older months or >50% changes)">
                <Input
                  value={noteInput}
                  onChange={(e) => setNoteInput(e.target.value)}
                  placeholder="Explain the cost update..."
                />
              </FormField>

              {/* Debounced What-If Impact Box */}
              <div
                aria-label="What-if profit impact preview"
                className="rounded-lg border border-slate-200 bg-slate-50 p-3 text-xs space-y-1.5"
              >
                <p className="font-semibold text-slate-800">
                  What-if profit preview ({month}, simulated without saving)
                </p>
                {previewLoading ? (
                  <p className="text-slate-500">Calculating impact...</p>
                ) : previewData ? (
                  <div className="grid grid-cols-2 gap-2 tabular-nums">
                    <div>
                      <span className="text-slate-500">Operating expenses: </span>
                      <span className="font-medium text-slate-900">
                        {formatMoney(previewData.before.operatingExpenses)} →{' '}
                        {formatMoney(previewData.after.operatingExpenses)}
                      </span>
                    </div>
                    <div>
                      <span className="text-slate-500">Operating profit: </span>
                      <span className="font-semibold text-slate-900">
                        {formatMoney(previewData.before.operatingProfit)} →{' '}
                        {formatMoney(previewData.after.operatingProfit)}
                      </span>
                      <span className="ml-1 text-slate-600">
                        ({Number(previewData.deltaOperatingProfit) >= 0 ? '+' : ''}
                        {formatMoney(previewData.deltaOperatingProfit)})
                      </span>
                    </div>
                  </div>
                ) : (
                  <p className="text-slate-500">
                    Enter an amount above to preview month operating profit before and after.
                  </p>
                )}
              </div>

              <div className="flex justify-end gap-2 pt-2">
                <Button type="button" variant="secondary" onClick={() => setEditingCell(null)}>
                  Cancel
                </Button>
                <Button type="submit" isLoading={writeCostMutation.isPending}>
                  {writeMode === 'ENTRY' ? 'Save monthly entry' : 'Save schedule'}
                </Button>
              </div>
            </form>
          </div>
        </div>
      ) : null}
    </div>
  )
}
