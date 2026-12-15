-- ===========================================================================
-- Merqo Phase 12 Slice B: Multi-tenant schema migration, per-business
-- uniqueness, business_counters seed, and PostgreSQL Row Level Security.
--
-- Rules:
--   * Default business UUID: 00000000-0000-0000-0000-000000000001.
--   * Backfill uses ADD COLUMN ... NOT NULL DEFAULT '<default>' + DROP DEFAULT
--     so append-only BEFORE UPDATE triggers do not fire.
--   * All non-PK unique constraints/indexes on tenant tables are prefixed with
--     business_id (global pre-auth uniqueness lives in login_directory and
--     integration_key_directory).
--   * RLS policies use NULLIF(current_setting('app.business_id', true), '')::uuid
--     so unset, empty string, and RESET sessions all yield NULL and fail closed.
-- ===========================================================================

-- ---------------------------------------------------------------------------
-- 1. Seed default business so pre-existing rows (including V3 templates &
--    V17 cost_categories) bind without UPDATEs or trigger violations.
-- ---------------------------------------------------------------------------
INSERT INTO businesses (id, name, slug, status, plan_code, trial_ends_at, is_demo, created_at)
VALUES (
    '00000000-0000-0000-0000-000000000001',
    'My Business',
    'my-business',
    'ACTIVE',
    'TRIAL',
    NULL,
    FALSE,
    now()
)
ON CONFLICT (id) DO NOTHING;

-- ---------------------------------------------------------------------------
-- 2. Add business_id NOT NULL DEFAULT '<default>' then DROP DEFAULT on all
--    76 remaining tenant-owned tables (business_counters already has it).
-- ---------------------------------------------------------------------------
DO $$
DECLARE
    v_default_biz CONSTANT uuid := '00000000-0000-0000-0000-000000000001';
    v_table text;
    v_tables text[] := ARRAY[
        'allocation_rule_shares',
        'allocation_rule_versions',
        'app_users',
        'approval_tokens',
        'audit_logs',
        'brands',
        'capital_entries',
        'cash_sessions',
        'categories',
        'cod_collections',
        'cost_categories',
        'cost_entry_versions',
        'cost_schedule_versions',
        'courier_booking_attempts',
        'courier_locations',
        'courier_settlement_lines',
        'courier_settlements',
        'customers',
        'goods_receipt_lines',
        'goods_receipts',
        'integration_clients',
        'integration_inbox',
        'inventory_balances',
        'inventory_policies',
        'location_assignments',
        'locations',
        'manager_delegations',
        'mock_courier_state',
        'mock_provider_transactions',
        'order_call_logs',
        'order_lines',
        'order_payments',
        'order_status_history',
        'orders',
        'payment_decisions',
        'permission_templates',
        'pin_attempts',
        'product_variants',
        'products',
        'promotion_locations',
        'promotion_variants',
        'promotions',
        'purchase_order_lines',
        'purchase_order_status_history',
        'purchase_orders',
        'receipt_reprints',
        'refund_events',
        'refund_requests',
        'sale_lines',
        'sale_payments',
        'sale_return_lines',
        'sale_returns',
        'sales',
        'settings',
        'shipment_events',
        'shipment_return_closures',
        'shipment_return_receipts',
        'shipments',
        'stock_adjustment_lines',
        'stock_adjustments',
        'stock_count_lines',
        'stock_counts',
        'stock_movements',
        'stock_transfer_items',
        'stock_transfers',
        'supplier_categories',
        'supplier_ledger_entries',
        'supplier_variants',
        'suppliers',
        'template_permissions',
        'transfer_status_history',
        'user_permission_overrides',
        'user_templates',
        'variant_barcodes',
        'variant_cost_history',
        'variant_price_history'
    ];
BEGIN
    FOREACH v_table IN ARRAY v_tables LOOP
        EXECUTE format(
            'ALTER TABLE %I ADD COLUMN business_id UUID NOT NULL DEFAULT %L REFERENCES businesses (id)',
            v_table,
            v_default_biz::text
        );
        EXECUTE format(
            'ALTER TABLE %I ALTER COLUMN business_id DROP DEFAULT',
            v_table
        );
    END LOOP;
END $$;

-- ---------------------------------------------------------------------------
-- 3. Rewrite all 23 unique constraints and 80 standalone unique indexes on
--    tenant tables to prefix with business_id.
-- ---------------------------------------------------------------------------

-- allocation_rule_shares
ALTER TABLE allocation_rule_shares DROP CONSTRAINT uk_allocation_rule_shares_loc;
ALTER TABLE allocation_rule_shares ADD CONSTRAINT uk_allocation_rule_shares_loc UNIQUE (business_id, rule_id, location_id);

-- app_users
ALTER TABLE app_users DROP CONSTRAINT uk_app_users_email;
ALTER TABLE app_users ADD CONSTRAINT uk_app_users_email UNIQUE (business_id, email);
DROP INDEX ux_app_users_demo_key;
CREATE UNIQUE INDEX ux_app_users_demo_key ON app_users (business_id, demo_key) WHERE demo_key IS NOT NULL;
DROP INDEX ux_app_users_email_lower;
CREATE UNIQUE INDEX ux_app_users_email_lower ON app_users (business_id, lower(email)) WHERE email IS NOT NULL;
DROP INDEX ux_app_users_employee_code;
CREATE UNIQUE INDEX ux_app_users_employee_code ON app_users (business_id, employee_code) WHERE employee_code IS NOT NULL;
DROP INDEX ux_app_users_single_owner;
CREATE UNIQUE INDEX ux_app_users_single_owner ON app_users (business_id, account_type) WHERE account_type = 'OWNER';
DROP INDEX ux_app_users_username;
CREATE UNIQUE INDEX ux_app_users_username ON app_users (business_id, username);

-- approval_tokens
DROP INDEX ux_approval_tokens_hash;
CREATE UNIQUE INDEX ux_approval_tokens_hash ON approval_tokens (business_id, token_hash);

-- brands
DROP INDEX ux_brands_demo_key;
CREATE UNIQUE INDEX ux_brands_demo_key ON brands (business_id, demo_key) WHERE demo_key IS NOT NULL;
DROP INDEX ux_brands_name_lower;
CREATE UNIQUE INDEX ux_brands_name_lower ON brands (business_id, lower(name));

-- cash_sessions
DROP INDEX ux_cash_sessions_demo_key;
CREATE UNIQUE INDEX ux_cash_sessions_demo_key ON cash_sessions (business_id, demo_key) WHERE demo_key IS NOT NULL;
DROP INDEX ux_cash_sessions_number;
CREATE UNIQUE INDEX ux_cash_sessions_number ON cash_sessions (business_id, session_number);
DROP INDEX ux_cash_sessions_one_open_per_cashier;
CREATE UNIQUE INDEX ux_cash_sessions_one_open_per_cashier ON cash_sessions (business_id, cashier_id) WHERE status = 'OPEN';

-- categories
DROP INDEX ux_categories_demo_key;
CREATE UNIQUE INDEX ux_categories_demo_key ON categories (business_id, demo_key) WHERE demo_key IS NOT NULL;
DROP INDEX ux_categories_sibling_name;
CREATE UNIQUE INDEX ux_categories_sibling_name ON categories (business_id, COALESCE(parent_id, '00000000-0000-0000-0000-000000000000'::uuid), lower(name));

-- cod_collections
DROP INDEX ux_cod_collections_auto_shipment;
CREATE UNIQUE INDEX ux_cod_collections_auto_shipment ON cod_collections (business_id, shipment_id) WHERE source = 'AUTO_DELIVERY' AND shipment_id IS NOT NULL;
DROP INDEX ux_cod_collections_demo_key;
CREATE UNIQUE INDEX ux_cod_collections_demo_key ON cod_collections (business_id, demo_key) WHERE demo_key IS NOT NULL;

-- cost_categories
ALTER TABLE cost_categories DROP CONSTRAINT cost_categories_code_key;
ALTER TABLE cost_categories ADD CONSTRAINT cost_categories_code_key UNIQUE (business_id, code);

-- courier_booking_attempts
ALTER TABLE courier_booking_attempts DROP CONSTRAINT ux_courier_booking_attempts_order_key;
ALTER TABLE courier_booking_attempts ADD CONSTRAINT ux_courier_booking_attempts_order_key UNIQUE (business_id, order_id, idempotency_key);
DROP INDEX ux_courier_booking_attempts_open;
CREATE UNIQUE INDEX ux_courier_booking_attempts_open ON courier_booking_attempts (business_id, order_id) WHERE state IN ('REQUESTED', 'UNKNOWN');

-- courier_locations
ALTER TABLE courier_locations DROP CONSTRAINT ux_courier_locations_courier_kind_external;
ALTER TABLE courier_locations ADD CONSTRAINT ux_courier_locations_courier_kind_external UNIQUE (business_id, courier, kind, external_id);

-- courier_settlement_lines
ALTER TABLE courier_settlement_lines DROP CONSTRAINT ux_courier_settlement_lines_settlement_order;
ALTER TABLE courier_settlement_lines ADD CONSTRAINT ux_courier_settlement_lines_settlement_order UNIQUE (business_id, settlement_id, order_id);

-- courier_settlements
ALTER TABLE courier_settlements DROP CONSTRAINT ux_courier_settlements_courier_ref;
ALTER TABLE courier_settlements ADD CONSTRAINT ux_courier_settlements_courier_ref UNIQUE (business_id, courier, reference);
DROP INDEX ux_courier_settlements_demo_key;
CREATE UNIQUE INDEX ux_courier_settlements_demo_key ON courier_settlements (business_id, demo_key) WHERE demo_key IS NOT NULL;
DROP INDEX ux_courier_settlements_number;
CREATE UNIQUE INDEX ux_courier_settlements_number ON courier_settlements (business_id, settlement_number);

-- customers
DROP INDEX ux_customers_normalized_phone;
CREATE UNIQUE INDEX ux_customers_normalized_phone ON customers (business_id, normalized_phone);

-- goods_receipts
ALTER TABLE goods_receipts DROP CONSTRAINT ux_goods_receipts_number;
ALTER TABLE goods_receipts ADD CONSTRAINT ux_goods_receipts_number UNIQUE (business_id, receipt_number);
ALTER TABLE goods_receipts DROP CONSTRAINT ux_goods_receipts_po_idempotency;
ALTER TABLE goods_receipts ADD CONSTRAINT ux_goods_receipts_po_idempotency UNIQUE (business_id, purchase_order_id, idempotency_key);
DROP INDEX ux_goods_receipts_demo_key;
CREATE UNIQUE INDEX ux_goods_receipts_demo_key ON goods_receipts (business_id, demo_key) WHERE demo_key IS NOT NULL;
DROP INDEX ux_goods_receipts_supplier_challan;
CREATE UNIQUE INDEX ux_goods_receipts_supplier_challan ON goods_receipts (business_id, supplier_id, challan_number) WHERE challan_number IS NOT NULL;

-- integration_clients
DROP INDEX ux_integration_clients_demo_key;
CREATE UNIQUE INDEX ux_integration_clients_demo_key ON integration_clients (business_id, demo_key) WHERE demo_key IS NOT NULL;
DROP INDEX ux_integration_clients_key_id;
CREATE UNIQUE INDEX ux_integration_clients_key_id ON integration_clients (business_id, key_id);

-- integration_inbox
DROP INDEX ux_integration_inbox_client_external;
CREATE UNIQUE INDEX ux_integration_inbox_client_external ON integration_inbox (business_id, client_id, external_order_id);

-- inventory_balances
DROP INDEX ux_inventory_balances_pair;
CREATE UNIQUE INDEX ux_inventory_balances_pair ON inventory_balances (business_id, location_id, variant_id);

-- inventory_policies
DROP INDEX ux_inventory_policies_pair;
CREATE UNIQUE INDEX ux_inventory_policies_pair ON inventory_policies (business_id, location_id, variant_id);

-- location_assignments
DROP INDEX ux_location_assignments_active_manager;
CREATE UNIQUE INDEX ux_location_assignments_active_manager ON location_assignments (business_id, location_id) WHERE ended_at IS NULL AND assignment_type = 'MANAGER';
DROP INDEX ux_location_assignments_active_pair;
CREATE UNIQUE INDEX ux_location_assignments_active_pair ON location_assignments (business_id, user_id, location_id) WHERE ended_at IS NULL;

-- locations
ALTER TABLE locations DROP CONSTRAINT uk_locations_code;
ALTER TABLE locations ADD CONSTRAINT uk_locations_code UNIQUE (business_id, code);
DROP INDEX ux_locations_single_online;
CREATE UNIQUE INDEX ux_locations_single_online ON locations (business_id, is_online_fulfillment) WHERE is_online_fulfillment = TRUE AND is_active = TRUE;

-- mock_courier_state
ALTER TABLE mock_courier_state DROP CONSTRAINT ux_mock_courier_state_consignment;
ALTER TABLE mock_courier_state ADD CONSTRAINT ux_mock_courier_state_consignment UNIQUE (business_id, consignment_id);
DROP INDEX ux_mock_courier_state_demo_key;
CREATE UNIQUE INDEX ux_mock_courier_state_demo_key ON mock_courier_state (business_id, demo_key) WHERE demo_key IS NOT NULL;
DROP INDEX ux_mock_courier_state_merchant_ref;
CREATE UNIQUE INDEX ux_mock_courier_state_merchant_ref ON mock_courier_state (business_id, courier, merchant_ref) WHERE merchant_ref IS NOT NULL;

-- mock_provider_transactions
ALTER TABLE mock_provider_transactions DROP CONSTRAINT ux_mock_provider_tx_method_ref;
ALTER TABLE mock_provider_transactions ADD CONSTRAINT ux_mock_provider_tx_method_ref UNIQUE (business_id, method, reference);

-- order_call_logs
DROP INDEX ux_order_call_logs_attempt;
CREATE UNIQUE INDEX ux_order_call_logs_attempt ON order_call_logs (business_id, order_id, attempt_number);

-- order_lines
DROP INDEX ux_order_lines_index;
CREATE UNIQUE INDEX ux_order_lines_index ON order_lines (business_id, order_id, line_index);

-- order_payments
DROP INDEX ux_order_payments_demo_key;
CREATE UNIQUE INDEX ux_order_payments_demo_key ON order_payments (business_id, demo_key) WHERE demo_key IS NOT NULL;
DROP INDEX ux_order_payments_number;
CREATE UNIQUE INDEX ux_order_payments_number ON order_payments (business_id, payment_number);

-- orders
DROP INDEX ux_orders_client_external;
CREATE UNIQUE INDEX ux_orders_client_external ON orders (business_id, integration_client_id, external_order_id) WHERE integration_client_id IS NOT NULL AND external_order_id IS NOT NULL;
DROP INDEX ux_orders_demo_key;
CREATE UNIQUE INDEX ux_orders_demo_key ON orders (business_id, demo_key) WHERE demo_key IS NOT NULL;
DROP INDEX ux_orders_number;
CREATE UNIQUE INDEX ux_orders_number ON orders (business_id, order_number);

-- payment_decisions
ALTER TABLE payment_decisions DROP CONSTRAINT ux_payment_decisions_payment;
ALTER TABLE payment_decisions ADD CONSTRAINT ux_payment_decisions_payment UNIQUE (business_id, payment_id);

-- permission_templates
ALTER TABLE permission_templates DROP CONSTRAINT uk_permission_templates_code;
ALTER TABLE permission_templates ADD CONSTRAINT uk_permission_templates_code UNIQUE (business_id, code);

-- product_variants
DROP INDEX ux_product_variants_attribute_combination;
CREATE UNIQUE INDEX ux_product_variants_attribute_combination ON product_variants (business_id, product_id, lower(COALESCE(color, '')), lower(COALESCE(size, '')), lower(COALESCE(other_attribute, '')));
DROP INDEX ux_product_variants_demo_key;
CREATE UNIQUE INDEX ux_product_variants_demo_key ON product_variants (business_id, demo_key) WHERE demo_key IS NOT NULL;
DROP INDEX ux_product_variants_sku_lower;
CREATE UNIQUE INDEX ux_product_variants_sku_lower ON product_variants (business_id, lower(sku));

-- products
DROP INDEX ux_products_code_lower;
CREATE UNIQUE INDEX ux_products_code_lower ON products (business_id, lower(product_code));
DROP INDEX ux_products_demo_key;
CREATE UNIQUE INDEX ux_products_demo_key ON products (business_id, demo_key) WHERE demo_key IS NOT NULL;

-- promotions
DROP INDEX ux_promotions_demo_key;
CREATE UNIQUE INDEX ux_promotions_demo_key ON promotions (business_id, demo_key) WHERE demo_key IS NOT NULL;

-- purchase_order_lines
ALTER TABLE purchase_order_lines DROP CONSTRAINT ux_purchase_order_lines_po_variant;
ALTER TABLE purchase_order_lines ADD CONSTRAINT ux_purchase_order_lines_po_variant UNIQUE (business_id, purchase_order_id, variant_id);

-- purchase_orders
ALTER TABLE purchase_orders DROP CONSTRAINT ux_purchase_orders_number;
ALTER TABLE purchase_orders ADD CONSTRAINT ux_purchase_orders_number UNIQUE (business_id, po_number);
DROP INDEX ux_purchase_orders_demo_key;
CREATE UNIQUE INDEX ux_purchase_orders_demo_key ON purchase_orders (business_id, demo_key) WHERE demo_key IS NOT NULL;
DROP INDEX ux_purchase_orders_quick_idempotency;
CREATE UNIQUE INDEX ux_purchase_orders_quick_idempotency ON purchase_orders (business_id, quick_idempotency_key) WHERE quick_idempotency_key IS NOT NULL;

-- refund_events
ALTER TABLE refund_events DROP CONSTRAINT ux_refund_events_refund_type;
ALTER TABLE refund_events ADD CONSTRAINT ux_refund_events_refund_type UNIQUE (business_id, refund_id, event_type);
DROP INDEX ux_refund_events_payout_ref;
CREATE UNIQUE INDEX ux_refund_events_payout_ref ON refund_events (business_id, payout_method, payout_reference) WHERE payout_reference IS NOT NULL;

-- refund_requests
DROP INDEX ux_refund_requests_demo_key;
CREATE UNIQUE INDEX ux_refund_requests_demo_key ON refund_requests (business_id, demo_key) WHERE demo_key IS NOT NULL;
DROP INDEX ux_refund_requests_number;
CREATE UNIQUE INDEX ux_refund_requests_number ON refund_requests (business_id, refund_number);

-- sale_lines
DROP INDEX ux_sale_lines_order;
CREATE UNIQUE INDEX ux_sale_lines_order ON sale_lines (business_id, sale_id, line_index);

-- sale_payments
DROP INDEX ux_sale_payments_sale;
CREATE UNIQUE INDEX ux_sale_payments_sale ON sale_payments (business_id, sale_id);
DROP INDEX ux_sale_payments_trx_id;
CREATE UNIQUE INDEX ux_sale_payments_trx_id ON sale_payments (business_id, method, reference) WHERE reference IS NOT NULL AND method IN ('BKASH', 'NAGAD');

-- sale_return_lines
DROP INDEX ux_sale_return_lines_pair;
CREATE UNIQUE INDEX ux_sale_return_lines_pair ON sale_return_lines (business_id, sale_return_id, sale_line_id);

-- sale_returns
DROP INDEX ux_sale_returns_demo_key;
CREATE UNIQUE INDEX ux_sale_returns_demo_key ON sale_returns (business_id, demo_key) WHERE demo_key IS NOT NULL;
DROP INDEX ux_sale_returns_idempotency;
CREATE UNIQUE INDEX ux_sale_returns_idempotency ON sale_returns (business_id, created_by, idempotency_key);
DROP INDEX ux_sale_returns_number;
CREATE UNIQUE INDEX ux_sale_returns_number ON sale_returns (business_id, return_number);

-- sales
DROP INDEX ux_sales_demo_key;
CREATE UNIQUE INDEX ux_sales_demo_key ON sales (business_id, demo_key) WHERE demo_key IS NOT NULL;
DROP INDEX ux_sales_idempotency;
CREATE UNIQUE INDEX ux_sales_idempotency ON sales (business_id, cashier_id, idempotency_key);
DROP INDEX ux_sales_receipt_number;
CREATE UNIQUE INDEX ux_sales_receipt_number ON sales (business_id, receipt_number);

-- settings
ALTER TABLE settings DROP CONSTRAINT uk_settings_key;
ALTER TABLE settings ADD CONSTRAINT uk_settings_key UNIQUE (business_id, setting_key);

-- shipment_events
DROP INDEX ux_shipment_events_demo_key;
CREATE UNIQUE INDEX ux_shipment_events_demo_key ON shipment_events (business_id, demo_key) WHERE demo_key IS NOT NULL;

-- shipment_return_closures
ALTER TABLE shipment_return_closures DROP CONSTRAINT ux_shipment_return_closures_shipment;
ALTER TABLE shipment_return_closures ADD CONSTRAINT ux_shipment_return_closures_shipment UNIQUE (business_id, shipment_id);
DROP INDEX ux_shipment_return_closures_demo_key;
CREATE UNIQUE INDEX ux_shipment_return_closures_demo_key ON shipment_return_closures (business_id, demo_key) WHERE demo_key IS NOT NULL;

-- shipment_return_receipts
DROP INDEX ux_shipment_return_receipts_demo_key;
CREATE UNIQUE INDEX ux_shipment_return_receipts_demo_key ON shipment_return_receipts (business_id, demo_key) WHERE demo_key IS NOT NULL;

-- shipments
ALTER TABLE shipments DROP CONSTRAINT ux_shipments_courier_consignment;
ALTER TABLE shipments ADD CONSTRAINT ux_shipments_courier_consignment UNIQUE (business_id, courier, consignment_id);
ALTER TABLE shipments DROP CONSTRAINT ux_shipments_number;
ALTER TABLE shipments ADD CONSTRAINT ux_shipments_number UNIQUE (business_id, shipment_number);
DROP INDEX ux_shipments_demo_key;
CREATE UNIQUE INDEX ux_shipments_demo_key ON shipments (business_id, demo_key) WHERE demo_key IS NOT NULL;

-- stock_adjustments
DROP INDEX ux_stock_adjustments_number;
CREATE UNIQUE INDEX ux_stock_adjustments_number ON stock_adjustments (business_id, number);

-- stock_count_lines
DROP INDEX ux_stock_count_lines_pair;
CREATE UNIQUE INDEX ux_stock_count_lines_pair ON stock_count_lines (business_id, count_id, variant_id);

-- stock_counts
DROP INDEX ux_stock_counts_number;
CREATE UNIQUE INDEX ux_stock_counts_number ON stock_counts (business_id, number);

-- stock_transfer_items
DROP INDEX ux_stock_transfer_items_pair;
CREATE UNIQUE INDEX ux_stock_transfer_items_pair ON stock_transfer_items (business_id, transfer_id, variant_id);

-- stock_transfers
DROP INDEX ux_stock_transfers_demo_key;
CREATE UNIQUE INDEX ux_stock_transfers_demo_key ON stock_transfers (business_id, demo_key) WHERE demo_key IS NOT NULL;
DROP INDEX ux_stock_transfers_number;
CREATE UNIQUE INDEX ux_stock_transfers_number ON stock_transfers (business_id, number);

-- supplier_ledger_entries
ALTER TABLE supplier_ledger_entries DROP CONSTRAINT ux_supplier_ledger_entries_number;
ALTER TABLE supplier_ledger_entries ADD CONSTRAINT ux_supplier_ledger_entries_number UNIQUE (business_id, entry_number);
DROP INDEX ux_supplier_ledger_demo_key;
CREATE UNIQUE INDEX ux_supplier_ledger_demo_key ON supplier_ledger_entries (business_id, demo_key) WHERE demo_key IS NOT NULL;
DROP INDEX ux_supplier_ledger_opening_balance;
CREATE UNIQUE INDEX ux_supplier_ledger_opening_balance ON supplier_ledger_entries (business_id, supplier_id) WHERE entry_type IN ('OPENING_PAYABLE', 'OPENING_ADVANCE');
DROP INDEX ux_supplier_ledger_payment_ref;
CREATE UNIQUE INDEX ux_supplier_ledger_payment_ref ON supplier_ledger_entries (business_id, supplier_id, method, reference) WHERE entry_type = 'PAYMENT' AND reference IS NOT NULL;
DROP INDEX ux_supplier_ledger_purchase_receipt;
CREATE UNIQUE INDEX ux_supplier_ledger_purchase_receipt ON supplier_ledger_entries (business_id, goods_receipt_id) WHERE entry_type = 'PURCHASE' AND goods_receipt_id IS NOT NULL;
DROP INDEX ux_supplier_ledger_supplier_idempotency;
CREATE UNIQUE INDEX ux_supplier_ledger_supplier_idempotency ON supplier_ledger_entries (business_id, supplier_id, idempotency_key) WHERE idempotency_key IS NOT NULL;

-- supplier_variants
ALTER TABLE supplier_variants DROP CONSTRAINT ux_supplier_variants_pair;
ALTER TABLE supplier_variants ADD CONSTRAINT ux_supplier_variants_pair UNIQUE (business_id, supplier_id, variant_id);
DROP INDEX ux_supplier_variants_one_preferred;
CREATE UNIQUE INDEX ux_supplier_variants_one_preferred ON supplier_variants (business_id, variant_id) WHERE is_preferred = TRUE;

-- suppliers
DROP INDEX ux_suppliers_demo_key;
CREATE UNIQUE INDEX ux_suppliers_demo_key ON suppliers (business_id, demo_key) WHERE demo_key IS NOT NULL;
DROP INDEX ux_suppliers_name_lower;
CREATE UNIQUE INDEX ux_suppliers_name_lower ON suppliers (business_id, lower(name));

-- user_permission_overrides
DROP INDEX ux_user_permission_overrides;
CREATE UNIQUE INDEX ux_user_permission_overrides ON user_permission_overrides (business_id, user_id, permission, COALESCE(location_id, '00000000-0000-0000-0000-000000000000'::uuid));

-- variant_barcodes
DROP INDEX ux_variant_barcodes_barcode;
CREATE UNIQUE INDEX ux_variant_barcodes_barcode ON variant_barcodes (business_id, barcode);
DROP INDEX ux_variant_barcodes_one_primary;
CREATE UNIQUE INDEX ux_variant_barcodes_one_primary ON variant_barcodes (business_id, variant_id) WHERE kind = 'PRIMARY';

-- ---------------------------------------------------------------------------
-- 4. Ensure every tenant table (all 77) has at least one non-partial index
--    starting with business_id, has RLS enabled, and has the fail-closed
--    tenant isolation policy.
-- ---------------------------------------------------------------------------
DO $$
DECLARE
    v_schema text := current_schema();
    v_table text;
    v_tables text[] := ARRAY[
        'allocation_rule_shares',
        'allocation_rule_versions',
        'app_users',
        'approval_tokens',
        'audit_logs',
        'brands',
        'business_counters',
        'capital_entries',
        'cash_sessions',
        'categories',
        'cod_collections',
        'cost_categories',
        'cost_entry_versions',
        'cost_schedule_versions',
        'courier_booking_attempts',
        'courier_locations',
        'courier_settlement_lines',
        'courier_settlements',
        'customers',
        'goods_receipt_lines',
        'goods_receipts',
        'integration_clients',
        'integration_inbox',
        'inventory_balances',
        'inventory_policies',
        'location_assignments',
        'locations',
        'manager_delegations',
        'mock_courier_state',
        'mock_provider_transactions',
        'order_call_logs',
        'order_lines',
        'order_payments',
        'order_status_history',
        'orders',
        'payment_decisions',
        'permission_templates',
        'pin_attempts',
        'product_variants',
        'products',
        'promotion_locations',
        'promotion_variants',
        'promotions',
        'purchase_order_lines',
        'purchase_order_status_history',
        'purchase_orders',
        'receipt_reprints',
        'refund_events',
        'refund_requests',
        'sale_lines',
        'sale_payments',
        'sale_return_lines',
        'sale_returns',
        'sales',
        'settings',
        'shipment_events',
        'shipment_return_closures',
        'shipment_return_receipts',
        'shipments',
        'stock_adjustment_lines',
        'stock_adjustments',
        'stock_count_lines',
        'stock_counts',
        'stock_movements',
        'stock_transfer_items',
        'stock_transfers',
        'supplier_categories',
        'supplier_ledger_entries',
        'supplier_variants',
        'suppliers',
        'template_permissions',
        'transfer_status_history',
        'user_permission_overrides',
        'user_templates',
        'variant_barcodes',
        'variant_cost_history',
        'variant_price_history'
    ];
    v_has_biz_idx boolean;
BEGIN
    FOREACH v_table IN ARRAY v_tables LOOP
        SELECT EXISTS (
            SELECT 1
            FROM pg_index ix
            JOIN pg_class tbl ON tbl.oid = ix.indrelid
            JOIN pg_namespace n ON n.oid = tbl.relnamespace
            JOIN pg_attribute a ON a.attrelid = tbl.oid AND a.attname = 'business_id'
            WHERE n.nspname = v_schema
              AND tbl.relname = v_table
              AND ix.indisvalid
              AND ix.indpred IS NULL
              AND (ix.indkey::int2[])[0] = a.attnum
        ) INTO v_has_biz_idx;

        IF NOT v_has_biz_idx THEN
            EXECUTE format('CREATE INDEX %I ON %I (business_id)', 'ix_' || v_table || '_business_id', v_table);
        END IF;

        EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', v_table);
        EXECUTE format(
            'CREATE POLICY %I ON %I USING (business_id = NULLIF(current_setting(''app.business_id'', true), '''')::uuid) WITH CHECK (business_id = NULLIF(current_setting(''app.business_id'', true), '''')::uuid)',
            v_table || '_tenant_isolation',
            v_table
        );
    END LOOP;
END $$;

-- ---------------------------------------------------------------------------
-- 5. Seed per-business counters for the default business from existing
--    sequence values so newly minted numbers continue without collision.
-- ---------------------------------------------------------------------------
INSERT INTO business_counters (business_id, counter_name, value)
SELECT '00000000-0000-0000-0000-000000000001'::uuid,
       c.counter_name,
       COALESCE(
           (SELECT s.last_value
            FROM pg_sequences s
            WHERE s.schemaname = current_schema()
              AND s.sequencename = c.seq_name),
           0
       )
FROM (VALUES
    ('order_number', 'order_number_sequence'),
    ('receipt_number', 'receipt_number_sequence'),
    ('po_number', 'po_number_sequence'),
    ('goods_receipt_number', 'goods_receipt_number_sequence'),
    ('transfer_number', 'transfer_number_sequence'),
    ('count_number', 'count_number_sequence'),
    ('adjustment_number', 'adjustment_number_sequence'),
    ('refund_number', 'refund_number_sequence'),
    ('payment_number', 'payment_number_sequence'),
    ('shipment_number', 'shipment_number_sequence'),
    ('settlement_number', 'settlement_number_sequence'),
    ('supplier_ledger_number', 'supplier_ledger_number_sequence'),
    ('return_number', 'return_number_sequence'),
    ('cash_session_number', 'cash_session_number_sequence'),
    ('employee_code', 'employee_code_sequence')
) AS c(counter_name, seq_name)
ON CONFLICT (business_id, counter_name) DO NOTHING;

-- ---------------------------------------------------------------------------
-- 6. Re-apply privileges to merqo_app if the role exists.
-- ---------------------------------------------------------------------------
DO $$
DECLARE
    v_schema text := current_schema();
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'merqo_app') THEN
        EXECUTE format('GRANT USAGE ON SCHEMA %I TO merqo_app', v_schema);
        EXECUTE format('GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA %I TO merqo_app', v_schema);
        EXECUTE format('GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA %I TO merqo_app', v_schema);
        EXECUTE format('GRANT EXECUTE ON ALL FUNCTIONS IN SCHEMA %I TO merqo_app', v_schema);
    END IF;
END $$;
