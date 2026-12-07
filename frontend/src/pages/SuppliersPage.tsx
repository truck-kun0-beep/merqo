import { useState, type FormEvent } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Link, useNavigate } from 'react-router-dom'
import { fetchCategories } from '../api/catalog'
import { createSupplier, fetchSuppliers, type SupplierSummary } from '../api/procurement'
import { formatMoney } from '../lib/format'
import { supplierFormSchema } from '../lib/validation'
import { useSession } from '../session/sessionContext'
import { SupplierContactLinks } from '../components/SupplierContactLinks'
import {
  Badge,
  Button,
  DataTable,
  ErrorState,
  FormField,
  Input,
  Modal,
  PageHeader,
  Select,
  StatusPill,
  Textarea,
  useToast,
  type DataTableColumn,
} from '../components/ui'

/**
 * Suppliers directory with search, category/active filters, contact links,
 * permission-aware balance column, and new supplier creation.
 */
export default function SuppliersPage() {
  const { can } = useSession()
  const navigate = useNavigate()

  const canManage = can('SUPPLIER_MANAGE')

  const [search, setSearch] = useState('')
  const [appliedSearch, setAppliedSearch] = useState('')
  const [categoryId, setCategoryId] = useState('')
  const [activeFilter, setActiveFilter] = useState<'all' | 'active' | 'inactive'>('active')
  const [createOpen, setCreateOpen] = useState(false)

  const activeParam =
    activeFilter === 'active' ? true : activeFilter === 'inactive' ? false : undefined

  const suppliersQuery = useQuery({
    queryKey: ['procurement', 'suppliers', appliedSearch, categoryId, activeFilter],
    queryFn: () =>
      fetchSuppliers({
        q: appliedSearch || undefined,
        categoryId: categoryId || undefined,
        active: activeParam,
      }),
  })

  const categoriesQuery = useQuery({
    queryKey: ['catalog', 'categories'],
    queryFn: () => fetchCategories(false),
  })

  const suppliers = suppliersQuery.data ?? []
  const categories = categoriesQuery.data ?? []
  const showBalance = suppliers.some((s) => s.balance !== undefined)

  const columns: DataTableColumn<SupplierSummary>[] = [
    {
      key: 'name',
      header: 'Supplier',
      sortable: true,
      sortValue: (s) => s.name,
      render: (s) => (
        <div>
          <Link
            to={`/suppliers/${s.id}`}
            className="font-semibold text-merqo-700 hover:underline"
          >
            {s.name}
          </Link>
          {s.businessName ? (
            <span className="block text-xs text-slate-500">{s.businessName}</span>
          ) : null}
          {s.contactName ? (
            <span className="block text-[11px] text-slate-400">Contact: {s.contactName}</span>
          ) : null}
        </div>
      ),
    },
    {
      key: 'categories',
      header: 'Categories',
      render: (s) => (
        <div className="flex flex-wrap gap-1">
          {s.categories.length === 0 ? (
            <span className="text-xs text-slate-400">-</span>
          ) : (
            s.categories.map((c) => (
              <Badge key={c.id} tone="neutral">
                {c.name}
              </Badge>
            ))
          )}
        </div>
      ),
    },
    {
      key: 'terms',
      header: 'Terms',
      render: (s) => (
        <span className="text-xs text-slate-700">
          {s.paymentTermsDays !== null && s.paymentTermsDays !== undefined
            ? `${s.paymentTermsDays} days`
            : 'Immediate'}
        </span>
      ),
    },
    ...(showBalance
      ? [
          {
            key: 'balance',
            header: 'Balance',
            align: 'right' as const,
            render: (s: SupplierSummary) => {
              if (s.balance === undefined) return null
              const bal = s.balance
              return (
                <div className="text-right tabular-nums">
                  <span
                    className={`text-xs font-semibold ${
                      bal > 0
                        ? 'text-rose-700'
                        : bal < 0
                          ? 'text-emerald-700'
                          : 'text-slate-600'
                    }`}
                  >
                    {bal < 0 ? `Advance ${formatMoney(Math.abs(bal))}` : formatMoney(bal)}
                  </span>
                </div>
              )
            },
          },
        ]
      : []),
    {
      key: 'status',
      header: 'Status',
      render: (s) => <StatusPill status={s.isActive ? 'ACTIVE' : 'INACTIVE'} />,
    },
    {
      key: 'contact',
      header: 'Contact',
      render: (s) => (
        <SupplierContactLinks callUrl={s.callUrl} whatsappUrl={s.whatsappUrl} compact />
      ),
    },
  ]

  return (
    <div className="space-y-6">
      <PageHeader
        title="Suppliers"
        description="Manage supplier contacts, supplied categories, linked products, and payables."
        actions={
          <div className="flex flex-wrap items-center gap-2">
            <Link
              to="/suppliers/search"
              className="inline-flex h-9 items-center rounded-md border border-slate-300 bg-white px-4 text-sm font-medium text-slate-700 shadow-xs hover:bg-slate-50"
            >
              Who supplies this?
            </Link>
            {canManage ? (
              <Button onClick={() => setCreateOpen(true)}>Add supplier</Button>
            ) : null}
          </div>
        }
      />

      <div className="flex flex-wrap items-end gap-3 rounded-xl border border-slate-200 bg-white p-4 shadow-xs">
        <form
          className="flex w-full min-w-0 flex-wrap items-end gap-2 sm:min-w-[240px] sm:flex-1"
          onSubmit={(e) => {
            e.preventDefault()
            setAppliedSearch(search.trim())
          }}
        >
          <FormField label="Search suppliers" className="flex-1">
            <Input
              type="search"
              value={search}
              placeholder="Name, business, contact, email..."
              onChange={(e) => setSearch(e.target.value)}
            />
          </FormField>
          <Button type="submit" variant="outline">
            Search
          </Button>
        </form>

        <FormField label="Category" className="w-full sm:w-48">
          <Select value={categoryId} onChange={(e) => setCategoryId(e.target.value)}>
            <option value="">All categories</option>
            {categories.map((cat) => (
              <option key={cat.id} value={cat.id}>
                {cat.name}
              </option>
            ))}
          </Select>
        </FormField>

        <FormField label="Status" className="w-full sm:w-40">
          <Select
            aria-label="Filter supplier status"
            value={activeFilter}
            onChange={(e) =>
              setActiveFilter(e.target.value as 'all' | 'active' | 'inactive')
            }
          >
            <option value="active">Active</option>
            <option value="inactive">Inactive</option>
            <option value="all">All</option>
          </Select>
        </FormField>
      </div>

      {suppliersQuery.error ? (
        <ErrorState
          title="Could not load suppliers"
          error={suppliersQuery.error}
          onRetry={() => suppliersQuery.refetch()}
        />
      ) : (
        <DataTable
          columns={columns}
          rows={suppliers}
          getRowKey={(s) => s.id}
          isLoading={suppliersQuery.isPending}
          emptyTitle="No suppliers found"
          emptyDescription={
            appliedSearch || categoryId || activeFilter !== 'active'
              ? 'Try clearing search or category/status filters.'
              : 'Add a supplier so you can create purchase orders and track payables.'
          }
          emptyAction={
            appliedSearch || categoryId || activeFilter !== 'active' ? (
              <Button
                variant="outline"
                onClick={() => {
                  setSearch('')
                  setAppliedSearch('')
                  setCategoryId('')
                  setActiveFilter('active')
                }}
              >
                Clear filters
              </Button>
            ) : canManage ? (
              <Button onClick={() => setCreateOpen(true)}>Add supplier</Button>
            ) : undefined
          }
        />
      )}

      {createOpen ? (
        <CreateSupplierModal
          categories={categories}
          onClose={() => setCreateOpen(false)}
          onCreated={(created) => navigate(`/suppliers/${created.id}`)}
        />
      ) : null}
    </div>
  )
}

function CreateSupplierModal({
  categories,
  onClose,
  onCreated,
}: {
  categories: { id: string; name: string }[]
  onClose: () => void
  onCreated: (created: SupplierSummary) => void
}) {
  const queryClient = useQueryClient()
  const { toast } = useToast()

  const [name, setName] = useState('')
  const [businessName, setBusinessName] = useState('')
  const [contactName, setContactName] = useState('')
  const [phone, setPhone] = useState('')
  const [whatsappNumber, setWhatsappNumber] = useState('')
  const [email, setEmail] = useState('')
  const [address, setAddress] = useState('')
  const [notes, setNotes] = useState('')
  const [paymentTermsDays, setPaymentTermsDays] = useState('30')
  const [selectedCategoryIds, setSelectedCategoryIds] = useState<string[]>([])
  const [fieldErrors, setFieldErrors] = useState<Record<string, string>>({})

  const mutation = useMutation({
    mutationFn: () =>
      createSupplier({
        name: name.trim(),
        businessName: businessName.trim() || null,
        contactName: contactName.trim() || null,
        phone: phone.trim() || null,
        whatsappNumber: whatsappNumber.trim() || null,
        email: email.trim() || null,
        address: address.trim() || null,
        notes: notes.trim() || null,
        paymentTermsDays: paymentTermsDays.trim()
          ? Number.parseInt(paymentTermsDays.trim(), 10)
          : null,
        categoryIds: selectedCategoryIds,
      }),
    onSuccess: (created) => {
      queryClient.invalidateQueries({ queryKey: ['procurement', 'suppliers'] })
      toast({ title: `Supplier "${created.name}" created`, tone: 'success' })
      onClose()
      onCreated(created)
    },
  })

  function handleSubmit(event: FormEvent) {
    event.preventDefault()
    const parsed = supplierFormSchema.safeParse({
      name,
      businessName,
      contactName,
      phone,
      whatsappNumber,
      email,
      address,
      notes,
      paymentTermsDays,
    })
    if (!parsed.success) {
      const next: Record<string, string> = {}
      for (const issue of parsed.error.issues) {
        const key = String(issue.path[0] ?? '')
        if (key && !next[key]) next[key] = issue.message
      }
      setFieldErrors(next)
      return
    }
    setFieldErrors({})
    mutation.mutate()
  }

  return (
    <Modal open onClose={onClose} title="New supplier">
      <form onSubmit={handleSubmit} className="space-y-4">
        <div className="grid gap-3 sm:grid-cols-2">
          <FormField label="Supplier name" error={fieldErrors.name} required>
            <Input
              value={name}
              invalid={Boolean(fieldErrors.name)}
              onChange={(e) => setName(e.target.value)}
            />
          </FormField>
          <FormField label="Business name">
            <Input value={businessName} onChange={(e) => setBusinessName(e.target.value)} />
          </FormField>
          <FormField label="Contact person">
            <Input value={contactName} onChange={(e) => setContactName(e.target.value)} />
          </FormField>
          <FormField label="Phone">
            <Input
              value={phone}
              placeholder="e.g. 01712345678"
              onChange={(e) => setPhone(e.target.value)}
            />
          </FormField>
          <FormField label="WhatsApp number" hint="Optional; falls back to phone when mobile.">
            <Input
              value={whatsappNumber}
              placeholder="e.g. 01712345678"
              onChange={(e) => setWhatsappNumber(e.target.value)}
            />
          </FormField>
          <FormField label="Email" error={fieldErrors.email}>
            <Input
              value={email}
              invalid={Boolean(fieldErrors.email)}
              onChange={(e) => setEmail(e.target.value)}
            />
          </FormField>
          <FormField label="Payment terms (days)" error={fieldErrors.paymentTermsDays}>
            <Input
              type="number"
              min="0"
              max="365"
              value={paymentTermsDays}
              invalid={Boolean(fieldErrors.paymentTermsDays)}
              onChange={(e) => setPaymentTermsDays(e.target.value)}
            />
          </FormField>
          <FormField label="Address">
            <Input value={address} onChange={(e) => setAddress(e.target.value)} />
          </FormField>
        </div>

        {categories.length > 0 ? (
          <div>
            <p className="mb-1.5 text-xs font-medium text-slate-700">Categories supplied</p>
            <div className="flex flex-wrap gap-2">
              {categories.map((cat) => {
                const checked = selectedCategoryIds.includes(cat.id)
                return (
                  <label
                    key={cat.id}
                    className="inline-flex items-center gap-1.5 rounded-md border border-slate-200 bg-slate-50 px-2.5 py-1 text-xs text-slate-700"
                  >
                    <input
                      type="checkbox"
                      checked={checked}
                      onChange={(e) =>
                        setSelectedCategoryIds((prev) =>
                          e.target.checked
                            ? [...prev, cat.id]
                            : prev.filter((id) => id !== cat.id),
                        )
                      }
                      className="h-3.5 w-3.5 accent-merqo-700"
                    />
                    {cat.name}
                  </label>
                )
              })}
            </div>
          </div>
        ) : null}

        <FormField label="Notes" error={fieldErrors.notes}>
          <Textarea value={notes} onChange={(e) => setNotes(e.target.value)} />
        </FormField>

        {mutation.isError ? (
          <ErrorState title="Could not create supplier" error={mutation.error} />
        ) : null}

        <div className="flex justify-end gap-2 pt-2">
          <Button variant="outline" onClick={onClose}>
            Cancel
          </Button>
          <Button type="submit" isLoading={mutation.isPending} loadingText="Creating...">
            Create supplier
          </Button>
        </div>
      </form>
    </Modal>
  )
}
