import type { CurrentUser } from '../api/models'

export interface PermissionMeta {
  code: string
  label: string
  scope: 'GLOBAL' | 'LOCATION'
  ownerOnly?: boolean
}

/**
 * Authoritative frontend catalogue of Merqo permissions matching `com.merqo.access.Permission`.
 */
export const PERMISSION_CATALOG: readonly PermissionMeta[] = [
  // Users and access
  { code: 'USER_VIEW', label: 'view staff accounts', scope: 'LOCATION' },
  { code: 'USER_CREATE', label: 'create staff accounts', scope: 'LOCATION' },
  { code: 'USER_EDIT', label: 'edit staff profiles', scope: 'LOCATION' },
  { code: 'USER_DEACTIVATE', label: 'deactivate or reactivate staff accounts', scope: 'LOCATION' },
  { code: 'USER_ACCESS_MANAGE', label: 'change staff roles and assignments', scope: 'LOCATION' },
  { code: 'MANAGER_MANAGE', label: 'create and assign branch managers', scope: 'GLOBAL', ownerOnly: true },
  { code: 'LOCATION_VIEW', label: 'view locations', scope: 'LOCATION' },
  { code: 'LOCATION_MANAGE', label: 'manage branches and warehouses', scope: 'GLOBAL', ownerOnly: true },
  { code: 'TEMPLATE_MANAGE', label: 'manage permission templates', scope: 'GLOBAL', ownerOnly: true },
  { code: 'SETTINGS_VIEW', label: 'view store settings', scope: 'GLOBAL' },
  { code: 'SETTINGS_MANAGE', label: 'change store settings', scope: 'GLOBAL', ownerOnly: true },
  { code: 'AUDIT_VIEW', label: 'view the audit log', scope: 'LOCATION' },

  // Catalog
  { code: 'PRODUCT_VIEW', label: 'view products and catalog', scope: 'GLOBAL' },
  { code: 'PRODUCT_CREATE', label: 'create new products', scope: 'GLOBAL' },
  { code: 'PRODUCT_EDIT', label: 'edit product details', scope: 'GLOBAL' },
  { code: 'PRICE_EDIT', label: 'change selling prices', scope: 'GLOBAL' },
  { code: 'BARCODE_EDIT', label: 'change barcodes', scope: 'GLOBAL' },
  { code: 'DISCOUNT_MANAGE', label: 'create and manage promotions', scope: 'LOCATION' },

  // Inventory
  { code: 'INVENTORY_VIEW', label: 'view stock levels', scope: 'LOCATION' },
  { code: 'INVENTORY_ADJUST', label: 'adjust stock or resolve inspections', scope: 'LOCATION' },
  { code: 'STOCK_COUNT', label: 'run stock counts', scope: 'LOCATION' },
  { code: 'TRANSFER_VIEW', label: 'view stock transfers', scope: 'LOCATION' },
  { code: 'TRANSFER_REQUEST', label: 'request stock transfers', scope: 'LOCATION' },
  { code: 'TRANSFER_APPROVE', label: 'approve stock transfers', scope: 'LOCATION' },
  { code: 'TRANSFER_DISPATCH', label: 'dispatch stock transfers', scope: 'LOCATION' },
  { code: 'TRANSFER_RECEIVE', label: 'receive stock transfers', scope: 'LOCATION' },

  // Point of sale
  { code: 'POS_SELL', label: 'use the Point of Sale register', scope: 'LOCATION' },
  { code: 'POS_DISCOUNT', label: 'apply manual POS discounts', scope: 'LOCATION' },
  { code: 'POS_DISCOUNT_APPROVE', label: 'approve large discounts and expired returns', scope: 'LOCATION' },
  { code: 'POS_REFUND', label: 'process POS returns and refunds', scope: 'LOCATION' },
  { code: 'POS_CASH_SESSION', label: 'open and close cash sessions', scope: 'LOCATION' },
  { code: 'POS_REPRINT', label: 'reprint customer receipts', scope: 'LOCATION' },

  // Orders
  { code: 'ORDER_VIEW', label: 'view online orders', scope: 'LOCATION' },
  { code: 'ORDER_CALL', label: 'log confirmation calls', scope: 'LOCATION' },
  { code: 'ORDER_CONFIRM', label: 'confirm online orders', scope: 'LOCATION' },
  { code: 'ORDER_DECLINE', label: 'decline online orders', scope: 'LOCATION' },
  { code: 'ORDER_CANCEL', label: 'cancel confirmed orders', scope: 'LOCATION' },
  { code: 'ORDER_CREATE_MANUAL', label: 'create manual phone or Facebook orders', scope: 'LOCATION' },

  // Shipping
  { code: 'SHIPMENT_VIEW', label: 'view shipments and parcels', scope: 'LOCATION' },
  { code: 'SHIPMENT_BOOK', label: 'book courier shipments', scope: 'LOCATION' },
  { code: 'SHIPMENT_UPDATE', label: 'update shipments and process returns', scope: 'LOCATION' },

  // Payments
  { code: 'PAYMENT_VIEW', label: 'view order and POS payments', scope: 'LOCATION' },
  { code: 'PAYMENT_RECORD', label: 'record customer payments', scope: 'LOCATION' },
  { code: 'PAYMENT_VERIFY', label: 'verify advance payments', scope: 'LOCATION' },
  { code: 'REFUND_APPROVE', label: 'approve online order refunds', scope: 'LOCATION' },
  { code: 'COD_SETTLEMENT_MANAGE', label: 'record COD collections and settlements', scope: 'GLOBAL' },

  // Suppliers
  { code: 'SUPPLIER_VIEW', label: 'view suppliers and purchase history', scope: 'GLOBAL' },
  { code: 'SUPPLIER_MANAGE', label: 'manage suppliers and product links', scope: 'GLOBAL' },
  { code: 'PO_CREATE', label: 'create purchase orders', scope: 'GLOBAL' },
  { code: 'PO_APPROVE', label: 'approve purchase orders', scope: 'GLOBAL' },
  { code: 'PO_RECEIVE', label: 'receive goods against purchase orders', scope: 'LOCATION' },
  { code: 'SUPPLIER_PAYMENT_RECORD', label: 'record supplier payments and view payables', scope: 'GLOBAL' },

  // Finance
  { code: 'COST_VIEW', label: 'view purchase costs and profit margins', scope: 'LOCATION' },
  { code: 'COST_EDIT_VARIABLE', label: 'edit variable monthly operating costs', scope: 'LOCATION' },
  { code: 'COST_EDIT_FIXED', label: 'edit fixed and central costs or allocation rules', scope: 'GLOBAL', ownerOnly: true },
  { code: 'FINANCE_REPORT_VIEW', label: 'view dashboard numbers and finance reports', scope: 'LOCATION' },
  { code: 'DASHBOARD_VIEW', label: 'view branch dashboard metrics', scope: 'LOCATION' },
  { code: 'DASHBOARD_COMPANY_VIEW', label: 'view company-wide dashboard totals', scope: 'GLOBAL', ownerOnly: true },
] as const

export const KNOWN_PERMISSION_CODES = new Set<string>(PERMISSION_CATALOG.map((p) => p.code))

const PERMISSION_META_BY_CODE = new Map<string, PermissionMeta>(
  PERMISSION_CATALOG.map((p) => [p.code, p]),
)

export function permissionPlainName(code: string): string {
  if (code === 'OWNER') return 'business owner account'
  return PERMISSION_META_BY_CODE.get(code)?.label ?? code.toLowerCase().replaceAll('_', ' ')
}

export function formatNeedsPermission(required: readonly string[]): string {
  if (required.length === 0) return ''
  const first = required[0]
  if (first === 'OWNER') {
    return 'Needs owner access. Only the business owner can open this.'
  }
  const readable = required.map((c) => permissionPlainName(c)).join(' or ')
  return `Needs permission: ${readable}. Ask your owner.`
}

/**
 * Checks whether the current user can open/use a screen with the given permissions list.
 * An empty permissions array means every signed-in user can use it.
 * Listing `'OWNER'` or any code in `topic.permissions` behaves as "user needs at least one of these"
 * unless the caller specifies otherwise.
 */
export function canUserUseTopic(
  user: CurrentUser | undefined,
  permissions: readonly string[],
): boolean {
  if (!user) return false
  if (user.accountType === 'OWNER') return true
  if (permissions.length === 0) return true
  const held = new Set(user.permissions.map((p) => p.code))
  return permissions.some((code) => code !== 'OWNER' && held.has(code))
}
