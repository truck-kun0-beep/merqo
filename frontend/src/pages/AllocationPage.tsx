import { useMemo, useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import {
  fetchAllocationOverview,
  previewAllocation,
  saveAllocationRule,
  type AllocationMethod,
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
import { dhakaCurrentMonth, validateAllocationForm } from '../lib/financeValidation'
import { formatDateTime, formatMoney, readErrorDetails } from '../lib/format'

/**
 * Shared Central Cost Allocation page (rule overview, history, add rule, and monthly split preview).
 */
export default function AllocationPage() {
  const queryClient = useQueryClient()
  const currentMonth = useMemo(() => dhakaCurrentMonth(), [])

  const [effectiveMonth, setEffectiveMonth] = useState(currentMonth)
  const [method, setMethod] = useState<AllocationMethod>('EQUAL')
  const [shareStrings, setShareStrings] = useState<Record<string, string>>({})
  const [note, setNote] = useState('')
  const [formError, setFormError] = useState<string | null>(null)
  const [savedBanner, setSavedBanner] = useState<string | null>(null)
  const [previewMonth, setPreviewMonth] = useState(currentMonth)

  const overviewQuery = useQuery({
    queryKey: ['finance', 'allocation'],
    queryFn: fetchAllocationOverview,
  })

  const previewQuery = useQuery({
    queryKey: ['finance', 'allocation', 'preview', previewMonth],
    queryFn: () => previewAllocation(previewMonth),
  })

  const overviewTargets = overviewQuery.data?.targets
  const targets = useMemo(() => overviewTargets ?? [], [overviewTargets])
  const targetIds = useMemo(() => targets.map((t) => t.id), [targets])

  const customTotal = useMemo(() => {
    if (method !== 'CUSTOM_PERCENT') return 0
    return targets.reduce((sum, t) => {
      const val = Number((shareStrings[t.id] ?? '').trim() || '0')
      return sum + (Number.isNaN(val) ? 0 : val)
    }, 0)
  }, [method, targets, shareStrings])

  const saveRuleMutation = useMutation({
    mutationFn: async () => {
      const result = validateAllocationForm({
        effectiveMonth,
        method,
        shareStrings,
        targetIds,
        note,
      })
      if (!result.ok) {
        throw new Error(result.error)
      }
      return saveAllocationRule({
        effectiveMonth: result.effectiveMonth,
        method: result.method,
        shares: result.shares,
        note: result.note,
      })
    },
    onSuccess: async (saved) => {
      setFormError(null)
      setNote('')
      setSavedBanner(`Saved ${saved.method} allocation rule effective ${saved.effectiveMonth}.`)
      await queryClient.invalidateQueries({ queryKey: ['finance', 'allocation'] })
      await queryClient.invalidateQueries({ queryKey: ['finance', 'overview'] })
    },
    onError: (err) => {
      setFormError(readErrorDetails(err).message)
    },
  })

  return (
    <div className="space-y-6">
      <PageHeader
        title="Central cost allocation"
        description="Configure how shared central overhead splits across branches and the online warehouse."
        breadcrumbs={[
          { label: 'Overview', to: '/' },
          { label: 'Costs', to: '/costs' },
          { label: 'Allocation' },
        ]}
      />

      {savedBanner ? (
        <div
          role="status"
          className="rounded-lg border border-emerald-200 bg-emerald-50 px-4 py-2.5 text-sm text-emerald-900"
        >
          {savedBanner}
        </div>
      ) : null}

      {overviewQuery.isPending ? (
        <Skeleton className="h-48 w-full rounded-xl" />
      ) : overviewQuery.isError ? (
        <ErrorState
          title="Could not load allocation rules."
          error={overviewQuery.error}
          onRetry={() => void overviewQuery.refetch()}
        />
      ) : (
        <div className="grid gap-6 lg:grid-cols-2">
          <section className="rounded-xl border border-slate-200 bg-white p-5 shadow-xs space-y-4">
            <div>
              <h2 className="text-sm font-semibold text-slate-900">New allocation rule</h2>
              <p className="text-xs text-slate-500">
                Active rule:{' '}
                <strong>
                  {overviewQuery.data?.currentRule
                    ? `${overviewQuery.data.currentRule.method} (from ${overviewQuery.data.currentRule.effectiveMonth})`
                    : 'Default EQUAL split'}
                </strong>
              </p>
            </div>

            {formError ? (
              <div role="alert" className="rounded-lg bg-rose-50 px-3 py-2 text-xs text-rose-800">
                {formError}
              </div>
            ) : null}

            <form
              className="space-y-3"
              onSubmit={(e) => {
                e.preventDefault()
                setFormError(null)
                saveRuleMutation.mutate()
              }}
            >
              <div className="grid gap-3 sm:grid-cols-2">
                <FormField label="Effective month">
                  <Input
                    type="month"
                    value={effectiveMonth}
                    onChange={(e) => setEffectiveMonth(e.target.value)}
                  />
                </FormField>
                <FormField
                  label="Method"
                  hint={
                    <HelpHint
                      text="Splits central costs across active branches and warehouse."
                      topicId="central-allocation-guide"
                    />
                  }
                >
                  <Select
                    value={method}
                    onChange={(e) => setMethod(e.target.value as AllocationMethod)}
                  >
                    <option value="EQUAL">Equal split</option>
                    <option value="PROPORTIONAL_SALES">Proportional to monthly net sales</option>
                    <option value="CUSTOM_PERCENT">Custom percentages</option>
                  </Select>
                </FormField>
              </div>

              {method === 'CUSTOM_PERCENT' ? (
                <div className="rounded-lg border border-slate-200 bg-slate-50 p-3 space-y-2.5">
                  <div className="flex items-center justify-between text-xs">
                    <span className="font-semibold text-slate-800">Location percentages</span>
                    <Badge tone={Math.abs(customTotal - 100) <= 0.01 ? 'success' : 'warning'}>
                      Total: {customTotal.toFixed(2)}%
                    </Badge>
                  </div>
                  <div className="grid gap-2 sm:grid-cols-2">
                    {targets.map((loc) => (
                      <FormField key={loc.id} label={`${loc.name} (${loc.code}) %`}>
                        <Input
                          value={shareStrings[loc.id] ?? ''}
                          onChange={(e) =>
                            setShareStrings((prev) => ({ ...prev, [loc.id]: e.target.value }))
                          }
                          placeholder="25.00"
                        />
                      </FormField>
                    ))}
                  </div>
                </div>
              ) : null}

              <FormField label="Note (optional)">
                <Input
                  value={note}
                  onChange={(e) => setNote(e.target.value)}
                  placeholder="Reason for allocation rule change..."
                />
              </FormField>

              <Button type="submit" isLoading={saveRuleMutation.isPending}>
                Save allocation rule
              </Button>
            </form>
          </section>

          <section className="rounded-xl border border-slate-200 bg-white p-5 shadow-xs space-y-4">
            <div className="flex flex-wrap items-end justify-between gap-2">
              <div>
                <h2 className="text-sm font-semibold text-slate-900">Monthly split preview</h2>
                <p className="text-xs text-slate-500">Exact largest-remainder allocation to the paisa</p>
              </div>
              <div className="w-40">
                <FormField label="Preview month">
                  <Input
                    type="month"
                    value={previewMonth}
                    onChange={(e) => setPreviewMonth(e.target.value)}
                  />
                </FormField>
              </div>
            </div>

            {previewQuery.isPending ? (
              <Skeleton className="h-32 w-full" />
            ) : previewQuery.isError ? (
              <ErrorState title="Could not preview split." error={previewQuery.error} />
            ) : previewQuery.data ? (
              <div className="space-y-3">
                <p className="text-xs text-slate-700">
                  Central overhead total: <strong>{formatMoney(previewQuery.data.centralTotal)}</strong>{' '}
                  · Method: <Badge tone="info">{previewQuery.data.method ?? 'EQUAL'}</Badge>
                </p>
                <div className="overflow-x-auto">
                  <table className="min-w-full divide-y divide-slate-200 text-xs">
                    <thead className="bg-slate-50 font-medium text-slate-500 uppercase">
                      <tr>
                        <th className="px-3 py-2 text-left">Location</th>
                        <th className="px-3 py-2 text-right">Month sales</th>
                        <th className="px-3 py-2 text-right">Share %</th>
                        <th className="px-3 py-2 text-right">Allocated</th>
                      </tr>
                    </thead>
                    <tbody className="divide-y divide-slate-100 tabular-nums">
                      {previewQuery.data.allocations.map((row) => (
                        <tr key={row.locationId}>
                          <td className="px-3 py-2 font-medium text-slate-900">
                            {row.locationName} ({row.locationCode})
                          </td>
                          <td className="px-3 py-2 text-right">
                            {formatMoney(row.netSalesInMonth)}
                          </td>
                          <td className="px-3 py-2 text-right">{Number(row.percent).toFixed(2)}%</td>
                          <td className="px-3 py-2 text-right font-semibold">
                            {formatMoney(row.amount)}
                          </td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
              </div>
            ) : null}
          </section>
        </div>
      )}

      {overviewQuery.data ? (
        <section className="rounded-xl border border-slate-200 bg-white p-5 shadow-xs space-y-3">
          <h2 className="text-sm font-semibold text-slate-900">Rule version history</h2>
          {overviewQuery.data.history.length === 0 ? (
            <EmptyState
              title="No custom rule versions"
              description="Using equal allocation across active eligible locations until you save a rule."
            />
          ) : (
            <div className="overflow-x-auto">
              <table className="min-w-full divide-y divide-slate-200 text-xs">
                <thead className="bg-slate-50 font-medium text-slate-500 uppercase">
                  <tr>
                    <th className="px-3 py-2 text-left">Effective month</th>
                    <th className="px-3 py-2 text-left">Method</th>
                    <th className="px-3 py-2 text-left">Shares</th>
                    <th className="px-3 py-2 text-left">Note</th>
                    <th className="px-3 py-2 text-left">Recorded at</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-100">
                  {overviewQuery.data.history.map((rule) => (
                    <tr key={rule.id}>
                      <td className="px-3 py-2 font-mono font-medium">{rule.effectiveMonth}</td>
                      <td className="px-3 py-2">
                        <Badge tone="neutral">{rule.method}</Badge>
                      </td>
                      <td className="px-3 py-2 text-slate-700">
                        {rule.shares.length > 0
                          ? rule.shares
                              .map((s) => `${s.locationCode}: ${Number(s.percent).toFixed(1)}%`)
                              .join(', ')
                          : 'Computed'}
                      </td>
                      <td className="px-3 py-2 text-slate-600">{rule.note ?? '—'}</td>
                      <td className="px-3 py-2 text-slate-500">{formatDateTime(rule.setAt)}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
        </section>
      ) : null}
    </div>
  )
}
