import type { PeriodPreset, ReportFilterParams, TrendPointView } from '../api/finance'

export type PeriodOption = PeriodPreset | 'YESTERDAY' | 'CUSTOM'

export interface MappedFinanceTrendPoint {
  x: number
  salesY: number
  profitY: number | null
  date: string
  netSales: number
  operatingProfit: number | null
}

export const FINANCE_CHART_WIDTH = 640
export const FINANCE_CHART_HEIGHT = 200
export const FINANCE_CHART_PAD_X = 28
export const FINANCE_CHART_PAD_Y = 20

/** Returns today's Asia/Dhaka date string (`YYYY-MM-DD`). */
export function dhakaTodayIso(now: Date = new Date()): string {
  return new Intl.DateTimeFormat('en-CA', {
    timeZone: 'Asia/Dhaka',
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
  }).format(now)
}

/** Shifts a `YYYY-MM-DD` calendar date string by `deltaDays`. */
export function shiftIsoDate(isoDate: string, deltaDays: number): string {
  const [y, m, d] = isoDate.split('-').map(Number)
  const dt = new Date(Date.UTC(y, m - 1, d + deltaDays))
  return dt.toISOString().slice(0, 10)
}

/** Builds clean query parameters from the UI period selector and optional location filter. */
export function buildReportFilter(
  option: PeriodOption,
  customFrom: string,
  customTo: string,
  locationId?: string,
  now: Date = new Date(),
): ReportFilterParams {
  const base: ReportFilterParams = {}
  if (locationId) {
    base.locationId = locationId
  }
  if (option === 'YESTERDAY') {
    const yesterday = shiftIsoDate(dhakaTodayIso(now), -1)
    base.from = yesterday
    base.to = yesterday
    return base
  }
  if (option === 'CUSTOM') {
    if (customFrom && customTo) {
      base.from = customFrom
      base.to = customTo
    }
    return base
  }
  base.preset = option
  return base
}

/**
 * Maps financial trend series points deterministically into shared-scale SVG coordinates.
 */
export function mapFinanceTrendPoints(points: TrendPointView[]): {
  mapped: MappedFinanceTrendPoint[]
  minValue: number
  maxValue: number
  hasProfitSeries: boolean
} {
  if (points.length === 0) {
    return { mapped: [], minValue: 0, maxValue: 0, hasProfitSeries: false }
  }

  const parsed = points.map((p) => {
    const netSales = Number(p.netSales ?? 0)
    const operatingProfit =
      p.operatingProfit === undefined || p.operatingProfit === null
        ? null
        : Number(p.operatingProfit)
    return { date: p.date, netSales, operatingProfit }
  })

  const hasProfitSeries = parsed.some((p) => p.operatingProfit !== null)
  const allValues: number[] = []
  for (const pt of parsed) {
    allValues.push(pt.netSales)
    if (pt.operatingProfit !== null) {
      allValues.push(pt.operatingProfit)
    }
  }
  const minValue = Math.min(...allValues, 0)
  const maxValue = Math.max(...allValues)
  const span = maxValue - minValue
  const plotW = FINANCE_CHART_WIDTH - FINANCE_CHART_PAD_X * 2
  const plotH = FINANCE_CHART_HEIGHT - FINANCE_CHART_PAD_Y * 2

  const toY = (val: number) =>
    span === 0
      ? FINANCE_CHART_HEIGHT / 2
      : FINANCE_CHART_PAD_Y + plotH - ((val - minValue) / span) * plotH

  const mapped: MappedFinanceTrendPoint[] = parsed.map((pt, index) => {
    const x =
      parsed.length === 1
        ? FINANCE_CHART_WIDTH / 2
        : FINANCE_CHART_PAD_X + (index / (parsed.length - 1)) * plotW
    return {
      x: Number(x.toFixed(2)),
      salesY: Number(toY(pt.netSales).toFixed(2)),
      profitY: pt.operatingProfit === null ? null : Number(toY(pt.operatingProfit).toFixed(2)),
      date: pt.date,
      netSales: pt.netSales,
      operatingProfit: pt.operatingProfit,
    }
  })

  return { mapped, minValue, maxValue, hasProfitSeries }
}
