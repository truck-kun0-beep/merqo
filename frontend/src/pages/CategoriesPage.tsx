import { useMemo, useState, type FormEvent } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import {
  activateCategory,
  createCategory,
  deactivateCategory,
  fetchCategories,
  updateCategory,
} from '../api/catalog'
import type { CategorySummary } from '../api/models'
import { useSession } from '../session/sessionContext'
import {
  Badge,
  Button,
  ErrorState,
  FormField,
  Input,
  Modal,
  PageHeader,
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

  const categoriesQuery = useQuery({
    queryKey: ['catalog', 'categories'],
    queryFn: () => fetchCategories(false),
  })

  const [search, setSearch] = useState('')
  const [showInactive, setShowInactive] = useState(true)
  const [newName, setNewName] = useState('')
  const [newParentId, setNewParentId] = useState('')
  const [createError, setCreateError] = useState<string | null>(null)
  const [editing, setEditing] = useState<CategorySummary | null>(null)
  const [actionError, setActionError] = useState<unknown>(null)

  const categories = useMemo(() => categoriesQuery.data ?? [], [categoriesQuery.data])

  const topLevelCategories = useMemo(
    () => categories.filter((c) => !c.parentId),
    [categories],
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
    const matchesFilter = (c: CategorySummary) =>
      (showInactive || c.isActive) && (!needle || c.name.toLowerCase().includes(needle))

    const groups: Array<{ parent: CategorySummary | null; children: CategorySummary[] }> = []
    const placedIds = new Set<string>()

    for (const root of topLevelCategories) {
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
  }, [categories, topLevelCategories, childrenByParent, search, showInactive])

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
                  isToggling={
                    toggleMutation.isPending && toggleMutation.variables?.id === group.parent.id
                  }
                  onEdit={() => setEditing(group.parent)}
                  onToggle={() => toggleMutation.mutate(group.parent!)}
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
                        isToggling={
                          toggleMutation.isPending && toggleMutation.variables?.id === child.id
                        }
                        onEdit={() => setEditing(child)}
                        onToggle={() => toggleMutation.mutate(child)}
                      />
                    </li>
                  ))}
                </ul>
              ) : null}
            </div>
          ))}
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
    </div>
  )
}

function CategoryRow({
  category,
  isChild,
  canChange,
  isToggling,
  onEdit,
  onToggle,
}: {
  category: CategorySummary
  isChild: boolean
  canChange: boolean
  isToggling: boolean
  onEdit: () => void
  onToggle: () => void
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
      {canChange ? (
        <div className="flex items-center gap-2">
          <Button size="sm" variant="outline" onClick={onEdit}>
            Rename / Move
          </Button>
          <Button
            size="sm"
            variant="ghost"
            className={category.isActive ? 'text-rose-700 hover:bg-rose-50' : 'text-emerald-700 hover:bg-emerald-50'}
            isLoading={isToggling}
            onClick={onToggle}
          >
            {category.isActive ? 'Deactivate' : 'Activate'}
          </Button>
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
