import { useState, type FormEvent } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Link, useParams, useSearchParams } from 'react-router-dom'
import { fetchCategories, fetchVariants, lookupBarcode } from '../api/catalog'
import type { LookupResult } from '../api/models'
import {
  activateSupplier,
  deactivateSupplier,
  fetchPurchaseOrders,
  fetchSupplier,
  fetchSupplierLedger,
  fetchSupplierProducts,
  fetchSupplierPurchaseHistory,
  recordSupplierAdjustment,
  recordSupplierOpeningBalance,
  recordSupplierPayment,
  removeSupplierProduct,
  replaceSupplierCategories,
  updateSupplier,
  upsertSupplierProduct,
  type PurchaseHistoryRow,
  type PurchaseOrderDto,
  type SupplierLedgerEntryDto,
  type SupplierPaymentMethod,
  type SupplierProductLink,
  type SupplierSummary,
} from '../api/procurement'
import { formatDate, formatMoney, formatQuantity } from '../lib/format'
import { canSeeLedger, canSeePurchaseMoney } from '../lib/procurementVisibility'
import {
  buildSupplierPaymentSchema,
  supplierAdjustmentSchema,
  supplierFormSchema,
  supplierLinkSchema,
  supplierOpeningBalanceSchema,
} from '../lib/validation'
import { useSession } from '../session/sessionContext'
import { ScanInput } from '../components/ScanInput'
import { SupplierContactLinks } from '../components/SupplierContactLinks'
import {
  Badge,
  Button,
  DataTable,
  ErrorState,
  FormField,
  Input,
  PageHeader,
  Select,
  Skeleton,
  StatusPill,
  Tabs,
  Textarea,
  useToast,
  type DataTableColumn,
} from '../components/ui'

/**
 * Supplier detail page with Profile, Products, Purchase history, Purchase orders, and
 * permission-gated Financial Ledger tabs.
 */
export default function SupplierDetailPage() {
  const { id } = useParams<{ id: string }>()
  const [searchParams] = useSearchParams()
  const initialTab = searchParams.get('tab') ?? 'profile'

  const { user, can } = useSession()
  const queryClient = useQueryClient()
  const { toast } = useToast()

  const canManage = can('SUPPLIER_MANAGE')
  const showMoney = canSeePurchaseMoney(user)
  const showLedger = canSeeLedger(user)
  const isOwner = user?.accountType === 'OWNER'

  const supplierQuery = useQuery({
    queryKey: ['procurement', 'supplier', id],
    queryFn: () => fetchSupplier(id!),
    enabled: Boolean(id),
  })

  const toggleMutation = useMutation({
    mutationFn: (sup: SupplierSummary) =>
      sup.isActive ? deactivateSupplier(sup.id) : activateSupplier(sup.id),
    onSuccess: (updated) => {
      queryClient.setQueryData(['procurement', 'supplier', id], updated)
      queryClient.invalidateQueries({ queryKey: ['procurement', 'suppliers'] })
      toast({
        title: `${updated.name} ${updated.isActive ? 'activated' : 'deactivated'}`,
        tone: 'success',
      })
    },
  })

  if (!user || supplierQuery.isPending) {
    return (
      <div role="status" aria-label="Loading supplier" className="space-y-4">
        <Skeleton className="h-16 w-full rounded-xl" />
        <Skeleton className="h-64 w-full rounded-xl" />
      </div>
    )
  }

  if (supplierQuery.error) {
    return (
      <ErrorState
        title="Could not load supplier"
        error={supplierQuery.error}
        onRetry={() => supplierQuery.refetch()}
      />
    )
  }

  const supplier = supplierQuery.data
  if (!supplier) return null

  const tabs = [
    {
      id: 'profile',
      label: 'Profile',
      content: (
        <ProfileTab
          key={supplier.updatedAt}
          supplier={supplier}
          canManage={canManage}
          onUpdated={() => {
            queryClient.invalidateQueries({ queryKey: ['procurement', 'supplier', supplier.id] })
            queryClient.invalidateQueries({ queryKey: ['procurement', 'suppliers'] })
          }}
        />
      ),
    },
    {
      id: 'products',
      label: 'Products',
      content: (
        <ProductsTab
          supplierId={supplier.id}
          canManage={canManage}
          showMoney={showMoney}
        />
      ),
    },
    {
      id: 'history',
      label: 'Purchase history',
      content: <SupplierHistoryTab supplierId={supplier.id} />,
    },
    {
      id: 'orders',
      label: 'Purchase orders',
      content: <SupplierOrdersTab supplierId={supplier.id} />,
    },
    ...(showLedger
      ? [
          {
            id: 'ledger',
            label: 'Ledger',
            content: (
              <SupplierLedgerTab
                supplierId={supplier.id}
                isOwner={isOwner}
                onLedgerChanged={() => {
                  queryClient.invalidateQueries({
                    queryKey: ['procurement', 'supplier', supplier.id],
                  })
                  queryClient.invalidateQueries({ queryKey: ['procurement', 'payables'] })
                }}
              />
            ),
          },
        ]
      : []),
  ]

  const resolvedDefaultTab = tabs.some((t) => t.id === initialTab) ? initialTab : 'profile'

  return (
    <div className="space-y-6">
      <PageHeader
        breadcrumbs={[{ label: 'Suppliers', to: '/suppliers' }, { label: supplier.name }]}
        title={supplier.name}
        description={[
          supplier.businessName,
          supplier.contactName ? `Contact: ${supplier.contactName}` : null,
          supplier.paymentTermsDays !== null
            ? `Terms: ${supplier.paymentTermsDays} days`
            : 'Immediate payment',
        ]
          .filter(Boolean)
          .join(' · ')}
        actions={
          <div className="flex flex-wrap items-center gap-2">
            <StatusPill status={supplier.isActive ? 'ACTIVE' : 'INACTIVE'} />
            <SupplierContactLinks
              callUrl={supplier.callUrl}
              whatsappUrl={supplier.whatsappUrl}
            />
            {canManage ? (
              <Button
                variant={supplier.isActive ? 'outline' : 'primary'}
                size="sm"
                isLoading={toggleMutation.isPending}
                onClick={() => toggleMutation.mutate(supplier)}
              >
                {supplier.isActive ? 'Deactivate' : 'Activate'}
              </Button>
            ) : null}
          </div>
        }
      />

      {toggleMutation.isError ? (
        <ErrorState title="Could not change supplier status" error={toggleMutation.error} />
      ) : null}

      {supplier.balance !== undefined ? (
        <div className="grid gap-3 sm:grid-cols-3">
          <BalanceStat
            label="Net balance"
            value={
              supplier.balance < 0
                ? `Advance ${formatMoney(Math.abs(supplier.balance))}`
                : formatMoney(supplier.balance)
            }
            tone={supplier.balance > 0 ? 'danger' : supplier.balance < 0 ? 'success' : 'default'}
          />
          <BalanceStat label="Payable" value={formatMoney(supplier.payable ?? 0)} />
          <BalanceStat
            label="Advance held"
            value={formatMoney(supplier.advance ?? 0)}
            tone={(supplier.advance ?? 0) > 0 ? 'success' : 'default'}
          />
        </div>
      ) : null}

      <Tabs key={resolvedDefaultTab} defaultTab={resolvedDefaultTab} tabs={tabs} />
    </div>
  )
}

function BalanceStat({
  label,
  value,
  tone = 'default',
}: {
  label: string
  value: string
  tone?: 'default' | 'danger' | 'success'
}) {
  const color =
    tone === 'danger'
      ? 'text-rose-700'
      : tone === 'success'
        ? 'text-emerald-700'
        : 'text-slate-900'
  return (
    <div className="rounded-xl border border-slate-200 bg-white px-4 py-3 shadow-xs">
      <p className="text-[11px] font-semibold tracking-wider text-slate-500 uppercase">{label}</p>
      <p className={`mt-1 text-base font-bold tabular-nums ${color}`}>{value}</p>
    </div>
  )
}

function ProfileTab({
  supplier,
  canManage,
  onUpdated,
}: {
  supplier: SupplierSummary
  canManage: boolean
  onUpdated: () => void
}) {
  const { toast } = useToast()
  const [name, setName] = useState(supplier.name)
  const [businessName, setBusinessName] = useState(supplier.businessName ?? '')
  const [contactName, setContactName] = useState(supplier.contactName ?? '')
  const [phone, setPhone] = useState(supplier.phone ?? '')
  const [whatsappNumber, setWhatsappNumber] = useState(supplier.whatsappNumber ?? '')
  const [email, setEmail] = useState(supplier.email ?? '')
  const [address, setAddress] = useState(supplier.address ?? '')
  const [notes, setNotes] = useState(supplier.notes ?? '')
  const [paymentTermsDays, setPaymentTermsDays] = useState(
    supplier.paymentTermsDays !== null && supplier.paymentTermsDays !== undefined
      ? String(supplier.paymentTermsDays)
      : '',
  )
  const [selectedCategories, setSelectedCategories] = useState<string[]>(
    supplier.categories.map((c) => c.id),
  )
  const [fieldErrors, setFieldErrors] = useState<Record<string, string>>({})

  const categoriesQuery = useQuery({
    queryKey: ['catalog', 'categories'],
    queryFn: () => fetchCategories(false),
  })

  const saveProfileMutation = useMutation({
    mutationFn: () =>
      updateSupplier(supplier.id, {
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
      }),
    onSuccess: () => {
      toast({ title: 'Supplier profile saved', tone: 'success' })
      onUpdated()
    },
  })

  const saveCategoriesMutation = useMutation({
    mutationFn: () => replaceSupplierCategories(supplier.id, selectedCategories),
    onSuccess: () => {
      toast({ title: 'Categories updated', tone: 'success' })
      onUpdated()
    },
  })

  function handleSaveProfile(event: FormEvent) {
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
    saveProfileMutation.mutate()
  }

  const categories = categoriesQuery.data ?? []

  return (
    <div className="grid gap-6 lg:grid-cols-3">
      <form
        onSubmit={handleSaveProfile}
        className="space-y-4 rounded-xl border border-slate-200 bg-white p-5 shadow-xs lg:col-span-2"
      >
        <h2 className="text-base font-semibold text-slate-900">Supplier details</h2>
        <div className="grid gap-3 sm:grid-cols-2">
          <FormField label="Name" error={fieldErrors.name} required>
            <Input
              value={name}
              disabled={!canManage}
              invalid={Boolean(fieldErrors.name)}
              onChange={(e) => setName(e.target.value)}
            />
          </FormField>
          <FormField label="Business name">
            <Input
              value={businessName}
              disabled={!canManage}
              onChange={(e) => setBusinessName(e.target.value)}
            />
          </FormField>
          <FormField label="Contact person">
            <Input
              value={contactName}
              disabled={!canManage}
              onChange={(e) => setContactName(e.target.value)}
            />
          </FormField>
          <FormField label="Phone">
            <Input value={phone} disabled={!canManage} onChange={(e) => setPhone(e.target.value)} />
          </FormField>
          <FormField label="WhatsApp number">
            <Input
              value={whatsappNumber}
              disabled={!canManage}
              onChange={(e) => setWhatsappNumber(e.target.value)}
            />
          </FormField>
          <FormField label="Email" error={fieldErrors.email}>
            <Input
              value={email}
              disabled={!canManage}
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
              disabled={!canManage}
              invalid={Boolean(fieldErrors.paymentTermsDays)}
              onChange={(e) => setPaymentTermsDays(e.target.value)}
            />
          </FormField>
          <FormField label="Address">
            <Input
              value={address}
              disabled={!canManage}
              onChange={(e) => setAddress(e.target.value)}
            />
          </FormField>
        </div>

        <FormField label="Notes" error={fieldErrors.notes}>
          <Textarea
            value={notes}
            disabled={!canManage}
            onChange={(e) => setNotes(e.target.value)}
          />
        </FormField>

        {saveProfileMutation.isError ? (
          <ErrorState title="Could not save supplier" error={saveProfileMutation.error} />
        ) : null}

        {canManage ? (
          <div className="flex justify-end">
            <Button type="submit" isLoading={saveProfileMutation.isPending} loadingText="Saving...">
              Save profile
            </Button>
          </div>
        ) : null}
      </form>

      <section className="space-y-4 rounded-xl border border-slate-200 bg-white p-5 shadow-xs">
        <h2 className="text-base font-semibold text-slate-900">Categories supplied</h2>
        {categories.length === 0 ? (
          <p className="text-xs text-slate-500">No catalog categories available.</p>
        ) : (
          <div className="space-y-2">
            {categories.map((cat) => (
              <label key={cat.id} className="flex items-center gap-2 text-sm text-slate-700">
                <input
                  type="checkbox"
                  disabled={!canManage}
                  checked={selectedCategories.includes(cat.id)}
                  onChange={(e) =>
                    setSelectedCategories((prev) =>
                      e.target.checked
                        ? [...prev, cat.id]
                        : prev.filter((id) => id !== cat.id),
                    )
                  }
                  className="h-4 w-4 accent-merqo-700"
                />
                <span>{cat.name}</span>
              </label>
            ))}
          </div>
        )}
        {saveCategoriesMutation.isError ? (
          <ErrorState title="Could not save categories" error={saveCategoriesMutation.error} />
        ) : null}
        {canManage ? (
          <Button
            variant="outline"
            size="sm"
            isLoading={saveCategoriesMutation.isPending}
            onClick={() => saveCategoriesMutation.mutate()}
          >
            Save categories
          </Button>
        ) : null}
      </section>
    </div>
  )
}

function ProductsTab({
  supplierId,
  canManage,
  showMoney,
}: {
  supplierId: string
  canManage: boolean
  showMoney: boolean
}) {
  const queryClient = useQueryClient()
  const { toast } = useToast()

  const [variantSearch, setVariantSearch] = useState('')
  const [selectedVariantId, setSelectedVariantId] = useState('')
  const [selectedLabel, setSelectedLabel] = useState('')
  const [supplierSku, setSupplierSku] = useState('')
  const [agreedUnitCost, setAgreedUnitCost] = useState('')
  const [leadTimeDays, setLeadTimeDays] = useState('')
  const [preferred, setPreferred] = useState(false)
  const [fieldErrors, setFieldErrors] = useState<Record<string, string>>({})

  const linksQuery = useQuery({
    queryKey: ['procurement', 'supplier-products', supplierId],
    queryFn: () => fetchSupplierProducts(supplierId),
  })

  const variantsQuery = useQuery({
    queryKey: ['catalog', 'variants-for-supplier-link', variantSearch],
    queryFn: () => fetchVariants({ q: variantSearch.trim() || undefined, activeOnly: true, size: 20 }),
    enabled: canManage,
  })

  const upsertMutation = useMutation({
    mutationFn: () =>
      upsertSupplierProduct(supplierId, selectedVariantId, {
        supplierSku: supplierSku.trim() || null,
        agreedUnitCost:
          showMoney && agreedUnitCost.trim() ? Number(agreedUnitCost.trim()) : null,
        leadTimeDays: leadTimeDays.trim() ? Number.parseInt(leadTimeDays.trim(), 10) : null,
        preferred,
      }),
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ['procurement', 'supplier-products', supplierId] })
      setSelectedVariantId('')
      setSelectedLabel('')
      setSupplierSku('')
      setAgreedUnitCost('')
      setLeadTimeDays('')
      setPreferred(false)
      toast({ title: 'Product link saved', tone: 'success' })
    },
  })

  const togglePreferredMutation = useMutation({
    mutationFn: (link: SupplierProductLink) =>
      upsertSupplierProduct(supplierId, link.variantId, {
        supplierSku: link.supplierSku,
        agreedUnitCost: showMoney ? link.agreedUnitCost ?? null : null,
        leadTimeDays: link.leadTimeDays,
        preferred: !link.isPreferred,
      }),
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ['procurement', 'supplier-products', supplierId] })
      toast({ title: 'Preferred supplier updated', tone: 'success' })
    },
  })

  const removeMutation = useMutation({
    mutationFn: (variantId: string) => removeSupplierProduct(supplierId, variantId),
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ['procurement', 'supplier-products', supplierId] })
      toast({ title: 'Product unlinked', tone: 'info' })
    },
  })

  function handleSaveLink(event: FormEvent) {
    event.preventDefault()
    const parsed = supplierLinkSchema.safeParse({
      variantId: selectedVariantId,
      supplierSku,
      agreedUnitCost: showMoney ? agreedUnitCost : '',
      leadTimeDays,
      preferred,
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
    upsertMutation.mutate()
  }

  const links = linksQuery.data ?? []
  const showAgreedCostColumn = links.some((l) => l.agreedUnitCost !== undefined) || showMoney

  const columns: DataTableColumn<SupplierProductLink>[] = [
    {
      key: 'sku',
      header: 'Product / Variant',
      render: (l) => (
        <div>
          <span className="font-semibold text-slate-900">{l.productName ?? l.variantSku}</span>
          <span className="block font-mono text-xs text-slate-500">
            {l.variantSku}
            {l.variantLabel ? ` · ${l.variantLabel}` : ''}
          </span>
        </div>
      ),
    },
    {
      key: 'supplierSku',
      header: 'Supplier SKU',
      render: (l) => <span className="font-mono text-xs text-slate-600">{l.supplierSku ?? '-'}</span>,
    },
    ...(showAgreedCostColumn
      ? [
          {
            key: 'agreedUnitCost',
            header: 'Agreed cost',
            align: 'right' as const,
            render: (l: SupplierProductLink) => (
              <span className="tabular-nums font-medium text-slate-900">
                {l.agreedUnitCost !== null && l.agreedUnitCost !== undefined
                  ? formatMoney(l.agreedUnitCost)
                  : '-'}
              </span>
            ),
          },
        ]
      : []),
    {
      key: 'leadTimeDays',
      header: 'Lead time',
      align: 'right',
      render: (l) => (
        <span className="text-xs text-slate-600">
          {l.leadTimeDays !== null ? `${l.leadTimeDays}d` : '-'}
        </span>
      ),
    },
    {
      key: 'preferred',
      header: 'Preferred',
      render: (l) =>
        l.isPreferred ? <Badge tone="success">Preferred</Badge> : <span className="text-xs text-slate-400">No</span>,
    },
    ...(canManage
      ? [
          {
            key: 'actions',
            header: 'Actions',
            render: (l: SupplierProductLink) => (
              <div className="flex items-center gap-2">
                <button
                  type="button"
                  onClick={() => togglePreferredMutation.mutate(l)}
                  className="text-xs font-medium text-merqo-700 hover:underline"
                >
                  {l.isPreferred ? 'Unset preferred' : 'Make preferred'}
                </button>
                <button
                  type="button"
                  onClick={() => removeMutation.mutate(l.variantId)}
                  className="text-xs font-medium text-rose-700 hover:underline"
                >
                  Unlink
                </button>
              </div>
            ),
          },
        ]
      : []),
  ]

  return (
    <div className="space-y-5">
      {canManage ? (
        <form
          onSubmit={handleSaveLink}
          className="space-y-4 rounded-xl border border-slate-200 bg-white p-5 shadow-xs"
        >
          <h3 className="text-sm font-semibold text-slate-900">Link or update product</h3>
          <div className="grid gap-4 lg:grid-cols-2">
            <ScanInput<LookupResult>
              label="Scan barcode to pick variant"
              placeholder="Scan barcode and press Enter..."
              onScan={(code) => lookupBarcode(code)}
              onSuccess={(hit) => {
                setSelectedVariantId(hit.variant.id)
                setSelectedLabel(`${hit.variant.productName ?? ''} (${hit.variant.sku})`)
                setFieldErrors((prev) => ({ ...prev, variantId: '' }))
              }}
              restoreFocusWhen={false}
            />
            <div className="space-y-2">
              <FormField label="Search variant by SKU or product" error={fieldErrors.variantId}>
                <div className="flex gap-2">
                  <Input
                    value={variantSearch}
                    placeholder="Type SKU or product name..."
                    onChange={(e) => setVariantSearch(e.target.value)}
                  />
                  <Select
                    aria-label="Choose variant"
                    value={selectedVariantId}
                    onChange={(e) => {
                      const vid = e.target.value
                      setSelectedVariantId(vid)
                      const match = variantsQuery.data?.items.find((v) => v.id === vid)
                      setSelectedLabel(
                        match
                          ? `${match.sku}${match.color || match.size ? ` (${[match.color, match.size].filter(Boolean).join(' / ')})` : ''}`
                          : '',
                      )
                    }}
                  >
                    <option value="">Select variant...</option>
                    {(variantsQuery.data?.items ?? []).map((v) => (
                      <option key={v.id} value={v.id}>
                        {v.sku}
                        {v.color || v.size ? ` · ${[v.color, v.size].filter(Boolean).join(' / ')}` : ''}
                      </option>
                    ))}
                  </Select>
                </div>
              </FormField>
              {selectedLabel ? (
                <p className="text-xs font-medium text-merqo-700">Selected: {selectedLabel}</p>
              ) : null}
            </div>
          </div>

          <div className="grid gap-3 sm:grid-cols-4">
            <FormField label="Supplier SKU" error={fieldErrors.supplierSku}>
              <Input
                value={supplierSku}
                invalid={Boolean(fieldErrors.supplierSku)}
                onChange={(e) => setSupplierSku(e.target.value)}
              />
            </FormField>
            {showMoney ? (
              <FormField label="Agreed unit cost" error={fieldErrors.agreedUnitCost}>
                <Input
                  type="number"
                  step="0.01"
                  min="0"
                  value={agreedUnitCost}
                  invalid={Boolean(fieldErrors.agreedUnitCost)}
                  onChange={(e) => setAgreedUnitCost(e.target.value)}
                />
              </FormField>
            ) : null}
            <FormField label="Lead time (days)" error={fieldErrors.leadTimeDays}>
              <Input
                type="number"
                min="0"
                max="365"
                value={leadTimeDays}
                invalid={Boolean(fieldErrors.leadTimeDays)}
                onChange={(e) => setLeadTimeDays(e.target.value)}
              />
            </FormField>
            <div className="flex items-end pb-2">
              <label className="inline-flex items-center gap-2 text-sm text-slate-700">
                <input
                  type="checkbox"
                  checked={preferred}
                  onChange={(e) => setPreferred(e.target.checked)}
                  className="h-4 w-4 accent-merqo-700"
                />
                Preferred supplier
              </label>
            </div>
          </div>

          {upsertMutation.isError ? (
            <ErrorState title="Could not link product" error={upsertMutation.error} />
          ) : null}

          <div className="flex justify-end">
            <Button type="submit" isLoading={upsertMutation.isPending}>
              Save product link
            </Button>
          </div>
        </form>
      ) : null}

      {linksQuery.error ? (
        <ErrorState
          title="Could not load linked products"
          error={linksQuery.error}
          onRetry={() => linksQuery.refetch()}
        />
      ) : (
        <DataTable
          columns={columns}
          rows={links}
          getRowKey={(l) => l.id}
          isLoading={linksQuery.isPending}
          emptyTitle="No linked products"
          emptyDescription="Link variants to track supplier SKUs, agreed prices, and preferred sources."
        />
      )}
    </div>
  )
}

function SupplierHistoryTab({ supplierId }: { supplierId: string }) {
  const [q, setQ] = useState('')
  const [fromDate, setFromDate] = useState('')
  const [toDate, setToDate] = useState('')
  const [page, setPage] = useState(0)

  const historyQuery = useQuery({
    queryKey: ['procurement', 'supplier-history', supplierId, q, fromDate, toDate, page],
    queryFn: () =>
      fetchSupplierPurchaseHistory(supplierId, {
        q: q.trim() || undefined,
        fromDate: fromDate || undefined,
        toDate: toDate || undefined,
        page,
        size: 15,
      }),
  })

  const data = historyQuery.data
  const rows = data?.items ?? []
  const showMoney = Boolean(data?.stats) || rows.some((r) => r.unitCost !== undefined)

  const columns: DataTableColumn<PurchaseHistoryRow>[] = [
    {
      key: 'purchaseDate',
      header: 'Date',
      render: (r) => <span className="text-slate-700">{formatDate(r.purchaseDate)}</span>,
    },
    {
      key: 'product',
      header: 'Product / Variant',
      render: (r) => (
        <div>
          <span className="font-medium text-slate-900">{r.productName ?? r.sku}</span>
          <span className="block font-mono text-xs text-slate-500">
            {r.sku}
            {r.variantLabel ? ` · ${r.variantLabel}` : ''}
          </span>
        </div>
      ),
    },
    {
      key: 'doc',
      header: 'PO / Receipt',
      render: (r) => (
        <span className="font-mono text-xs text-slate-600">
          {r.poNumber ? `${r.poNumber} · ` : ''}
          {r.receiptNumber}
        </span>
      ),
    },
    {
      key: 'quantity',
      header: 'Qty',
      align: 'right',
      render: (r) => <span className="tabular-nums">{formatQuantity(r.quantity)}</span>,
    },
    ...(showMoney
      ? [
          {
            key: 'unitCost',
            header: 'Unit cost',
            align: 'right' as const,
            render: (r: PurchaseHistoryRow) => (
              <span className="tabular-nums font-medium">{formatMoney(r.unitCost)}</span>
            ),
          },
          {
            key: 'lineTotal',
            header: 'Total',
            align: 'right' as const,
            render: (r: PurchaseHistoryRow) => (
              <span className="tabular-nums">{formatMoney(r.lineTotal)}</span>
            ),
          },
        ]
      : []),
  ]

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-end gap-3 rounded-xl border border-slate-200 bg-white p-4 shadow-xs">
        <FormField label="Search product" className="min-w-[200px] flex-1">
          <Input
            type="search"
            value={q}
            placeholder="Product name, code, or SKU..."
            onChange={(e) => {
              setQ(e.target.value)
              setPage(0)
            }}
          />
        </FormField>
        <FormField label="From date">
          <Input
            type="date"
            value={fromDate}
            onChange={(e) => {
              setFromDate(e.target.value)
              setPage(0)
            }}
          />
        </FormField>
        <FormField label="To date">
          <Input
            type="date"
            value={toDate}
            onChange={(e) => {
              setToDate(e.target.value)
              setPage(0)
            }}
          />
        </FormField>
      </div>

      {historyQuery.error ? (
        <ErrorState
          title="Could not load purchase history"
          error={historyQuery.error}
          onRetry={() => historyQuery.refetch()}
        />
      ) : (
        <DataTable
          columns={columns}
          rows={rows}
          getRowKey={(r) => r.id}
          isLoading={historyQuery.isPending}
          emptyTitle="No purchase history"
          emptyDescription="Completed receipts from this supplier will appear here."
          pagination={
            data
              ? {
                  page: data.page,
                  totalPages: data.totalPages,
                  totalItems: data.totalItems,
                  pageSize: data.size,
                  onPageChange: setPage,
                }
              : undefined
          }
        />
      )}
    </div>
  )
}

function SupplierOrdersTab({ supplierId }: { supplierId: string }) {
  const posQuery = useQuery({
    queryKey: ['procurement', 'supplier-pos', supplierId],
    queryFn: () => fetchPurchaseOrders({ supplierId }),
  })

  const rows = posQuery.data ?? []
  const showMoney = rows.some((po) => po.totalAmount !== undefined)

  const columns: DataTableColumn<PurchaseOrderDto>[] = [
    {
      key: 'poNumber',
      header: 'PO #',
      render: (po) => (
        <Link
          to={`/purchase-orders/${po.id}`}
          className="font-mono text-xs font-semibold text-merqo-700 hover:underline"
        >
          {po.poNumber}
        </Link>
      ),
    },
    {
      key: 'destination',
      header: 'Destination',
      render: (po) => (
        <span className="text-xs text-slate-700">
          {po.destinationLocationName ?? po.destinationLocationCode ?? '-'}
        </span>
      ),
    },
    {
      key: 'status',
      header: 'Status',
      render: (po) => <StatusPill status={po.status} />,
    },
    {
      key: 'quantities',
      header: 'Received / Ordered',
      align: 'right',
      render: (po) => (
        <span className="tabular-nums text-xs text-slate-700">
          {formatQuantity(po.totalReceivedQuantity)} / {formatQuantity(po.totalOrderedQuantity)}
        </span>
      ),
    },
    ...(showMoney
      ? [
          {
            key: 'totalAmount',
            header: 'Total',
            align: 'right' as const,
            render: (po: PurchaseOrderDto) => (
              <span className="tabular-nums font-medium">{formatMoney(po.totalAmount)}</span>
            ),
          },
        ]
      : []),
    {
      key: 'createdAt',
      header: 'Created',
      render: (po) => <span className="text-xs text-slate-600">{formatDate(po.createdAt)}</span>,
    },
  ]

  if (posQuery.error) {
    return (
      <ErrorState
        title="Could not load purchase orders"
        error={posQuery.error}
        onRetry={() => posQuery.refetch()}
      />
    )
  }

  return (
    <DataTable
      columns={columns}
      rows={rows}
      getRowKey={(po) => po.id}
      isLoading={posQuery.isPending}
      emptyTitle="No purchase orders"
      emptyDescription="Purchase orders placed with this supplier will appear here."
    />
  )
}

function SupplierLedgerTab({
  supplierId,
  isOwner,
  onLedgerChanged,
}: {
  supplierId: string
  isOwner: boolean
  onLedgerChanged: () => void
}) {
  const queryClient = useQueryClient()
  const { toast } = useToast()

  const ledgerQuery = useQuery({
    queryKey: ['procurement', 'supplier-ledger', supplierId],
    queryFn: () => fetchSupplierLedger(supplierId),
  })

  // Payment form state (with stable idempotency key per draft submission)
  const [payMethod, setPayMethod] = useState<SupplierPaymentMethod>('CASH')
  const [payAmount, setPayAmount] = useState('')
  const [payReference, setPayReference] = useState('')
  const [payNote, setPayNote] = useState('')
  const [payErrors, setPayErrors] = useState<Record<string, string>>({})
  const [payIdemKey, setPayIdemKey] = useState(() => crypto.randomUUID())

  // Adjustment form state
  const [adjDirection, setAdjDirection] = useState<'DEBIT' | 'CREDIT'>('CREDIT')
  const [adjAmount, setAdjAmount] = useState('')
  const [adjNote, setAdjNote] = useState('')
  const [adjErrors, setAdjErrors] = useState<Record<string, string>>({})
  const [adjIdemKey, setAdjIdemKey] = useState(() => crypto.randomUUID())

  // Opening balance form state (owner only, empty ledger only)
  const [openType, setOpenType] = useState<'OPENING_PAYABLE' | 'OPENING_ADVANCE'>(
    'OPENING_PAYABLE',
  )
  const [openAmount, setOpenAmount] = useState('')
  const [openNote, setOpenNote] = useState('')
  const [openErrors, setOpenErrors] = useState<Record<string, string>>({})

  const payMutation = useMutation({
    mutationFn: () =>
      recordSupplierPayment(
        supplierId,
        {
          method: payMethod,
          amount: Number(payAmount.trim()),
          reference: payReference.trim() || null,
          note: payNote.trim() || null,
        },
        payIdemKey,
      ),
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ['procurement', 'supplier-ledger', supplierId] })
      onLedgerChanged()
      setPayAmount('')
      setPayReference('')
      setPayNote('')
      setPayIdemKey(crypto.randomUUID())
      toast({ title: 'Supplier payment recorded', tone: 'success' })
    },
  })

  const adjMutation = useMutation({
    mutationFn: () =>
      recordSupplierAdjustment(
        supplierId,
        {
          direction: adjDirection,
          amount: Number(adjAmount.trim()),
          note: adjNote.trim(),
        },
        adjIdemKey,
      ),
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ['procurement', 'supplier-ledger', supplierId] })
      onLedgerChanged()
      setAdjAmount('')
      setAdjNote('')
      setAdjIdemKey(crypto.randomUUID())
      toast({ title: 'Ledger adjustment recorded', tone: 'success' })
    },
  })

  const openMutation = useMutation({
    mutationFn: () =>
      recordSupplierOpeningBalance(supplierId, {
        type: openType,
        amount: Number(openAmount.trim()),
        note: openNote.trim(),
      }),
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ['procurement', 'supplier-ledger', supplierId] })
      onLedgerChanged()
      setOpenAmount('')
      setOpenNote('')
      toast({ title: 'Opening balance recorded', tone: 'success' })
    },
  })

  if (ledgerQuery.isPending) {
    return <Skeleton className="h-48 w-full rounded-xl" />
  }

  if (ledgerQuery.error) {
    return (
      <ErrorState
        title="Could not load supplier ledger"
        error={ledgerQuery.error}
        onRetry={() => ledgerQuery.refetch()}
      />
    )
  }

  const ledger = ledgerQuery.data
  if (!ledger) return null

  function handleRecordPayment(event: FormEvent) {
    event.preventDefault()
    const schema = buildSupplierPaymentSchema(ledger!.payable)
    const parsed = schema.safeParse({
      method: payMethod,
      amount: payAmount,
      reference: payReference,
      note: payNote,
    })
    if (!parsed.success) {
      const next: Record<string, string> = {}
      for (const issue of parsed.error.issues) {
        const key = String(issue.path[0] ?? '')
        if (key && !next[key]) next[key] = issue.message
      }
      setPayErrors(next)
      return
    }
    setPayErrors({})
    payMutation.mutate()
  }

  function handleRecordAdjustment(event: FormEvent) {
    event.preventDefault()
    const parsed = supplierAdjustmentSchema.safeParse({
      direction: adjDirection,
      amount: adjAmount,
      note: adjNote,
    })
    if (!parsed.success) {
      const next: Record<string, string> = {}
      for (const issue of parsed.error.issues) {
        const key = String(issue.path[0] ?? '')
        if (key && !next[key]) next[key] = issue.message
      }
      setAdjErrors(next)
      return
    }
    setAdjErrors({})
    adjMutation.mutate()
  }

  function handleOpeningBalance(event: FormEvent) {
    event.preventDefault()
    const parsed = supplierOpeningBalanceSchema.safeParse({
      type: openType,
      amount: openAmount,
      note: openNote,
    })
    if (!parsed.success) {
      const next: Record<string, string> = {}
      for (const issue of parsed.error.issues) {
        const key = String(issue.path[0] ?? '')
        if (key && !next[key]) next[key] = issue.message
      }
      setOpenErrors(next)
      return
    }
    setOpenErrors({})
    openMutation.mutate()
  }

  const columns: DataTableColumn<SupplierLedgerEntryDto>[] = [
    {
      key: 'entryDate',
      header: 'Date',
      render: (e) => <span className="text-xs text-slate-700">{formatDate(e.entryDate)}</span>,
    },
    {
      key: 'entryNumber',
      header: 'Entry #',
      render: (e) => (
        <div>
          <span className="font-mono text-xs font-semibold text-slate-900">{e.entryNumber}</span>
          <span className="block text-[11px] text-slate-500">{e.entryType}</span>
        </div>
      ),
    },
    {
      key: 'details',
      header: 'Reference / Note',
      render: (e) => (
        <div className="text-xs text-slate-700">
          {e.method ? <Badge tone="neutral">{e.method}</Badge> : null}{' '}
          {e.reference ? <span className="font-mono">{e.reference}</span> : null}
          {e.receiptNumber ? <span className="font-mono">{e.receiptNumber}</span> : null}
          {e.note ? <p className="mt-0.5 text-slate-500">{e.note}</p> : null}
        </div>
      ),
    },
    {
      key: 'signedAmount',
      header: 'Amount',
      align: 'right',
      render: (e) => (
        <span
          className={`tabular-nums font-semibold ${
            e.signedAmount > 0 ? 'text-rose-700' : 'text-emerald-700'
          }`}
        >
          {e.signedAmount > 0 ? `+${formatMoney(e.amount)}` : `-${formatMoney(e.amount)}`}
        </span>
      ),
    },
    {
      key: 'runningBalance',
      header: 'Running balance',
      align: 'right',
      render: (e) => (
        <span className="tabular-nums font-medium text-slate-900">
          {e.runningBalance < 0
            ? `Adv ${formatMoney(Math.abs(e.runningBalance))}`
            : formatMoney(e.runningBalance)}
        </span>
      ),
    },
  ]

  return (
    <div className="space-y-6">
      <div className="grid gap-4 lg:grid-cols-2">
        <form
          onSubmit={handleRecordPayment}
          className="space-y-3 rounded-xl border border-slate-200 bg-white p-5 shadow-xs"
        >
          <h3 className="text-sm font-semibold text-slate-900">Record payment</h3>
          <div className="grid gap-3 sm:grid-cols-2">
            <FormField label="Method">
              <Select
                aria-label="Payment method"
                value={payMethod}
                onChange={(e) => {
                  setPayMethod(e.target.value as SupplierPaymentMethod)
                  setPayIdemKey(crypto.randomUUID())
                }}
              >
                <option value="CASH">Cash</option>
                <option value="BANK">Bank</option>
                <option value="BKASH">bKash</option>
                <option value="NAGAD">Nagad</option>
                <option value="OTHER">Other</option>
              </Select>
            </FormField>
            <FormField label="Amount" error={payErrors.amount} required>
              <Input
                type="number"
                step="0.01"
                min="0.01"
                value={payAmount}
                invalid={Boolean(payErrors.amount)}
                onChange={(e) => {
                  setPayAmount(e.target.value)
                  setPayIdemKey(crypto.randomUUID())
                }}
              />
            </FormField>
          </div>
          <FormField
            label={payMethod === 'CASH' ? 'Reference (optional)' : 'Reference (4–30 chars)'}
            error={payErrors.reference}
            required={payMethod !== 'CASH'}
          >
            <Input
              value={payReference}
              placeholder="e.g. BKASH-9012"
              invalid={Boolean(payErrors.reference)}
              onChange={(e) => {
                setPayReference(e.target.value)
                setPayIdemKey(crypto.randomUUID())
              }}
            />
          </FormField>
          <FormField
            label="Note"
            hint="Required if payment exceeds current payable (creates an advance)."
            error={payErrors.note}
          >
            <Input
              value={payNote}
              invalid={Boolean(payErrors.note)}
              onChange={(e) => {
                setPayNote(e.target.value)
                setPayIdemKey(crypto.randomUUID())
              }}
            />
          </FormField>
          {payMutation.isError ? (
            <ErrorState title="Could not record payment" error={payMutation.error} />
          ) : null}
          <Button type="submit" isLoading={payMutation.isPending}>
            Record payment
          </Button>
        </form>

        <form
          onSubmit={handleRecordAdjustment}
          className="space-y-3 rounded-xl border border-slate-200 bg-white p-5 shadow-xs"
        >
          <h3 className="text-sm font-semibold text-slate-900">Record adjustment</h3>
          <div className="grid gap-3 sm:grid-cols-2">
            <FormField label="Direction">
              <Select
                aria-label="Adjustment direction"
                value={adjDirection}
                onChange={(e) => {
                  setAdjDirection(e.target.value as 'DEBIT' | 'CREDIT')
                  setAdjIdemKey(crypto.randomUUID())
                }}
              >
                <option value="CREDIT">Credit (reduces payable)</option>
                <option value="DEBIT">Debit (increases payable)</option>
              </Select>
            </FormField>
            <FormField label="Amount" error={adjErrors.amount} required>
              <Input
                type="number"
                step="0.01"
                min="0.01"
                value={adjAmount}
                invalid={Boolean(adjErrors.amount)}
                onChange={(e) => {
                  setAdjAmount(e.target.value)
                  setAdjIdemKey(crypto.randomUUID())
                }}
              />
            </FormField>
          </div>
          <FormField label="Adjustment note" error={adjErrors.note} required>
            <Input
              value={adjNote}
              placeholder="e.g. Credit for damaged goods returned"
              invalid={Boolean(adjErrors.note)}
              onChange={(e) => {
                setAdjNote(e.target.value)
                setAdjIdemKey(crypto.randomUUID())
              }}
            />
          </FormField>
          {adjMutation.isError ? (
            <ErrorState title="Could not record adjustment" error={adjMutation.error} />
          ) : null}
          <Button type="submit" variant="outline" isLoading={adjMutation.isPending}>
            Record adjustment
          </Button>
        </form>
      </div>

      {isOwner && ledger.entries.length === 0 ? (
        <form
          onSubmit={handleOpeningBalance}
          className="space-y-3 rounded-xl border border-amber-200 bg-amber-50/50 p-5"
        >
          <h3 className="text-sm font-semibold text-slate-900">
            Record opening balance (owner only, empty ledger)
          </h3>
          <div className="grid gap-3 sm:grid-cols-3">
            <FormField label="Opening type">
              <Select
                aria-label="Opening balance type"
                value={openType}
                onChange={(e) =>
                  setOpenType(e.target.value as 'OPENING_PAYABLE' | 'OPENING_ADVANCE')
                }
              >
                <option value="OPENING_PAYABLE">Opening payable (we owe supplier)</option>
                <option value="OPENING_ADVANCE">Opening advance (supplier holds credit)</option>
              </Select>
            </FormField>
            <FormField label="Amount" error={openErrors.amount} required>
              <Input
                type="number"
                step="0.01"
                min="0.01"
                value={openAmount}
                invalid={Boolean(openErrors.amount)}
                onChange={(e) => setOpenAmount(e.target.value)}
              />
            </FormField>
            <FormField label="Note" error={openErrors.note} required>
              <Input
                value={openNote}
                invalid={Boolean(openErrors.note)}
                onChange={(e) => setOpenNote(e.target.value)}
              />
            </FormField>
          </div>
          {openMutation.isError ? (
            <ErrorState title="Could not record opening balance" error={openMutation.error} />
          ) : null}
          <Button type="submit" isLoading={openMutation.isPending}>
            Record opening balance
          </Button>
        </form>
      ) : null}

      <DataTable
        columns={columns}
        rows={ledger.entries}
        getRowKey={(e) => e.id}
        emptyTitle="No ledger entries yet"
        emptyDescription="Goods receipts, payments, adjustments, and opening balances will appear here."
      />
    </div>
  )
}
