-- ===========================================================================
-- Merqo Phase 12: Backfill global auth/integration directory tables for
-- databases upgraded from Phase 11 (V18) with pre-existing users or keys.
--
-- Pre-auth login and HMAC integration lookup resolve tenants via
-- login_directory and integration_key_directory without bypassing RLS.
-- Running this idempotently preserves all pre-existing non-demo users and
-- integration clients after V20 backfills business_id.
-- ===========================================================================

INSERT INTO login_directory (identifier_lower, kind, user_id, business_id, created_at)
SELECT lower(trim(username)),
       'USERNAME',
       id,
       business_id,
       COALESCE(created_at, now())
FROM app_users
WHERE username IS NOT NULL
  AND trim(username) <> ''
ON CONFLICT (identifier_lower) DO NOTHING;

INSERT INTO login_directory (identifier_lower, kind, user_id, business_id, created_at)
SELECT lower(trim(email)),
       'EMAIL',
       id,
       business_id,
       COALESCE(created_at, now())
FROM app_users
WHERE email IS NOT NULL
  AND trim(email) <> ''
ON CONFLICT (identifier_lower) DO NOTHING;

INSERT INTO integration_key_directory (key_id, client_id, business_id, created_at)
SELECT key_id,
       id,
       business_id,
       COALESCE(created_at, now())
FROM integration_clients
WHERE key_id IS NOT NULL
  AND trim(key_id) <> ''
ON CONFLICT (key_id) DO NOTHING;
