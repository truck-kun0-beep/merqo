import type { HelpArea } from './types'

export const HELP_AREAS: readonly HelpArea[] = [
  {
    id: 'start-here',
    title: 'Start here & basics',
    description: 'How Merqo fits together, signing in, branches vs warehouse, roles, and shortcuts.',
  },
  {
    id: 'catalog-stock',
    title: 'Catalog & stock',
    description: 'Products, barcodes, categories, brands, promotions, CSV imports, inventory, counts, and transfers.',
  },
  {
    id: 'selling',
    title: 'Selling at the counter',
    description: 'Cash drawer sessions, scanning and selling at the register, discounts, receipts, and POS returns.',
  },
  {
    id: 'online-orders',
    title: 'Online orders, payments & shipping',
    description: 'Website & manual orders, confirmation calls, prepayments, refunds, courier booking, tracking, and COD.',
  },
  {
    id: 'suppliers-money',
    title: 'Suppliers, costs & money',
    description: 'Suppliers, purchase orders, payables, monthly costs, allocation, dashboard numbers, reports, and Action center.',
  },
  {
    id: 'people-settings',
    title: 'People, settings & safety',
    description: 'Staff accounts, permission templates, audit logs, store settings, append-only safety, and troubleshooting.',
  },
] as const
