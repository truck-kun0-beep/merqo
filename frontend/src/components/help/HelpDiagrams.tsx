import type { HelpAreaId, HelpDiagramId } from '../../help/types'

export function AreaIcon({ area, className = 'h-5 w-5' }: { area: HelpAreaId; className?: string }) {
  const baseProps = {
    viewBox: '0 0 24 24',
    fill: 'none',
    stroke: 'currentColor',
    strokeWidth: 1.8,
    strokeLinecap: 'round' as const,
    strokeLinejoin: 'round' as const,
    className,
    'aria-hidden': true as const,
  }

  switch (area) {
    case 'start-here':
      return (
        <svg {...baseProps}>
          <circle cx="12" cy="12" r="9" />
          <polygon points="10,14 12,8 16,10 14,16" />
        </svg>
      )
    case 'catalog-stock':
      return (
        <svg {...baseProps}>
          <path d="M21 8l-9-5-9 5 9 5 9-5z" />
          <path d="M3 13l9 5 9-5" />
          <path d="M3 18l9 5 9-5" />
        </svg>
      )
    case 'selling':
      return (
        <svg {...baseProps}>
          <rect x="3" y="4" width="18" height="12" rx="2" />
          <path d="M7 20h10" />
          <path d="M9 16v4" />
          <path d="M15 16v4" />
        </svg>
      )
    case 'online-orders':
      return (
        <svg {...baseProps}>
          <rect x="2" y="6" width="13" height="11" rx="1.5" />
          <path d="M15 10h4l3 3v4h-7v-7z" />
          <circle cx="7" cy="18.5" r="1.5" />
          <circle cx="18" cy="18.5" r="1.5" />
        </svg>
      )
    case 'suppliers-money':
      return (
        <svg {...baseProps}>
          <path d="M3 3v18h18" />
          <path d="M7 14l4-4 3 3 5-6" />
        </svg>
      )
    case 'people-settings':
      return (
        <svg {...baseProps}>
          <circle cx="12" cy="8" r="3.5" />
          <path d="M5 20a7 7 0 0 1 14 0" />
        </svg>
      )
  }
}

export function HelpDiagram({ diagramId }: { diagramId: HelpDiagramId }) {
  switch (diagramId) {
    case 'stock-movement':
      return <StockMovementDiagram />
    case 'online-order-life':
      return <OnlineOrderLifeDiagram />
    case 'sales-profit-cash':
      return <SalesProfitCashDiagram />
    case 'who-sees-what':
      return <WhoSeesWhatDiagram />
    case 'payment-flow':
      return <PaymentFlowDiagram />
  }
}

function StockMovementDiagram() {
  return (
    <figure className="rounded-xl border border-slate-200 bg-white p-4 shadow-xs">
      <svg
        viewBox="0 0 720 220"
        role="img"
        aria-labelledby="diag-stock-title diag-stock-desc"
        className="h-auto w-full"
      >
        <title id="diag-stock-title">How stock moves through Merqo</title>
        <desc id="diag-stock-desc">
          Goods arrive from a supplier via purchase receipt into the warehouse or branch, move between
          locations by stock transfer, go to customers via POS or courier shipment, and return to
          shelf or inspection.
        </desc>
        <defs>
          <marker id="arrow-merqo" viewBox="0 0 10 10" refX="8" refY="5" markerWidth="6" markerHeight="6" orient="auto-start-reverse">
            <path d="M 0 1 L 10 5 L 0 9 z" fill="#1d5248" />
          </marker>
        </defs>

        <rect x="20" y="36" width="120" height="58" rx="10" fill="#f8fafc" stroke="#cbd5e1" strokeWidth="1.5" />
        <text x="80" y="61" textAnchor="middle" fontSize="13" fontWeight="600" fill="#0f172a">Supplier</text>
        <text x="80" y="79" textAnchor="middle" fontSize="11" fill="#475569">Purchase order</text>

        <rect x="195" y="36" width="135" height="58" rx="10" fill="#eff7f5" stroke="#337f70" strokeWidth="1.5" />
        <text x="262" y="61" textAnchor="middle" fontSize="13" fontWeight="600" fill="#153731">Main Warehouse</text>
        <text x="262" y="79" textAnchor="middle" fontSize="11" fill="#1d5248">Stock received</text>

        <rect x="385" y="36" width="135" height="58" rx="10" fill="#eff7f5" stroke="#337f70" strokeWidth="1.5" />
        <text x="452" y="61" textAnchor="middle" fontSize="13" fontWeight="600" fill="#153731">Branch Store</text>
        <text x="452" y="79" textAnchor="middle" fontSize="11" fill="#1d5248">Shelf &amp; till</text>

        <rect x="575" y="36" width="125" height="58" rx="10" fill="#ecfdf5" stroke="#065f46" strokeWidth="1.5" />
        <text x="637" y="61" textAnchor="middle" fontSize="13" fontWeight="600" fill="#065f46">Customer</text>
        <text x="637" y="79" textAnchor="middle" fontSize="11" fill="#065f46">POS or Courier</text>

        <line x1="140" y1="65" x2="190" y2="65" stroke="#1d5248" strokeWidth="2" markerEnd="url(#arrow-merqo)" />
        <text x="165" y="55" textAnchor="middle" fontSize="10" fill="#475569">Receive</text>

        <line x1="330" y1="65" x2="380" y2="65" stroke="#1d5248" strokeWidth="2" markerEnd="url(#arrow-merqo)" />
        <text x="355" y="55" textAnchor="middle" fontSize="10" fill="#475569">Transfer</text>

        <line x1="520" y1="65" x2="570" y2="65" stroke="#1d5248" strokeWidth="2" markerEnd="url(#arrow-merqo)" />
        <text x="545" y="55" textAnchor="middle" fontSize="10" fill="#475569">POS sale</text>

        <path d="M 262 94 L 262 126 L 637 126 L 637 99" fill="none" stroke="#1d5248" strokeWidth="1.5" strokeDasharray="4 3" markerEnd="url(#arrow-merqo)" />
        <text x="450" y="120" textAnchor="middle" fontSize="10.5" fill="#1d5248">Online order reserve &amp; ship (warehouse or online-enabled branch)</text>

        <rect x="385" y="152" width="145" height="46" rx="8" fill="#fffbeb" stroke="#fde68a" strokeWidth="1.5" />
        <text x="457" y="173" textAnchor="middle" fontSize="12" fontWeight="600" fill="#92400e">Inspection Queue</text>
        <text x="457" y="189" textAnchor="middle" fontSize="10.5" fill="#92400e">Restock or Write off</text>

        <path d="M 620 94 L 620 175 L 535 175" fill="none" stroke="#92400e" strokeWidth="1.5" markerEnd="url(#arrow-merqo)" />
        <text x="580" y="166" textAnchor="middle" fontSize="10" fill="#92400e">Returns</text>
      </svg>
    </figure>
  )
}

function OnlineOrderLifeDiagram() {
  return (
    <figure className="rounded-xl border border-slate-200 bg-white p-4 shadow-xs">
      <svg
        viewBox="0 0 720 220"
        role="img"
        aria-labelledby="diag-order-title diag-order-desc"
        className="h-auto w-full"
      >
        <title id="diag-order-title">Life of an online order</title>
        <desc id="diag-order-desc">
          Orders enter as pending confirmation, are called and confirmed (reserving stock), marked ready
          to ship, booked and shipped with Pathao or Steadfast, and end as delivered or refused and
          returned to inspection.
        </desc>
        <defs>
          <marker id="arrow-ord" viewBox="0 0 10 10" refX="8" refY="5" markerWidth="6" markerHeight="6" orient="auto-start-reverse">
            <path d="M 0 1 L 10 5 L 0 9 z" fill="#1d5248" />
          </marker>
        </defs>

        {[
          { x: 15, label: 'Website / Manual', sub: 'PENDING_CONFIRMATION', bg: '#eff6ff', stroke: '#bfdbfe', fg: '#1e40af' },
          { x: 155, label: 'Call & Confirm', sub: 'Reserves stock', bg: '#eff7f5', stroke: '#337f70', fg: '#153731' },
          { x: 295, label: 'Ready to Ship', sub: 'Payment verified', bg: '#eff7f5', stroke: '#337f70', fg: '#153731' },
          { x: 435, label: 'Shipped', sub: 'Pathao / Steadfast', bg: '#eff7f5', stroke: '#337f70', fg: '#153731' },
          { x: 575, label: 'Delivered', sub: 'Sales recognized', bg: '#ecfdf5', stroke: '#a7f3d0', fg: '#065f46' },
        ].map((step, i) => (
          <g key={step.label}>
            <rect x={step.x} y="30" width="126" height="58" rx="9" fill={step.bg} stroke={step.stroke} strokeWidth="1.5" />
            <text x={step.x + 63} y="55" textAnchor="middle" fontSize="12" fontWeight="600" fill={step.fg}>{step.label}</text>
            <text x={step.x + 63} y="73" textAnchor="middle" fontSize="10" fill={step.fg}>{step.sub}</text>
            {i < 4 ? (
              <line x1={step.x + 126} y1="59" x2={step.x + 137} y2="59" stroke="#1d5248" strokeWidth="2" markerEnd="url(#arrow-ord)" />
            ) : null}
          </g>
        ))}

        <rect x="155" y="135" width="135" height="48" rx="8" fill="#fef2f2" stroke="#fecaca" strokeWidth="1.5" />
        <text x="222" y="156" textAnchor="middle" fontSize="11.5" fontWeight="600" fill="#991b1b">Declined / Cancelled</text>
        <text x="222" y="172" textAnchor="middle" fontSize="10" fill="#991b1b">Releases reserved stock</text>
        <line x1="218" y1="88" x2="218" y2="130" stroke="#991b1b" strokeWidth="1.5" markerEnd="url(#arrow-ord)" />

        <rect x="435" y="135" width="265" height="48" rx="8" fill="#fffbeb" stroke="#fde68a" strokeWidth="1.5" />
        <text x="567" y="156" textAnchor="middle" fontSize="11.5" fontWeight="600" fill="#92400e">Refused / Returned to Origin</text>
        <text x="567" y="172" textAnchor="middle" fontSize="10" fill="#92400e">Receive parcel into Inspection; 0 net sales</text>
        <line x1="498" y1="88" x2="498" y2="130" stroke="#92400e" strokeWidth="1.5" markerEnd="url(#arrow-ord)" />
      </svg>
    </figure>
  )
}

function SalesProfitCashDiagram() {
  return (
    <figure className="rounded-xl border border-slate-200 bg-white p-4 shadow-xs">
      <svg
        viewBox="0 0 720 230"
        role="img"
        aria-labelledby="diag-money-title diag-money-desc"
        className="h-auto w-full"
      >
        <title id="diag-money-title">Sales, profit, and cash are different numbers</title>
        <desc id="diag-money-desc">
          Net sales excludes tax and delivery. Gross profit subtracts COGS. Operating profit subtracts
          branch and shared monthly costs, shrinkage, and courier fees. Cash received separately tracks
          cash and verified payments minus refunds, without subtracting operating expense bills.
        </desc>

        <rect x="20" y="20" width="160" height="72" rx="10" fill="#eff6ff" stroke="#bfdbfe" strokeWidth="1.5" />
        <text x="100" y="47" textAnchor="middle" fontSize="13" fontWeight="700" fill="#1e40af">1. Sales (Net)</text>
        <text x="100" y="65" textAnchor="middle" fontSize="10.5" fill="#1e40af">Goods sold ex-tax</text>
        <text x="100" y="80" textAnchor="middle" fontSize="10.5" fill="#1e40af">POS + Delivered orders</text>

        <rect x="200" y="20" width="160" height="72" rx="10" fill="#eff7f5" stroke="#80bdb0" strokeWidth="1.5" />
        <text x="280" y="47" textAnchor="middle" fontSize="13" fontWeight="700" fill="#153731">2. Gross Profit</text>
        <text x="280" y="65" textAnchor="middle" fontSize="10.5" fill="#1d5248">Sales minus item cost</text>
        <text x="280" y="80" textAnchor="middle" fontSize="10.5" fill="#1d5248">(COGS excluded from VAT)</text>

        <rect x="380" y="20" width="160" height="72" rx="10" fill="#ecfdf5" stroke="#065f46" strokeWidth="1.5" />
        <text x="460" y="47" textAnchor="middle" fontSize="13" fontWeight="700" fill="#065f46">3. Operating Profit</text>
        <text x="460" y="65" textAnchor="middle" fontSize="10.5" fill="#065f46">Gross + delivery fees -</text>
        <text x="460" y="80" textAnchor="middle" fontSize="10.5" fill="#065f46">rent, salaries, courier fees</text>

        <rect x="560" y="20" width="140" height="72" rx="10" fill="#fffbeb" stroke="#fde68a" strokeWidth="1.5" />
        <text x="630" y="47" textAnchor="middle" fontSize="13" fontWeight="700" fill="#92400e">4. Cash Received</text>
        <text x="630" y="65" textAnchor="middle" fontSize="10.5" fill="#92400e">Money collected -</text>
        <text x="630" y="80" textAnchor="middle" fontSize="10.5" fill="#92400e">customer refunds</text>

        <rect x="20" y="122" width="520" height="82" rx="10" fill="#f8fafc" stroke="#cbd5e1" strokeWidth="1.2" />
        <text x="36" y="146" fontSize="12" fontWeight="600" fill="#0f172a">Example day at Dhanmondi:</text>
        <text x="36" y="166" fontSize="11" fill="#475569">• Sells a tee for ৳ 750 (cost ৳ 450) → Sales = ৳ 750, Gross profit = ৳ 300.</text>
        <text x="36" y="184" fontSize="11" fill="#475569">• Prorated daily rent &amp; pay = ৳ 200 → Operating profit = ৳ 100.</text>

        <rect x="560" y="122" width="140" height="82" rx="10" fill="#fffbeb" stroke="#fde68a" strokeWidth="1.2" />
        <text x="630" y="148" textAnchor="middle" fontSize="11" fontWeight="600" fill="#92400e">Separate track!</text>
        <text x="630" y="167" textAnchor="middle" fontSize="10" fill="#92400e">Customer advances count</text>
        <text x="630" y="182" textAnchor="middle" fontSize="10" fill="#92400e">here on verify, before</text>
        <text x="630" y="197" textAnchor="middle" fontSize="10" fill="#92400e">delivery adds Sales.</text>
      </svg>
    </figure>
  )
}

function WhoSeesWhatDiagram() {
  return (
    <figure className="rounded-xl border border-slate-200 bg-white p-4 shadow-xs">
      <svg
        viewBox="0 0 720 210"
        role="img"
        aria-labelledby="diag-scope-title diag-scope-desc"
        className="h-auto w-full"
      >
        <title id="diag-scope-title">Who can see what in Merqo</title>
        <desc id="diag-scope-desc">
          The owner sees every location and all cost and profit figures. Branch managers see only
          assigned branches and receive 404 on unassigned locations. Staff see only allowed screens
          and never receive cost fields unless given cost view permission.
        </desc>

        <rect x="20" y="24" width="210" height="160" rx="10" fill="#eff7f5" stroke="#1d5248" strokeWidth="1.8" />
        <text x="125" y="50" textAnchor="middle" fontSize="14" fontWeight="700" fill="#153731">Owner (1 account)</text>
        <text x="36" y="76" fontSize="11" fill="#0f172a">• Company-wide totals</text>
        <text x="36" y="96" fontSize="11" fill="#0f172a">• All branches &amp; warehouse</text>
        <text x="36" y="116" fontSize="11" fill="#0f172a">• Settings, templates, capital</text>
        <text x="36" y="136" fontSize="11" fill="#0f172a">• Salaries &amp; central overhead</text>
        <text x="36" y="160" fontSize="10.5" fontWeight="600" fill="#1d5248">Cannot be blocked by DENY</text>

        <rect x="255" y="24" width="210" height="160" rx="10" fill="#f8fafc" stroke="#64748b" strokeWidth="1.5" />
        <text x="360" y="50" textAnchor="middle" fontSize="14" fontWeight="700" fill="#0f172a">Branch Manager</text>
        <text x="271" y="76" fontSize="11" fill="#0f172a">• Assigned branches only</text>
        <text x="271" y="96" fontSize="11" fill="#0f172a">• Branch P&amp;L + allocated share</text>
        <text x="271" y="116" fontSize="11" fill="#0f172a">• Approve POS discounts &amp; staff</text>
        <text x="271" y="136" fontSize="11" fill="#991b1b">• 404 on other branches/WH</text>
        <text x="271" y="160" fontSize="10.5" fontWeight="600" fill="#475569">One active manager per branch</text>

        <rect x="490" y="24" width="210" height="160" rx="10" fill="#f8fafc" stroke="#cbd5e1" strokeWidth="1.5" />
        <text x="595" y="50" textAnchor="middle" fontSize="14" fontWeight="700" fill="#0f172a">Role Staff</text>
        <text x="506" y="76" fontSize="11" fill="#0f172a">• Cashier / Online / Warehouse</text>
        <text x="506" y="96" fontSize="11" fill="#0f172a">• Assigned locations only</text>
        <text x="506" y="116" fontSize="11" fill="#0f172a">• Template + ALLOW - DENY</text>
        <text x="506" y="136" fontSize="11" fill="#991b1b">• Cost/profit fields absent</text>
        <text x="506" y="160" fontSize="10.5" fontWeight="600" fill="#475569">DENY always wins over ALLOW</text>
      </svg>
    </figure>
  )
}

function PaymentFlowDiagram() {
  return (
    <figure className="rounded-xl border border-slate-200 bg-white p-4 shadow-xs">
      <svg
        viewBox="0 0 720 220"
        role="img"
        aria-labelledby="diag-pay-title diag-pay-desc"
        className="h-auto w-full"
      >
        <title id="diag-pay-title">Where an online order payment and COD payout go</title>
        <desc id="diag-pay-desc">
          Advance payments move from recorded to verified before courier shipment and can be refunded
          via request, approval, and payout. Cash on delivery is collected by the courier and settled
          minus courier fees.
        </desc>
        <defs>
          <marker id="arrow-pay" viewBox="0 0 10 10" refX="8" refY="5" markerWidth="6" markerHeight="6" orient="auto-start-reverse">
            <path d="M 0 1 L 10 5 L 0 9 z" fill="#1d5248" />
          </marker>
        </defs>

        <text x="20" y="26" fontSize="12" fontWeight="700" fill="#153731">Prepayments &amp; Advances</text>
        <rect x="20" y="38" width="145" height="52" rx="8" fill="#eff6ff" stroke="#bfdbfe" strokeWidth="1.5" />
        <text x="92" y="61" textAnchor="middle" fontSize="12" fontWeight="600" fill="#1e40af">Recorded</text>
        <text x="92" y="77" textAnchor="middle" fontSize="10" fill="#1e40af">TrxID + proof</text>

        <rect x="205" y="38" width="155" height="52" rx="8" fill="#ecfdf5" stroke="#a7f3d0" strokeWidth="1.5" />
        <text x="282" y="61" textAnchor="middle" fontSize="12" fontWeight="600" fill="#065f46">Verified</text>
        <text x="282" y="77" textAnchor="middle" fontSize="10" fill="#065f46">2nd person checks</text>

        <rect x="405" y="38" width="145" height="52" rx="8" fill="#fffbeb" stroke="#fde68a" strokeWidth="1.5" />
        <text x="477" y="61" textAnchor="middle" fontSize="12" fontWeight="600" fill="#92400e">Refund Approved</text>
        <text x="477" y="77" textAnchor="middle" fontSize="10" fill="#92400e">Needs second approver</text>

        <rect x="590" y="38" width="110" height="52" rx="8" fill="#f8fafc" stroke="#cbd5e1" strokeWidth="1.5" />
        <text x="645" y="61" textAnchor="middle" fontSize="12" fontWeight="600" fill="#0f172a">Refund Paid</text>
        <text x="645" y="77" textAnchor="middle" fontSize="10" fill="#475569">Reduces Cash</text>

        <line x1="165" y1="64" x2="200" y2="64" stroke="#1d5248" strokeWidth="2" markerEnd="url(#arrow-pay)" />
        <line x1="360" y1="64" x2="400" y2="64" stroke="#1d5248" strokeWidth="2" markerEnd="url(#arrow-pay)" />
        <line x1="550" y1="64" x2="585" y2="64" stroke="#1d5248" strokeWidth="2" markerEnd="url(#arrow-pay)" />

        <text x="20" y="130" fontSize="12" fontWeight="700" fill="#153731">Cash on Delivery (COD)</text>
        <rect x="20" y="142" width="190" height="54" rx="8" fill="#f8fafc" stroke="#cbd5e1" strokeWidth="1.5" />
        <text x="115" y="165" textAnchor="middle" fontSize="12" fontWeight="600" fill="#0f172a">Delivered Parcel</text>
        <text x="115" y="181" textAnchor="middle" fontSize="10" fill="#475569">Expected COD due</text>

        <rect x="255" y="142" width="205" height="54" rx="8" fill="#eff7f5" stroke="#337f70" strokeWidth="1.5" />
        <text x="357" y="165" textAnchor="middle" fontSize="12" fontWeight="600" fill="#153731">COD Collected</text>
        <text x="357" y="181" textAnchor="middle" fontSize="10" fill="#1d5248">Held by Pathao / Steadfast</text>

        <rect x="505" y="142" width="195" height="54" rx="8" fill="#ecfdf5" stroke="#a7f3d0" strokeWidth="1.5" />
        <text x="602" y="165" textAnchor="middle" fontSize="12" fontWeight="600" fill="#065f46">Courier Settlement</text>
        <text x="602" y="181" textAnchor="middle" fontSize="10" fill="#065f46">Net payout + Fee expense</text>

        <line x1="210" y1="169" x2="250" y2="169" stroke="#1d5248" strokeWidth="2" markerEnd="url(#arrow-pay)" />
        <line x1="460" y1="169" x2="500" y2="169" stroke="#1d5248" strokeWidth="2" markerEnd="url(#arrow-pay)" />
      </svg>
    </figure>
  )
}
