-- ===========================================================================
-- Merqo Phase 12 Slice A: Multi-tenant core infrastructure (no behavior change).
--
-- Creates platform-level tables (explicit allow-list: no business_id, no RLS):
--   * businesses
--   * login_directory
--   * integration_key_directory
--   * business_counters
-- Grants privileges to the non-privileged application role merqo_app when present.
-- ===========================================================================

CREATE TABLE businesses (
    id              UUID PRIMARY KEY,
    name            VARCHAR(120) NOT NULL,
    slug            VARCHAR(40)  NOT NULL,
    status          VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE',
    plan_code       VARCHAR(30)  NOT NULL DEFAULT 'TRIAL',
    trial_ends_at   TIMESTAMPTZ,
    is_demo         BOOLEAN      NOT NULL DEFAULT FALSE,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uk_businesses_slug UNIQUE (slug),
    CONSTRAINT ck_businesses_slug CHECK (slug ~ '^[a-z0-9-]{3,40}$'),
    CONSTRAINT ck_businesses_status CHECK (status IN ('ACTIVE', 'SUSPENDED'))
);

COMMENT ON TABLE businesses IS 'Platform tenant registry. Each row represents an isolated business.';

CREATE TABLE login_directory (
    identifier_lower VARCHAR(190) PRIMARY KEY,
    kind             VARCHAR(20)  NOT NULL,
    user_id          UUID         NOT NULL,
    business_id      UUID         NOT NULL REFERENCES businesses (id) ON DELETE CASCADE,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT ck_login_directory_kind CHECK (kind IN ('USERNAME', 'EMAIL'))
);

CREATE INDEX ix_login_directory_user ON login_directory (business_id, user_id);
CREATE INDEX ix_login_directory_user_id ON login_directory (user_id);

COMMENT ON TABLE login_directory IS 'Global pre-auth lookup mapping lowercase username/email to (user_id, business_id).';

CREATE TABLE integration_key_directory (
    key_id      VARCHAR(64) PRIMARY KEY,
    client_id   UUID        NOT NULL,
    business_id UUID        NOT NULL REFERENCES businesses (id) ON DELETE CASCADE,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX ix_integration_key_directory_client ON integration_key_directory (business_id, client_id);

COMMENT ON TABLE integration_key_directory IS 'Global pre-auth lookup mapping integration HMAC key_id to (client_id, business_id).';

CREATE TABLE business_counters (
    business_id  UUID        NOT NULL REFERENCES businesses (id) ON DELETE CASCADE,
    counter_name VARCHAR(80) NOT NULL,
    value        BIGINT      NOT NULL DEFAULT 0,
    CONSTRAINT pk_business_counters PRIMARY KEY (business_id, counter_name),
    CONSTRAINT ck_business_counters_non_negative CHECK (value >= 0)
);

COMMENT ON TABLE business_counters IS 'Atomic per-business sequential counters for human-readable document numbers.';

DO $$
DECLARE
    v_schema text := current_schema();
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'merqo_app') THEN
        EXECUTE format('GRANT USAGE ON SCHEMA %I TO merqo_app', v_schema);
        EXECUTE format('GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA %I TO merqo_app', v_schema);
        EXECUTE format('GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA %I TO merqo_app', v_schema);
        EXECUTE format('GRANT EXECUTE ON ALL FUNCTIONS IN SCHEMA %I TO merqo_app', v_schema);
        EXECUTE format('ALTER DEFAULT PRIVILEGES IN SCHEMA %I GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO merqo_app', v_schema);
        EXECUTE format('ALTER DEFAULT PRIVILEGES IN SCHEMA %I GRANT USAGE, SELECT ON SEQUENCES TO merqo_app', v_schema);
        EXECUTE format('ALTER DEFAULT PRIVILEGES IN SCHEMA %I GRANT EXECUTE ON FUNCTIONS TO merqo_app', v_schema);
    END IF;
END $$;
