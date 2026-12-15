import { useEffect, useId, useRef, useState, type KeyboardEvent } from 'react'
import { useQuery } from '@tanstack/react-query'
import type { VariantSummary } from '../api/models'
import { searchPosVariants } from '../api/pos'
import { Badge, Input, MoneyText } from './ui'

export interface PosProductSearchProps {
  locationId: string
  disabled?: boolean
  inputRef: React.RefObject<HTMLInputElement | null>
  onSelect: (variant: VariantSummary) => void
  onFocusScan: () => void
}

function availableQtyOf(variant: VariantSummary): number {
  if (typeof variant.availableQuantity === 'number') return variant.availableQuantity
  if (variant.stock && typeof variant.stock.available === 'number') return variant.stock.available
  return 0
}

/**
 * Debounced product search combobox for POS (name, SKU, or partial barcode).
 * Never steals focus from the barcode scanner; restores scanner focus on add.
 */
export function PosProductSearch({
  locationId,
  disabled = false,
  inputRef,
  onSelect,
  onFocusScan,
}: PosProductSearchProps) {
  const inputId = useId()
  const containerRef = useRef<HTMLDivElement | null>(null)
  const [query, setQuery] = useState('')
  const [debouncedQuery, setDebouncedQuery] = useState('')
  const [open, setOpen] = useState(false)
  const [activeIndex, setActiveIndex] = useState(0)

  useEffect(() => {
    const trimmed = query.trim()
    const timer = window.setTimeout(() => {
      setDebouncedQuery(trimmed)
    }, trimmed ? 150 : 0)
    return () => window.clearTimeout(timer)
  }, [query])

  const searchQuery = useQuery({
    queryKey: ['pos', 'variant-search', locationId, debouncedQuery],
    queryFn: () => searchPosVariants(debouncedQuery, locationId),
    enabled: Boolean(locationId) && debouncedQuery.length > 0 && open,
    staleTime: 10_000,
  })

  const results = (searchQuery.data?.items ?? []).slice(0, 20)
  const highlightedIndex =
    results.length === 0 ? -1 : Math.min(Math.max(activeIndex, 0), results.length - 1)

  useEffect(() => {
    function handleOutsideClick(event: MouseEvent) {
      if (containerRef.current && !containerRef.current.contains(event.target as Node)) {
        setOpen(false)
      }
    }
    document.addEventListener('mousedown', handleOutsideClick)
    return () => document.removeEventListener('mousedown', handleOutsideClick)
  }, [])

  function selectItem(variant: VariantSummary) {
    if (availableQtyOf(variant) <= 0) return
    onSelect(variant)
    setQuery('')
    setDebouncedQuery('')
    setOpen(false)
    setActiveIndex(-1)
    onFocusScan()
  }

  function handleKeyDown(event: KeyboardEvent<HTMLInputElement>) {
    if (event.key === 'Escape') {
      if (open || query) {
        event.preventDefault()
        event.stopPropagation()
        setOpen(false)
        setActiveIndex(-1)
      }
      return
    }
    if (!open || results.length === 0) return

    if (event.key === 'ArrowDown') {
      event.preventDefault()
      setActiveIndex((prev) => (prev + 1 < results.length ? prev + 1 : 0))
    } else if (event.key === 'ArrowUp') {
      event.preventDefault()
      setActiveIndex((prev) => (prev - 1 >= 0 ? prev - 1 : results.length - 1))
    } else if (event.key === 'Enter') {
      event.preventDefault()
      const idx = highlightedIndex >= 0 ? highlightedIndex : 0
      const target = results[idx]
      if (target && availableQtyOf(target) > 0) {
        selectItem(target)
      }
    }
  }

  const showDropdown = open && query.trim().length > 0

  return (
    <div ref={containerRef} className="relative space-y-1.5">
      <label htmlFor={inputId} className="block text-xs font-medium text-slate-700">
        Search products by name, SKU, or barcode
      </label>
      <Input
        ref={inputRef}
        id={inputId}
        type="search"
        value={query}
        disabled={disabled}
        placeholder="Type name, SKU, or barcode (F3 / Ctrl+K)..."
        autoComplete="off"
        aria-expanded={showDropdown}
        aria-autocomplete="list"
        onChange={(event) => {
          setQuery(event.target.value)
          setActiveIndex(0)
          setOpen(true)
        }}
        onFocus={() => {
          if (query.trim().length > 0) setOpen(true)
        }}
        onKeyDown={handleKeyDown}
      />

      {showDropdown ? (
        <div
          role="listbox"
          aria-label="Product search results"
          className="absolute right-0 left-0 z-30 mt-1 max-h-80 overflow-y-auto rounded-lg border border-slate-200 bg-white shadow-lg"
        >
          {searchQuery.isPending ? (
            <div className="px-3 py-2 text-xs text-slate-500">Searching...</div>
          ) : searchQuery.error ? (
            <div className="px-3 py-2 text-xs text-rose-700">Could not load search results.</div>
          ) : results.length === 0 ? (
            <div className="px-3 py-2 text-xs text-slate-500">No matching products found.</div>
          ) : (
            <div className="divide-y divide-slate-100">
              {results.map((item, idx) => {
                const available = availableQtyOf(item)
                const outOfStock = available <= 0
                const netPrice = item.netUnitPrice ?? item.sellingPrice
                const listPrice = item.listPrice ?? item.sellingPrice
                const hasPromo =
                  Boolean(item.promotion) || Number(item.promotionDiscount ?? '0') > 0
                const attrs = [item.size, item.color, item.otherAttribute]
                  .filter(Boolean)
                  .join(' · ')
                return (
                  <button
                    key={item.id}
                    type="button"
                    role="option"
                    aria-selected={idx === highlightedIndex}
                    disabled={outOfStock}
                    onMouseEnter={() => setActiveIndex(idx)}
                    onClick={() => selectItem(item)}
                    className={`flex w-full items-center justify-between gap-3 px-3 py-2 text-left text-xs transition-colors ${
                      outOfStock
                        ? 'cursor-not-allowed bg-slate-50 text-slate-400 opacity-65'
                        : idx === highlightedIndex
                          ? 'bg-merqo-50 text-slate-900'
                          : 'bg-white text-slate-900 hover:bg-slate-50'
                    }`}
                  >
                    <div className="min-w-0">
                      <p className="truncate font-semibold">{item.productName || item.sku}</p>
                      <p className="truncate text-[11px] text-slate-500">
                        {attrs ? `${attrs} · ` : ''}
                        <span className="font-mono">{item.sku}</span>
                      </p>
                    </div>
                    <div className="flex shrink-0 items-center gap-2 text-right">
                      <div>
                        <p className="font-semibold tabular-nums">
                          <MoneyText amount={netPrice} />
                        </p>
                        {hasPromo ? (
                          <p className="text-[11px] text-emerald-700">
                            <span className="line-through text-slate-400 mr-1">
                              <MoneyText amount={listPrice} />
                            </span>
                            {item.promotion?.name ?? 'Promo'}
                          </p>
                        ) : null}
                      </div>
                      <Badge tone={outOfStock ? 'danger' : 'neutral'}>
                        {outOfStock ? 'Out of stock (0)' : `${available} avail`}
                      </Badge>
                    </div>
                  </button>
                )
              })}
            </div>
          )}
        </div>
      ) : null}
    </div>
  )
}
