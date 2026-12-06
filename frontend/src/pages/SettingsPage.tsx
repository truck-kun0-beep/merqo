import { useEffect, useMemo, useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { fetchSettings, saveSettings } from '../api/business'
import { ApiError } from '../api/types'
import type { SettingEntry, SettingsGroups } from '../api/models'
import { SESSION_QUERY_KEY, useSession } from '../session/sessionContext'
import { Badge, Button, ErrorState, Input, PageHeader, Select, Skeleton } from '../components/ui'

interface SectionDef {
  id: string
  title: string
  description: string
  keys: string[]
  collapsedByDefault?: boolean
  warning?: string
}

const SECTIONS: SectionDef[] = [
  {
    id: 'inventory-alerts',
    title: 'Inventory and profit alerts',
    description: 'Low-stock defaults, ageing thresholds, supplier cost spikes, and adjustment alerts.',
    keys: [
      'inventory.default_reorder_point',
      'threshold.dead_stock_days',
      'threshold.margin_drop_points',
      'threshold.margin_min_units',
      'threshold.expense_growth_percent',
      'threshold.supplier_price_rise_percent',
      'threshold.unusual_adjustment_value',
    ],
  },
  {
    id: 'orders-returns',
    title: 'Orders and returns',
    description: 'Online stock availability rules, call follow-ups, refusal screening, and POS returns.',
    keys: [
      'online.stock_sources',
      'threshold.unconfirmed_order_hours',
      'orders.follow_up_default_minutes',
      'threshold.refusal_risk_count',
      'pos.return_window_days',
    ],
  },
  {
    id: 'payments-cod',
    title: 'Payments and COD',
    description: 'Prepayment verification controls and overdue COD settlement thresholds.',
    keys: [
      'payments.require_separate_verifier',
      'payments.verification_overdue_hours',
      'threshold.cod_gap_days',
    ],
  },
  {
    id: 'shipping',
    title: 'Shipping',
    description: 'Default parcel weight, courier polling frequency, and stale parcel alerts.',
    keys: ['courier.default_weight_kg', 'shipping.status_poll_minutes', 'shipping.stale_days'],
  },
  {
    id: 'procurement',
    title: 'Procurement',
    description: 'Purchase order approval gate and receiving price or quantity tolerances.',
    keys: [
      'procurement.require_po_approval',
      'procurement.price_variance_percent',
      'procurement.over_receipt_tolerance_percent',
    ],
  },
  {
    id: 'business-receipt',
    title: 'Business and receipt',
    description: 'Store profile, VAT defaults, and thermal receipt formatting.',
    keys: [
      'business.name',
      'business.legal_name',
      'business.phone',
      'business.email',
      'business.address',
      'tax.rate_percent',
      'tax.inclusive',
      'receipt.footer',
      'receipt.paper_width_mm',
    ],
  },
  {
    id: 'advanced',
    title: 'Advanced',
    description: 'Technical integration settings.',
    keys: ['integration.signature_window_seconds'],
    collapsedByDefault: true,
    warning:
      'Technical settings: only change these if you run custom HMAC webhook integrations.',
  },
]

const KEY_HELPERS: Record<string, { label?: string; help?: string; unit?: string }> = {
  'business.name': {
    help: 'Display name shown in the navigation header and printed on customer receipts.',
  },
  'business.legal_name': {
    help: 'Registered legal business name printed on tax invoices and official documents.',
  },
  'business.phone': {
    help: 'Primary store support phone number shown on receipts.',
  },
  'business.email': {
    help: 'Store contact email address shown on customer documents.',
  },
  'business.address': {
    help: 'Main store street address printed on receipts and invoices.',
  },
  'receipt.footer': {
    help: 'Closing message printed at the bottom of customer receipts.',
  },
  'receipt.paper_width_mm': {
    label: 'Receipt paper width',
    help: 'Thermal printer roll width used when printing counter receipts.',
  },
  'tax.inclusive': {
    help: 'Choose whether listed prices already include VAT or add VAT on top at checkout.',
  },
  'inventory.default_reorder_point': {
    help: 'Used when a product variant has no location policy of its own.',
    unit: 'pcs',
  },
  'threshold.dead_stock_days': {
    help: 'Days without sales or movement before stock is flagged as slow-moving.',
    unit: 'days',
  },
  'threshold.margin_drop_points': {
    help: 'Percentage-point margin drop that triggers a profitability warning.',
    unit: 'pts',
  },
  'threshold.margin_min_units': {
    help: 'Minimum net units sold in both current and previous windows before margin-drop alerts fire.',
    unit: 'units',
  },
  'threshold.expense_growth_percent': {
    help: 'Period-over-period expense increase threshold contributing to weak-branch alerts.',
    unit: '%',
  },
  'threshold.supplier_price_rise_percent': {
    help: 'Minimum supplier cost increase highlighted on purchase history.',
    unit: '%',
  },
  'threshold.unusual_adjustment_value': {
    help: 'Stock adjustment value above which managers review the reason.',
    unit: '৳',
  },
  'online.stock_sources': {
    help: 'Choose whether website availability counts only the main desk or all locations marked Sells online.',
  },
  'threshold.unconfirmed_order_hours': {
    help: 'Hours before an unconfirmed online order appears as overdue.',
    unit: 'hours',
  },
  'orders.follow_up_default_minutes': {
    help: 'Default delay when logging a follow-up call without a custom time.',
    unit: 'min',
  },
  'threshold.refusal_risk_count': {
    help: 'Prior refused/returned orders required to flag a phone number as high risk.',
    unit: 'orders',
  },
  'pos.return_window_days': {
    help: 'Number of days after a counter sale during which returns are accepted.',
    unit: 'days',
  },
  'payments.require_separate_verifier': {
    help: 'When enabled, a different staff member must verify an order payment than recorded it.',
  },
  'payments.verification_overdue_hours': {
    help: 'Hours a claimed payment waits before flagging as overdue for verification.',
    unit: 'hours',
  },
  'threshold.cod_gap_days': {
    help: 'Days after delivery before unsettled COD cash triggers an alert.',
    unit: 'days',
  },
  'courier.default_weight_kg': {
    help: 'Default parcel weight sent when booking courier shipments.',
    unit: 'kg',
  },
  'shipping.status_poll_minutes': {
    help: 'Background interval for checking courier status updates.',
    unit: 'min',
  },
  'shipping.stale_days': {
    help: 'Days without courier movement before an active shipment needs review.',
    unit: 'days',
  },
  'procurement.require_po_approval': {
    help: 'When enabled, draft purchase orders must be approved before sending or receiving.',
  },
  'procurement.price_variance_percent': {
    help: 'Percentage difference between PO cost and received price that requires a note.',
    unit: '%',
  },
  'procurement.over_receipt_tolerance_percent': {
    help: 'Maximum extra quantity percent accepted above the ordered quantity.',
    unit: '%',
  },
  'tax.rate_percent': {
    help: 'Default VAT/tax percentage applied where enabled.',
    unit: '%',
  },
  'integration.signature_window_seconds': {
    help: 'Allowed clock skew window for signed /integration/v1 requests.',
    unit: 'sec',
  },
}

/**
 * The business settings screen, organised into clear business sections.
 */
export default function SettingsPage() {
  const { user } = useSession()
  const queryClient = useQueryClient()
  const isOwner = user?.accountType === 'OWNER'

  const query = useQuery({ queryKey: ['settings'], queryFn: fetchSettings })

  if (query.isPending) {
    return (
      <div role="status" aria-label="Loading settings" className="space-y-4">
        <Skeleton className="h-16 w-full rounded-xl" />
        <Skeleton className="h-56 w-full rounded-xl" />
      </div>
    )
  }

  if (query.error) {
    return (
      <ErrorState
        title="The settings could not be loaded."
        error={query.error}
        onRetry={() => query.refetch()}
      />
    )
  }

  const groups = query.data?.groups

  return (
    <div className="space-y-6">
      <PageHeader
        title="Settings"
        description={
          isOwner
            ? 'Business-wide configuration values shared across all locations.'
            : 'Business-wide configuration values. Only the owner may change them.'
        }
      />

      <SettingsForm
        key={savedValuesKey(groups)}
        groups={groups}
        isOwner={isOwner}
        onSaved={() => {
          queryClient.invalidateQueries({ queryKey: ['settings'] })
          queryClient.invalidateQueries({ queryKey: SESSION_QUERY_KEY })
        }}
      />
    </div>
  )
}

function SettingsForm({
  groups,
  isOwner,
  onSaved,
}: {
  groups: SettingsGroups | undefined
  isOwner: boolean
  onSaved: () => void
}) {
  const entryMap = useMemo(() => flattenEntries(groups), [groups])
  const saved = useMemo(() => flattenValues(entryMap), [entryMap])
  const [draft, setDraft] = useState<Record<string, string>>(saved)
  const [advancedOpen, setAdvancedOpen] = useState(false)
  const [savingSectionId, setSavingSectionId] = useState<string | null>(null)

  const mutation = useMutation({
    mutationFn: saveSettings,
    onSuccess: () => {
      setSavingSectionId(null)
      onSaved()
    },
    onError: () => {
      setSavingSectionId(null)
    },
  })

  const changed: Record<string, string> = {}
  for (const [key, value] of Object.entries(draft)) {
    if (saved[key] !== value) {
      changed[key] = value
    }
  }
  const changeCount = Object.keys(changed).length

  useEffect(() => {
    if (changeCount === 0) {
      return
    }
    function handleBeforeUnload(event: BeforeUnloadEvent) {
      event.preventDefault()
      event.returnValue = ''
    }
    window.addEventListener('beforeunload', handleBeforeUnload)
    return () => window.removeEventListener('beforeunload', handleBeforeUnload)
  }, [changeCount])

  function handleChange(key: string, value: string) {
    setDraft((previous) => ({ ...previous, [key]: value }))
  }

  function handleReset() {
    setDraft(saved)
  }

  const assignedKeys = new Set<string>()
  const resolvedSections = SECTIONS.map((section) => {
    const entries: SettingEntry[] = []
    for (const key of section.keys) {
      if (assignedKeys.has(key)) {
        continue
      }
      const entry = entryMap.get(key)
      if (entry) {
        entries.push(entry)
        assignedKeys.add(key)
      }
    }
    return { section, entries }
  })

  // Route any unmapped future setting key into Advanced so no setting is ever hidden.
  const advancedBucket = resolvedSections.find((item) => item.section.id === 'advanced')
  if (advancedBucket) {
    for (const [key, entry] of entryMap.entries()) {
      if (!assignedKeys.has(key)) {
        advancedBucket.entries.push(entry)
      }
    }
  }

  return (
    <>
      {changeCount > 0 && isOwner ? (
        <div
          role="status"
          className="rounded-xl border border-amber-200 bg-amber-50 px-5 py-3 text-sm text-amber-950"
        >
          You have unsaved changes ({changeCount} value(s) modified). Save a section or use the
          save bar before leaving this page.
        </div>
      ) : null}

      {mutation.isError ? (
        <ErrorState
          title="The settings were not saved."
          message={readError(mutation.error)}
          correlationId={
            mutation.error instanceof ApiError ? mutation.error.correlationId : undefined
          }
        />
      ) : null}

      {mutation.isSuccess ? (
        <div
          role="status"
          className="rounded-xl border border-emerald-200 bg-emerald-50 px-5 py-3.5 text-sm font-medium text-emerald-900"
        >
          The settings were saved.
        </div>
      ) : null}

      {resolvedSections.map(({ section, entries }) => {
        if (entries.length === 0) {
          return null
        }

        const sectionChanged: Record<string, string> = {}
        for (const entry of entries) {
          const val = draft[entry.key] ?? entry.value
          if (saved[entry.key] !== val) {
            sectionChanged[entry.key] = val
          }
        }
        const sectionChangeCount = Object.keys(sectionChanged).length
        const isAdvanced = Boolean(section.collapsedByDefault)
        const isExpanded = !isAdvanced || advancedOpen

        return (
          <section
            key={section.id}
            aria-labelledby={`settings-${section.id}`}
            className="overflow-hidden rounded-xl border border-slate-200 bg-white shadow-xs"
          >
            <div className="flex flex-wrap items-center justify-between gap-2 border-b border-slate-100 px-4 py-3.5 sm:px-5 sm:py-4">
              <div>
                <div className="flex items-center gap-2">
                  <h2 id={`settings-${section.id}`} className="text-sm font-semibold text-slate-900">
                    {section.title}
                  </h2>
                  {sectionChangeCount > 0 ? (
                    <Badge tone="warning">{sectionChangeCount} unsaved</Badge>
                  ) : null}
                </div>
                <p className="mt-0.5 text-xs text-slate-500">{section.description}</p>
              </div>
              {isAdvanced ? (
                <Button
                  type="button"
                  size="sm"
                  variant="outline"
                  aria-expanded={advancedOpen}
                  onClick={() => setAdvancedOpen((prev) => !prev)}
                >
                  {advancedOpen ? 'Hide Advanced' : 'Show Advanced'}
                </Button>
              ) : null}
            </div>

            {isExpanded ? (
              <>
                {section.warning ? (
                  <div className="border-b border-amber-100 bg-amber-50 px-5 py-2.5 text-xs text-amber-900">
                    {section.warning}
                  </div>
                ) : null}

                <div className="divide-y divide-slate-100">
                  {entries.map((entry) => (
                    <SettingRow
                      key={entry.key}
                      entry={entry}
                      value={draft[entry.key] ?? entry.value}
                      isOwner={isOwner}
                      onChange={handleChange}
                    />
                  ))}
                </div>

                {isOwner ? (
                  <div className="flex flex-wrap items-center justify-between gap-2 border-t border-slate-100 bg-slate-50 px-4 py-3 sm:px-5">
                    <span className="text-xs text-slate-500">
                      {sectionChangeCount === 0
                        ? 'No changes in this section.'
                        : `${sectionChangeCount} change(s) ready to save.`}
                    </span>
                    <Button
                      type="button"
                      size="sm"
                      variant="outline"
                      onClick={() => {
                        setSavingSectionId(section.id)
                        mutation.mutate(sectionChanged)
                      }}
                      disabled={sectionChangeCount === 0 || mutation.isPending}
                      isLoading={mutation.isPending && savingSectionId === section.id}
                      loadingText="Saving..."
                    >
                      Save {section.title}
                    </Button>
                  </div>
                ) : null}
              </>
            ) : null}
          </section>
        )
      })}

      {isOwner ? (
        <div className="sticky bottom-3 flex flex-col gap-2 rounded-xl border border-slate-200 bg-white/95 p-3.5 shadow-sm backdrop-blur sm:flex-row sm:flex-wrap sm:items-center sm:gap-3 sm:p-4">
          <Button
            onClick={() => {
              setSavingSectionId('all')
              mutation.mutate(changed)
            }}
            disabled={changeCount === 0 || mutation.isPending}
            isLoading={mutation.isPending && savingSectionId === 'all'}
            loadingText="Saving..."
            className="w-full sm:w-auto"
          >
            Save the settings
          </Button>
          <Button
            variant="outline"
            onClick={handleReset}
            disabled={changeCount === 0 || mutation.isPending}
            className="w-full sm:w-auto"
          >
            Undo the changes
          </Button>
          <span className="text-center text-xs text-slate-500 sm:text-left">
            {changeCount === 0 ? 'No change to save.' : `${changeCount} value(s) changed.`}
          </span>
        </div>
      ) : null}
    </>
  )
}

function SettingRow({
  entry,
  value,
  isOwner,
  onChange,
}: {
  entry: SettingEntry
  value: string
  isOwner: boolean
  onChange: (key: string, value: string) => void
}) {
  const inputId = `setting-${entry.key.replaceAll('.', '-')}`
  const meta = KEY_HELPERS[entry.key]
  const displayLabel =
    meta?.label && entry.label === 'Paper Width Mm' ? meta.label : entry.label

  return (
    <div className="flex flex-col gap-2 px-4 py-3.5 sm:flex-row sm:items-center sm:justify-between sm:px-5 sm:py-4">
      <div className="min-w-0 sm:mr-6">
        <label htmlFor={inputId} className="block text-sm font-medium text-slate-800">
          {displayLabel}
        </label>
        {meta?.help ? <p className="mt-0.5 text-xs text-slate-600">{meta.help}</p> : null}
      </div>
      <div className="flex w-full items-center gap-2 sm:w-72">
        <div className="flex-1">
          <SettingInput
            id={inputId}
            entry={entry}
            value={value}
            isOwner={isOwner}
            onChange={(newValue) => onChange(entry.key, newValue)}
          />
        </div>
        {meta?.unit ? (
          <span className="shrink-0 rounded border border-slate-200 bg-slate-50 px-2 py-1 text-xs font-medium text-slate-600">
            {meta.unit}
          </span>
        ) : null}
      </div>
    </div>
  )
}

function SettingInput({
  id,
  entry,
  value,
  isOwner,
  onChange,
}: {
  id: string
  entry: SettingEntry
  value: string
  isOwner: boolean
  onChange: (value: string) => void
}) {
  const editable = isOwner && !entry.readOnly

  if (entry.type === 'BOOLEAN') {
    return (
      <Select
        id={id}
        value={value === 'true' ? 'true' : 'false'}
        disabled={!editable}
        onChange={(event) => onChange(event.target.value)}
      >
        <option value="false">No</option>
        <option value="true">Yes</option>
      </Select>
    )
  }

  if (entry.type === 'PAPER_WIDTH') {
    return (
      <Select
        id={id}
        value={value}
        disabled={!editable}
        onChange={(event) => onChange(event.target.value)}
      >
        <option value="58">58 mm</option>
        <option value="80">80 mm</option>
      </Select>
    )
  }

  if (entry.type === 'STOCK_SOURCE') {
    return (
      <Select
        id={id}
        value={value || 'DESK_ONLY'}
        disabled={!editable}
        onChange={(event) => onChange(event.target.value)}
      >
        <option value="DESK_ONLY">Online desk only</option>
        <option value="ALL_FLAGGED">All locations marked &quot;Sells online&quot;</option>
      </Select>
    )
  }

  return (
    <Input
      id={id}
      type={entry.type === 'TEXT' ? 'text' : 'number'}
      step={entry.type === 'AMOUNT' ? '0.01' : 'any'}
      value={value}
      disabled={!editable}
      onChange={(event) => onChange(event.target.value)}
    />
  )
}

function flattenEntries(groups: SettingsGroups | undefined): Map<string, SettingEntry> {
  const map = new Map<string, SettingEntry>()
  if (!groups) {
    return map
  }
  for (const entries of Object.values(groups) as SettingEntry[][]) {
    for (const entry of entries ?? []) {
      map.set(entry.key, entry)
    }
  }
  return map
}

function flattenValues(entries: Map<string, SettingEntry>): Record<string, string> {
  const values: Record<string, string> = {}
  for (const [key, entry] of entries.entries()) {
    values[key] = entry.value
  }
  return values
}

function savedValuesKey(groups: SettingsGroups | undefined): string {
  return Object.entries(flattenValues(flattenEntries(groups)))
    .map(([key, value]) => `${key}=${value}`)
    .join('|')
}

function readError(caught: unknown): string {
  if (caught instanceof ApiError) {
    return caught.message
  }
  return 'Something went wrong. Try again.'
}
