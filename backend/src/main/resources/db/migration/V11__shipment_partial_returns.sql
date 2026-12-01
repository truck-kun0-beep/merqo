-- ===========================================================================
-- Merqo V11: Expected return quantities recorded when resolving a partial
-- delivery.
--
-- Append-only via merqo_reject_append_only_mutation(), Supabase-compatible.
-- ===========================================================================

CREATE TABLE shipment_partial_returns (
    id              UUID PRIMARY KEY,
    shipment_id     UUID        NOT NULL REFERENCES shipments (id),
    order_line_id   UUID        NOT NULL REFERENCES order_lines (id),
    quantity        INT         NOT NULL,
    recorded_by     UUID        NOT NULL REFERENCES app_users (id),
    recorded_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ux_shipment_partial_returns_line UNIQUE (shipment_id, order_line_id),
    CONSTRAINT ck_shipment_partial_returns_qty CHECK (quantity > 0)
);

CREATE INDEX ix_shipment_partial_returns_shipment
    ON shipment_partial_returns (shipment_id);

COMMENT ON TABLE shipment_partial_returns IS 'Append-only expected return quantities captured when staff resolve a partial delivery.';

CREATE TRIGGER trg_shipment_partial_returns_append_only
    BEFORE UPDATE OR DELETE ON shipment_partial_returns
    FOR EACH ROW EXECUTE FUNCTION merqo_reject_append_only_mutation();
