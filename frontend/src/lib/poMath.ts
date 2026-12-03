import { formatMinorUnits, parseMinorUnits } from './money'

/**
 * Computes line total in integer minor units (`unitCost * quantity`), rounding half-up
 * on the unit cost before multiplying by whole-number quantity.
 */
export function computePoLineTotalMinor(unitCost: string | number | null | undefined, quantity: number): number {
  if (!quantity || quantity <= 0) return 0
  const unitMinor = parseMinorUnits(unitCost)
  return unitMinor * Math.round(quantity)
}

/**
 * Sums line totals in integer minor units and formats as a 2-decimal string.
 */
export function computePoOrderTotalMinor(
  lines: ReadonlyArray<{ unitCost?: string | number | null; quantity: number }>,
): number {
  let sum = 0
  for (const line of lines) {
    sum += computePoLineTotalMinor(line.unitCost, line.quantity)
  }
  return sum
}

export function formatMinorAsDecimal(minor: number): string {
  return formatMinorUnits(minor)
}

/**
 * Mirrors `ReceivingRules`: `outstanding + floor(ordered * tolerancePercent / 100)`.
 */
export function maxReceivableForLine(
  ordered: number,
  alreadyReceived: number,
  tolerancePercent: number,
): number {
  const outstanding = Math.max(0, ordered - alreadyReceived)
  const toleranceAllowance = Math.floor((ordered * Math.max(0, tolerancePercent)) / 100)
  return outstanding + toleranceAllowance
}

/**
 * Returns true when `overrideCost` differs from `poUnitCost` by more than `variancePercent`.
 */
export function exceedsPriceVarianceThreshold(
  poUnitCost: number | undefined,
  overrideCostRaw: string,
  variancePercent: number,
): boolean {
  if (poUnitCost === undefined || poUnitCost === null) return false
  const trimmed = overrideCostRaw.trim()
  if (!trimmed) return false
  const overrideMinor = parseMinorUnits(trimmed)
  const poMinor = parseMinorUnits(poUnitCost)
  if (overrideMinor === poMinor) return false
  if (poMinor === 0) return overrideMinor > 0
  const diffBps = Math.abs(overrideMinor - poMinor) * 10_000
  const thresholdBps = Math.round(variancePercent * 100) * poMinor
  return diffBps > thresholdBps
}
