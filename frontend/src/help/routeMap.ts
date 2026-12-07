/**
 * Authoritative list of real application routes matching `App.tsx`,
 * plus route-to-help-topic resolution for contextual "?" buttons.
 */
export const VALID_APP_ROUTES: readonly string[] = [
  '/',
  '/login',
  '/reports',
  '/costs',
  '/costs/allocation',
  '/capital',
  '/action-center',
  '/pos',
  '/pos/sales',
  '/catalog/products',
  '/catalog/products/:id',
  '/catalog/categories',
  '/catalog/brands',
  '/catalog/import',
  '/promotions',
  '/inventory',
  '/inventory/counts',
  '/inventory/inspections',
  '/transfers',
  '/transfers/:id',
  '/suppliers',
  '/suppliers/search',
  '/suppliers/payables',
  '/suppliers/:id',
  '/purchase-orders',
  '/purchase-orders/new',
  '/purchase-orders/quick',
  '/purchase-orders/:id',
  '/purchase-orders/:id/edit',
  '/purchase-orders/:id/receive',
  '/procurement/restock-suggestions',
  '/locations',
  '/users',
  '/users/:id',
  '/permission-templates',
  '/audit',
  '/settings',
  '/settings/integrations',
  '/orders',
  '/orders/manual',
  '/orders/availability',
  '/orders/:id',
  '/shipping',
  '/payments',
  '/demo/console',
  '/change-password',
  '/approval-pin',
] as const

const EXACT_ROUTE_TOPICS: Readonly<Record<string, string>> = {
  '/': 'reports-numbers',
  '/login': 'signing-in-and-out',
  '/reports': 'reports-suite',
  '/costs': 'monthly-costs-guide',
  '/costs/allocation': 'central-allocation-guide',
  '/capital': 'capital-ledger-guide',
  '/action-center': 'action-center-guide',
  '/pos': 'pos-register-step-by-step',
  '/pos/sales': 'sales-history-guide',
  '/catalog/products': 'products-and-variants',
  '/catalog/categories': 'categories-and-brands',
  '/catalog/brands': 'categories-and-brands',
  '/catalog/import': 'csv-import-guide',
  '/promotions': 'promotions-guide',
  '/inventory': 'inventory-and-adjustments',
  '/inventory/counts': 'stock-counts-and-inspections',
  '/inventory/inspections': 'stock-counts-and-inspections',
  '/transfers': 'stock-transfers-guide',
  '/suppliers': 'suppliers-and-catalog-links',
  '/suppliers/search': 'suppliers-and-catalog-links',
  '/suppliers/payables': 'supplier-ledger-payables',
  '/purchase-orders': 'purchase-orders-and-receiving',
  '/purchase-orders/new': 'purchase-orders-and-receiving',
  '/purchase-orders/quick': 'restock-and-quick-purchase',
  '/procurement/restock-suggestions': 'restock-and-quick-purchase',
  '/locations': 'branches-vs-warehouse',
  '/users': 'staff-accounts-overrides',
  '/permission-templates': 'roles-and-templates',
  '/audit': 'audit-log-and-append-only',
  '/settings': 'settings-sections',
  '/settings/integrations': 'website-orders-integration',
  '/orders': 'online-orders-manage',
  '/orders/manual': 'online-orders-manage',
  '/orders/availability': 'branch-fulfilment',
  '/shipping': 'shipping-booking-guide',
  '/payments': 'order-payments-verify',
  '/demo/console': 'demo-console-guide',
  '/change-password': 'signing-in-and-out',
  '/approval-pin': 'pos-discounts-and-pin',
}

export function resolveTopicIdForRoute(pathname: string, search = ''): string {
  const cleanPath = pathname.split('?')[0] || '/'
  if (cleanPath === '/shipping' && (search.includes('tab=returns') || search.includes('tab=exceptions'))) {
    return 'returns-to-origin'
  }
  if (cleanPath === '/payments' && search.includes('tab=cod')) {
    return 'cod-settlements-guide'
  }
  if (EXACT_ROUTE_TOPICS[cleanPath]) {
    return EXACT_ROUTE_TOPICS[cleanPath]
  }
  if (cleanPath.startsWith('/catalog/products/')) return 'products-and-variants'
  if (cleanPath.startsWith('/transfers/')) return 'stock-transfers-guide'
  if (cleanPath.startsWith('/suppliers/')) return 'suppliers-and-catalog-links'
  if (cleanPath.startsWith('/purchase-orders/')) return 'purchase-orders-and-receiving'
  if (cleanPath.startsWith('/users/')) return 'staff-accounts-overrides'
  if (cleanPath.startsWith('/orders/')) return 'online-orders-manage'
  return 'what-is-merqo'
}
