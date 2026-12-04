ALTER TABLE orders
    ADD COLUMN fulfillment_location_id UUID NULL REFERENCES locations(id);

CREATE INDEX idx_orders_fulfillment_status
    ON orders (fulfillment_location_id, status);

ALTER TABLE locations
    ADD COLUMN sells_online BOOLEAN NOT NULL DEFAULT FALSE;

UPDATE locations
SET sells_online = TRUE
WHERE is_online_fulfillment = TRUE;

ALTER TABLE settings DROP CONSTRAINT ck_settings_value_type;
ALTER TABLE settings ADD CONSTRAINT ck_settings_value_type
    CHECK (value_type IN ('STRING', 'BOOLEAN', 'INTEGER', 'DECIMAL', 'AMOUNT', 'PAPER_WIDTH', 'STOCK_SOURCE'));
