import { useMemo, useState, type FormEvent } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import {
  activateBrand,
  createBrand,
  deactivateBrand,
  fetchBrands,
  updateBrand,
} from '../api/catalog'
import type { BrandSummary } from '../api/models'
import { useSession } from '../session/sessionContext'
import {
  Badge,
  Button,
  ErrorState,
  FormField,
  Input,
  PageHeader,
  Skeleton,
  StatusPill,
  useToast,
} from '../components/ui'

/**
 * Dedicated Brands management screen (`/catalog/brands`) with product counts,
 * create, rename, activate/deactivate, and `CATEGORY_IN_USE` feedback.
 */
export default function BrandsPage() {
  const { can } = useSession()
  const queryClient = useQueryClient()
  const { toast } = useToast()

  const canChange = can('PRODUCT_CREATE') || can('PRODUCT_EDIT')

  const brandsQuery = useQuery({
    queryKey: ['catalog', 'brands'],
    queryFn: () => fetchBrands(false),
  })

  const [search, setSearch] = useState('')
  const [showInactive, setShowInactive] = useState(true)
  const [newName, setNewName] = useState('')
  const [createError, setCreateError] = useState<string | null>(null)
  const [editing, setEditing] = useState<BrandSummary | null>(null)
  const [editName, setEditName] = useState('')
  const [actionError, setActionError] = useState<unknown>(null)

  const filteredBrands = useMemo(() => {
    const needle = search.trim().toLowerCase()
    return (brandsQuery.data ?? []).filter(
      (b) => (showInactive || b.isActive) && (!needle || b.name.toLowerCase().includes(needle)),
    )
  }, [brandsQuery.data, search, showInactive])

  const createMutation = useMutation({
    mutationFn: () => createBrand({ name: newName.trim() }),
    onSuccess: (created) => {
      setNewName('')
      setCreateError(null)
      queryClient.invalidateQueries({ queryKey: ['catalog', 'brands'] })
      toast({ title: `Brand "${created.name}" created`, tone: 'success' })
    },
  })

  const renameMutation = useMutation({
    mutationFn: () => updateBrand(editing!.id, { name: editName.trim() }),
    onSuccess: (updated) => {
      setEditing(null)
      setEditName('')
      queryClient.invalidateQueries({ queryKey: ['catalog', 'brands'] })
      toast({ title: `Brand renamed to "${updated.name}"`, tone: 'success' })
    },
  })

  const toggleMutation = useMutation({
    mutationFn: (brand: BrandSummary) =>
      brand.isActive ? deactivateBrand(brand.id) : activateBrand(brand.id),
    onMutate: () => setActionError(null),
    onSuccess: (updated) => {
      queryClient.invalidateQueries({ queryKey: ['catalog', 'brands'] })
      toast({
        title: updated.isActive ? `${updated.name} activated` : `${updated.name} deactivated`,
        tone: 'success',
      })
    },
    onError: (err) => setActionError(err),
  })

  function handleCreate(e: FormEvent) {
    e.preventDefault()
    if (!newName.trim()) {
      setCreateError('Brand name is required.')
      return
    }
    setCreateError(null)
    createMutation.mutate()
  }

  return (
    <div className="space-y-6">
      <PageHeader title="Brands" description="Manage product brands and visibility." />

      {canChange ? (
        <form
          onSubmit={handleCreate}
          className="flex flex-wrap items-end gap-3 rounded-xl border border-slate-200 bg-white p-4 shadow-xs"
        >
          <FormField
            label="New brand name"
            error={createError ?? undefined}
            className="w-full sm:min-w-[240px] sm:flex-1"
            required
          >
            <Input
              aria-label="New brand name"
              value={newName}
              placeholder="e.g. Merqo Studio"
              invalid={Boolean(createError)}
              onChange={(e) => setNewName(e.target.value)}
            />
          </FormField>
          <Button type="submit" isLoading={createMutation.isPending} loadingText="Adding...">
            Add brand
          </Button>
          {createMutation.isError ? (
            <div className="w-full">
              <ErrorState title="Could not create brand" error={createMutation.error} />
            </div>
          ) : null}
        </form>
      ) : null}

      <div className="flex flex-wrap items-center justify-between gap-3">
        <Input
          type="search"
          aria-label="Search brands"
          placeholder="Search brands..."
          value={search}
          onChange={(e) => setSearch(e.target.value)}
          className="w-full sm:w-72"
        />
        <label className="inline-flex items-center gap-2 text-sm text-slate-700">
          <input
            type="checkbox"
            checked={showInactive}
            onChange={(e) => setShowInactive(e.target.checked)}
            className="h-4 w-4 rounded border-slate-300 accent-merqo-700"
          />
          Show inactive
        </label>
      </div>

      {actionError ? <ErrorState title="Could not update brand status" error={actionError} /> : null}
      {renameMutation.isError ? (
        <ErrorState title="Could not rename brand" error={renameMutation.error} />
      ) : null}

      {brandsQuery.isPending ? (
        <Skeleton className="h-48 w-full rounded-xl" />
      ) : brandsQuery.error ? (
        <ErrorState
          title="Could not load brands"
          error={brandsQuery.error}
          onRetry={() => brandsQuery.refetch()}
        />
      ) : filteredBrands.length === 0 ? (
        <div className="rounded-xl border border-slate-200 bg-white px-6 py-12 text-center text-sm text-slate-500 shadow-xs">
          No brands match your current filter.
        </div>
      ) : (
        <ul className="divide-y divide-slate-200 overflow-hidden rounded-xl border border-slate-200 bg-white shadow-xs">
          {filteredBrands.map((brand) => {
            const count = brand.productCount ?? 0
            return (
              <li
                key={brand.id}
                className="flex flex-wrap items-center justify-between gap-3 px-4 py-3 text-sm"
              >
                {editing?.id === brand.id ? (
                  <form
                    className="flex flex-1 flex-wrap items-center gap-2"
                    onSubmit={(e) => {
                      e.preventDefault()
                      if (!editName.trim()) return
                      renameMutation.mutate()
                    }}
                  >
                    <Input
                      aria-label={`Rename ${brand.name}`}
                      value={editName}
                      onChange={(e) => setEditName(e.target.value)}
                      className="max-w-xs"
                    />
                    <Button type="submit" size="sm" isLoading={renameMutation.isPending}>
                      Save
                    </Button>
                    <Button
                      type="button"
                      variant="ghost"
                      size="sm"
                      onClick={() => setEditing(null)}
                    >
                      Cancel
                    </Button>
                  </form>
                ) : (
                  <>
                    <div className="flex flex-wrap items-center gap-2">
                      <span className="font-medium text-slate-900">{brand.name}</span>
                      <StatusPill status={brand.isActive ? 'ACTIVE' : 'INACTIVE'} />
                      <Badge tone="neutral">
                        {count} {count === 1 ? 'product' : 'products'}
                      </Badge>
                    </div>
                    {canChange ? (
                      <div className="flex items-center gap-2">
                        <Button
                          size="sm"
                          variant="outline"
                          onClick={() => {
                            setEditing(brand)
                            setEditName(brand.name)
                            renameMutation.reset()
                          }}
                        >
                          Rename
                        </Button>
                        <Button
                          size="sm"
                          variant="ghost"
                          className={
                            brand.isActive
                              ? 'text-rose-700 hover:bg-rose-50'
                              : 'text-emerald-700 hover:bg-emerald-50'
                          }
                          isLoading={
                            toggleMutation.isPending && toggleMutation.variables?.id === brand.id
                          }
                          onClick={() => toggleMutation.mutate(brand)}
                        >
                          {brand.isActive ? 'Deactivate' : 'Activate'}
                        </Button>
                      </div>
                    ) : null}
                  </>
                )}
              </li>
            )
          })}
        </ul>
      )}
    </div>
  )
}
