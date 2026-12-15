import { z } from 'zod'
import { dhakaTodayIso } from './financeTrend'

const TWO_DECIMAL_REGEX = /^\d+(\.\d{1,2})?$/

/** Returns current Dhaka calendar month as `YYYY-MM`. */
export function dhakaCurrentMonth(now: Date = new Date()): string {
  return dhakaTodayIso(now).slice(0, 7)
}

/** Shifts a `YYYY-MM` month string by deltaMonths. */
export function shiftMonth(month: string, deltaMonths: number): string {
  const [y, m] = month.split('-').map(Number)
  const dt = new Date(Date.UTC(y, m - 1 + deltaMonths, 1))
  const yyyy = dt.getUTCFullYear()
  const mm = String(dt.getUTCMonth() + 1).padStart(2, '0')
  return `${yyyy}-${mm}`
}

/** Whether target `YYYY-MM` is strictly earlier than `currentMonth`. */
export function isOlderMonth(month: string, currentMonth: string = dhakaCurrentMonth()): boolean {
  return month < currentMonth
}

/**
 * Mirrors backend CostEditPolicy: note required when previousAmount > 0 and change exceeds 50%.
 */
export function isLargeChangeRequiringNote(
  nextAmount: number,
  previousAmount: number | string | null | undefined,
): boolean {
  if (previousAmount === null || previousAmount === undefined || previousAmount === '') {
    return false
  }
  const prev = Number(previousAmount)
  if (Number.isNaN(prev) || prev <= 0) {
    return false
  }
  return Math.abs(nextAmount - prev) / prev > 0.5
}

export const costWriteFormSchema = z.object({
  amount: z
    .string()
    .trim()
    .min(1, 'Amount is required.')
    .refine((v) => TWO_DECIMAL_REGEX.test(v), {
      message: 'Enter a non-negative amount with up to 2 decimal places.',
    })
    .refine((v) => Number(v) <= 99_999_999.99, {
      message: 'Amount must be 99,999,999.99 or less.',
    }),
  note: z.string().trim(),
  writeMode: z.enum(['ENTRY', 'SCHEDULE']),
})

export function validateCostModalSubmission(params: {
  amount: string
  note: string
  writeMode: 'ENTRY' | 'SCHEDULE'
  month: string
  previousAmount: number | string | null | undefined
  currentMonth?: string
}): { ok: true; amount: number; note?: string } | { ok: false; fieldError: string; target: 'amount' | 'note' } {
  const parsed = costWriteFormSchema.safeParse({
    amount: params.amount,
    note: params.note,
    writeMode: params.writeMode,
  })
  if (!parsed.success) {
    const issue = parsed.error.issues[0]
    return { ok: false, fieldError: issue?.message ?? 'Invalid cost values.', target: 'amount' }
  }
  const numericAmount = Number(parsed.data.amount)
  const noteTrimmed = parsed.data.note
  const curMonth = params.currentMonth ?? dhakaCurrentMonth()

  if (isOlderMonth(params.month, curMonth) && noteTrimmed.length === 0) {
    return {
      ok: false,
      fieldError: `An explanatory note is required when editing an older month (${params.month}).`,
      target: 'note',
    }
  }
  if (isLargeChangeRequiringNote(numericAmount, params.previousAmount) && noteTrimmed.length === 0) {
    return {
      ok: false,
      fieldError: 'Changes above 50% require an explanatory note.',
      target: 'note',
    }
  }
  return {
    ok: true,
    amount: numericAmount,
    note: noteTrimmed.length > 0 ? noteTrimmed : undefined,
  }
}

export const costCategoryFormSchema = z.object({
  code: z
    .string()
    .trim()
    .min(2, 'Code must be 2–40 characters.')
    .max(40, 'Code must be 2–40 characters.')
    .regex(/^[A-Za-z0-9_]+$/, 'Use letters, numbers, and underscores only.'),
  label: z.string().trim().min(1, 'Category label is required.').max(120),
  kind: z.enum(['FIXED', 'VARIABLE']),
  sortOrder: z
    .string()
    .trim()
    .refine((v) => v === '' || (/^\d+$/.test(v) && Number(v) <= 10_000), {
      message: 'Sort order must be a whole number.',
    }),
})

export const capitalEntryFormSchema = z.object({
  entryType: z.enum(['INVESTMENT', 'WITHDRAWAL']),
  amount: z
    .string()
    .trim()
    .min(1, 'Amount is required.')
    .refine((v) => TWO_DECIMAL_REGEX.test(v) && Number(v) > 0, {
      message: 'Enter a positive amount with up to 2 decimal places.',
    })
    .refine((v) => Number(v) <= 99_999_999.99, {
      message: 'Amount must be 99,999,999.99 or less.',
    }),
  note: z.string().trim().min(1, 'An explanatory note is required for capital entries.').max(300),
})

export function validateAllocationForm(params: {
  effectiveMonth: string
  method: 'EQUAL' | 'BY_SALES' | 'CUSTOM_PERCENT'
  shareStrings: Record<string, string>
  targetIds: string[]
  note: string
}):
  | {
      ok: true
      effectiveMonth: string
      method: 'EQUAL' | 'BY_SALES' | 'CUSTOM_PERCENT'
      shares: Array<{ locationId: string; percent: number }>
      note?: string
    }
  | { ok: false; error: string } {
  if (!/^\d{4}-\d{2}$/.test(params.effectiveMonth)) {
    return { ok: false, error: 'Effective month must be formatted as YYYY-MM.' }
  }
  const shares: Array<{ locationId: string; percent: number }> = []
  if (params.method === 'CUSTOM_PERCENT') {
    let totalBasisPoints = 0
    for (const id of params.targetIds) {
      const raw = (params.shareStrings[id] ?? '').trim()
      if (!raw || !TWO_DECIMAL_REGEX.test(raw)) {
        return { ok: false, error: 'Every location must have a valid percentage (0.00 to 100.00).' }
      }
      const pct = Number(raw)
      if (pct < 0 || pct > 100) {
        return { ok: false, error: 'Percentages must be between 0 and 100.' }
      }
      totalBasisPoints += Math.round(pct * 100)
      shares.push({ locationId: id, percent: pct })
    }
    if (totalBasisPoints !== 10000) {
      return {
        ok: false,
        error: `Custom location percentages must sum to 100.00% (currently ${(totalBasisPoints / 100).toFixed(2)}%).`,
      }
    }
  }
  const trimmedNote = params.note.trim()
  return {
    ok: true,
    effectiveMonth: params.effectiveMonth,
    method: params.method,
    shares,
    note: trimmedNote.length > 0 ? trimmedNote : undefined,
  }
}
