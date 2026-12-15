# Merqo Multi-Tenancy Architecture (`TENANCY.md`)

Merqo shares one PostgreSQL database schema across many businesses (tenants), enforced by **PostgreSQL Row Level Security (RLS)** and an unprivileged runtime role (`merqo_app`).

## 1. Core Isolation Model

- **Shared schema, self-describing rows:** Every tenant-owned table has `business_id UUID NOT NULL REFERENCES businesses(id)`.
- **Fail-closed PostgreSQL RLS:** Every tenant-owned table has RLS enabled with one policy:
  ```sql
  USING (business_id = NULLIF(current_setting('app.business_id', true), '')::uuid)
  WITH CHECK (business_id = NULLIF(current_setting('app.business_id', true), '')::uuid)
  ```
  When `app.business_id` is unset, `''`, or reset (`RESET app.business_id`), `NULLIF(..., '')::uuid` yields `NULL`, returning 0 rows on reads and rejecting all writes.
- **Connection pool hygiene:** `TenantAwareDataSource` binds `app.business_id` from `TenantContext` on connection borrow and executes `RESET app.business_id` (plus rollback of any uncommitted transaction) when returning the connection to HikariCP.
- **No implicit cross-tenant reads before auth:** Login and integration HMAC verification resolve the target `business_id` via platform directory tables (`login_directory` and `integration_key_directory`), never by bypassing RLS.

## 2. Database Roles & Startup Guard

| Role | Purpose | Privileges | Env Vars |
| --- | --- | --- | --- |
| Migration owner (`postgres` locally, or dedicated DDL owner on Supabase) | Owns tables, runs Flyway migrations only | DDL owner | `FLYWAY_USER`, `FLYWAY_PASSWORD` |
| Application role (`merqo_app`) | Runs application traffic and tests | `LOGIN NOSUPERUSER NOBYPASSRLS NOCREATEDB NOCREATEROLE`; `SELECT, INSERT, UPDATE, DELETE` on tables, `USAGE, SELECT` on sequences, `EXECUTE` on functions | `DB_USER`, `DB_PASSWORD` |

`DatabaseRoleGuard` runs on startup in `prod` and `test` profiles and fails fast if the application `DataSource` role is a superuser, has `BYPASSRLS`, or owns any table outside the platform allow-list.

> [!CAUTION]
> Supabase's default `postgres` role has `BYPASSRLS` / table ownership privileges and **must never** be used as `DB_USER`. Always point `FLYWAY_USER` at the owner role and `DB_USER` at `merqo_app`.

## 3. Platform Tables Allow-List (No `business_id`, No RLS)

Only these 8 tables live outside tenant RLS:

1. `businesses` — Tenant registry (`id`, `name`, `slug`, `status`, `plan_code`, `trial_ends_at`, `is_demo`, `created_at`).
2. `login_directory` — Global unique mapping `(identifier_lower -> user_id, business_id)` for pre-auth login lookup and cross-business username/email uniqueness.
3. `integration_key_directory` — Global unique mapping `(key_id -> client_id, business_id)` for HMAC pre-auth tenant lookup.
4. `login_attempts` — IP/account login throttling state.
5. `integration_rate_attempts` — Pre-auth integration request throttling state.
6. `spring_session` — HTTP session store.
7. `spring_session_attributes` — HTTP session attributes (stores authenticated `business_id`).
8. `flyway_schema_history` — Flyway migration ledger.

All other tables (77 tables as of `V20`) are tenant-owned, including `business_counters`.

## 4. How to Add a New Table

When adding a new tenant-owned table in a Flyway migration:

1. Include `business_id UUID NOT NULL REFERENCES businesses(id)`.
2. Create at least one non-partial index starting with `business_id` (and prefix any unique rule with `business_id`).
3. Enable RLS and create the standard isolation policy:
   ```sql
   ALTER TABLE my_table ENABLE ROW LEVEL SECURITY;
   CREATE POLICY my_table_tenant_isolation ON my_table
       USING (business_id = NULLIF(current_setting('app.business_id', true), '')::uuid)
       WITH CHECK (business_id = NULLIF(current_setting('app.business_id', true), '')::uuid);
   ```
4. Extend `TenantOwned` in the JPA entity.
5. `TenancySchemaLintIntegrationTest` inspects `pg_tables`, `pg_attribute`, `pg_class`, `pg_policies`, and `pg_index` across `public`. Any table missing `business_id`, RLS, policy, a leading non-partial `business_id` index, or a leading `business_id` unique rule fails the build immediately.

## 5. Per-Business Uniqueness Inventory (103 Rules Rewritten in `V20`)

Every business-scoped uniqueness constraint and unique index was rewritten in `V20__multi_tenant_schema_and_rls.sql` to include `business_id` first. Global cross-business uniqueness for authentication identifiers is enforced separately by `login_directory` (`identifier_lower`) and `integration_key_directory` (`key_id`).

| Table | Constraint / Index Name | Old Scope / Columns | New Scope / Columns |
| --- | --- | --- | --- |
| `allocation_rule_shares` | `uk_allocation_rule_shares_loc` | `(rule_id, location_id)` | `(business_id, rule_id, location_id)` |
| `app_users` | `uk_app_users_email` | `(email)` | `(business_id, email)` (+ global `login_directory`) |
| `app_users` | `ux_app_users_demo_key` | `(demo_key) WHERE demo_key IS NOT NULL` | `(business_id, demo_key) WHERE demo_key IS NOT NULL` |
| `app_users` | `ux_app_users_email_lower` | `(lower(email)) WHERE email IS NOT NULL` | `(business_id, lower(email)) WHERE email IS NOT NULL` |
| `app_users` | `ux_app_users_employee_code` | `(employee_code) WHERE employee_code IS NOT NULL` | `(business_id, employee_code) WHERE employee_code IS NOT NULL` |
| `app_users` | `ux_app_users_single_owner` | `(account_type) WHERE account_type = 'OWNER'` | `(business_id, account_type) WHERE account_type = 'OWNER'` |
| `app_users` | `ux_app_users_username` | `(username)` | `(business_id, username)` (+ global `login_directory`) |
| `approval_tokens` | `ux_approval_tokens_hash` | `(token_hash)` | `(business_id, token_hash)` |
| `brands` | `ux_brands_demo_key` | `(demo_key) WHERE demo_key IS NOT NULL` | `(business_id, demo_key) WHERE demo_key IS NOT NULL` |
| `brands` | `ux_brands_name_lower` | `(lower(name))` | `(business_id, lower(name))` |
| `cash_sessions` | `ux_cash_sessions_demo_key` | `(demo_key) WHERE demo_key IS NOT NULL` | `(business_id, demo_key) WHERE demo_key IS NOT NULL` |
| `cash_sessions` | `ux_cash_sessions_number` | `(session_number)` | `(business_id, session_number)` |
| `cash_sessions` | `ux_cash_sessions_one_open_per_cashier` | `(cashier_id) WHERE status = 'OPEN'` | `(business_id, cashier_id) WHERE status = 'OPEN'` |
| `categories` | `ux_categories_demo_key` | `(demo_key) WHERE demo_key IS NOT NULL` | `(business_id, demo_key) WHERE demo_key IS NOT NULL` |
| `categories` | `ux_categories_sibling_name` | `(COALESCE(parent_id, ...), lower(name))` | `(business_id, COALESCE(parent_id, ...), lower(name))` |
| `cod_collections` | `ux_cod_collections_auto_shipment` | `(shipment_id) WHERE source = 'AUTO_DELIVERY' AND shipment_id IS NOT NULL` | `(business_id, shipment_id) WHERE ...` |
| `cod_collections` | `ux_cod_collections_demo_key` | `(demo_key) WHERE demo_key IS NOT NULL` | `(business_id, demo_key) WHERE demo_key IS NOT NULL` |
| `cost_categories` | `cost_categories_code_key` | `(code)` | `(business_id, code)` |
| `courier_booking_attempts` | `ux_courier_booking_attempts_order_key` | `(order_id, idempotency_key)` | `(business_id, order_id, idempotency_key)` |
| `courier_booking_attempts` | `ux_courier_booking_attempts_open` | `(order_id) WHERE state IN ('REQUESTED','UNKNOWN')` | `(business_id, order_id) WHERE state IN ('REQUESTED','UNKNOWN')` |
| `courier_locations` | `ux_courier_locations_courier_kind_external` | `(courier, kind, external_id)` | `(business_id, courier, kind, external_id)` |
| `courier_settlement_lines` | `ux_courier_settlement_lines_settlement_order` | `(settlement_id, order_id)` | `(business_id, settlement_id, order_id)` |
| `courier_settlements` | `ux_courier_settlements_courier_ref` | `(courier, reference)` | `(business_id, courier, reference)` |
| `courier_settlements` | `ux_courier_settlements_demo_key` | `(demo_key) WHERE demo_key IS NOT NULL` | `(business_id, demo_key) WHERE demo_key IS NOT NULL` |
| `courier_settlements` | `ux_courier_settlements_number` | `(settlement_number)` | `(business_id, settlement_number)` |
| `customers` | `ux_customers_normalized_phone` | `(normalized_phone)` | `(business_id, normalized_phone)` |
| `goods_receipts` | `ux_goods_receipts_number` | `(receipt_number)` | `(business_id, receipt_number)` |
| `goods_receipts` | `ux_goods_receipts_po_idempotency` | `(purchase_order_id, idempotency_key)` | `(business_id, purchase_order_id, idempotency_key)` |
| `goods_receipts` | `ux_goods_receipts_demo_key` | `(demo_key) WHERE demo_key IS NOT NULL` | `(business_id, demo_key) WHERE demo_key IS NOT NULL` |
| `goods_receipts` | `ux_goods_receipts_supplier_challan` | `(supplier_id, challan_number) WHERE challan_number IS NOT NULL` | `(business_id, supplier_id, challan_number) WHERE ...` |
| `integration_clients` | `ux_integration_clients_demo_key` | `(demo_key) WHERE demo_key IS NOT NULL` | `(business_id, demo_key) WHERE demo_key IS NOT NULL` |
| `integration_clients` | `ux_integration_clients_key_id` | `(key_id)` | `(business_id, key_id)` (+ global `integration_key_directory`) |
| `integration_inbox` | `ux_integration_inbox_client_external` | `(client_id, external_order_id)` | `(business_id, client_id, external_order_id)` |
| `inventory_balances` | `ux_inventory_balances_pair` | `(location_id, variant_id)` | `(business_id, location_id, variant_id)` |
| `inventory_policies` | `ux_inventory_policies_pair` | `(location_id, variant_id)` | `(business_id, location_id, variant_id)` |
| `location_assignments` | `ux_location_assignments_active_manager` | `(location_id) WHERE ended_at IS NULL AND assignment_type = 'MANAGER'` | `(business_id, location_id) WHERE ...` |
| `location_assignments` | `ux_location_assignments_active_pair` | `(user_id, location_id) WHERE ended_at IS NULL` | `(business_id, user_id, location_id) WHERE ended_at IS NULL` |
| `locations` | `uk_locations_code` | `(code)` | `(business_id, code)` |
| `locations` | `ux_locations_single_online` | `(is_online_fulfillment) WHERE is_online_fulfillment AND is_active` | `(business_id, is_online_fulfillment) WHERE ...` |
| `mock_courier_state` | `ux_mock_courier_state_consignment` | `(consignment_id)` | `(business_id, consignment_id)` |
| `mock_courier_state` | `ux_mock_courier_state_demo_key` | `(demo_key) WHERE demo_key IS NOT NULL` | `(business_id, demo_key) WHERE demo_key IS NOT NULL` |
| `mock_courier_state` | `ux_mock_courier_state_merchant_ref` | `(courier, merchant_ref) WHERE merchant_ref IS NOT NULL` | `(business_id, courier, merchant_ref) WHERE ...` |
| `mock_provider_transactions` | `ux_mock_provider_tx_method_ref` | `(method, reference)` | `(business_id, method, reference)` |
| `order_call_logs` | `ux_order_call_logs_attempt` | `(order_id, attempt_number)` | `(business_id, order_id, attempt_number)` |
| `order_lines` | `ux_order_lines_index` | `(order_id, line_index)` | `(business_id, order_id, line_index)` |
| `order_payments` | `ux_order_payments_demo_key` | `(demo_key) WHERE demo_key IS NOT NULL` | `(business_id, demo_key) WHERE demo_key IS NOT NULL` |
| `order_payments` | `ux_order_payments_number` | `(payment_number)` | `(business_id, payment_number)` |
| `orders` | `ux_orders_client_external` | `(integration_client_id, external_order_id) WHERE ...` | `(business_id, integration_client_id, external_order_id) WHERE ...` |
| `orders` | `ux_orders_demo_key` | `(demo_key) WHERE demo_key IS NOT NULL` | `(business_id, demo_key) WHERE demo_key IS NOT NULL` |
| `orders` | `ux_orders_number` | `(order_number)` | `(business_id, order_number)` |
| `payment_decisions` | `ux_payment_decisions_payment` | `(payment_id)` | `(business_id, payment_id)` |
| `permission_templates` | `uk_permission_templates_code` | `(code)` | `(business_id, code)` |
| `product_variants` | `ux_product_variants_attribute_combination` | `(product_id, lower(color), lower(size), lower(other))` | `(business_id, product_id, lower(color), lower(size), lower(other))` |
| `product_variants` | `ux_product_variants_demo_key` | `(demo_key) WHERE demo_key IS NOT NULL` | `(business_id, demo_key) WHERE demo_key IS NOT NULL` |
| `product_variants` | `ux_product_variants_sku_lower` | `(lower(sku))` | `(business_id, lower(sku))` |
| `products` | `ux_products_code_lower` | `(lower(product_code))` | `(business_id, lower(product_code))` |
| `products` | `ux_products_demo_key` | `(demo_key) WHERE demo_key IS NOT NULL` | `(business_id, demo_key) WHERE demo_key IS NOT NULL` |
| `promotions` | `ux_promotions_demo_key` | `(demo_key) WHERE demo_key IS NOT NULL` | `(business_id, demo_key) WHERE demo_key IS NOT NULL` |
| `purchase_order_lines` | `ux_purchase_order_lines_po_variant` | `(purchase_order_id, variant_id)` | `(business_id, purchase_order_id, variant_id)` |
| `purchase_orders` | `ux_purchase_orders_number` | `(po_number)` | `(business_id, po_number)` |
| `purchase_orders` | `ux_purchase_orders_demo_key` | `(demo_key) WHERE demo_key IS NOT NULL` | `(business_id, demo_key) WHERE demo_key IS NOT NULL` |
| `purchase_orders` | `ux_purchase_orders_quick_idempotency` | `(quick_idempotency_key) WHERE quick_idempotency_key IS NOT NULL` | `(business_id, quick_idempotency_key) WHERE ...` |
| `refund_events` | `ux_refund_events_refund_type` | `(refund_id, event_type)` | `(business_id, refund_id, event_type)` |
| `refund_events` | `ux_refund_events_payout_ref` | `(payout_method, payout_reference) WHERE payout_reference IS NOT NULL` | `(business_id, payout_method, payout_reference) WHERE ...` |
| `refund_requests` | `ux_refund_requests_demo_key` | `(demo_key) WHERE demo_key IS NOT NULL` | `(business_id, demo_key) WHERE demo_key IS NOT NULL` |
| `refund_requests` | `ux_refund_requests_number` | `(refund_number)` | `(business_id, refund_number)` |
| `sale_lines` | `ux_sale_lines_order` | `(sale_id, line_index)` | `(business_id, sale_id, line_index)` |
| `sale_payments` | `ux_sale_payments_sale` | `(sale_id)` | `(business_id, sale_id)` |
| `sale_payments` | `ux_sale_payments_trx_id` | `(method, reference) WHERE reference IS NOT NULL AND method IN ('BKASH','NAGAD')` | `(business_id, method, reference) WHERE ...` |
| `sale_return_lines` | `ux_sale_return_lines_pair` | `(sale_return_id, sale_line_id)` | `(business_id, sale_return_id, sale_line_id)` |
| `sale_returns` | `ux_sale_returns_demo_key` | `(demo_key) WHERE demo_key IS NOT NULL` | `(business_id, demo_key) WHERE demo_key IS NOT NULL` |
| `sale_returns` | `ux_sale_returns_idempotency` | `(created_by, idempotency_key)` | `(business_id, created_by, idempotency_key)` |
| `sale_returns` | `ux_sale_returns_number` | `(return_number)` | `(business_id, return_number)` |
| `sales` | `ux_sales_demo_key` | `(demo_key) WHERE demo_key IS NOT NULL` | `(business_id, demo_key) WHERE demo_key IS NOT NULL` |
| `sales` | `ux_sales_idempotency` | `(cashier_id, idempotency_key)` | `(business_id, cashier_id, idempotency_key)` |
| `sales` | `ux_sales_receipt_number` | `(receipt_number)` | `(business_id, receipt_number)` |
| `settings` | `uk_settings_key` | `(setting_key)` | `(business_id, setting_key)` |
| `shipment_events` | `ux_shipment_events_demo_key` | `(demo_key) WHERE demo_key IS NOT NULL` | `(business_id, demo_key) WHERE demo_key IS NOT NULL` |
| `shipment_return_closures` | `ux_shipment_return_closures_shipment` | `(shipment_id)` | `(business_id, shipment_id)` |
| `shipment_return_closures` | `ux_shipment_return_closures_demo_key` | `(demo_key) WHERE demo_key IS NOT NULL` | `(business_id, demo_key) WHERE demo_key IS NOT NULL` |
| `shipment_return_receipts` | `ux_shipment_return_receipts_demo_key` | `(demo_key) WHERE demo_key IS NOT NULL` | `(business_id, demo_key) WHERE demo_key IS NOT NULL` |
| `shipments` | `ux_shipments_courier_consignment` | `(courier, consignment_id)` | `(business_id, courier, consignment_id)` |
| `shipments` | `ux_shipments_number` | `(shipment_number)` | `(business_id, shipment_number)` |
| `shipments` | `ux_shipments_demo_key` | `(demo_key) WHERE demo_key IS NOT NULL` | `(business_id, demo_key) WHERE demo_key IS NOT NULL` |
| `stock_adjustments` | `ux_stock_adjustments_number` | `(number)` | `(business_id, number)` |
| `stock_count_lines` | `ux_stock_count_lines_pair` | `(count_id, variant_id)` | `(business_id, count_id, variant_id)` |
| `stock_counts` | `ux_stock_counts_number` | `(number)` | `(business_id, number)` |
| `stock_transfer_items` | `ux_stock_transfer_items_pair` | `(transfer_id, variant_id)` | `(business_id, transfer_id, variant_id)` |
| `stock_transfers` | `ux_stock_transfers_demo_key` | `(demo_key) WHERE demo_key IS NOT NULL` | `(business_id, demo_key) WHERE demo_key IS NOT NULL` |
| `stock_transfers` | `ux_stock_transfers_number` | `(number)` | `(business_id, number)` |
| `supplier_ledger_entries` | `ux_supplier_ledger_entries_number` | `(entry_number)` | `(business_id, entry_number)` |
| `supplier_ledger_entries` | `ux_supplier_ledger_demo_key` | `(demo_key) WHERE demo_key IS NOT NULL` | `(business_id, demo_key) WHERE demo_key IS NOT NULL` |
| `supplier_ledger_entries` | `ux_supplier_ledger_opening_balance` | `(supplier_id) WHERE entry_type IN ('OPENING_PAYABLE','OPENING_ADVANCE')` | `(business_id, supplier_id) WHERE ...` |
| `supplier_ledger_entries` | `ux_supplier_ledger_payment_ref` | `(supplier_id, method, reference) WHERE entry_type='PAYMENT' AND reference IS NOT NULL` | `(business_id, supplier_id, method, reference) WHERE ...` |
| `supplier_ledger_entries` | `ux_supplier_ledger_purchase_receipt` | `(goods_receipt_id) WHERE entry_type='PURCHASE' AND goods_receipt_id IS NOT NULL` | `(business_id, goods_receipt_id) WHERE ...` |
| `supplier_ledger_entries` | `ux_supplier_ledger_supplier_idempotency` | `(supplier_id, idempotency_key) WHERE idempotency_key IS NOT NULL` | `(business_id, supplier_id, idempotency_key) WHERE ...` |
| `supplier_variants` | `ux_supplier_variants_pair` | `(supplier_id, variant_id)` | `(business_id, supplier_id, variant_id)` |
| `supplier_variants` | `ux_supplier_variants_one_preferred` | `(variant_id) WHERE is_preferred = TRUE` | `(business_id, variant_id) WHERE is_preferred = TRUE` |
| `suppliers` | `ux_suppliers_demo_key` | `(demo_key) WHERE demo_key IS NOT NULL` | `(business_id, demo_key) WHERE demo_key IS NOT NULL` |
| `suppliers` | `ux_suppliers_name_lower` | `(lower(name))` | `(business_id, lower(name))` |
| `user_permission_overrides` | `ux_user_permission_overrides` | `(user_id, permission, COALESCE(location_id, ...))` | `(business_id, user_id, permission, COALESCE(location_id, ...))` |
| `variant_barcodes` | `ux_variant_barcodes_barcode` | `(barcode)` | `(business_id, barcode)` |
| `variant_barcodes` | `ux_variant_barcodes_one_primary` | `(variant_id) WHERE kind = 'PRIMARY'` | `(business_id, variant_id) WHERE kind = 'PRIMARY'` |

**Summary:** All **103** non-primary-key unique constraints/indexes on tenant tables were rewritten to start with `business_id`. Zero tenant uniqueness rules remain global.

## 6. Per-Business Advisory Locks & Counters

- All 15 human-readable document number sequences are replaced by `business_counters(business_id, counter_name, value)` incremented atomically via `NumberService` (`INSERT ... ON CONFLICT DO UPDATE ... RETURNING value`).
- Advisory locks (`pg_advisory_xact_lock`) include the active `business_id` in the lock key (`hashtext(business_id || ':' || ...)`) so tenants never contend on each other's payment reference checks or background parcel polls.

## 7. Business Lifecycle, Provisioning & Background Jobs

- **`businesses` lifecycle:** `id`, `name`, `slug` (lowercase `3..40` chars, unique), `status` (`ACTIVE` / `SUSPENDED`), `plan_code` (`TRIAL` default), `trial_ends_at`, `is_demo`, `created_at`. Suspending a business makes the very next session or HMAC integration request return `403 TENANT_SUSPENDED`.
- **Provisioning (`TenantProvisioningService.createBusinessWithOwner`):** creates the `businesses` row, default `settings`, permission templates, `cost_categories` (from shared `TenantSeedCatalog` constants), and `OWNER` user (+ `login_directory`) atomically in one transaction.
- **Background work (`ShipmentStatusPoller`, `OrderCostSnapshotBackfill`, `IntegrationKeyStartupCheck`):** enumerate `ACTIVE` businesses, bind `TenantContext.callWith(businessId, ...)` per tenant with `try/finally` cleanup, and fail closed (`return 0`) when `TenantContext.get() == null`.
- **Authentication & `/api/v1/dev/tenancy/businesses`:** Session and HMAC authentication resolve the tenant strictly via `login_directory` and `integration_key_directory`. `GET /api/v1/auth/me` exposes `business { id, name, slug, planCode, status }`. In `dev` and `test` profiles only, owners may call `POST /api/v1/dev/tenancy/businesses` for smoke isolation testing (disabled in `prod`).

## 8. Creating `merqo_app` on Supabase / PostgreSQL

Run the following as `postgres` (the migration owner) **once** on a fresh Supabase/PostgreSQL project before starting the app, replacing `<STRONG_RANDOM_PASSWORD>` with a generated secret stored only in Render env vars (`DB_PASSWORD`):

```sql
CREATE ROLE merqo_app WITH LOGIN PASSWORD '<STRONG_RANDOM_PASSWORD>'
  NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS;

GRANT CONNECT ON DATABASE postgres TO merqo_app;
GRANT USAGE ON SCHEMA public TO merqo_app;

-- Future migrations run by FLYWAY_USER will grant privileges automatically via
-- V19/V20 logic and ALTER DEFAULT PRIVILEGES, or apply explicitly once migrated:
GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO merqo_app;
GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO merqo_app;
GRANT EXECUTE ON ALL FUNCTIONS IN SCHEMA public TO merqo_app;
ALTER DEFAULT PRIVILEGES FOR ROLE postgres IN SCHEMA public
  GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO merqo_app;
ALTER DEFAULT PRIVILEGES FOR ROLE postgres IN SCHEMA public
  GRANT USAGE, SELECT ON SEQUENCES TO merqo_app;
```

Set **`FLYWAY_USER` / `FLYWAY_PASSWORD`** to `postgres.<PROJECT_REF>` (migration owner) and **`DB_USER` / `DB_PASSWORD`** to `merqo_app.<PROJECT_REF>` (app runtime role).

## 9. Isolation Verification Suite (`TenantIsolationIntegrationTest`)

Proven against real PostgreSQL RLS across two provisioned tenants (`A` and `B`):

- Every mapped `/api/v1/**` GET route called under `A` returns zero `B` markers (`JsonNode` whole-body inspection) and returns `404`/`403` when substituting `B`'s path IDs.
- All reports, CSV exports (`profit.csv`, `products.csv`), Action Center, Capital, Audit Logs, Payment History/Summary, and all 25 native-SQL repository methods return `A`-only numbers.
- Duplicate SKU, barcode, customer phone, human document numbers, external order IDs, and mobile wallet TrxIDs succeed independently across `A` and `B` while conflicting within the same tenant.
- 22 tampered cross-tenant write probes (FK/body IDs) and suspended sessions are rejected cleanly (`403`/`404`/`422`), and multi-threaded concurrent SKU + `NumberService` writes never leak or collide.
