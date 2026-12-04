-- Remove the removed AI_USE permission from mutable role-template and user-override tables.
DELETE FROM user_permission_overrides WHERE permission = 'AI_USE';
DELETE FROM template_permissions WHERE permission = 'AI_USE';
