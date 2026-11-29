-- ===========================================================================
-- Merqo V10: the simulator state of the mock courier gets the booking facts.
--
-- Rules that shape this file:
--   * V1 to V9 are never edited. Everything new goes into this version.
--   * The mock_courier_state table is mutable on purpose: it is the simulator
--     state, not a business record.
--   * The columns are only added. No existing row is updated, so the row that
--     the demo data wrote keeps its values.
--   * Compatible with Supabase PostgreSQL (no superuser-only extensions).
-- ===========================================================================

-- ---------------------------------------------------------------------------
-- mock_courier_state: the bookings of the simulated courier.
--
-- The simulator has to remember what it booked, because Merqo looks a parcel
-- up by the reference it sent (the order number) and because the tracking
-- call has to answer with the same consignment number.
-- ---------------------------------------------------------------------------
ALTER TABLE mock_courier_state ADD COLUMN courier VARCHAR(20) NOT NULL DEFAULT 'PATHAO';
ALTER TABLE mock_courier_state ADD COLUMN merchant_ref VARCHAR(60);
ALTER TABLE mock_courier_state ADD COLUMN tracking_code VARCHAR(80);
ALTER TABLE mock_courier_state ADD COLUMN recipient_name VARCHAR(160);
ALTER TABLE mock_courier_state ADD COLUMN recipient_phone VARCHAR(40);
ALTER TABLE mock_courier_state ADD COLUMN recipient_address TEXT;
ALTER TABLE mock_courier_state ADD COLUMN cod_amount NUMERIC(14,2) NOT NULL DEFAULT 0;
ALTER TABLE mock_courier_state ADD COLUMN created_at TIMESTAMPTZ NOT NULL DEFAULT now();
ALTER TABLE mock_courier_state ADD COLUMN demo_key VARCHAR(60);

ALTER TABLE mock_courier_state ADD CONSTRAINT ck_mock_courier_state_courier
    CHECK (courier IN ('PATHAO', 'STEADFAST'));

-- One merchant reference may only be booked once per courier. The index is
-- partial, because a simulator row without a reference is allowed.
CREATE UNIQUE INDEX ux_mock_courier_state_merchant_ref
    ON mock_courier_state (courier, merchant_ref)
    WHERE merchant_ref IS NOT NULL;

-- The demo seeder writes its rows with a stable key, so a second run does not
-- create a second parcel.
CREATE UNIQUE INDEX ux_mock_courier_state_demo_key
    ON mock_courier_state (demo_key) WHERE demo_key IS NOT NULL;

COMMENT ON COLUMN mock_courier_state.courier IS 'The courier the simulated parcel belongs to.';
COMMENT ON COLUMN mock_courier_state.merchant_ref IS 'The reference Merqo sent to the courier. It is the order number.';
COMMENT ON COLUMN mock_courier_state.cod_amount IS 'The cash the simulated courier collects.';
