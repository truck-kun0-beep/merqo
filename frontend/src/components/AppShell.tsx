import { useEffect, useRef, useState, type ReactNode } from 'react'
import { Link, NavLink, Outlet, useLocation, useNavigate } from 'react-router-dom'
import { useQuery } from '@tanstack/react-query'
import { fetchAuthStatus } from '../api/auth'
import { useBackendHealth } from '../hooks/useBackendHealth'
import { useSession } from '../session/sessionContext'
import { Badge } from './ui/Badge'

interface NavItem {
  to: string
  label: string
  end?: boolean
  visible: boolean
}

interface NavGroup {
  id: string
  label: string
  items: NavItem[]
}

function isNavItemActive(
  item: NavItem,
  allVisibleItems: NavItem[],
  pathname: string,
  search: string,
): boolean {
  const qIdx = item.to.indexOf('?')
  if (qIdx >= 0) {
    const targetPath = item.to.slice(0, qIdx)
    const targetSearch = item.to.slice(qIdx + 1)
    if (pathname !== targetPath) return false
    const targetParams = new URLSearchParams(targetSearch)
    const currentParams = new URLSearchParams(search)
    for (const [key, value] of targetParams.entries()) {
      if (currentParams.get(key) !== value) return false
    }
    return true
  }
  if (item.end || item.to === '/') {
    return pathname === item.to
  }
  const matchesSelf = pathname === item.to || pathname.startsWith(`${item.to}/`)
  if (!matchesSelf) return false
  return !allVisibleItems.some((other) => {
    if (other === item || other.to.includes('?')) return false
    if (other.to.length <= item.to.length) return false
    return pathname === other.to || pathname.startsWith(`${other.to}/`)
  })
}

/**
 * Application shell with module-grouped sidebar, top bar with business name
 * from GET /auth/me (fixed "Merqo" when logged out or forced password change),
 * demo banner, offline banner, and user menu.
 */
export default function AppShell({ children }: { children?: ReactNode }) {
  const { isOffline: isBackendOffline } = useBackendHealth()
  const { user, can, signOut } = useSession()
  const navigate = useNavigate()
  const location = useLocation()

  const [sidebarOpenPath, setSidebarOpenPath] = useState<string | null>(null)
  const [userMenuOpenPath, setUserMenuOpenPath] = useState<string | null>(null)
  const sidebarOpen = sidebarOpenPath === location.pathname
  const userMenuOpen = userMenuOpenPath === location.pathname
  const setSidebarOpen = (open: boolean | ((prev: boolean) => boolean)) => {
    const next = typeof open === 'function' ? open(sidebarOpen) : open
    setSidebarOpenPath(next ? location.pathname : null)
  }
  const setUserMenuOpen = (open: boolean | ((prev: boolean) => boolean)) => {
    const next = typeof open === 'function' ? open(userMenuOpen) : open
    setUserMenuOpenPath(next ? location.pathname : null)
  }
  const [browserOffline, setBrowserOffline] = useState(
    typeof navigator !== 'undefined' ? navigator.onLine === false : false,
  )
  const menuRef = useRef<HTMLDivElement>(null)
  const mainRef = useRef<HTMLElement>(null)

  useEffect(() => {
    if (!sidebarOpen) {
      return
    }
    const previousBodyOverflow = document.body.style.overflow
    const previousHtmlOverflow = document.documentElement.style.overflow
    document.body.style.overflow = 'hidden'
    document.documentElement.style.overflow = 'hidden'

    function handleKeyDown(event: KeyboardEvent) {
      if (event.key === 'Escape') {
        setSidebarOpenPath(null)
      }
    }
    document.addEventListener('keydown', handleKeyDown)
    return () => {
      document.body.style.overflow = previousBodyOverflow
      document.documentElement.style.overflow = previousHtmlOverflow
      document.removeEventListener('keydown', handleKeyDown)
    }
  }, [sidebarOpen])

  const statusQuery = useQuery({
    queryKey: ['auth', 'status'],
    queryFn: fetchAuthStatus,
    staleTime: 60_000,
  })

  const showFixedMerqoBranding = !user || user.mustChangePassword
  const businessName = showFixedMerqoBranding
    ? 'Merqo'
    : user.businessName?.trim() || user.business?.name?.trim() || 'Merqo'
  const demoMode = statusQuery.data?.demoMode === true
  const isOffline = browserOffline || isBackendOffline

  useEffect(() => {
    function handleOnline() {
      setBrowserOffline(false)
    }
    function handleOffline() {
      setBrowserOffline(true)
    }
    window.addEventListener('online', handleOnline)
    window.addEventListener('offline', handleOffline)
    return () => {
      window.removeEventListener('online', handleOnline)
      window.removeEventListener('offline', handleOffline)
    }
  }, [])

  useEffect(() => {
    if (!userMenuOpen) {
      return
    }
    function handleOutside(event: MouseEvent) {
      if (menuRef.current && !menuRef.current.contains(event.target as Node)) {
        setUserMenuOpenPath(null)
      }
    }
    function handleEscape(event: KeyboardEvent) {
      if (event.key === 'Escape') {
        setUserMenuOpenPath(null)
      }
    }
    document.addEventListener('mousedown', handleOutside)
    document.addEventListener('keydown', handleEscape)
    return () => {
      document.removeEventListener('mousedown', handleOutside)
      document.removeEventListener('keydown', handleEscape)
    }
  }, [userMenuOpen])

  async function handleSignOut() {
    setUserMenuOpen(false)
    try {
      await signOut()
    } catch {
      // The server refused the sign out, for example because it could not be
      // reached. The session state is cleared anyway, so the user still leaves
      // the signed in shell and lands on the login page.
    } finally {
      navigate('/login', { replace: true })
    }
  }

  const navGroups: NavGroup[] = [
    {
      id: 'dashboard',
      label: 'Dashboard',
      items: [
        { to: '/', label: 'Overview', end: true, visible: true },
        {
          to: '/demo/console',
          label: 'Demo console',
          visible: demoMode && user?.accountType === 'OWNER',
        },
      ],
    },
    {
      id: 'finance',
      label: 'Finance & reports',
      items: [
        {
          to: '/reports',
          label: 'Reports',
          end: true,
          visible: can('FINANCE_REPORT_VIEW') || user?.accountType === 'OWNER',
        },
        {
          to: '/action-center',
          label: 'Action center',
          visible:
            user?.accountType === 'OWNER' ||
            can('ACTION_CENTER_VIEW') ||
            can('INVENTORY_VIEW') ||
            can('ORDER_VIEW') ||
            can('PAYMENT_VERIFY') ||
            can('SHIPMENT_VIEW') ||
            can('SUPPLIER_VIEW') ||
            can('PO_APPROVE'),
        },
        {
          to: '/costs',
          label: 'Monthly costs',
          end: true,
          visible: can('COST_VIEW') || user?.accountType === 'OWNER',
        },
        {
          to: '/costs/allocation',
          label: 'Cost allocation',
          visible: can('DASHBOARD_COMPANY_VIEW') || user?.accountType === 'OWNER',
        },
        {
          to: '/capital',
          label: 'Capital ledger',
          visible: user?.accountType === 'OWNER',
        },
      ],
    },
    {
      id: 'orders',
      label: 'Orders',
      items: [
        { to: '/orders', label: 'Online orders', end: true, visible: can('ORDER_VIEW') },
        { to: '/orders/manual', label: 'New manual order', visible: can('ORDER_CREATE_MANUAL') },
        {
          to: '/orders/availability',
          label: 'Warehouse availability',
          visible: can('ORDER_VIEW') && can('INVENTORY_VIEW'),
        },
      ],
    },
    {
      id: 'shipping',
      label: 'Shipping',
      items: [
        { to: '/shipping?tab=ready', label: 'Ready to ship', visible: can('SHIPMENT_VIEW') },
        { to: '/shipping?tab=in_transit', label: 'In transit', visible: can('SHIPMENT_VIEW') },
        { to: '/shipping?tab=delivered', label: 'Delivered', visible: can('SHIPMENT_VIEW') },
        { to: '/shipping?tab=returns', label: 'Returns', visible: can('SHIPMENT_VIEW') },
        { to: '/shipping?tab=exceptions', label: 'Exceptions', visible: can('SHIPMENT_VIEW') },
      ],
    },
    {
      id: 'payments',
      label: 'Payments',
      items: [
        {
          to: '/payments?tab=history',
          label: 'Payments & history',
          visible: can('PAYMENT_VIEW'),
        },
        {
          to: '/payments?tab=pending',
          label: 'To verify',
          visible: can('PAYMENT_VERIFY'),
        },
        {
          to: '/payments?tab=refunds',
          label: 'Refunds',
          visible: can('REFUND_REQUEST') || can('REFUND_APPROVE') || can('REFUND_PAY'),
        },
        {
          to: '/payments?tab=cod',
          label: 'COD & settlements',
          visible: can('COD_SETTLEMENT_MANAGE'),
        },
      ],
    },
    {
      id: 'pos',
      label: 'Point of sale',
      items: [
        { to: '/pos', label: 'Register', end: true, visible: can('POS_SELL') },
        {
          to: '/pos/sales',
          label: 'Sales history',
          visible: can('POS_SELL') || can('POS_REFUND') || can('POS_REPRINT'),
        },
      ],
    },
    {
      id: 'catalog',
      label: 'Catalog',
      items: [
        { to: '/catalog/products', label: 'Products', visible: can('PRODUCT_VIEW') },
        { to: '/catalog/categories', label: 'Categories', visible: can('PRODUCT_VIEW') },
        { to: '/catalog/brands', label: 'Brands', visible: can('PRODUCT_VIEW') },
        { to: '/promotions', label: 'Promotions', visible: can('DISCOUNT_MANAGE') },
        {
          to: '/catalog/import',
          label: 'CSV import',
          visible: can('PRODUCT_CREATE') || can('PRODUCT_EDIT'),
        },
      ],
    },
    {
      id: 'inventory',
      label: 'Inventory',
      items: [
        { to: '/inventory', label: 'Stock', visible: can('INVENTORY_VIEW') },
        {
          to: '/inventory/counts',
          label: 'Stock counts',
          visible: can('INVENTORY_VIEW') || can('STOCK_COUNT'),
        },
        {
          to: '/inventory/inspections',
          label: 'Inspections',
          visible: can('INVENTORY_ADJUST'),
        },
      ],
    },
    {
      id: 'transfers',
      label: 'Transfers',
      items: [{ to: '/transfers', label: 'Stock transfers', visible: can('TRANSFER_VIEW') }],
    },
    {
      id: 'suppliers',
      label: 'Suppliers',
      items: [
        { to: '/suppliers', label: 'Suppliers', end: true, visible: can('SUPPLIER_VIEW') },
        {
          to: '/suppliers/search',
          label: 'Who supplies this?',
          visible: can('SUPPLIER_VIEW'),
        },
        {
          to: '/suppliers/payables',
          label: 'Payables',
          visible: user?.accountType === 'OWNER' || can('SUPPLIER_PAYMENT_RECORD'),
        },
        {
          to: '/purchase-orders',
          label: 'Purchase orders',
          visible:
            can('SUPPLIER_VIEW') || can('PO_CREATE') || can('PO_APPROVE') || can('PO_RECEIVE'),
        },
        {
          to: '/procurement/restock-suggestions',
          label: 'Restock suggestions',
          visible: can('PO_CREATE') && can('INVENTORY_VIEW'),
        },
        {
          to: '/purchase-orders/quick',
          label: 'Quick purchase',
          visible:
            user?.accountType === 'OWNER' ||
            (can('PO_CREATE') && can('PO_APPROVE') && can('PO_RECEIVE')),
        },
      ],
    },
    {
      id: 'operations',
      label: 'Organization',
      items: [
        { to: '/locations', label: 'Locations', visible: true },
        { to: '/users', label: 'People', visible: can('USER_VIEW') },
        { to: '/permission-templates', label: 'Templates', visible: can('TEMPLATE_MANAGE') },
        { to: '/settings', label: 'Settings', visible: can('SETTINGS_VIEW') },
        {
          to: '/settings/integrations',
          label: 'Integration keys',
          visible: user?.accountType === 'OWNER',
        },
        { to: '/audit', label: 'Audit', visible: can('AUDIT_VIEW') },
      ],
    },
  ]

  const visibleGroups = navGroups
    .map((group) => ({
      ...group,
      items: group.items.filter((item) => item.visible),
    }))
    .filter((group) => group.items.length > 0)
  const allVisibleItems = visibleGroups.flatMap((group) => group.items)

  const roleLabel =
    user?.accountType === 'OWNER' ? 'Owner' : user?.accountType === 'MANAGER' ? 'Manager' : 'Staff'

  function scrollPageToTop() {
    try {
      window.scrollTo({ top: 0, behavior: 'smooth' })
    } catch {
      window.scrollTo(0, 0)
    }
    document.documentElement.scrollTop = 0
    document.body.scrollTop = 0
    mainRef.current?.scrollTo?.(0, 0)
  }

  function handleBrandClick() {
    setSidebarOpen(false)
    setUserMenuOpen(false)
    scrollPageToTop()
  }

  function renderSidebarNav(closeDrawerOnNavigate: boolean) {
    return (
      <nav aria-label="Main" className="flex flex-col gap-5 px-3 py-4 pb-8">
        {visibleGroups.map((group) => (
          <div key={group.id}>
            <p className="px-3 text-[11px] font-semibold tracking-wider text-slate-400 uppercase">
              {group.label}
            </p>
            <ul className="mt-1.5 space-y-0.5">
              {group.items.map((item) => {
                const active = isNavItemActive(
                  item,
                  allVisibleItems,
                  location.pathname,
                  location.search,
                )
                return (
                  <li key={item.to}>
                    <Link
                      to={item.to}
                      aria-current={active ? 'page' : undefined}
                      onClick={() => {
                        if (closeDrawerOnNavigate) {
                          setSidebarOpen(false)
                        }
                      }}
                      className={[
                        'flex min-h-10 items-center rounded-lg px-3 py-2 text-sm font-medium transition-colors',
                        'focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-merqo-500',
                        active
                          ? 'bg-merqo-50 text-merqo-800'
                          : 'text-slate-600 hover:bg-slate-100 hover:text-slate-900',
                      ].join(' ')}
                    >
                      {item.label}
                    </Link>
                  </li>
                )
              })}
            </ul>
          </div>
        ))}
      </nav>
    )
  }

  return (
    <div className="flex min-h-full flex-col bg-slate-50">
      <a
        href="#main-content"
        className="sr-only focus:not-sr-only focus:fixed focus:top-2 focus:left-2 focus:z-50 focus:rounded-md focus:bg-merqo-700 focus:px-4 focus:py-2 focus:text-sm focus:font-medium focus:text-white focus:shadow-md"
      >
        Skip to content
      </a>

      {demoMode ? (
        <div
          role="region"
          aria-label="Demo environment notice"
          className="border-b border-amber-200 bg-amber-50 px-4 py-1.5 text-center text-xs font-semibold tracking-wide text-amber-900"
        >
          DEMO MODE — Sample retail data is active. Changes are reset periodically.
        </div>
      ) : null}

      {isOffline ? (
        <div
          role="status"
          className="border-b border-rose-200 bg-rose-50 px-4 py-2 text-center text-sm font-medium text-rose-900"
        >
          Offline: connection lost. Reconnecting automatically when online.
        </div>
      ) : null}

      <header className="sticky top-0 z-30 border-b border-slate-200 bg-white">
        <div className="mx-auto flex h-14 max-w-7xl items-center justify-between gap-2 px-3 sm:gap-4 sm:px-6">
          <div className="flex min-w-0 flex-1 items-center gap-2 sm:gap-3">
            <button
              type="button"
              onClick={() => setSidebarOpen((open) => !open)}
              aria-expanded={sidebarOpen}
              aria-controls="mobile-sidebar"
              aria-label="Toggle navigation menu"
              className="inline-flex h-10 w-10 shrink-0 items-center justify-center rounded-md border border-slate-200 text-slate-600 hover:bg-slate-100 hover:text-slate-900 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-merqo-500 lg:hidden"
            >
              <span aria-hidden="true" className="text-base leading-none">
                {sidebarOpen ? '✕' : '☰'}
              </span>
            </button>
            <NavLink
              to="/"
              onClick={handleBrandClick}
              aria-label={`${businessName} — Home`}
              className="flex min-w-0 items-center gap-2.5 rounded-md py-1 pr-1 text-base font-semibold tracking-tight text-slate-900 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-merqo-500"
            >
              <img
                src={showFixedMerqoBranding ? '/logo.png' : '/store-button.png'}
                alt="Merqo"
                className="h-7 w-auto shrink-0 object-contain sm:h-8"
              />
              <span className="min-w-0 max-w-[115px] truncate border-l border-slate-200 pl-2 text-xs font-medium text-slate-700 sm:max-w-none sm:pl-2.5 sm:text-sm sm:text-slate-600">
                {businessName}
              </span>
            </NavLink>
            {demoMode ? (
              <Badge tone="warning" className="shrink-0">
                DEMO
              </Badge>
            ) : null}
          </div>

          {user ? (
            <div ref={menuRef} className="relative shrink-0">
              <button
                type="button"
                onClick={() => setUserMenuOpen((open) => !open)}
                aria-expanded={userMenuOpen}
                aria-haspopup="menu"
                className="flex min-h-10 items-center gap-2 rounded-lg border border-slate-200 bg-white px-2.5 py-1.5 text-left transition-colors hover:bg-slate-50 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-merqo-500 sm:gap-2.5 sm:px-3"
              >
                <div className="min-w-0 leading-tight">
                  <span className="block max-w-[115px] truncate text-xs font-semibold text-slate-900 sm:max-w-none">
                    {user.fullName}
                  </span>
                  <span className="block text-[11px] text-slate-500">{roleLabel}</span>
                </div>
                <span aria-hidden="true" className="text-xs text-slate-400">
                  ▾
                </span>
              </button>

              {userMenuOpen ? (
                <div
                  role="menu"
                  className="absolute right-0 mt-1.5 w-52 rounded-xl border border-slate-200 bg-white py-1.5 shadow-lg"
                >
                  <div className="border-b border-slate-100 px-3.5 py-2">
                    <p className="text-xs font-semibold text-slate-900">{user.fullName}</p>
                    <p className="text-xs text-slate-500">
                      {user.username} · {roleLabel}
                    </p>
                  </div>
                  <NavLink
                    to="/about"
                    role="menuitem"
                    onClick={() => setUserMenuOpen(false)}
                    className="block px-3.5 py-2 text-sm text-slate-700 hover:bg-slate-50"
                  >
                    Help center
                  </NavLink>
                  <NavLink
                    to="/change-password"
                    role="menuitem"
                    onClick={() => setUserMenuOpen(false)}
                    className="block px-3.5 py-2 text-sm text-slate-700 hover:bg-slate-50"
                  >
                    Change password
                  </NavLink>
                  {can('POS_DISCOUNT_APPROVE') || user.accountType === 'OWNER' ? (
                    <NavLink
                      to="/approval-pin"
                      role="menuitem"
                      onClick={() => setUserMenuOpen(false)}
                      className="block px-3.5 py-2 text-sm text-slate-700 hover:bg-slate-50"
                    >
                      Approval PIN
                    </NavLink>
                  ) : null}
                  <button
                    type="button"
                    role="menuitem"
                    onClick={handleSignOut}
                    className="block w-full px-3.5 py-2 text-left text-sm font-medium text-rose-700 hover:bg-rose-50"
                  >
                    Sign out
                  </button>
                </div>
              ) : null}
            </div>
          ) : null}
        </div>
      </header>

      <div className="mx-auto flex w-full max-w-7xl flex-1">
        <aside className="hidden w-60 shrink-0 border-r border-slate-200 bg-white lg:flex lg:flex-col">
          <div className="flex items-center gap-2.5 border-b border-slate-100 px-4 py-3">
            <img src="/logo.png" alt="Merqo logo" className="h-6 w-auto shrink-0 object-contain" />
            <span className="text-xs font-semibold tracking-wider text-slate-500 uppercase">
              Operations
            </span>
          </div>
          {renderSidebarNav(false)}
          <div className="mt-auto border-t border-slate-100 p-3">
            <Link
              to="/about"
              className="flex min-h-9 items-center gap-2 rounded-lg px-3 py-2 text-sm font-medium text-slate-600 transition-colors hover:bg-slate-100 hover:text-slate-900"
            >
              <span
                aria-hidden="true"
                className="inline-flex h-5 w-5 items-center justify-center rounded-full border border-slate-300 text-xs font-semibold"
              >
                ?
              </span>
              Help center
            </Link>
          </div>
        </aside>

        {sidebarOpen ? (
          <div className="fixed inset-0 z-50 flex h-[100dvh] lg:hidden">
            <div
              aria-hidden="true"
              data-testid="mobile-sidebar-backdrop"
              onClick={() => setSidebarOpen(false)}
              className="fixed inset-0 bg-slate-950/40 backdrop-blur-[1px]"
            />
            <aside
              id="mobile-sidebar"
              role="dialog"
              aria-modal="true"
              aria-label="Mobile navigation"
              className="relative z-10 flex h-full max-h-[100dvh] w-72 max-w-[85vw] flex-col border-r border-slate-200 bg-white shadow-xl"
            >
              <div className="flex h-14 shrink-0 items-center justify-between gap-2 border-b border-slate-200 px-4">
                <Link
                  to="/"
                  onClick={handleBrandClick}
                  className="flex min-w-0 items-center gap-2.5 rounded-md focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-merqo-500"
                >
                  <img
                    src="/logo.png"
                    alt="Merqo logo"
                    className="h-7 w-auto shrink-0 object-contain"
                  />
                  <span className="truncate text-sm font-semibold text-slate-900">
                    {businessName}
                  </span>
                </Link>
                <button
                  type="button"
                  onClick={() => setSidebarOpen(false)}
                  aria-label="Close navigation menu"
                  className="inline-flex h-10 w-10 shrink-0 items-center justify-center rounded-lg border border-slate-200 text-slate-600 hover:bg-slate-100 hover:text-slate-900 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-merqo-500"
                >
                  ✕
                </button>
              </div>
              <div className="min-h-0 flex-1 overflow-y-auto overscroll-contain touch-pan-y pb-[env(safe-area-inset-bottom,1rem)]">
                {renderSidebarNav(true)}
                <div className="border-t border-slate-100 p-3">
                  <Link
                    to="/about"
                    onClick={() => setSidebarOpen(false)}
                    className="flex min-h-9 items-center gap-2 rounded-lg px-3 py-2 text-sm font-medium text-slate-600 transition-colors hover:bg-slate-100 hover:text-slate-900"
                  >
                    <span
                      aria-hidden="true"
                      className="inline-flex h-5 w-5 items-center justify-center rounded-full border border-slate-300 text-xs font-semibold"
                    >
                      ?
                    </span>
                    Help center
                  </Link>
                </div>
              </div>
            </aside>
          </div>
        ) : null}

        <main
          ref={mainRef}
          id="main-content"
          tabIndex={-1}
          className="min-w-0 flex-1 px-4 py-6 outline-none sm:px-6 lg:px-8"
        >
          {children ?? <Outlet />}
        </main>
      </div>
    </div>
  )
}
