import { useMemo, useState, type FormEvent } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import {
  activateCategory,
  createCategory,
  deactivateCategory,
  deleteCategory,
  searchCategories,
  updateCategory,
} from '../api/catalog'
import type { CategorySummary } from '../api/models'
import { useSession } from '../session/sessionContext'
import { TaxonomyDeleteDialog } from '../components/TaxonomyDeleteDialog'
import {
  Badge,
  Button,
  ErrorState,
  FormField,
  Input,
  Modal,
  PageHeader,
  Pagination,
  Select,
  Skeleton,
  StatusPill,
  useToast,
} from '../components/ui'

/**
 * Dedicated Categories management screen (`/catalog/categories`) with 2-level hierarchy tree,
 * product counts, rename & move modal, activation controls, and `CATEGORY_IN_USE` feedback.
 */
export default function CategoriesPage() {
  const { can } = useSession()
  const queryClient = useQueryClient()
  const { toast } = useToast()

  const canChange = can('PRODUCT_CREATE') || can('PRODUCT_EDIT')
  const canDelete = can('PRODUCT_EDIT')

  const [search, setSearch] = useState('')
  const [statusFilter, setStatusFilter] = useState<'all' | 'true' | 'false'>('all')
  const [page, setPage] = useState(0)

  const categoriesQuery = useQuery({
    queryKey: ['catalog', 'categories', search, statusFilter, page],
    queryFn: () =>
      searchCategories({
        q: search || undefined,
        active: statusFilter === 'all' ? undefined : statusFilter === 'true',
        page,
        size: 50,
        sort: 'name',
        direction: 'ASC',
      }),
  })
  const parentOptionsQuery = useQuery({
    queryKey: ['catalog', 'categories', 'parents'],
    queryFn: () => searchCategories({ active: true, page: 0, size: 100, sort: 'name' }),
  })

  const [newName, setNewName] = useState('')
  const [newParentId, setNewParentId] = useState('')
  const [createError, setCreateError] = useState<string | null>(null)
  const [editing, setEditing] = useState<CategorySummary | null>(null)
  const [deleteTarget, setDeleteTarget] = useState<CategorySummary | null>(null)
  const [actionError, setActionError] = useState<unknown>(null)

  const pageData = categoriesQuery.data
  const categories = useMemo(() => pageData?.items ?? [], [pageData])

  const topLevelCategories = useMemo(
    () => (parentOptionsQuery.data?.items ?? categories).filter((c) => !c.parentId),
    [parentOptionsQuery.data, categories],
  )

  const childrenByParent = useMemo(() => {
    const map = new Map<string, CategorySummary[]>()
    for (const c of categories) {
      if (c.parentId) {
        const list = map.get(c.parentId) ?? []
        list.push(c)
        map.set(c.parentId, list)
      }
    }
    return map
  }, [categories])

  const treeGroups = useMemo(() => {
    const needle = search.trim().toLowerCase()
    const matchesStatus = (c: CategorySummary) =>
      statusFilter === 'all' || c.isActive === (statusFilter === 'true')
    const matchesFilter = (c: CategorySummary) =>
      matchesStatus(c) && (!needle || c.name.toLowerCase().includes(needle))

    const groups: Array<{ parent: CategorySummary | null; children: CategorySummary[] }> = []
    const placedIds = new Set<string>()
    const visibleRoots = categories.filter((c) => !c.parentId)

    for (const root of visibleRoots) {
      const allKids = childrenByParent.get(root.id) ?? []
      const visibleKids = allKids.filter(matchesFilter)
      const rootMatches = matchesFilter(root)
      if (rootMatches || visibleKids.length > 0) {
        groups.push({ parent: root, children: visibleKids })
        placedIds.add(root.id)
        for (const k of visibleKids) placedIds.add(k.id)
      }
    }

    // Defensive fallback if any category references a missing parent
    const orphans = categories.filter((c) => c.parentId && !placedIds.has(c.id) && matchesFilter(c))
    if (orphans.length > 0) {
      groups.push({ parent: null, children: orphans })
    }

    return groups
  }, [categories, childrenByParent, search, statusFilter])

  const createMutation = useMutation({
    mutationFn: () =>
      createCategory({
        name: newName.trim(),
        parentId: newParentId || null,
      }),
    onSuccess: (created) => {
      setNewName('')
      setNewParentId('')
      setCreateError(null)
      queryClient.invalidateQueries({ queryKey: ['catalog', 'categories'] })
      toast({ title: `Category "${created.name}" created`, tone: 'success' })
    },
  })

  const toggleMutation = useMutation({
    mutationFn: (category: CategorySummary) =>
      category.isActive ? deactivateCategory(category.id) : activateCategory(category.id),
    onMutate: () => setActionError(null),
    onSuccess: (updated) => {
      queryClient.invalidateQueries({ queryKey: ['catalog', 'categories'] })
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
      setCreateError('Category name is required.')
      return
    }
    setCreateError(null)
    createMutation.mutate()
  }

  return (
    <div className="space-y-6">
      <PageHeader
        title="Categories"
        description="Organize products in a two-level category tree."
      />

      {canChange ? (
        <form
          onSubmit={handleCreate}
          className="flex flex-wrap items-end gap-3 rounded-xl border border-slate-200 bg-white p-4 shadow-xs"
        >
          <FormField label="New category name" error={createError ?? undefined} className="w-full sm:min-w-[200px] sm:flex-1" required>
            <Input
              aria-label="New category name"
              value={newName}
              placeholder="e.g. Men's T-Shirts"
              invalid={Boolean(createError)}
              onChange={(e) => setNewName(e.target.value)}
            />
          </FormField>
          <FormField label="Parent category (optional)" className="min-w-[200px]">
            <Select
              aria-label="Parent category"
              value={newParentId}
              onChange={(e) => setNewParentId(e.target.value)}
            >
              <option value="">None (top-level)</option>
              {topLevelCategories
                .filter((c) => c.isActive)
                .map((cat) => (
                  <option key={cat.id} value={cat.id}>
                    {cat.name}
                  </option>
                ))}
            </Select>
          </FormField>
          <Button type="submit" isLoading={createMutation.isPending} loadingText="Adding...">
            Add category
          </Button>
          {createMutation.isError ? (
            <div className="w-full">
              <ErrorState title="Could not create category" error={createMutation.error} />
            </div>
          ) : null}
        </form>
      ) : null}

      <div className="flex flex-wrap items-center justify-between gap-3">
        <Input
          type="search"
          aria-label="Search categories"
          placeholder="Search categories..."
          value={search}
          onChange={(e) => {
            setSearch(e.target.value)
            setPage(0)
          }}
          className="w-full sm:w-72"
        />
        <Select
          aria-label="Status filter"
          value={statusFilter}
          onChange={(e) => {
            setStatusFilter(e.target.value as 'all' | 'true' | 'false')
            setPage(0)
          }}
          className="w-44"
        >
          <option value="all">All statuses</option>
          <option value="true">Active only</option>
          <option value="false">Inactive only</option>
        </Select>
      </div>

      {actionError ? <ErrorState title="Could not update category status" error={actionError} /> : null}

      {categoriesQuery.isPending ? (
        <Skeleton className="h-56 w-full rounded-xl" />
      ) : categoriesQuery.error ? (
        <ErrorState
          title="Could not load categories"
          error={categoriesQuery.error}
          onRetry={() => categoriesQuery.refetch()}
        />
      ) : treeGroups.length === 0 ? (
        <div className="rounded-xl border border-slate-200 bg-white px-6 py-12 text-center text-sm text-slate-500 shadow-xs">
          No categories match your current filter.
        </div>
      ) : (
        <div className="space-y-3">
          {treeGroups.map((group) => (
            <div
              key={group.parent?.id ?? 'orphans'}
              className="overflow-hidden rounded-xl border border-slate-200 bg-white shadow-xs"
            >
              {group.parent ? (
                <CategoryRow
                  category={group.parent}
                  isChild={false}
                  canChange={canChange}
                  canDelete={canDelete}
                  isToggling={
                    toggleMutation.isPending && toggleMutation.variables?.id === group.parent.id
                  }
                  onEdit={() => setEditing(group.parent)}
                  onToggle={() => toggleMutation.mutate(group.parent!)}
                  onDelete={() => setDeleteTarget(group.parent!)}
                />
              ) : null}
              {group.children.length > 0 ? (
                <ul className="divide-y divide-slate-100 border-t border-slate-100 bg-slate-50/40">
                  {group.children.map((child) => (
                    <li key={child.id}>
                      <CategoryRow
                        category={child}
                        isChild
                        canChange={canChange}
                        canDelete={canDelete}
                        isToggling={
                          toggleMutation.isPending && toggleMutation.variables?.id === child.id
                        }
                        onEdit={() => setEditing(child)}
                        onToggle={() => toggleMutation.mutate(child)}
                        onDelete={() => setDeleteTarget(child)}
                      />
                    </li>
                  ))}
                </ul>
              ) : null}
            </div>
          ))}
          {pageData && pageData.totalPages > 1 ? (
            <div className="overflow-hidden rounded-xl border border-slate-200 bg-white shadow-xs">
              <Pagination
                page={pageData.page}
                totalPages={pageData.totalPages}
                totalItems={pageData.totalItems}
                pageSize={pageData.size}
                onPageChange={setPage}
              />
            </div>
          ) : null}
        </div>
      )}

      {editing ? (
        <EditCategoryModal
          key={editing.id}
          category={editing}
          topLevelCategories={topLevelCategories}
          hasChildren={(childrenByParent.get(editing.id)?.length ?? 0) > 0}
          onClose={() => setEditing(null)}
          onSaved={() => {
            queryClient.invalidateQueries({ queryKey: ['catalog', 'categories'] })
            setEditing(null)
          }}
        />
      ) : null}

      <TaxonomyDeleteDialog
        entityLabel="category"
        target={deleteTarget}
        onClose={() => setDeleteTarget(null)}
        onDelete={deleteCategory}
        onDeactivate={deactivateCategory}
        onDeleted={(deleted) => {
          queryClient.invalidateQueries({ queryKey: ['catalog', 'categories'] })
          toast({ title: `Category "${deleted.name}" deleted`, tone: 'success' })
        }}
        onDeactivated={(deactivated) => {
          queryClient.invalidateQueries({ queryKey: ['catalog', 'categories'] })
          toast({ title: `Category "${deactivated.name}" deactivated`, tone: 'info' })
        }}
      />
    </div>
  )
}

function CategoryRow({
  category,
  isChild,
  canChange,
  canDelete,
  isToggling,
  onEdit,
  onToggle,
  onDelete,
}: {
  category: CategorySummary
  isChild: boolean
  canChange: boolean
  canDelete: boolean
  isToggling: boolean
  onEdit: () => void
  onToggle: () => void
  onDelete: () => void
}) {
  const count = category.productCount ?? 0
  return (
    <div
      className={`flex flex-wrap items-center justify-between gap-3 px-4 py-3 ${
        isChild ? 'pl-10' : ''
      }`}
    >
      <div className="flex flex-wrap items-center gap-2">
        {isChild ? <span className="text-slate-400">└</span> : null}
        <span className="font-medium text-slate-900">{category.name}</span>
        <StatusPill status={category.isActive ? 'ACTIVE' : 'INACTIVE'} />
        <Badge tone="neutral">
          {count} {count === 1 ? 'product' : 'products'}
        </Badge>
      </div>
      {canChange || canDelete ? (
        <div className="flex items-center gap-2">
          {canChange ? (
            <>
              <Button size="sm" variant="outline" onClick={onEdit}>
                Rename / Move
              </Button>
              <Button
                size="sm"
                variant="ghost"
                className={
                  category.isActive
                    ? 'text-rose-700 hover:bg-rose-50'
                    : 'text-emerald-700 hover:bg-emerald-50'
                }
                isLoading={isToggling}
                onClick={onToggle}
              >
                {category.isActive ? 'Deactivate' : 'Activate'}
              </Button>
            </>
          ) : null}
          {canDelete ? (
            <Button size="sm" variant="danger" onClick={onDelete}>
              Delete
            </Button>
          ) : null}
        </div>
      ) : null}
    </div>
  )
}

function EditCategoryModal({
  category,
  topLevelCategories,
  hasChildren,
  onClose,
  onSaved,
}: {
  category: CategorySummary
  topLevelCategories: CategorySummary[]
  hasChildren: boolean
  onClose: () => void
  onSaved: () => void
}) {
  const { toast } = useToast()
  const [name, setName] = useState(category.name)
  const [parentId, setParentId] = useState(category.parentId ?? '')
  const [validationError, setValidationError] = useState<string | null>(null)

  const mutation = useMutation({
    mutationFn: () =>
      updateCategory(category.id, {
        name: name.trim(),
        parentId: parentId || null,
        clearParent: !parentId,
      }),
    onSuccess: (updated) => {
      toast({ title: `Category "${updated.name}" updated`, tone: 'success' })
      onSaved()
    },
  })

  function handleSubmit(e: FormEvent) {
    e.preventDefault()
    if (!name.trim()) {
      setValidationError('Category name is required.')
      return
    }
    setValidationError(null)
    mutation.mutate()
  }

  return (
    <Modal open onClose={onClose} title={`Edit category · ${category.name}`} size="sm">
      <form onSubmit={handleSubmit} className="space-y-4">
        <FormField label="Category name" error={validationError ?? undefined} required>
          <Input
            aria-label="Category name"
            value={name}
            invalid={Boolean(validationError)}
            onChange={(e) => setName(e.target.value)}
          />
        </FormField>

        <FormField
          label="Parent category"
          hint={
            hasChildren
              ? 'This category has subcategories and must remain top-level (max depth 2).'
              : 'Optional parent (top-level categories only).'
          }
        >
          <Select
            aria-label="Move under parent"
            value={parentId}
            disabled={hasChildren}
            onChange={(e) => setParentId(e.target.value)}
          >
            <option value="">None (top-level)</option>
            {topLevelCategories
              .filter((c) => c.id !== category.id && c.isActive)
              .map((cat) => (
                <option key={cat.id} value={cat.id}>
                  {cat.name}
                </option>
              ))}
          </Select>
        </FormField>

        {mutation.isError ? (
          <ErrorState title="Could not update category" error={mutation.error} />
        ) : null}

        <div className="flex justify-end gap-2 pt-2">
          <Button type="button" variant="outline" onClick={onClose}>
            Cancel
          </Button>
          <Button type="submit" isLoading={mutation.isPending} loadingText="Saving...">
            Save changes
          </Button>
        </div>
      </form>
    </Modal>
  )
}
