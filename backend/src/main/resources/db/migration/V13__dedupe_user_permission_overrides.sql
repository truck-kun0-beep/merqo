-- Slice A2: Remove duplicate permission overrides per (user, permission, location), keeping latest,
-- and enforce a single override (either ALLOW or DENY, never both or duplicate) per (user, permission, location).
DELETE FROM user_permission_overrides a
USING (
    SELECT id,
           ROW_NUMBER() OVER (
               PARTITION BY user_id,
                            permission,
                            COALESCE(location_id, '00000000-0000-0000-0000-000000000000'::uuid)
               ORDER BY created_at DESC, id DESC
           ) AS rn
    FROM user_permission_overrides
) ranked
WHERE a.id = ranked.id
  AND ranked.rn > 1;

DROP INDEX IF EXISTS ux_user_permission_overrides;

CREATE UNIQUE INDEX ux_user_permission_overrides
    ON user_permission_overrides (
        user_id,
        permission,
        COALESCE(location_id, '00000000-0000-0000-0000-000000000000'::uuid)
    );
