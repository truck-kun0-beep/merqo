import { encodeCode128B } from '../lib/code128'
import { formatDateTime, formatMoney } from '../lib/format'
import type { PackingLineView, ShipmentDetailView } from '../api/shipping'
import './packing-slip-print.css'

export type PackingSlipFormat = '80mm' | 'A4'

export interface PackingSlipProps {
  businessName: string
  detail: ShipmentDetailView
  format?: PackingSlipFormat
  className?: string
}

function tryEncodeCode128(text: string): ReturnType<typeof encodeCode128B> | null {
  try {
    return encodeCode128B(text)
  } catch {
    return null
  }
}

/**
 * Printable packing slip in 80 mm thermal or A4 paper format with a Code 128B
 * barcode of the order number. Never displays item cost or margin.
 */
export function PackingSlip({
  businessName,
  detail,
  format = '80mm',
  className = '',
}: PackingSlipProps) {
  const { shipment } = detail
  const widthClass =
    format === 'A4'
      ? 'merqo-packing-slip--a4 w-full max-w-[190mm] text-xs p-6'
      : 'merqo-packing-slip--80mm w-[80mm] text-xs p-3'

  const barcode = tryEncodeCode128(detail.orderNumber)
  const quietZone = 10
  const codNumeric = Number(shipment.codAmount)
  const locationParts = [shipment.cityName, shipment.zoneName, shipment.areaName].filter(Boolean)

  return (
    <article
      aria-label={`Packing slip ${detail.orderNumber}`}
      data-slip-format={format}
      className={[
        'merqo-packing-slip mx-auto rounded-md border border-slate-200 bg-white font-mono text-slate-900 shadow-xs',
        widthClass,
        className,
      ].join(' ')}
    >
      <header className="border-b border-dashed border-slate-300 pb-2 text-center">
        <h2 className="text-sm font-bold tracking-tight uppercase">
          {businessName?.trim() || 'Merqo'}
        </h2>
        <p className="text-[11px] font-semibold tracking-wide text-slate-600 uppercase">
          Packing Slip
        </p>
      </header>

      <dl className="mt-2 space-y-1 border-b border-dashed border-slate-300 pb-2 text-[11px]">
        <div className="flex justify-between gap-2">
          <dt className="text-slate-500">Order:</dt>
          <dd className="font-bold">{detail.orderNumber}</dd>
        </div>
        <div className="flex justify-between gap-2">
          <dt className="text-slate-500">Shipment:</dt>
          <dd className="font-semibold">{shipment.shipmentNumber}</dd>
        </div>
        <div className="flex justify-between gap-2">
          <dt className="text-slate-500">Courier:</dt>
          <dd className="font-semibold">{shipment.courier}</dd>
        </div>
        <div className="flex justify-between gap-2">
          <dt className="text-slate-500">Consignment:</dt>
          <dd className="font-semibold break-all">{shipment.consignmentId}</dd>
        </div>
        {shipment.trackingCode ? (
          <div className="flex justify-between gap-2">
            <dt className="text-slate-500">Tracking:</dt>
            <dd className="break-all">{shipment.trackingCode}</dd>
          </div>
        ) : null}
        {detail.fulfillmentLocationName || detail.fulfillmentLocationCode ? (
          <div className="flex justify-between gap-2">
            <dt className="text-slate-500">Ship from:</dt>
            <dd className="font-medium">
              {detail.fulfillmentLocationName ?? detail.fulfillmentLocationCode}
            </dd>
          </div>
        ) : null}
        <div className="flex justify-between gap-2">
          <dt className="text-slate-500">Booked:</dt>
          <dd>{formatDateTime(shipment.bookedAt)}</dd>
        </div>
      </dl>

      <div className="mt-2 space-y-0.5 border-b border-dashed border-slate-300 pb-2 text-[11px]">
        <p className="text-[10px] font-semibold tracking-wide text-slate-500 uppercase">
          Deliver to
        </p>
        <p className="font-bold">{detail.recipientName}</p>
        <p>{detail.recipientPhone}</p>
        <p className="whitespace-pre-wrap text-slate-700">{detail.recipientAddress}</p>
        {locationParts.length > 0 ? (
          <p className="text-slate-600">{locationParts.join(' · ')}</p>
        ) : null}
      </div>

      <div className="mt-2 border-b border-dashed border-slate-300 pb-2">
        <div className="mb-1 flex justify-between text-[10px] font-semibold tracking-wide text-slate-500 uppercase">
          <span>Item</span>
          <span>Qty</span>
        </div>
        <ul className="space-y-1">
          {detail.packingLines.map((line: PackingLineView) => (
            <li key={line.sku} className="flex items-start justify-between gap-2 text-[11px]">
              <div>
                <p className="font-medium">{line.productName}</p>
                <p className="text-[10px] text-slate-600">
                  {line.sku}
                  {line.color || line.size
                    ? ` · ${[line.color, line.size].filter(Boolean).join(' / ')}`
                    : ''}
                </p>
              </div>
              <span className="font-bold tabular-nums">×{line.quantity}</span>
            </li>
          ))}
        </ul>
      </div>

      <div className="mt-2 flex items-center justify-between border-b border-dashed border-slate-300 pb-2 text-xs font-bold">
        <span>COLLECT COD:</span>
        <span>{codNumeric > 0 ? formatMoney(shipment.codAmount) : 'PREPAID (৳ 0.00)'}</span>
      </div>

      {detail.note ? (
        <p className="mt-2 border-b border-dashed border-slate-300 pb-2 text-[11px] text-slate-700">
          Note: {detail.note}
        </p>
      ) : null}

      {barcode ? (
        <div className="mt-3 flex flex-col items-center">
          <svg
            role="img"
            aria-label={`Barcode for ${detail.orderNumber}`}
            viewBox={`0 0 ${barcode.totalModules + quietZone * 2} 44`}
            className="h-11 w-full max-w-[220px]"
            shapeRendering="crispEdges"
          >
            <rect
              x={0}
              y={0}
              width={barcode.totalModules + quietZone * 2}
              height={44}
              fill="#ffffff"
            />
            {barcode.bars.map((bar, index) => (
              <rect
                key={index}
                x={bar.x + quietZone}
                y={2}
                width={bar.width}
                height={40}
                fill="#000000"
              />
            ))}
          </svg>
          <span className="mt-0.5 text-[10px] tracking-widest text-slate-600">
            {detail.orderNumber}
          </span>
        </div>
      ) : null}
    </article>
  )
}
