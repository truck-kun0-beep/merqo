-- ===========================================================================
-- Merqo Phase 8: Editable costs, allocation, capital entries, COGS snapshots,
-- and reporting indexes.
-- Supabase/PostgreSQL 17 compatible.
-- ===========================================================================

-- ---------------------------------------------------------------------------
-- 1. Mutable master table of cost categories + 10 seeded defaults
-- ---------------------------------------------------------------------------
CREATE TABLE cost_categories (
    id          UUID         PRIMARY KEY,
    code        VARCHAR(40)  NOT NULL UNIQUE,
    label       VARCHAR(120) NOT NULL,
    kind        VARCHAR(20)  NOT NULL CHECK (kind IN ('FIXED', 'VARIABLE')),
    is_active   BOOLEAN      NOT NULL DEFAULT TRUE,
    is_system   BOOLEAN      NOT NULL DEFAULT FALSE,
    sort_order  INTEGER      NOT NULL DEFAULT 100,
    created_at  TIMESTAMPTZ  NOT NULL,
    updated_at  TIMESTAMPTZ  NOT NULL
);

INSERT INTO cost_categories (id, code, label, kind, is_active, is_system, sort_order, created_at, updated_at)
VALUES
    ('80000000-0000-4000-8000-000000000001', 'RENT', 'Rent', 'FIXED', TRUE, TRUE, 10, TIMESTAMPTZ '2026-01-01T00:00:00Z', TIMESTAMPTZ '2026-01-01T00:00:00Z'),
    ('80000000-0000-4000-8000-000000000002', 'MANAGER_PAY', 'Manager Pay', 'FIXED', TRUE, TRUE, 20, TIMESTAMPTZ '2026-01-01T00:00:00Z', TIMESTAMPTZ '2026-01-01T00:00:00Z'),
    ('80000000-0000-4000-8000-000000000003', 'STAFF_PAY', 'Staff Pay', 'FIXED', TRUE, TRUE, 30, TIMESTAMPTZ '2026-01-01T00:00:00Z', TIMESTAMPTZ '2026-01-01T00:00:00Z'),
    ('80000000-0000-4000-8000-000000000004', 'ELECTRICITY', 'Electricity', 'VARIABLE', TRUE, TRUE, 40, TIMESTAMPTZ '2026-01-01T00:00:00Z', TIMESTAMPTZ '2026-01-01T00:00:00Z'),
    ('80000000-0000-4000-8000-000000000005', 'INTERNET', 'Internet', 'VARIABLE', TRUE, TRUE, 50, TIMESTAMPTZ '2026-01-01T00:00:00Z', TIMESTAMPTZ '2026-01-01T00:00:00Z'),
    ('80000000-0000-4000-8000-000000000006', 'WATER', 'Water', 'VARIABLE', TRUE, TRUE, 60, TIMESTAMPTZ '2026-01-01T00:00:00Z', TIMESTAMPTZ '2026-01-01T00:00:00Z'),
    ('80000000-0000-4000-8000-000000000007', 'PACKAGING', 'Packaging', 'VARIABLE', TRUE, TRUE, 70, TIMESTAMPTZ '2026-01-01T00:00:00Z', TIMESTAMPTZ '2026-01-01T00:00:00Z'),
    ('80000000-0000-4000-8000-000000000008', 'TRANSPORT', 'Transport', 'VARIABLE', TRUE, TRUE, 80, TIMESTAMPTZ '2026-01-01T00:00:00Z', TIMESTAMPTZ '2026-01-01T00:00:00Z'),
    ('80000000-0000-4000-8000-000000000009', 'MARKETING', 'Marketing', 'VARIABLE', TRUE, TRUE, 90, TIMESTAMPTZ '2026-01-01T00:00:00Z', TIMESTAMPTZ '2026-01-01T00:00:00Z'),
    ('80000000-0000-4000-8000-000000000010', 'OTHER', 'Other', 'VARIABLE', TRUE, TRUE, 100, TIMESTAMPTZ '2026-01-01T00:00:00Z', TIMESTAMPTZ '2026-01-01T00:00:00Z')
ON CONFLICT (code) DO NOTHING;

-- ---------------------------------------------------------------------------
-- 2. Append-only monthly cost entries
-- ---------------------------------------------------------------------------
CREATE TABLE cost_entry_versions (
    id           UUID           PRIMARY KEY,
    location_id  UUID           NULL REFERENCES locations(id),
    category_id  UUID           NOT NULL REFERENCES cost_categories(id),
    employee_id  UUID           NULL REFERENCES app_users(id),
    month        DATE           NOT NULL CHECK (EXTRACT(DAY FROM month) = 1),
    amount       NUMERIC(14,2)  NOT NULL CHECK (amount >= 0),
    note         TEXT           NULL,
    set_by       UUID           NULL REFERENCES app_users(id),
    set_at       TIMESTAMPTZ    NOT NULL,
    seq          BIGINT         GENERATED ALWAYS AS IDENTITY NOT NULL
);

CREATE INDEX ix_cost_entry_versions_cell
    ON cost_entry_versions (location_id, category_id, employee_id, month, seq DESC);
CREATE INDEX ix_cost_entry_versions_month
    ON cost_entry_versions (month, seq DESC);

CREATE TRIGGER trg_cost_entry_versions_append_only
    BEFORE UPDATE OR DELETE ON cost_entry_versions
    FOR EACH ROW EXECUTE FUNCTION merqo_reject_append_only_mutation();

-- ---------------------------------------------------------------------------
-- 3. Append-only effective-dated cost schedules
-- ---------------------------------------------------------------------------
CREATE TABLE cost_schedule_versions (
    id               UUID           PRIMARY KEY,
    location_id      UUID           NULL REFERENCES locations(id),
    category_id      UUID           NOT NULL REFERENCES cost_categories(id),
    employee_id      UUID           NULL REFERENCES app_users(id),
    effective_month  DATE           NOT NULL CHECK (EXTRACT(DAY FROM effective_month) = 1),
    amount           NUMERIC(14,2)  NOT NULL CHECK (amount >= 0),
    note             TEXT           NULL,
    set_by           UUID           NULL REFERENCES app_users(id),
    set_at           TIMESTAMPTZ    NOT NULL,
    seq              BIGINT         GENERATED ALWAYS AS IDENTITY NOT NULL
);

CREATE INDEX ix_cost_schedule_versions_cell
    ON cost_schedule_versions (location_id, category_id, employee_id, effective_month DESC, seq DESC);

CREATE TRIGGER trg_cost_schedule_versions_append_only
    BEFORE UPDATE OR DELETE ON cost_schedule_versions
    FOR EACH ROW EXECUTE FUNCTION merqo_reject_append_only_mutation();

-- ---------------------------------------------------------------------------
-- 4. Append-only central allocation rule versions & custom shares
-- ---------------------------------------------------------------------------
CREATE TABLE allocation_rule_versions (
    id               UUID         PRIMARY KEY,
    effective_month  DATE         NOT NULL CHECK (EXTRACT(DAY FROM effective_month) = 1),
    method           VARCHAR(30)  NOT NULL CHECK (method IN ('EQUAL', 'BY_SALES', 'CUSTOM_PERCENT')),
    note             TEXT         NULL,
    set_by           UUID         NULL REFERENCES app_users(id),
    set_at           TIMESTAMPTZ  NOT NULL,
    seq              BIGINT       GENERATED ALWAYS AS IDENTITY NOT NULL
);

CREATE INDEX ix_allocation_rule_versions_month
    ON allocation_rule_versions (effective_month DESC, seq DESC);

CREATE TRIGGER trg_allocation_rule_versions_append_only
    BEFORE UPDATE OR DELETE ON allocation_rule_versions
    FOR EACH ROW EXECUTE FUNCTION merqo_reject_append_only_mutation();

CREATE TABLE allocation_rule_shares (
    id           UUID          PRIMARY KEY,
    rule_id      UUID          NOT NULL REFERENCES allocation_rule_versions(id),
    location_id  UUID          NOT NULL REFERENCES locations(id),
    percent      NUMERIC(5,2)  NOT NULL CHECK (percent >= 0 AND percent <= 100),
    CONSTRAINT uk_allocation_rule_shares_loc UNIQUE (rule_id, location_id)
);

CREATE INDEX ix_allocation_rule_shares_rule
    ON allocation_rule_shares (rule_id);

CREATE TRIGGER trg_allocation_rule_shares_append_only
    BEFORE UPDATE OR DELETE ON allocation_rule_shares
    FOR EACH ROW EXECUTE FUNCTION merqo_reject_append_only_mutation();

-- ---------------------------------------------------------------------------
-- 5. Append-only owner capital entries (investments & withdrawals)
-- ---------------------------------------------------------------------------
CREATE TABLE capital_entries (
    id          UUID           PRIMARY KEY,
    entry_type  VARCHAR(20)    NOT NULL CHECK (entry_type IN ('INVESTMENT', 'WITHDRAWAL')),
    amount      NUMERIC(14,2)  NOT NULL CHECK (amount > 0),
    entry_date  DATE           NOT NULL,
    note        TEXT           NOT NULL CHECK (length(btrim(note)) > 0),
    set_by      UUID           NULL REFERENCES app_users(id),
    set_at      TIMESTAMPTZ    NOT NULL
);

CREATE INDEX ix_capital_entries_date
    ON capital_entries (entry_date DESC, set_at DESC);

CREATE TRIGGER trg_capital_entries_append_only
    BEFORE UPDATE OR DELETE ON capital_entries
    FOR EACH ROW EXECUTE FUNCTION merqo_reject_append_only_mutation();

-- ---------------------------------------------------------------------------
-- 6. Online/manual order line COGS snapshot + reporting fact-query indexes
-- ---------------------------------------------------------------------------
ALTER TABLE order_lines
    ADD COLUMN unit_cost_snapshot NUMERIC(14,2) NULL;

CREATE INDEX ix_order_lines_snapshot_null
    ON order_lines (order_id) WHERE unit_cost_snapshot IS NULL;

CREATE INDEX ix_order_status_history_status_created
    ON order_status_history (to_status, created_at DESC);

CREATE INDEX ix_stock_movements_type_created
    ON stock_movements (movement_type, created_at DESC);

CREATE INDEX ix_sale_returns_created
    ON sale_returns (created_at DESC);
