import type { CurrentUser } from '../api/models'

function hasPerm(user: CurrentUser | undefined, code: string): boolean {
  if (!user) return false
  if (user.accountType === 'OWNER') return true
  return user.permissions.some((entry) => entry.code === code)
}

/**
 * Mirrors `com.merqo.procurement.domain.ProcurementVisibility#canSeePurchaseMoney`:
 * true for owner or holder of `PO_CREATE`, `PO_APPROVE`, or `SUPPLIER_PAYMENT_RECORD`.
 */
export function canSeePurchaseMoney(user: CurrentUser | undefined): boolean {
  return (
    hasPerm(user, 'PO_CREATE') ||
    hasPerm(user, 'PO_APPROVE') ||
    hasPerm(user, 'SUPPLIER_PAYMENT_RECORD')
  )
}

/**
 * Mirrors `com.merqo.procurement.domain.ProcurementVisibility#canSeeLedger`:
 * true for owner or holder of `SUPPLIER_PAYMENT_RECORD`.
 */
export function canSeeLedger(user: CurrentUser | undefined): boolean {
  return hasPerm(user, 'SUPPLIER_PAYMENT_RECORD')
}
