import type { PurchaseTrendPoint } from '../api/procurement'

export interface MappedTrendPoint {
  x: number
  y: number
  unitCost: number
  date: string
  supplierName: string | null
  receiptNumber: string
}

export const TREND_CHART_WIDTH = 480
export const TREND_CHART_HEIGHT = 140
export const TREND_PAD_X = 24
export const TREND_PAD_Y = 18

/**
 * Maps chronological trend points into SVG viewport coordinates deterministically.
 */
export function mapTrendPoints(points: PurchaseTrendPoint[]): MappedTrendPoint[] {
  if (points.length === 0) return []
  const costs = points.map((p) => p.unitCost)
  const minCost = Math.min(...costs)
  const maxCost = Math.max(...costs)
  const span = maxCost - minCost
  const plotW = TREND_CHART_WIDTH - TREND_PAD_X * 2
  const plotH = TREND_CHART_HEIGHT - TREND_PAD_Y * 2

  return points.map((point, index) => {
    const x =
      points.length === 1
        ? TREND_CHART_WIDTH / 2
        : TREND_PAD_X + (index / (points.length - 1)) * plotW
    const y =
      span === 0
        ? TREND_CHART_HEIGHT / 2
        : TREND_PAD_Y + plotH - ((point.unitCost - minCost) / span) * plotH
    return {
      x: Number(x.toFixed(2)),
      y: Number(y.toFixed(2)),
      unitCost: point.unitCost,
      date: point.date,
      supplierName: point.supplierName,
      receiptNumber: point.receiptNumber,
    }
  })
}
