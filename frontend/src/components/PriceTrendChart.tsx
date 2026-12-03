import type { PurchaseTrendPoint } from '../api/procurement'
import { formatDate, formatMoney } from '../lib/format'
import {
  mapTrendPoints,
  TREND_CHART_HEIGHT,
  TREND_CHART_WIDTH,
  TREND_PAD_X,
  TREND_PAD_Y,
} from '../lib/trendChart'

/**
 * Pure SVG purchase price trend line (no external charting dependencies).
 */
export function PriceTrendChart({
  points,
  title = 'Purchase price trend',
}: {
  points: PurchaseTrendPoint[]
  title?: string
}) {
  if (points.length === 0) {
    return (
      <p className="rounded-lg border border-slate-200 bg-slate-50 px-3 py-2 text-xs text-slate-500">
        No purchase trend data yet.
      </p>
    )
  }

  const mapped = mapTrendPoints(points)
  const minCost = Math.min(...points.map((p) => p.unitCost))
  const maxCost = Math.max(...points.map((p) => p.unitCost))
  const polylinePoints = mapped.map((p) => `${p.x},${p.y}`).join(' ')

  return (
    <div className="rounded-xl border border-slate-200 bg-white p-4">
      <div className="mb-2 flex flex-wrap items-center justify-between gap-2 text-xs">
        <span className="font-semibold text-slate-800">{title}</span>
        <span className="text-slate-500">
          Min {formatMoney(minCost)} · Max {formatMoney(maxCost)} · {points.length} purchases
        </span>
      </div>
      <svg
        viewBox={`0 0 ${TREND_CHART_WIDTH} ${TREND_CHART_HEIGHT}`}
        role="img"
        aria-label={title}
        className="h-36 w-full overflow-visible"
      >
        <line
          x1={TREND_PAD_X}
          y1={TREND_CHART_HEIGHT - TREND_PAD_Y}
          x2={TREND_CHART_WIDTH - TREND_PAD_X}
          y2={TREND_CHART_HEIGHT - TREND_PAD_Y}
          stroke="#e2e8f0"
          strokeWidth="1"
        />
        {mapped.length > 1 ? (
          <polyline
            fill="none"
            stroke="#0f766e"
            strokeWidth="2.5"
            strokeLinejoin="round"
            strokeLinecap="round"
            points={polylinePoints}
          />
        ) : null}
        {mapped.map((pt, idx) => (
          <circle
            key={`${pt.receiptNumber}-${idx}`}
            cx={pt.x}
            cy={pt.y}
            r="4"
            fill="#0f766e"
            stroke="#ffffff"
            strokeWidth="1.5"
          >
            <title>
              {`${formatDate(pt.date)} · ${formatMoney(pt.unitCost)} · ${pt.supplierName ?? 'Supplier'} (${pt.receiptNumber})`}
            </title>
          </circle>
        ))}
      </svg>
      <div className="mt-1 flex items-center justify-between text-[11px] text-slate-500">
        <span>{formatDate(points[0].date)}</span>
        <span>{formatDate(points[points.length - 1].date)}</span>
      </div>
    </div>
  )
}
