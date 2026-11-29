-- ===========================================================================
-- Merqo V9: Courier shipments, shipment events, booking attempts, returns to
-- origin, and the cached courier location directory.
--
-- Rules that shape this file:
--   * V1 to V8 are never edited. Everything new goes into this version.
--   * UUID keys, TIMESTAMPTZ timestamps stored in UTC.
--   * Human readable numbers come from a sequence: SHP-000001.
--   * Four tables are append-only via merqo_reject_append_only_mutation():
--     shipments, shipment_events, shipment_return_receipts,
--     shipment_return_closures.
--   * Three tables are mutable on purpose. They hold operational state and not
--     business records: courier_booking_attempts, courier_locations and
--     mock_courier_state.
--   * Derived values are never stored: the current shipment status, the active
--     shipment, the outstanding return quantities and the COD balance with the
--     courier are all computed from the append-only rows.
--   * Money is NUMERIC(14,2). Quantities are whole integers.
--   * Compatible with Supabase PostgreSQL (no superuser-only extensions).
-- ===========================================================================

-- ---------------------------------------------------------------------------
-- Sequence for human readable shipment numbers (SHP-000001).
-- ---------------------------------------------------------------------------
CREATE SEQUENCE shipment_number_sequence START WITH 1 INCREMENT BY 1;

-- ---------------------------------------------------------------------------
-- courier_locations: the cached courier city / zone / area directory.
--
-- Mutable on purpose: it is a cache of what the courier told us, not a
-- business record. The cache is refreshed from the courier and never edited by
-- hand.
-- ---------------------------------------------------------------------------
CREATE TABLE courier_locations (
    id                  UUID PRIMARY KEY,
    courier             VARCHAR(20)   NOT NULL,
    kind                VARCHAR(10)   NOT NULL,
    external_id         VARCHAR(60)   NOT NULL,
    name                VARCHAR(160)  NOT NULL,
    parent_external_id  VARCHAR(60),
    refreshed_at        TIMESTAMPTZ    NOT NULL DEFAULT now(),
    CONSTRAINT ux_courier_locations_courier_kind_external
        UNIQUE (courier, kind, external_id),
    CONSTRAINT ck_courier_locations_courier CHECK (courier IN ('PATHAO', 'STEADFAST')),
    CONSTRAINT ck_courier_locations_kind CHECK (kind IN ('CITY', 'ZONE', 'AREA'))
);

CREATE INDEX ix_courier_locations_courier_kind ON courier_locations (courier, kind, name);

COMMENT ON TABLE courier_locations IS 'Mutable cache of the courier city/zone/area directory. Refreshed from the courier API.';

-- ---------------------------------------------------------------------------
-- shipments: the append-only booking record of one parcel.
--
-- A shipment is never edited. A rebooking creates a second shipment, so the
-- history of what was sent stays complete.
-- ---------------------------------------------------------------------------
CREATE TABLE shipments (
    id                UUID PRIMARY KEY,
    shipment_number   VARCHAR(30)    NOT NULL,
    order_id          UUID           NOT NULL REFERENCES orders (id),
    courier           VARCHAR(20)    NOT NULL,
    source            VARCHAR(10)    NOT NULL,
    consignment_id    VARCHAR(80)    NOT NULL,
    tracking_code     VARCHAR(80),
    merchant_ref      VARCHAR(60),
    recipient_name    VARCHAR(160)   NOT NULL,
    recipient_phone   VARCHAR(40)    NOT NULL,
    recipient_address TEXT           NOT NULL,
    city_id           VARCHAR(60),
    city_name         VARCHAR(160),
    zone_id           VARCHAR(60),
    zone_name         VARCHAR(160),
    area_id           VARCHAR(60),
    area_name         VARCHAR(160),
    cod_amount        NUMERIC(14,2)  NOT NULL DEFAULT 0,
    weight_kg         NUMERIC(6,2)   NOT NULL DEFAULT 0.5,
    item_summary      VARCHAR(500),
    note              TEXT,
    booked_by         UUID           NOT NULL REFERENCES app_users (id),
    booked_at         TIMESTAMPTZ    NOT NULL DEFAULT now(),
    demo_key          VARCHAR(60),
    CONSTRAINT ux_shipments_number UNIQUE (shipment_number),
    CONSTRAINT ux_shipments_courier_consignment UNIQUE (courier, consignment_id),
    CONSTRAINT ck_shipments_courier CHECK (courier IN ('PATHAO', 'STEADFAST')),
    CONSTRAINT ck_shipments_source CHECK (source IN ('API', 'MANUAL')),
    CONSTRAINT ck_shipments_amounts CHECK (cod_amount >= 0 AND weight_kg > 0)
);

CREATE UNIQUE INDEX ux_shipments_demo_key ON shipments (demo_key) WHERE demo_key IS NOT NULL;
CREATE INDEX ix_shipments_order ON shipments (order_id, booked_at DESC);
CREATE INDEX ix_shipments_courier_booked ON shipments (courier, booked_at DESC);
CREATE INDEX ix_shipments_consignment ON shipments (consignment_id);
CREATE INDEX ix_shipments_merchant_ref ON shipments (merchant_ref) WHERE merchant_ref IS NOT NULL;

COMMENT ON TABLE shipments IS 'Append-only courier booking records. A rebooking creates a new shipment.';

CREATE TRIGGER trg_shipments_append_only
    BEFORE UPDATE OR DELETE ON shipments
    FOR EACH ROW EXECUTE FUNCTION merqo_reject_append_only_mutation();

-- ---------------------------------------------------------------------------
-- shipment_events: the append-only timeline of one shipment.
--
-- The current status of a shipment is derived from these rows, so the status is
-- never stored on the shipment row itself.
-- ---------------------------------------------------------------------------
CREATE TABLE shipment_events (
    id                UUID PRIMARY KEY,
    shipment_id       UUID           NOT NULL REFERENCES shipments (id),
    status            VARCHAR(30)    NOT NULL,
    raw_status        VARCHAR(60),
    source            VARCHAR(20)    NOT NULL,
    actor_id          UUID           REFERENCES app_users (id),
    occurred_at       TIMESTAMPTZ    NOT NULL DEFAULT now(),
    recorded_at       TIMESTAMPTZ    NOT NULL DEFAULT now(),
    reported_collected NUMERIC(14,2),
    delivery_charge   NUMERIC(14,2),
    reason            VARCHAR(40),
    note              TEXT,
    needs_review      BOOLEAN        NOT NULL DEFAULT FALSE,
    demo_key          VARCHAR(60),
    CONSTRAINT ck_shipment_events_status CHECK (status IN (
        'BOOKED', 'PICKUP_PENDING', 'PICKED_UP', 'IN_TRANSIT', 'OUT_FOR_DELIVERY',
        'ON_HOLD', 'DELIVERED', 'PARTIAL_DELIVERED', 'DELIVERY_FAILED', 'RETURNING',
        'RETURNED_TO_SENDER', 'CANCELLED', 'UNKNOWN'
    )),
    CONSTRAINT ck_shipment_events_source CHECK (source IN (
        'BOOKING', 'COURIER_POLL', 'COURIER_REFRESH', 'MANUAL', 'SIMULATOR'
    ))
);

CREATE UNIQUE INDEX ux_shipment_events_demo_key ON shipment_events (demo_key) WHERE demo_key IS NOT NULL;
CREATE INDEX ix_shipment_events_shipment ON shipment_events (shipment_id, recorded_at ASC);
CREATE INDEX ix_shipment_events_status ON shipment_events (status, recorded_at DESC);

COMMENT ON TABLE shipment_events IS 'Append-only shipment timeline. The current shipment status is derived from these rows.';

CREATE TRIGGER trg_shipment_events_append_only
    BEFORE UPDATE OR DELETE ON shipment_events
    FOR EACH ROW EXECUTE FUNCTION merqo_reject_append_only_mutation();

-- ---------------------------------------------------------------------------
-- courier_booking_attempts: the operational state of a booking attempt.
--
-- Mutable on purpose. It is the operational bookkeeping of the booking, not a
-- business record. The attempt is written before the courier is called and
-- finished afterwards, so an interrupted booking is visible instead of lost.
-- ---------------------------------------------------------------------------
CREATE TABLE courier_booking_attempts (
    id                UUID PRIMARY KEY,
    order_id          UUID           NOT NULL REFERENCES orders (id),
    courier           VARCHAR(20)    NOT NULL,
    idempotency_key   VARCHAR(80)    NOT NULL,
    request_hash      VARCHAR(128)   NOT NULL,
    state             VARCHAR(12)    NOT NULL,
    error_code        VARCHAR(80),
    error_message     TEXT,
    shipment_id       UUID           REFERENCES shipments (id),
    requested_by      UUID           NOT NULL REFERENCES app_users (id),
    started_at        TIMESTAMPTZ    NOT NULL DEFAULT now(),
    finished_at       TIMESTAMPTZ,
    CONSTRAINT ux_courier_booking_attempts_order_key UNIQUE (order_id, idempotency_key),
    CONSTRAINT ck_courier_booking_attempts_courier CHECK (courier IN ('PATHAO', 'STEADFAST')),
    CONSTRAINT ck_courier_booking_attempts_state CHECK (
        state IN ('REQUESTED', 'SUCCEEDED', 'FAILED', 'UNKNOWN')
    )
);

CREATE UNIQUE INDEX ux_courier_booking_attempts_open
    ON courier_booking_attempts (order_id)
    WHERE state IN ('REQUESTED', 'UNKNOWN');
CREATE INDEX ix_courier_booking_attempts_order ON courier_booking_attempts (order_id, started_at DESC);
CREATE INDEX ix_courier_booking_attempts_state ON courier_booking_attempts (state, started_at DESC);

COMMENT ON TABLE courier_booking_attempts IS 'Mutable operational state of a courier booking attempt. Never holds secrets or personal data.';

-- ---------------------------------------------------------------------------
-- shipment_return_receipts: the append-only record of goods that came back.
-- ---------------------------------------------------------------------------
CREATE TABLE shipment_return_receipts (
    id                UUID PRIMARY KEY,
    shipment_id       UUID           NOT NULL REFERENCES shipments (id),
    order_line_id     UUID           NOT NULL REFERENCES order_lines (id),
    quantity          INT            NOT NULL,
    received_by       UUID           NOT NULL REFERENCES app_users (id),
    received_at       TIMESTAMPTZ    NOT NULL DEFAULT now(),
    note              TEXT,
    demo_key          VARCHAR(60),
    CONSTRAINT ck_shipment_return_receipts_quantity CHECK (quantity > 0)
);

CREATE UNIQUE INDEX ux_shipment_return_receipts_demo_key
    ON shipment_return_receipts (demo_key) WHERE demo_key IS NOT NULL;
CREATE INDEX ix_shipment_return_receipts_shipment
    ON shipment_return_receipts (shipment_id, received_at ASC);
CREATE INDEX ix_shipment_return_receipts_line ON shipment_return_receipts (order_line_id);

COMMENT ON TABLE shipment_return_receipts IS 'Append-only record of returned goods received back into inspection.';

CREATE TRIGGER trg_shipment_return_receipts_append_only
    BEFORE UPDATE OR DELETE ON shipment_return_receipts
    FOR EACH ROW EXECUTE FUNCTION merqo_reject_append_only_mutation();

-- ---------------------------------------------------------------------------
-- shipment_return_closures: the append-only closure of a short return.
--
-- Used when the courier brought back fewer pieces than were sent. The note is
-- required, because a missing piece must always be explained.
-- ---------------------------------------------------------------------------
CREATE TABLE shipment_return_closures (
    id                UUID PRIMARY KEY,
    shipment_id       UUID           NOT NULL REFERENCES shipments (id),
    closed_by         UUID           NOT NULL REFERENCES app_users (id),
    closed_at         TIMESTAMPTZ    NOT NULL DEFAULT now(),
    note              TEXT           NOT NULL,
    demo_key          VARCHAR(60),
    CONSTRAINT ux_shipment_return_closures_shipment UNIQUE (shipment_id),
    CONSTRAINT ck_shipment_return_closures_note CHECK (length(btrim(note)) > 0)
);

CREATE UNIQUE INDEX ux_shipment_return_closures_demo_key
    ON shipment_return_closures (demo_key) WHERE demo_key IS NOT NULL;
CREATE INDEX ix_shipment_return_closures_shipment ON shipment_return_closures (shipment_id);

COMMENT ON TABLE shipment_return_closures IS 'Append-only closure of a return that came back short. The note is required.';

CREATE TRIGGER trg_shipment_return_closures_append_only
    BEFORE UPDATE OR DELETE ON shipment_return_closures
    FOR EACH ROW EXECUTE FUNCTION merqo_reject_append_only_mutation();

-- ---------------------------------------------------------------------------
-- mock_courier_state: the simulator state in mock mode only.
--
-- Mutable on purpose. Only the Demo Console writes here.
-- ---------------------------------------------------------------------------
CREATE TABLE mock_courier_state (
    id                UUID PRIMARY KEY,
    consignment_id    VARCHAR(80)    NOT NULL,
    raw_status        VARCHAR(60)    NOT NULL,
    collected_amount  NUMERIC(14,2),
    delivery_charge   NUMERIC(14,2),
    updated_at        TIMESTAMPTZ    NOT NULL DEFAULT now(),
    CONSTRAINT ux_mock_courier_state_consignment UNIQUE (consignment_id)
);

COMMENT ON TABLE mock_courier_state IS 'Mutable simulator state for the mock courier. Written only by the Demo Console.';

-- ---------------------------------------------------------------------------
-- cod_collections: the automatic collection of a delivered parcel.
--
-- The columns are added without touching the existing rows, because the table
-- is append-only and an update would be refused by the trigger. The unique
-- index makes the automatic collection happen exactly once per shipment.
-- ---------------------------------------------------------------------------
ALTER TABLE cod_collections ADD COLUMN source VARCHAR(20) NOT NULL DEFAULT 'MANUAL';
ALTER TABLE cod_collections ADD COLUMN shipment_id UUID REFERENCES shipments (id);

ALTER TABLE cod_collections ADD CONSTRAINT ck_cod_collections_source
    CHECK (source IN ('MANUAL', 'AUTO_DELIVERY'));

CREATE UNIQUE INDEX ux_cod_collections_auto_shipment
    ON cod_collections (shipment_id)
    WHERE source = 'AUTO_DELIVERY' AND shipment_id IS NOT NULL;

CREATE INDEX ix_cod_collections_shipment ON cod_collections (shipment_id) WHERE shipment_id IS NOT NULL;

COMMENT ON COLUMN cod_collections.source IS 'MANUAL is a staff entry, AUTO_DELIVERY is written by the delivery event.';
COMMENT ON COLUMN cod_collections.shipment_id IS 'The shipment that produced the automatic collection. NULL for manual entries.';

-- ---------------------------------------------------------------------------
-- refund_requests: a delivery that was refused is a reason to refund.
--
-- The reason column stores free text with a check constraint, so the new value
-- is added by replacing the constraint. No row is updated.
-- ---------------------------------------------------------------------------
ALTER TABLE refund_requests DROP CONSTRAINT ck_refund_requests_reason;
ALTER TABLE refund_requests ADD CONSTRAINT ck_refund_requests_reason CHECK (
    reason IN (
        'ORDER_CANCELLED', 'ORDER_DECLINED', 'DELIVERY_REFUSED',
        'OVERPAYMENT', 'CUSTOMER_REQUEST', 'OTHER'
    )
);
