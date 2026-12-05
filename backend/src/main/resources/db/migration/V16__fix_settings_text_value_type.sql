ALTER TABLE settings DROP CONSTRAINT ck_settings_value_type;
ALTER TABLE settings ADD CONSTRAINT ck_settings_value_type
    CHECK (value_type IN ('STRING', 'TEXT', 'BOOLEAN', 'INTEGER', 'DECIMAL', 'AMOUNT', 'PAPER_WIDTH', 'STOCK_SOURCE'));
