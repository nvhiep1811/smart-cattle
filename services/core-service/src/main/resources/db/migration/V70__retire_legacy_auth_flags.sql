-- Keep applied migrations immutable; current authorization uses platform_role and farm memberships.
-- Resolve temporary-password accounts with the previous application's password-change/reset flow first.
LOCK TABLE users IN ACCESS EXCLUSIVE MODE;

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM users WHERE must_change_password) THEN
        RAISE EXCEPTION 'Reset legacy temporary passwords before retiring the auth flags';
    END IF;
END
$$;

ALTER TABLE users DROP COLUMN must_change_password, DROP COLUMN role;
