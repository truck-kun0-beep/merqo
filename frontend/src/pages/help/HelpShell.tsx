import { useContext, useEffect, useRef, type ReactNode } from 'react'
import { Link, NavLink, useLocation } from 'react-router-dom'
import AppShell from '../../components/AppShell'
import { SessionContext } from '../../session/sessionContext'

const HELP_TABS = [
  { to: '/about', label: 'Help home', end: true },
  { to: '/about/tours', label: 'Guided tours', end: false },
  { to: '/about/faq', label: 'FAQ', end: false },
  { to: '/about/glossary', label: 'Glossary', end: false },
  { to: '/about/print', label: 'Printable guide', end: false },
] as const

/**
 * Shared frame around Help center pages.
 * - Signed in (with password set): renders inside the full AppShell sidebar & header.
 * - Signed out: renders a lightweight public shell with ZERO API/network requests and NO business name.
 */
export default function HelpShell({ children }: { children: ReactNode }) {
  const sessionCtx = useContext(SessionContext)
  const user = sessionCtx?.user
  const signedIn = Boolean(user && !user.mustChangePassword)
  const location = useLocation()
  const mainRef = useRef<HTMLDivElement>(null)

  useEffect(() => {
    const heading = mainRef.current?.querySelector('h1')
    if (heading instanceof HTMLElement) {
      heading.setAttribute('tabindex', '-1')
      heading.focus({ preventScroll: true })
    }
  }, [location.pathname])

  const content = (
    <div ref={mainRef} className="space-y-6">
      <nav
        aria-label="Help sections"
        className="help-no-print flex flex-wrap items-center gap-2 border-b border-slate-200 pb-3 print:hidden"
      >
        {HELP_TABS.map((tab) => (
          <NavLink
            key={tab.to}
            to={tab.to}
            end={tab.end}
            className={({ isActive }) =>
              [
                'inline-flex min-h-9 items-center rounded-lg px-3 py-1.5 text-sm font-medium transition-colors',
                'focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-merqo-500',
                isActive
                  ? 'bg-merqo-700 text-white'
                  : 'border border-slate-200 bg-white text-slate-700 hover:bg-slate-50',
              ].join(' ')
            }
          >
            {tab.label}
          </NavLink>
        ))}
      </nav>
      {children}
    </div>
  )

  if (signedIn) {
    return <AppShell>{content}</AppShell>
  }

  return (
    <div className="flex min-h-full flex-col bg-slate-50">
      <a
        href="#help-public-main"
        className="help-no-print sr-only focus:not-sr-only focus:fixed focus:top-2 focus:left-2 focus:z-50 focus:rounded-md focus:bg-merqo-700 focus:px-4 focus:py-2 focus:text-sm focus:font-medium focus:text-white focus:shadow-md print:hidden"
      >
        Skip to content
      </a>

      <header className="help-no-print sticky top-0 z-30 border-b border-slate-200 bg-white print:hidden">
        <div className="mx-auto flex h-14 max-w-6xl items-center justify-between gap-3 px-4 sm:px-6">
          <Link
            to="/about"
            className="flex items-center gap-2.5 rounded-md py-1 text-base font-semibold text-slate-900 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-merqo-500"
          >
            <img src="/logo.png" alt="Merqo" className="h-7 w-auto object-contain" />
            <span className="border-l border-slate-200 pl-2.5 text-sm font-medium text-slate-600">
              How Merqo works
            </span>
          </Link>

          <div className="flex items-center gap-2">
            <Link
              to="/login"
              className="inline-flex min-h-9 items-center rounded-lg bg-merqo-700 px-3.5 py-1.5 text-xs font-semibold text-white transition-colors hover:bg-merqo-800 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-merqo-500"
            >
              Sign in
            </Link>
          </div>
        </div>
      </header>

      <main
        id="help-public-main"
        tabIndex={-1}
        className="mx-auto w-full max-w-6xl flex-1 px-4 py-6 outline-none sm:px-6"
      >
        {content}
      </main>

      <footer className="help-no-print border-t border-slate-200 bg-white py-4 text-center text-xs text-slate-500 print:hidden">
        Merqo Operations Guide · Press <kbd className="rounded border px-1 font-mono">/</kbd> to
        search
      </footer>
    </div>
  )
}
