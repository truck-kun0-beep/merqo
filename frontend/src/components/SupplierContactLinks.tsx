/**
 * Renders non-sending Call (`tel:`) and WhatsApp (`https://wa.me/...`) action links
 * from server-generated URLs.
 */
export function SupplierContactLinks({
  callUrl,
  whatsappUrl,
  compact = false,
}: {
  callUrl: string | null | undefined
  whatsappUrl: string | null | undefined
  compact?: boolean
}) {
  if (!callUrl && !whatsappUrl) {
    return <span className="text-xs text-slate-400">No contact link</span>
  }

  const sizeClass = compact ? 'px-2 py-1 text-xs' : 'px-3 py-1.5 text-xs'

  return (
    <div className="inline-flex flex-wrap items-center gap-1.5">
      {callUrl ? (
        <a
          href={callUrl}
          className={`inline-flex items-center rounded-md border border-slate-300 bg-white font-medium text-slate-700 hover:bg-slate-50 ${sizeClass}`}
        >
          Call
        </a>
      ) : null}
      {whatsappUrl ? (
        <a
          href={whatsappUrl}
          target="_blank"
          rel="noopener noreferrer"
          className={`inline-flex items-center rounded-md border border-emerald-300 bg-emerald-50 font-medium text-emerald-800 hover:bg-emerald-100 ${sizeClass}`}
        >
          WhatsApp
        </a>
      ) : null}
    </div>
  )
}
