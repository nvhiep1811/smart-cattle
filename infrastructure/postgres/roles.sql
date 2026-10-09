-- psql input variables are supplied by initialize-roles.sh (passwords via getenv, never CLI).
-- This script provisions grants, not application tables; run before Flyway as bootstrap admin.
-- Own the transaction: reapply must never expose blanket history grants between statements.
\set ON_ERROR_STOP on
BEGIN;
SELECT format('CREATE ROLE %I LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS PASSWORD %L',
              :'runtime', :'runtime_password')
WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname=:'runtime') \gexec
SELECT format('CREATE ROLE %I LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS PASSWORD %L',
              :'migrator', :'migrator_password')
WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname=:'migrator') \gexec
SELECT format('CREATE ROLE %I LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS PASSWORD %L',
              :'backup', :'backup_password')
WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname=:'backup') \gexec

-- Fail closed on pre-existing elevated identities: do not silently demote/overwrite operator roles.
SELECT 1 / CASE WHEN EXISTS (
    SELECT FROM pg_roles WHERE rolname IN (:'runtime', :'migrator', :'backup')
    AND (rolsuper OR rolcreatedb OR rolcreaterole OR rolreplication OR rolbypassrls OR NOT rolcanlogin)
) OR :'runtime'=:'migrator' OR :'runtime'=:'backup' OR :'migrator'=:'backup'
OR pg_has_role(:'runtime', :'migrator', 'MEMBER')
OR pg_has_role(:'backup', :'migrator', 'MEMBER')
OR pg_has_role(:'runtime', current_user, 'MEMBER')
OR pg_has_role(:'backup', current_user, 'MEMBER')
OR pg_has_role(:'migrator', current_user, 'MEMBER')
THEN 0 ELSE 1 END AS role_boundary_valid;

REVOKE ALL ON DATABASE :"database" FROM PUBLIC;
GRANT CONNECT ON DATABASE :"database" TO :"runtime", :"migrator", :"backup";
GRANT CREATE ON DATABASE :"database" TO :"migrator";
REVOKE ALL ON SCHEMA public FROM PUBLIC;
ALTER SCHEMA public OWNER TO :"migrator";
GRANT USAGE ON SCHEMA public TO :"runtime", :"backup";
GRANT SELECT,INSERT,UPDATE,DELETE ON ALL TABLES IN SCHEMA public TO :"runtime";
GRANT USAGE,SELECT ON ALL SEQUENCES IN SCHEMA public TO :"runtime";
GRANT SELECT ON ALL TABLES IN SCHEMA public TO :"backup";
GRANT SELECT ON ALL SEQUENCES IN SCHEMA public TO :"backup";
ALTER DEFAULT PRIVILEGES FOR ROLE :"migrator" IN SCHEMA public
    GRANT SELECT,INSERT,UPDATE,DELETE ON TABLES TO :"runtime";
ALTER DEFAULT PRIVILEGES FOR ROLE :"migrator" IN SCHEMA public
    GRANT USAGE,SELECT ON SEQUENCES TO :"runtime";
ALTER DEFAULT PRIVILEGES FOR ROLE :"migrator" IN SCHEMA public
    GRANT SELECT ON TABLES TO :"backup";
ALTER DEFAULT PRIVILEGES FOR ROLE :"migrator" IN SCHEMA public
    GRANT SELECT ON SEQUENCES TO :"backup";

-- Default privileges cannot exclude a table by name. Protect Flyway's table
-- when it is first created (or recreated), before that DDL transaction commits.
-- Bootstrap owns this narrowly scoped SECURITY DEFINER hook, not an app role.
-- Keep bootstrap code outside public: Flyway checks functions when deciding
-- whether an unmigrated schema is empty (baseline-on-migrate remains false).
CREATE SCHEMA IF NOT EXISTS smartcattle_bootstrap AUTHORIZATION CURRENT_USER;
SELECT 1 / CASE WHEN EXISTS (
    SELECT FROM pg_namespace WHERE nspname = 'smartcattle_bootstrap'
      AND nspowner <> current_user::regrole
) THEN 0 ELSE 1 END AS bootstrap_schema_owner_valid;
REVOKE ALL ON SCHEMA smartcattle_bootstrap FROM PUBLIC, :"runtime", :"migrator", :"backup";
-- Upgrade the prior managed signature without dropping it or its dependencies.
SELECT 'ALTER FUNCTION public.smartcattle_guard_flyway_history() SET SCHEMA smartcattle_bootstrap'
WHERE to_regprocedure('public.smartcattle_guard_flyway_history()') IS NOT NULL \gexec
SELECT format($definition$
CREATE OR REPLACE FUNCTION smartcattle_bootstrap.smartcattle_guard_flyway_history()
RETURNS event_trigger LANGUAGE plpgsql SECURITY DEFINER
SET search_path = pg_catalog
AS $body$
BEGIN
    IF EXISTS (
        SELECT FROM pg_event_trigger_ddl_commands()
        WHERE classid = 'pg_class'::regclass
          AND objid = to_regclass('public.flyway_schema_history')
    ) THEN
        REVOKE ALL ON TABLE public.flyway_schema_history FROM PUBLIC, %I, %I;
        GRANT SELECT ON TABLE public.flyway_schema_history TO %I, %I;
        -- Custom inherited/default grants are not ours to revoke. Do not let
        -- an unsafe history creation commit, even when bootstrap had no table
        -- against which it could check the final ACL.
        IF EXISTS (
            SELECT FROM pg_roles r, pg_class c
            WHERE r.rolname IN (%L, %L)
              AND c.oid = to_regclass('public.flyway_schema_history')
              AND (pg_has_role(r.oid, c.relowner, 'MEMBER')
                   OR has_table_privilege(r.oid, c.oid, 'INSERT,UPDATE,DELETE,TRUNCATE')
                   OR has_any_column_privilege(r.oid, c.oid, 'INSERT,UPDATE'))
        ) THEN
            RAISE EXCEPTION USING ERRCODE = '42501',
                MESSAGE = 'Unsafe Flyway history write privileges';
        END IF;
    END IF;
END;
$body$;
$definition$, :'runtime', :'backup', :'runtime', :'backup', :'runtime', :'backup') \gexec
REVOKE ALL ON FUNCTION smartcattle_bootstrap.smartcattle_guard_flyway_history()
    FROM PUBLIC, :"runtime", :"migrator", :"backup";
-- Replace only this managed hook; the surrounding transaction makes reapply atomic.
DROP EVENT TRIGGER IF EXISTS smartcattle_guard_flyway_history;
CREATE EVENT TRIGGER smartcattle_guard_flyway_history ON ddl_command_end
    WHEN TAG IN ('CREATE TABLE', 'CREATE TABLE AS', 'SELECT INTO')
    EXECUTE FUNCTION smartcattle_bootstrap.smartcattle_guard_flyway_history();

-- Existing volumes already have history: undo blanket/public grants AFTER
-- granting application CRUD. Do not alter history ownership or stored rows.
SELECT format('REVOKE ALL ON TABLE public.flyway_schema_history FROM PUBLIC, %I, %I',
              :'runtime', :'backup')
WHERE to_regclass('public.flyway_schema_history') IS NOT NULL \gexec
SELECT format('GRANT SELECT ON TABLE public.flyway_schema_history TO %I, %I',
              :'runtime', :'backup')
WHERE to_regclass('public.flyway_schema_history') IS NOT NULL \gexec

-- Ownership/inherited group grants may survive direct revocation. Check both
-- effective table and column access, rejecting a false-safe reapply atomically.
SELECT 1 / CASE WHEN EXISTS (
    SELECT FROM pg_roles r, pg_class c
    WHERE r.rolname IN (:'runtime', :'backup')
      AND c.oid = to_regclass('public.flyway_schema_history')
      AND (pg_has_role(r.oid, c.relowner, 'MEMBER')
           OR has_table_privilege(r.oid, c.oid, 'INSERT,UPDATE,DELETE,TRUNCATE')
           OR has_any_column_privilege(r.oid, c.oid, 'INSERT,UPDATE'))
) THEN 0 ELSE 1 END AS history_boundary_valid;
COMMIT;
