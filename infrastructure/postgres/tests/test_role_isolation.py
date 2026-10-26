"""Opt-in live role boundary test, only in a new database on the test container."""
import os
import json
import re
from pathlib import Path
import subprocess
import time
import unittest
import uuid


def sanitized_startup_causes(logs):
    """Project only known cause labels; never forward raw application log lines."""
    labels = []
    patterns = {
        'configuration binding failed': 'Failed to bind properties under',
        'required configuration missing': 'Could not resolve placeholder',
        'Hibernate schema validation failed': 'Schema-validation:',
        'database authentication failed': 'password authentication failed',
        'database schema access denied': 'permission denied for schema public',
        'Flyway history access denied': 'permission denied for table flyway_schema_history',
        'Flyway refused non-empty schema without history': 'Found non-empty schema(s)',
        'database connection refused': 'Connection refused',
    }
    for label, pattern in patterns.items():
        if pattern in logs:
            labels.append(label)
    # Class names are whitelisted, not arbitrary exception message suffixes.
    for cause in ('BeanCreationException', 'UnsatisfiedDependencyException',
                  'BindException', 'BindValidationException', 'ConstraintViolationException',
                  'SchemaManagementException', 'FlywayException', 'FlywaySqlException',
                  'PSQLException', 'RedisConnectionFailureException',
                  'IllegalArgumentException', 'IllegalStateException'):
        if re.search(r'\b' + cause + r'\b', logs):
            labels.append(cause)
    return ', '.join(labels) or 'no whitelisted startup cause'


class StartupDiagnosticsTest(unittest.TestCase):
    def test_diagnostics_report_known_causes_without_log_values(self):
        log = "Caused by: org.postgresql.util.PSQLException: password authentication failed for user secret-user\nsecret-token=fixture-token\nFailed to bind properties under secret-setting to secret-value"
        self.assertEqual(sanitized_startup_causes(log),
                         'configuration binding failed, database authentication failed, PSQLException')
        self.assertEqual(sanitized_startup_causes('arbitrary secret-token=fixture-token'),
                         'no whitelisted startup cause')
        self.assertEqual(sanitized_startup_causes('FlywayException: Found non-empty schema(s) secret-schema but no schema history table'),
                         'Flyway refused non-empty schema without history, FlywayException')


def role_container(environment):
    container = environment.get('SMARTCATTLE_ROLE_CONTAINER', 'smartcattle-phase2c-pg')
    if container != 'smartcattle-phase2c-pg' and not (
        environment.get('GITHUB_ACTIONS') == 'true'
        and environment.get('RUNNER_ENVIRONMENT') == 'github-hosted'
        and re.fullmatch(r'[a-f0-9]{64}', container)
    ):
        raise ValueError('Role fixtures require the known local test container or an isolated hosted CI service ID')
    return container


class RoleTargetSafetyTest(unittest.TestCase):
    def test_local_default_never_accepts_another_projects_container(self):
        self.assertEqual(role_container({}), 'smartcattle-phase2c-pg')
        with self.assertRaises(ValueError):
            role_container({'SMARTCATTLE_ROLE_CONTAINER': 'another-project-postgres'})

    def test_override_requires_hosted_ci_and_an_exact_service_id(self):
        values = {'GITHUB_ACTIONS': 'true', 'RUNNER_ENVIRONMENT': 'github-hosted',
                  'SMARTCATTLE_ROLE_CONTAINER': 'a' * 64}
        self.assertEqual(role_container(values), 'a' * 64)
        for replacement in ({'RUNNER_ENVIRONMENT': 'self-hosted'}, {'GITHUB_ACTIONS': 'false'},
                            {'SMARTCATTLE_ROLE_CONTAINER': 'postgres'}, {'SMARTCATTLE_ROLE_CONTAINER': '-a' * 32}):
            with self.assertRaises(ValueError):
                role_container(dict(values, **replacement))


@unittest.skipUnless(os.environ.get('SMARTCATTLE_ROLE_TEST') == 'true', 'opt-in PostgreSQL test fixture')
class RoleIsolationTest(unittest.TestCase):
    def test_fresh_history_rejects_inherited_default_write_grants(self):
        container = role_container(os.environ)
        suffix = uuid.uuid4().hex[:12]
        db = 'sc_role_' + suffix
        runtime, migrator, backup, writer = (prefix + suffix for prefix in ('sc_rt_', 'sc_mg_', 'sc_bk_', 'sc_wr_'))
        admin = ['docker', 'exec', '-i', container, 'sh', '-c',
                 'exec psql -X -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$1"', 'sh']
        def sql(command, database=db):
            return subprocess.run(admin + [database], input=command, capture_output=True,
                                  text=True, encoding='utf-8', timeout=30)
        def ok(command):
            result = sql(command)
            self.assertEqual(result.returncode, 0, result.stderr)
            return result
        created = False
        try:
            setup = sql(f'CREATE DATABASE {db};', database='postgres')
            self.assertEqual(setup.returncode, 0, setup.stderr)
            created = True
            ok(f'CREATE ROLE {runtime} LOGIN; CREATE ROLE {migrator} LOGIN; CREATE ROLE {backup} LOGIN; CREATE ROLE {writer} NOLOGIN; '
               f'ALTER DEFAULT PRIVILEGES FOR ROLE {migrator} IN SCHEMA public GRANT SELECT,INSERT,UPDATE,DELETE ON TABLES TO {writer}; '
               f'GRANT {writer} TO {runtime};')
            variables = '\n'.join(f'\\set {key} {value}' for key, value in {
                'database': db, 'runtime': runtime, 'migrator': migrator, 'backup': backup,
                'runtime_password': 'fixture-only-rt', 'migrator_password': 'fixture-only-mg',
                'backup_password': 'fixture-only-bk'}.items())
            ok(variables + '\n' + (Path(__file__).parents[1] / 'roles.sql').read_text(encoding='utf-8'))
            for identity in (runtime, backup):
                ok(f'GRANT {writer} TO {identity};')
                with self.subTest(inherited_by=identity):
                    denied = sql(f'\\set VERBOSITY verbose\nSET SESSION AUTHORIZATION {migrator}; CREATE TABLE public.flyway_schema_history(id int);')
                    self.assertNotEqual(denied.returncode, 0, 'inherited defaults allow committed writable history')
                    self.assertIn('42501', denied.stderr)
                    self.assertIn('Unsafe Flyway history write privileges', denied.stderr)
                    self.assertIn('history_absent=true', ok("SELECT 'history_absent=' || (to_regclass('public.flyway_schema_history') IS NULL);").stdout)
                # The guard must not silently strip this custom group/default ACL.
                preserved = ok(f"SELECT 'membership_preserved=' || pg_has_role('{identity}', '{writer}', 'MEMBER');")
                self.assertIn('membership_preserved=true', preserved.stdout)
                ok(f'SET SESSION AUTHORIZATION {migrator}; CREATE TABLE app_{identity}(id int);')
                ok(f'SET SESSION AUTHORIZATION {identity}; INSERT INTO app_{identity} VALUES (1); UPDATE app_{identity} SET id=2; DELETE FROM app_{identity};')
                ok(f'REVOKE {writer} FROM {identity};')
                # A red run created history; drop only this fixture-owned table.
                ok('DROP TABLE IF EXISTS public.flyway_schema_history;')
            ok(f'SET SESSION AUTHORIZATION {migrator}; CREATE TABLE public.flyway_schema_history(id int); INSERT INTO public.flyway_schema_history VALUES (1); UPDATE public.flyway_schema_history SET id=2; DELETE FROM public.flyway_schema_history;')
        finally:
            if created:
                cleanup = sql(f'DROP DATABASE {db}; DROP ROLE IF EXISTS {runtime}, {migrator}, {backup}, {writer};', database='postgres')
                self.assertEqual(cleanup.returncode, 0, 'owned inherited-grant fixture cleanup failed: ' + cleanup.stderr)

    def test_runtime_dml_backup_read_and_migrator_ddl_are_separate(self):
        container = role_container(os.environ)
        suffix = uuid.uuid4().hex[:12]
        db = 'sc_role_' + suffix
        runtime, migrator, backup = (prefix + suffix for prefix in ('sc_rt_', 'sc_mg_', 'sc_bk_'))
        def sql(command, check=True, timeout=30):
            run = subprocess.run(['docker', 'exec', '-i', container, 'sh', '-c',
                                  'exec psql -X -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$1"',
                                  'sh', db], input=command, capture_output=True, text=True, encoding='utf-8', timeout=timeout)
            if check:
                self.assertEqual(run.returncode, 0, run.stderr)
            return run
        admin = ['docker', 'exec', '-i', container, 'sh', '-c',
                 'exec psql -X -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d postgres']
        created = False
        try:
            setup = subprocess.run(admin, input=f'CREATE DATABASE {db};', text=True,
                                   capture_output=True, timeout=30)
            self.assertEqual(setup.returncode, 0, setup.stderr)
            created = True
            roles = Path(__file__).parents[1] / 'roles.sql'
            self.assertTrue(roles.exists(), 'role provisioning SQL must exist')
            variables = '\n'.join(f'\\set {k} {v}' for k, v in {
                'database': db, 'runtime': runtime, 'migrator': migrator, 'backup': backup,
                'runtime_password': 'fixture-only-rt', 'migrator_password': 'fixture-only-mg',
                'backup_password': 'fixture-only-bk'}.items())
            sql(variables + '\n' + roles.read_text(encoding='utf-8'))
            def assert_history_boundary(stage):
                retained_query = 'SELECT version,description,checksum,success FROM public.flyway_schema_history WHERE installed_rank=1;'
                retained_before = sql(retained_query).stdout
                # Each successful write is rolled back so even a red run cannot
                # destroy its history fixture or mask a subsequent assertion.
                writes = (
                    "INSERT INTO public.flyway_schema_history(installed_rank, version, description, type, script, installed_by, execution_time, success) VALUES (999, '999', 'forbidden', 'SQL', 'forbidden.sql', current_user, 0, true)",
                    "UPDATE public.flyway_schema_history SET description='forbidden' WHERE installed_rank=1",
                    'DELETE FROM public.flyway_schema_history WHERE installed_rank=1',
                )
                for identity in (runtime, backup):
                    sql(f'SET SESSION AUTHORIZATION {identity}; SELECT * FROM public.flyway_schema_history;')
                    for write in writes:
                        with self.subTest(stage=stage, role=identity, write=write.split()[0]):
                            rejected = sql(f'\\set VERBOSITY verbose\nBEGIN; SET SESSION AUTHORIZATION {identity}; {write}; ROLLBACK;', check=False)
                            self.assertNotEqual(rejected.returncode, 0, f'{stage}: {identity} can write Flyway history: {write}')
                            self.assertIn('42501', rejected.stderr, rejected.stderr)
                            self.assertIn('permission denied for table flyway_schema_history', rejected.stderr)
                # Flyway repair/migrate operations must remain writable by owner.
                sql(f"BEGIN; SET SESSION AUTHORIZATION {migrator}; {writes[0]}; UPDATE public.flyway_schema_history SET description='repair' WHERE installed_rank=999; DELETE FROM public.flyway_schema_history WHERE installed_rank=999; ROLLBACK;")
                self.assertEqual(sql(retained_query).stdout, retained_before, 'history row changed')

            image = os.environ.get('SMARTCATTLE_ROLE_IMAGE')
            if not image:
                # History is created AFTER bootstrap, just as Flyway creates it.
                # Do not pre-revoke or alter its grants in this test fixture.
                history_ddl = '''CREATE TABLE public.flyway_schema_history (
                    installed_rank integer NOT NULL PRIMARY KEY, version varchar(50),
                    description varchar(200) NOT NULL, type varchar(20) NOT NULL,
                    script varchar(1000) NOT NULL, checksum integer,
                    installed_by varchar(100) NOT NULL,
                    installed_on timestamp NOT NULL DEFAULT now(),
                    execution_time integer NOT NULL DEFAULT 0, success boolean NOT NULL
                );'''
                sql(f"SET SESSION AUTHORIZATION {migrator}; {history_ddl} INSERT INTO public.flyway_schema_history(installed_rank, version, description, type, script, installed_by, success) VALUES (1, '1', 'fixture', 'SQL', 'fixture.sql', current_user, true);")
                assert_history_boundary('fresh bootstrap')
            # Apply the actual application SQL as a non-superuser session. This
            # complements Flyway-engine tests: grants must also work when DDL
            # and default ownership belong to the migrator, not bootstrap.
            migration_root = Path(__file__).resolve().parents[3] / 'services/core-service/src/main/resources/db/migration'
            migrations = sorted(migration_root.glob('V*__*.sql'),
                                key=lambda path: tuple(int(part) for part in path.name[1:].split('__')[0].split('_')))
            self.assertGreaterEqual(len(migrations), 96)
            self.assertTrue((migration_root / 'V96__operational_job_progress.sql').is_file())
            script = f'SET SESSION AUTHORIZATION {migrator};\n' + '\n'.join(
                'BEGIN;\n' + migration.read_text(encoding='utf-8') + '\nCOMMIT;\n'
                for migration in migrations)
            if image:
                self.assertRegex(image, r'^smartcattle-architecture-core:[a-z0-9-]+$')
                self.boot_core(image, db, runtime, migrator, suffix)
                history = sql('SELECT count(*) FROM flyway_schema_history WHERE success AND version IS NOT NULL;')
                self.assertIn(f' {len(migrations)}', history.stdout)
                assert_history_boundary('real Flyway bootstrap')
            else:
                sql(script, timeout=120)
            sql(f'SET SESSION AUTHORIZATION {runtime}; SELECT * FROM users LIMIT 1; SELECT * FROM email_outbox LIMIT 1;')
            sql(f'SET SESSION AUTHORIZATION {backup}; SELECT * FROM users LIMIT 1; SELECT * FROM cattle_command_receipts LIMIT 1;')
            sql(f'SET ROLE {migrator}; CREATE TABLE fixture(id bigserial PRIMARY KEY, value text);')
            sql(f"SET SESSION AUTHORIZATION {runtime}; INSERT INTO fixture(value) VALUES ('before'); UPDATE fixture SET value='after'; SELECT * FROM fixture; DELETE FROM fixture;")
            sql(f'SET SESSION AUTHORIZATION {backup}; SELECT * FROM fixture;')
            for command in (f'SET SESSION AUTHORIZATION {runtime}; CREATE TABLE forbidden(id int);',
                            f'SET SESSION AUTHORIZATION {runtime}; ALTER TABLE fixture ADD COLUMN forbidden int;',
                            f'SET SESSION AUTHORIZATION {runtime}; DROP TABLE fixture;',
                            f'SET SESSION AUTHORIZATION {runtime}; CREATE SCHEMA forbidden;',
                            f'SET SESSION AUTHORIZATION {runtime}; SET ROLE {migrator};',
                            f"SET SESSION AUTHORIZATION {backup}; INSERT INTO fixture(value) VALUES ('forbidden');"):
                self.assertNotEqual(sql(command, check=False).returncode, 0, command)
            flags = sql(f"SELECT count(*) FROM pg_roles WHERE rolname IN ('{runtime}','{migrator}','{backup}') AND (rolsuper OR rolcreaterole OR rolcreatedb OR rolreplication OR rolbypassrls);")
            self.assertIn(' 0', flags.stdout)
            sql(f"SET SESSION AUTHORIZATION {runtime}; INSERT INTO fixture(value) VALUES ('keep across reapply');")
            # Applying grants again must not reset data or grant role membership.
            # Exercise upgrade from the original public hook location. The
            # managed function's OID/dependencies survive its schema transfer.
            sql('ALTER FUNCTION smartcattle_bootstrap.smartcattle_guard_flyway_history() SET SCHEMA public;')
            if not image:
                # Also repair legacy public grants, without relying on the new
                # creation hook having run on an existing volume.
                sql('GRANT INSERT,UPDATE,DELETE ON public.flyway_schema_history TO PUBLIC;')
            reapplied = sql(
                f"CREATE TEMP TABLE credential_snapshot AS SELECT oid,rolpassword FROM pg_authid WHERE rolname IN ('{runtime}','{migrator}','{backup}');\n"
                + variables + '\n'
                + '\\set runtime_password different-unused-rt\n\\set migrator_password different-unused-mg\n\\set backup_password different-unused-bk\n'
                + roles.read_text(encoding='utf-8')
                + "\nSELECT 'credentials_preserved=' || bool_and(r.rolpassword=s.rolpassword) FROM credential_snapshot s JOIN pg_authid r ON r.oid=s.oid;")
            self.assertIn('credentials_preserved=true', reapplied.stdout)
            retained_data = sql("SELECT value FROM fixture;")
            self.assertIn('keep across reapply', retained_data.stdout)
            assert_history_boundary('existing roles reapply')
            if not image:
                # PostgreSQL table-level revoke also cleans this column grant.
                sql(f'GRANT UPDATE(description) ON public.flyway_schema_history TO {runtime}; GRANT INSERT ON public.flyway_schema_history TO PUBLIC;')
                sql(variables + '\n' + roles.read_text(encoding='utf-8'))
                cleaned = sql(f"SELECT 'column_grant_cleaned=' || NOT has_column_privilege('{runtime}', 'public.flyway_schema_history', 'description', 'UPDATE');")
                self.assertIn('column_grant_cleaned=true', cleaned.stdout)
                # Owner privileges are implicit: reject and roll back the
                # attempted PUBLIC revocation instead of claiming success.
                sql(f'ALTER TABLE public.flyway_schema_history OWNER TO {runtime}; GRANT INSERT ON public.flyway_schema_history TO PUBLIC;')
                rejected = sql(variables + '\n' + roles.read_text(encoding='utf-8'), check=False)
                self.assertNotEqual(rejected.returncode, 0, 'unsafe ownership must fail closed')
                self.assertIn('division by zero', rejected.stderr)
                rolled_back = sql(f"SELECT 'public_grant_rolled_back=' || has_table_privilege('{backup}', 'public.flyway_schema_history', 'INSERT');")
                self.assertIn('public_grant_rolled_back=true', rolled_back.stdout)
                sql(f'ALTER TABLE public.flyway_schema_history OWNER TO {migrator}; REVOKE ALL ON public.flyway_schema_history FROM {runtime}; GRANT SELECT ON public.flyway_schema_history TO {runtime}; REVOKE INSERT ON public.flyway_schema_history FROM PUBLIC;')
                # Recreated history must get the same boundary, while a new
                # ordinary table retains default CRUD/sequence grants.
                sql(f"SET SESSION AUTHORIZATION {migrator}; DROP TABLE public.flyway_schema_history; {history_ddl} INSERT INTO public.flyway_schema_history(installed_rank, version, description, type, script, installed_by, success) VALUES (1, '1', 'fixture', 'SQL', 'fixture.sql', current_user, true); CREATE TABLE future_app(id bigserial PRIMARY KEY, value text);")
                assert_history_boundary('history recreated after reapply')
                sql(f"SET SESSION AUTHORIZATION {runtime}; INSERT INTO future_app(value) VALUES ('before'); UPDATE future_app SET value='after'; DELETE FROM future_app;")
            sql(f'SET ROLE {migrator}; ALTER TABLE fixture ADD COLUMN additional int;')
            sql(f'SET ROLE {runtime}; UPDATE fixture SET additional=1;')
            privileges = sql(f"""SELECT 'application_crud=' || bool_and(
                has_table_privilege('{runtime}', c.oid, 'SELECT') AND
                has_table_privilege('{runtime}', c.oid, 'INSERT') AND
                has_table_privilege('{runtime}', c.oid, 'UPDATE') AND
                has_table_privilege('{runtime}', c.oid, 'DELETE'))
                FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace
                WHERE n.nspname='public' AND c.relkind IN ('r','p')
                  AND c.relname <> 'flyway_schema_history';""")
            self.assertIn('application_crud=true', privileges.stdout)
        finally:
            if created:
                cleanup = subprocess.run(admin, input=f'DROP DATABASE {db};\nDROP ROLE IF EXISTS {runtime}, {migrator}, {backup};',
                                         text=True, capture_output=True, timeout=30)
                self.assertEqual(cleanup.returncode, 0, 'owned role fixture cleanup failed: ' + cleanup.stderr)

    def boot_core(self, image, database, runtime, migrator, suffix):
        """Optional real Flyway/Hibernate/JRE-21 startup, no host ports or providers."""
        def inspect(name):
            result = subprocess.run(['docker', 'inspect', name], capture_output=True, text=True, timeout=30)
            self.assertEqual(result.returncode, 0, 'Test container inspect failed')
            return json.loads(result.stdout)[0]
        pg, redis = inspect('smartcattle-phase2c-pg'), inspect('smartcattle-phase2c-redis')
        networks = set(pg['NetworkSettings']['Networks']) & set(redis['NetworkSettings']['Networks'])
        self.assertTrue(networks, 'Test services must share an existing network')
        network = sorted(networks)[0]
        pg_host = pg['NetworkSettings']['Networks'][network]['IPAddress']
        redis_host = redis['NetworkSettings']['Networks'][network]['IPAddress']
        redis_values = dict(item.split('=', 1) for item in redis['Config']['Env'])
        values = {
            'SPRING_DATASOURCE_URL': f'jdbc:postgresql://{pg_host}:5432/{database}',
            'SPRING_DATASOURCE_USERNAME': runtime, 'SPRING_DATASOURCE_PASSWORD': 'fixture-only-rt',
            'SPRING_FLYWAY_USER': migrator, 'SPRING_FLYWAY_PASSWORD': 'fixture-only-mg',
            'SPRING_DATA_REDIS_HOST': redis_host, 'SPRING_DATA_REDIS_PORT': '6379',
            'SPRING_DATA_REDIS_DATABASE': '15',
            'SPRING_DATA_REDIS_PASSWORD': redis_values.get('REDIS_PASSWORD', ''),
            'JWT_SECRET': 'roles-startup-fixture-only-not-for-deployment-20261009',
            'APP_PUBLIC_WEB_ORIGIN': 'https://smartcattle.test',
            'EMAIL_OUTBOX_ENCRYPTION_KEY': 'AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=',
            'EMAIL_OUTBOX_DELIVERY_ENABLED': 'false', 'PAYOS_ENABLED': 'false',
            'ATTACHMENTS_ENABLED': 'false', 'ATTACHMENTS_WORKER_ENABLED': 'false',
            'SPRING_APPLICATION_JSON': json.dumps({'app': {'sync': {'retention': {'enabled': False}},
                'notifications': {'reminders': {'enabled': False}}, 'ai': {'usage': {'recovery-enabled': False}},
                'diagnosis': {'cleanup': {'scan-delay': 'PT24H'}}}}),
        }
        name = 'sc-role-core-' + suffix
        command = ['docker', 'create', '--name', name, '--network', network, '--memory', '1g']
        for key in values:
            command.extend(['--env', key])  # Values stay off command lines/logs.
        created = subprocess.run(command + [image], env=dict(os.environ, **values),
                                 capture_output=True, text=True, timeout=30)
        self.assertEqual(created.returncode, 0, 'Owned Core fixture create failed')
        try:
            started = subprocess.run(['docker', 'start', name], capture_output=True, timeout=30)
            self.assertEqual(started.returncode, 0, 'Owned Core fixture start failed')
            deadline = time.monotonic() + 120
            while time.monotonic() < deadline:
                state = subprocess.run(['docker', 'inspect', '--format', '{{.State.Running}}', name],
                                       capture_output=True, text=True, timeout=10)
                if state.returncode == 0 and state.stdout.strip() == 'false':
                    break
                response = subprocess.run(['docker', 'exec', name, 'wget', '-qO-',
                    'http://localhost:8080/api/v1/actuator/health/readiness'],
                    capture_output=True, text=True, timeout=10)
                if response.returncode == 0 and json.loads(response.stdout).get('status') == 'UP':
                    return
                time.sleep(.5)
            logs = subprocess.run(['docker', 'logs', '--tail', '400', name],
                                  capture_output=True, text=True, timeout=10)
            self.fail('Core role fixture did not become ready: ' + sanitized_startup_causes(logs.stdout + logs.stderr))
        finally:
            cleanup = subprocess.run(['docker', 'rm', '--force', name], capture_output=True, timeout=30)
            self.assertEqual(cleanup.returncode, 0, 'Owned Core container cleanup failed')


if __name__ == '__main__':
    unittest.main()
