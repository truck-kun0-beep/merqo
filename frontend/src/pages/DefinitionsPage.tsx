import { useMemo, useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { fetchDefinitions } from '../api/finance'
import { EmptyState, ErrorState, FormField, Input, PageHeader, Skeleton } from '../components/ui'

/**
 * Financial formula & accounting definitions page sourced from `/api/v1/reports/definitions`.
 */
export default function DefinitionsPage() {
  const [search, setSearch] = useState('')
  const definitionsQuery = useQuery({
    queryKey: ['finance', 'definitions'],
    queryFn: fetchDefinitions,
  })

  const filtered = useMemo(() => {
    const items = definitionsQuery.data ?? []
    const q = search.trim().toLowerCase()
    if (!q) return items
    return items.filter(
      (d) =>
        d.term.toLowerCase().includes(q) ||
        d.formula.toLowerCase().includes(q) ||
        d.recognitionTiming.toLowerCase().includes(q) ||
        d.scopeNote.toLowerCase().includes(q),
    )
  }, [definitionsQuery.data, search])

  return (
    <div className="space-y-6">
      <PageHeader
        title="Financial definitions"
        description="Exact accounting rules, recognition timing, and scoping used across reports and KPIs."
        breadcrumbs={[{ label: 'Overview', to: '/' }, { label: 'Definitions' }]}
      />

      <div className="max-w-md">
        <FormField label="Search definitions">
          <Input
            placeholder="Search term, formula, timing, or scope..."
            value={search}
            onChange={(e) => setSearch(e.target.value)}
          />
        </FormField>
      </div>

      {definitionsQuery.isPending ? (
        <div className="space-y-3">
          <Skeleton className="h-28 w-full rounded-xl" />
          <Skeleton className="h-28 w-full rounded-xl" />
          <Skeleton className="h-28 w-full rounded-xl" />
        </div>
      ) : definitionsQuery.isError ? (
        <ErrorState
          title="Could not load definitions."
          error={definitionsQuery.error}
          onRetry={() => void definitionsQuery.refetch()}
        />
      ) : filtered.length === 0 ? (
        <EmptyState
          title="No matching definitions"
          description="Try clearing the search box to view all financial terms."
        />
      ) : (
        <div className="grid gap-4 md:grid-cols-2">
          {filtered.map((def) => (
            <article
              key={def.id}
              id={`def-${def.id}`}
              className="rounded-xl border border-slate-200 bg-white p-5 shadow-xs space-y-2.5"
            >
              <h2 className="text-base font-semibold text-slate-900">{def.term}</h2>
              <div>
                <p className="text-xs font-medium tracking-wide text-slate-500 uppercase">Formula</p>
                <p className="mt-0.5 text-sm text-slate-800">{def.formula}</p>
              </div>
              <div>
                <p className="text-xs font-medium tracking-wide text-slate-500 uppercase">
                  Recognition timing
                </p>
                <p className="mt-0.5 text-sm text-slate-700">{def.recognitionTiming}</p>
              </div>
              <div>
                <p className="text-xs font-medium tracking-wide text-slate-500 uppercase">Scope note</p>
                <p className="mt-0.5 text-xs text-slate-600">{def.scopeNote}</p>
              </div>
            </article>
          ))}
        </div>
      )}
    </div>
  )
}
