-- ===========================================================================
-- Merqo V12: Procurement (suppliers, supplier categories & product links,
-- purchase orders, PO lines & status history, goods receipts & receipt lines,
-- and append-only supplier ledger entries).
--
-- Rules that shape this file:
--   * V1 to V11 are never edited. Everything new goes into this version.
--   * UUID keys, TIMESTAMPTZ timestamps stored in UTC.
--   * Human readable numbers from sequences: PO-000001, GRN-000001, LED-000001.
--   * Four tables are append-only via merqo_reject_append_only_mutation():
--     purchase_order_status_history, goods_receipts, goods_receipt_lines,
--     supplier_ledger_entries.
--   * Derived values are never stored: supplier balance, received quantity per
--     PO line, outstanding quantity, aging buckets, weighted average cost,
--     price change percentages, and on-order quantity.
--   * Money is NUMERIC(14,2). Quantities are whole integers.
--   * Compatible with Supabase PostgreSQL (no superuser-only extensions).
-- ===========================================================================

-- ---------------------------------------------------------------------------
-- Sequences for human readable PO, GRN, and Ledger numbers.
-- ---------------------------------------------------------------------------
CREATE SEQUENCE po_number_sequence START WITH 1 INCREMENT BY 1;
CREATE SEQUENCE goods_receipt_number_sequence START WITH 1 INCREMENT BY 1;
CREATE SEQUENCE supplier_ledger_number_sequence START WITH 1 INCREMENT BY 1;

-- ---------------------------------------------------------------------------
-- suppliers: mutable master data (deactivated, never deleted).
-- ---------------------------------------------------------------------------
CREATE TABLE suppliers (
    id                  UUID PRIMARY KEY,
    name                VARCHAR(160) NOT NULL,
    business_name       VARCHAR(200),
    contact_name        VARCHAR(160),
    phone               VARCHAR(40),
    whatsapp_number     VARCHAR(40),
    email               VARCHAR(160),
    address             TEXT,
    notes               TEXT,
    payment_terms_days  INT,
    is_active           BOOLEAN      NOT NULL DEFAULT TRUE,
    demo_key            VARCHAR(60),
    created_by          UUID         REFERENCES app_users (id),
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT ck_suppliers_payment_terms CHECK (
        payment_terms_days IS NULL OR (payment_terms_days >= 0 AND payment_terms_days <= 365)
    )
);

CREATE UNIQUE INDEX ux_suppliers_name_lower ON suppliers (lower(name));
CREATE UNIQUE INDEX ux_suppliers_demo_key ON suppliers (demo_key) WHERE demo_key IS NOT NULL;
CREATE INDEX ix_suppliers_active_name ON suppliers (is_active, lower(name));

COMMENT ON TABLE suppliers IS 'Suppliers master data. Deactivated, never deleted.';

-- ---------------------------------------------------------------------------
-- supplier_categories: categories supplied by each supplier.
-- ---------------------------------------------------------------------------
CREATE TABLE supplier_categories (
    supplier_id UUID NOT NULL REFERENCES suppliers (id),
    category_id UUID NOT NULL REFERENCES categories (id),
    PRIMARY KEY (supplier_id, category_id)
);

CREATE INDEX ix_supplier_categories_category ON supplier_categories (category_id);

COMMENT ON TABLE supplier_categories IS 'Categories supplied by a supplier.';

-- ---------------------------------------------------------------------------
-- supplier_variants: mutable supplier-to-variant product links.
-- ---------------------------------------------------------------------------
CREATE TABLE supplier_variants (
    id               UUID PRIMARY KEY,
    supplier_id      UUID          NOT NULL REFERENCES suppliers (id),
    variant_id       UUID          NOT NULL REFERENCES product_variants (id),
    supplier_sku     VARCHAR(80),
    agreed_unit_cost NUMERIC(14,2),
    lead_time_days   INT,
    is_preferred     BOOLEAN       NOT NULL DEFAULT FALSE,
    updated_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT ux_supplier_variants_pair UNIQUE (supplier_id, variant_id),
    CONSTRAINT ck_supplier_variants_cost CHECK (
        agreed_unit_cost IS NULL OR agreed_unit_cost >= 0
    ),
    CONSTRAINT ck_supplier_variants_lead_time CHECK (
        lead_time_days IS NULL OR (lead_time_days >= 0 AND lead_time_days <= 365)
    )
);

CREATE UNIQUE INDEX ux_supplier_variants_one_preferred
    ON supplier_variants (variant_id) WHERE is_preferred = TRUE;
CREATE INDEX ix_supplier_variants_variant ON supplier_variants (variant_id);

COMMENT ON TABLE supplier_variants IS 'Mutable supplier product links with agreed cost, lead time, and at most one preferred supplier per variant.';

-- ---------------------------------------------------------------------------
-- purchase_orders: mutable only while DRAFT (enforced in service).
-- ---------------------------------------------------------------------------
CREATE TABLE purchase_orders (
    id                      UUID PRIMARY KEY,
    po_number               VARCHAR(30)  NOT NULL,
    supplier_id             UUID         NOT NULL REFERENCES suppliers (id),
    destination_location_id UUID         NOT NULL REFERENCES locations (id),
    status                  VARCHAR(30)  NOT NULL,
    note                    TEXT,
    expected_date           DATE,
    source                  VARCHAR(20)  NOT NULL DEFAULT 'MANUAL',
    quick_idempotency_key   VARCHAR(120),
    quick_request_hash      VARCHAR(128),
    created_by              UUID         NOT NULL REFERENCES app_users (id),
    created_at              TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at              TIMESTAMPTZ  NOT NULL DEFAULT now(),
    approved_by             UUID         REFERENCES app_users (id),
    approved_at             TIMESTAMPTZ,
    sent_at                 TIMESTAMPTZ,
    sent_via                VARCHAR(20),
    closed_at               TIMESTAMPTZ,
    closed_note             TEXT,
    demo_key                VARCHAR(60),
    CONSTRAINT ux_purchase_orders_number UNIQUE (po_number),
    CONSTRAINT ck_purchase_orders_status CHECK (status IN (
        'DRAFT', 'APPROVED', 'SENT', 'PARTIALLY_RECEIVED',
        'RECEIVED', 'CLOSED_SHORT', 'CANCELLED'
    )),
    CONSTRAINT ck_purchase_orders_source CHECK (source IN ('MANUAL', 'QUICK', 'SUGGESTION')),
    CONSTRAINT ck_purchase_orders_sent_via CHECK (
        sent_via IS NULL OR sent_via IN ('WHATSAPP', 'CALL', 'OTHER')
    )
);

CREATE UNIQUE INDEX ux_purchase_orders_demo_key
    ON purchase_orders (demo_key) WHERE demo_key IS NOT NULL;
CREATE UNIQUE INDEX ux_purchase_orders_quick_idempotency
    ON purchase_orders (quick_idempotency_key) WHERE quick_idempotency_key IS NOT NULL;
CREATE INDEX ix_purchase_orders_supplier ON purchase_orders (supplier_id, created_at DESC);
CREATE INDEX ix_purchase_orders_destination ON purchase_orders (destination_location_id, status, created_at DESC);
CREATE INDEX ix_purchase_orders_status ON purchase_orders (status, created_at DESC);

COMMENT ON TABLE purchase_orders IS 'Supplier purchase orders. Mutable only while DRAFT.';

-- ---------------------------------------------------------------------------
-- purchase_order_lines: mutable only while parent PO is DRAFT.
-- ---------------------------------------------------------------------------
CREATE TABLE purchase_order_lines (
    id                    UUID PRIMARY KEY,
    purchase_order_id     UUID          NOT NULL REFERENCES purchase_orders (id) ON DELETE CASCADE,
    variant_id            UUID          NOT NULL REFERENCES product_variants (id),
    product_name_snapshot VARCHAR(160)  NOT NULL,
    sku_snapshot          VARCHAR(60)   NOT NULL,
    barcode_snapshot      VARCHAR(64),
    color_snapshot        VARCHAR(60),
    size_snapshot         VARCHAR(60),
    quantity_ordered      INT           NOT NULL,
    unit_cost             NUMERIC(14,2) NOT NULL,
    line_order            INT           NOT NULL DEFAULT 0,
    CONSTRAINT ux_purchase_order_lines_po_variant UNIQUE (purchase_order_id, variant_id),
    CONSTRAINT ck_purchase_order_lines_qty CHECK (quantity_ordered > 0),
    CONSTRAINT ck_purchase_order_lines_cost CHECK (unit_cost >= 0)
);

CREATE INDEX ix_purchase_order_lines_variant ON purchase_order_lines (variant_id);

COMMENT ON TABLE purchase_order_lines IS 'Purchase order line items with variant snapshots. Received quantity is derived from goods_receipt_lines.';

-- ---------------------------------------------------------------------------
-- purchase_order_status_history: append-only PO lifecycle log.
-- ---------------------------------------------------------------------------
CREATE TABLE purchase_order_status_history (
    id                UUID PRIMARY KEY,
    purchase_order_id UUID        NOT NULL REFERENCES purchase_orders (id),
    from_status       VARCHAR(30),
    to_status         VARCHAR(30) NOT NULL,
    changed_by        UUID        NOT NULL REFERENCES app_users (id),
    reason            VARCHAR(60),
    note              TEXT,
    created_at        TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX ix_po_status_history_po
    ON purchase_order_status_history (purchase_order_id, created_at ASC);

COMMENT ON TABLE purchase_order_status_history IS 'Append-only status transitions for purchase orders.';

CREATE TRIGGER trg_purchase_order_status_history_append_only
    BEFORE UPDATE OR DELETE ON purchase_order_status_history
    FOR EACH ROW EXECUTE FUNCTION merqo_reject_append_only_mutation();

-- ---------------------------------------------------------------------------
-- goods_receipts: append-only goods receiving headers.
-- ---------------------------------------------------------------------------
CREATE TABLE goods_receipts (
    id                UUID PRIMARY KEY,
    receipt_number    VARCHAR(30)   NOT NULL,
    purchase_order_id UUID          NOT NULL REFERENCES purchase_orders (id),
    supplier_id       UUID          NOT NULL REFERENCES suppliers (id),
    location_id       UUID          NOT NULL REFERENCES locations (id),
    challan_number    VARCHAR(80),
    note              TEXT,
    received_by       UUID          NOT NULL REFERENCES app_users (id),
    received_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    idempotency_key   VARCHAR(120)  NOT NULL,
    request_hash      VARCHAR(128)  NOT NULL,
    total_value       NUMERIC(14,2) NOT NULL,
    demo_key          VARCHAR(60),
    CONSTRAINT ux_goods_receipts_number UNIQUE (receipt_number),
    CONSTRAINT ux_goods_receipts_po_idempotency UNIQUE (purchase_order_id, idempotency_key),
    CONSTRAINT ck_goods_receipts_total CHECK (total_value >= 0)
);

CREATE UNIQUE INDEX ux_goods_receipts_supplier_challan
    ON goods_receipts (supplier_id, challan_number) WHERE challan_number IS NOT NULL;
CREATE UNIQUE INDEX ux_goods_receipts_demo_key
    ON goods_receipts (demo_key) WHERE demo_key IS NOT NULL;
CREATE INDEX ix_goods_receipts_po ON goods_receipts (purchase_order_id, received_at DESC);
CREATE INDEX ix_goods_receipts_supplier ON goods_receipts (supplier_id, received_at DESC);

COMMENT ON TABLE goods_receipts IS 'Append-only goods receipt notes (GRN) for purchase orders.';

CREATE TRIGGER trg_goods_receipts_append_only
    BEFORE UPDATE OR DELETE ON goods_receipts
    FOR EACH ROW EXECUTE FUNCTION merqo_reject_append_only_mutation();

-- ---------------------------------------------------------------------------
-- goods_receipt_lines: append-only per-line receipt records.
-- ---------------------------------------------------------------------------
CREATE TABLE goods_receipt_lines (
    id                    UUID PRIMARY KEY,
    goods_receipt_id      UUID          NOT NULL REFERENCES goods_receipts (id),
    purchase_order_line_id UUID         NOT NULL REFERENCES purchase_order_lines (id),
    variant_id            UUID          NOT NULL REFERENCES product_variants (id),
    product_name_snapshot VARCHAR(160)  NOT NULL,
    sku_snapshot          VARCHAR(60)   NOT NULL,
    barcode_snapshot      VARCHAR(64),
    color_snapshot        VARCHAR(60),
    size_snapshot         VARCHAR(60),
    quantity              INT           NOT NULL,
    unit_cost             NUMERIC(14,2) NOT NULL,
    po_unit_cost          NUMERIC(14,2) NOT NULL,
    price_changed_note    TEXT,
    over_receipt_note     TEXT,
    CONSTRAINT ck_goods_receipt_lines_qty CHECK (quantity > 0),
    CONSTRAINT ck_goods_receipt_lines_cost CHECK (unit_cost >= 0 AND po_unit_cost >= 0)
);

CREATE INDEX ix_goods_receipt_lines_receipt ON goods_receipt_lines (goods_receipt_id);
CREATE INDEX ix_goods_receipt_lines_po_line ON goods_receipt_lines (purchase_order_line_id);
CREATE INDEX ix_goods_receipt_lines_variant ON goods_receipt_lines (variant_id);

COMMENT ON TABLE goods_receipt_lines IS 'Append-only goods receipt line items with unit cost and PO cost snapshots.';

CREATE TRIGGER trg_goods_receipt_lines_append_only
    BEFORE UPDATE OR DELETE ON goods_receipt_lines
    FOR EACH ROW EXECUTE FUNCTION merqo_reject_append_only_mutation();

-- ---------------------------------------------------------------------------
-- supplier_ledger_entries: append-only financial ledger per supplier.
-- ---------------------------------------------------------------------------
CREATE TABLE supplier_ledger_entries (
    id                UUID PRIMARY KEY,
    entry_number      VARCHAR(30)   NOT NULL,
    supplier_id       UUID          NOT NULL REFERENCES suppliers (id),
    entry_type        VARCHAR(30)   NOT NULL,
    amount            NUMERIC(14,2) NOT NULL,
    entry_date        DATE          NOT NULL,
    purchase_order_id UUID          REFERENCES purchase_orders (id),
    goods_receipt_id  UUID          REFERENCES goods_receipts (id),
    method            VARCHAR(20),
    reference         VARCHAR(64),
    note              TEXT,
    idempotency_key   VARCHAR(120),
    request_hash      VARCHAR(128),
    created_by        UUID          NOT NULL REFERENCES app_users (id),
    created_at        TIMESTAMPTZ   NOT NULL DEFAULT now(),
    demo_key          VARCHAR(60),
    CONSTRAINT ux_supplier_ledger_entries_number UNIQUE (entry_number),
    CONSTRAINT ck_supplier_ledger_entries_type CHECK (entry_type IN (
        'PURCHASE', 'PAYMENT', 'ADJUSTMENT_DEBIT', 'ADJUSTMENT_CREDIT',
        'OPENING_PAYABLE', 'OPENING_ADVANCE'
    )),
    CONSTRAINT ck_supplier_ledger_entries_amount CHECK (amount > 0),
    CONSTRAINT ck_supplier_ledger_entries_method CHECK (
        method IS NULL OR method IN ('CASH', 'BANK', 'BKASH', 'NAGAD', 'OTHER')
    )
);

CREATE UNIQUE INDEX ux_supplier_ledger_purchase_receipt
    ON supplier_ledger_entries (goods_receipt_id)
    WHERE entry_type = 'PURCHASE' AND goods_receipt_id IS NOT NULL;
CREATE UNIQUE INDEX ux_supplier_ledger_supplier_idempotency
    ON supplier_ledger_entries (supplier_id, idempotency_key)
    WHERE idempotency_key IS NOT NULL;
CREATE UNIQUE INDEX ux_supplier_ledger_payment_ref
    ON supplier_ledger_entries (supplier_id, method, reference)
    WHERE entry_type = 'PAYMENT' AND reference IS NOT NULL;
CREATE UNIQUE INDEX ux_supplier_ledger_opening_balance
    ON supplier_ledger_entries (supplier_id)
    WHERE entry_type IN ('OPENING_PAYABLE', 'OPENING_ADVANCE');
CREATE UNIQUE INDEX ux_supplier_ledger_demo_key
    ON supplier_ledger_entries (demo_key) WHERE demo_key IS NOT NULL;
CREATE INDEX ix_supplier_ledger_supplier_date
    ON supplier_ledger_entries (supplier_id, entry_date DESC, created_at DESC);

COMMENT ON TABLE supplier_ledger_entries IS 'Append-only supplier ledger. Balances and payables aging are always derived from these rows.';

CREATE TRIGGER trg_supplier_ledger_entries_append_only
    BEFORE UPDATE OR DELETE ON supplier_ledger_entries
    FOR EACH ROW EXECUTE FUNCTION merqo_reject_append_only_mutation();
