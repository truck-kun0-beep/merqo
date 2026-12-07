import type { ReactNode } from 'react'
import { Link, useLocation } from 'react-router-dom'
import { resolveTopicIdForRoute } from '../../help/routeMap'

export interface BreadcrumbItem {
  label: string
  to?: string
}

export interface PageHeaderProps {
  title: string
  description?: string
  breadcrumbs?: BreadcrumbItem[]
  actions?: ReactNode
  helpTopicId?: string
  showHelp?: boolean
}

/**
 * Standard page header with optional breadcrumbs, subtitle, contextual "?" help button,
 * and right-aligned action buttons.
 */
export function PageHeader({
  title,
  description,
  breadcrumbs,
  actions,
  helpTopicId,
  showHelp = true,
}: PageHeaderProps) {
  const location = useLocation()
  const resolvedTopicId = helpTopicId ?? resolveTopicIdForRoute(location.pathname, location.search)

  return (
    <div className="flex flex-col gap-3 border-b border-slate-200 pb-4 sm:flex-row sm:items-end sm:justify-between">
      <div>
        {breadcrumbs && breadcrumbs.length > 0 ? (
          <nav
            aria-label="Breadcrumb"
            className="mb-1.5 flex items-center gap-1.5 text-xs text-slate-500"
          >
            {breadcrumbs.map((crumb, index) => (
              <span key={`${crumb.label}-${index}`} className="flex items-center gap-1.5">
                {index > 0 ? <span aria-hidden="true">/</span> : null}
                {crumb.to ? (
                  <Link to={crumb.to} className="font-medium text-merqo-700 hover:underline">
                    {crumb.label}
                  </Link>
                ) : (
                  <span className="text-slate-600">{crumb.label}</span>
                )}
              </span>
            ))}
          </nav>
        ) : null}
        <h1 className="text-2xl font-semibold tracking-tight text-slate-900">{title}</h1>
        {description ? <p className="mt-1 text-sm text-slate-600">{description}</p> : null}
      </div>
      <div className="flex flex-wrap items-center gap-2">
        {actions}
        {showHelp ? (
          <Link
            to={`/about/${resolvedTopicId}`}
            aria-label="Help for this screen"
            title="Help for this screen"
            className="inline-flex h-8 w-8 shrink-0 items-center justify-center rounded-full border border-slate-300 bg-white text-xs font-semibold text-slate-600 transition-colors hover:border-merqo-400 hover:text-merqo-700 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-merqo-500"
          >
            ?
          </Link>
        ) : null}
      </div>
    </div>
  )
}
