import { useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { fetchCapitalOverview, recordCapitalEntry, type CapitalEntryType } from '../api/finance'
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
import { capitalEntryFormSchema } from '../lib/financeValidation'
import { formatDate, formatDateTime, formatMoney, readErrorDetails } from '../lib/format'
import { useSession } from '../session/sessionContext'

/**
 * Owner-only Capital Investment & Withdrawal ledger page.
 */
export default function CapitalPage() {
  const { user } = useSession()
  const queryClient = useQueryClient()

  const [entryType, setEntryType] = useState<CapitalEntryType>('INVESTMENT')
  const [amount, setAmount] = useState('')
  const [note, setNote] = useState('')
  const [formError, setFormError] = useState<string | null>(null)
  const [banner, setBanner] = useState<string | null>(null)

  const isOwner = user?.accountType === 'OWNER'

  const capitalQuery = useQuery({
    queryKey: ['finance', 'capital'],
    queryFn: fetchCapitalOverview,
    enabled: isOwner,
  })

  const recordMutation = useMutation({
    mutationFn: async () => {
      const parsed = capitalEntryFormSchema.safeParse({ entryType, amount, note })
      if (!parsed.success) {
        throw new Error(parsed.error.issues[0]?.message ?? 'Invalid capital entry.')
      }
      return recordCapitalEntry({
        entryType: parsed.data.entryType,
        amount: Number(parsed.data.amount),
        note: parsed.data.note,
      })
    },
    onSuccess: async (saved) => {
      setAmount('')
      setNote('')
      setFormError(null)
      setBanner(`Recorded ${saved.entryType.toLowerCase()} of ${formatMoney(saved.amount)}.`)
      await queryClient.invalidateQueries({ queryKey: ['finance', 'capital'] })
      await queryClient.invalidateQueries({ queryKey: ['finance', 'investment'] })
    },
    onError: (err) => {
      setFormError(readErrorDetails(err).message)
    },
  })

  if (!isOwner) {
    return (
      <div role="alert" className="rounded-xl border border-amber-200 bg-amber-50 p-6 text-sm text-amber-900">
        Only the business owner can view or record capital investments and withdrawals.
      </div>
    )
  }

  return (
    <div className="space-y-6">
      <PageHeader
        title="Capital ledger"
        description="Append-only record of owner investments and withdrawals (Dhaka server date)."
        breadcrumbs={[{ label: 'Overview', to: '/' }, { label: 'Capital ledger' }]}
      />

      {banner ? (
        <div
          role="status"
          className="rounded-lg border border-emerald-200 bg-emerald-50 px-4 py-2.5 text-sm text-emerald-900"
        >
          {banner}
        </div>
      ) : null}

      {capitalQuery.isPending ? (
        <Skeleton className="h-28 w-full rounded-xl" />
      ) : capitalQuery.isError ? (
        <ErrorState title="Could not load capital ledger." error={capitalQuery.error} />
      ) : capitalQuery.data ? (
        <div className="grid grid-cols-1 gap-3 sm:grid-cols-3">
          <div className="rounded-xl border border-slate-200 bg-white p-4 shadow-xs">
            <p className="text-xs font-medium text-slate-500 uppercase">Total invested</p>
            <p className="mt-1 text-xl font-semibold text-emerald-700 tabular-nums">
              {formatMoney(capitalQuery.data.totalInvestment)}
            </p>
          </div>
          <div className="rounded-xl border border-slate-200 bg-white p-4 shadow-xs">
            <p className="text-xs font-medium text-slate-500 uppercase">Total withdrawn</p>
            <p className="mt-1 text-xl font-semibold text-rose-700 tabular-nums">
              {formatMoney(capitalQuery.data.totalWithdrawal)}
            </p>
          </div>
          <div className="rounded-xl border border-slate-200 bg-white p-4 shadow-xs">
            <p className="text-xs font-medium text-slate-500 uppercase">Net capital</p>
            <p className="mt-1 text-xl font-semibold text-slate-900 tabular-nums">
              {formatMoney(capitalQuery.data.netCapital)}
            </p>
          </div>
        </div>
      ) : null}

      <section className="rounded-xl border border-slate-200 bg-white p-5 shadow-xs space-y-4">
        <h2 className="text-sm font-semibold text-slate-900">Record capital entry</h2>
        {formError ? (
          <div role="alert" className="rounded-lg bg-rose-50 px-3 py-2 text-xs text-rose-800">
            {formError}
          </div>
        ) : null}
        <form
          className="grid gap-3 sm:grid-cols-4 sm:items-end"
          onSubmit={(e) => {
            e.preventDefault()
            setFormError(null)
            recordMutation.mutate()
          }}
        >
          <FormField label="Type">
            <Select
              value={entryType}
              onChange={(e) => setEntryType(e.target.value as CapitalEntryType)}
            >
              <option value="INVESTMENT">Investment</option>
              <option value="WITHDRAWAL">Withdrawal</option>
            </Select>
          </FormField>
          <FormField label="Amount (BDT)">
            <Input value={amount} onChange={(e) => setAmount(e.target.value)} placeholder="50000.00" />
          </FormField>
          <FormField label="Note (required)">
            <Input
              value={note}
              onChange={(e) => setNote(e.target.value)}
              placeholder="Seasonal inventory funding"
            />
          </FormField>
          <Button type="submit" isLoading={recordMutation.isPending}>
            Record entry
          </Button>
        </form>
      </section>

      {capitalQuery.data ? (
        <section className="rounded-xl border border-slate-200 bg-white shadow-xs">
          {capitalQuery.data.entries.length === 0 ? (
            <div className="p-6">
              <EmptyState
                title="No capital entries"
                description="Record owner investments or withdrawals above."
              />
            </div>
          ) : (
            <div className="overflow-x-auto">
              <table className="min-w-full divide-y divide-slate-200 text-sm">
                <thead className="bg-slate-50 text-xs font-medium text-slate-500 uppercase">
                  <tr>
                    <th className="px-4 py-3 text-left">Date</th>
                    <th className="px-4 py-3 text-left">Type</th>
                    <th className="px-4 py-3 text-right">Amount</th>
                    <th className="px-4 py-3 text-left">Note</th>
                    <th className="px-4 py-3 text-left">Recorded by</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-100">
                  {capitalQuery.data.entries.map((entry) => (
                    <tr key={entry.id}>
                      <td className="px-4 py-3 text-slate-700">{formatDate(entry.entryDate)}</td>
                      <td className="px-4 py-3">
                        <Badge tone={entry.entryType === 'INVESTMENT' ? 'success' : 'warning'}>
                          {entry.entryType}
                        </Badge>
                      </td>
                      <td className="px-4 py-3 text-right font-semibold tabular-nums">
                        {formatMoney(entry.amount)}
                      </td>
                      <td className="px-4 py-3 text-slate-700">{entry.note ?? '—'}</td>
                      <td className="px-4 py-3 text-xs text-slate-500">
                        {entry.setByName ?? entry.setByUsername ?? 'Owner'} ·{' '}
                        {formatDateTime(entry.setAt)}
                      </td>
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
