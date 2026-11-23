"""Behavior tests invoke the real PowerShell module with external CLI adapters stubbed."""
import json
import os
from pathlib import Path
import shutil
import tempfile
import unittest

from owned_process import run_owned
from native_failure_fixture import CSC, native_failure_run

ROOT = Path(__file__).resolve().parents[3]
PWSH = shutil.which('pwsh') or str(Path(os.environ['USERPROFILE']) / '.cache/codex-runtimes/codex-primary-runtime/dependencies/native/powershell/pwsh.exe')
HARNESS = Path(__file__).with_name('powershell-backup-harness.ps1')


class BackupBoundaryTests(unittest.TestCase):
    @unittest.skipUnless(os.name == 'nt' and CSC.is_file(), 'Windows external Docker/age executable doubles')
    def test_public_context_initialization_failure_retains_owned_cleanup_evidence(self):
        # Break caught: constructor cleanup discards its result and the public
        # finally cannot report anything because context assignment never happened.
        for entry in ('backup-postgres.ps1', 'restore-postgres.ps1'):
            for mode, status in (('public-context-pending', 'PENDING'), ('public-context-clean', 'PASS')):
                with self.subTest(entry=entry, mode=mode), native_failure_run(PWSH, None, ROOT, mode, public_entry=entry) as run:
                    self.assertNotEqual(run['exit'], 0)
                    self.assertIn('Server/client major mismatch', run['stderr'])
                    owned = run['root'] / 'output' / run['nested']
                    evidence = owned / 'operation-result.json'
                    self.assertTrue(evidence.is_file(), 'Failed context must retain operation-result.json')
                    summary = json.loads(evidence.read_text(encoding='utf-8'))
                    self.assertEqual(run['completion'], [summary])
                    self.assertEqual(summary['RunId'], run['nested'])
                    self.assertEqual(Path(summary['RunDirectory']), owned)
                    self.assertEqual(summary['ContainerId'], 'fixture-container-id')
                    remote = '/tmp/smartcattle-backup-' + run['nested']
                    self.assertEqual(summary['RemoteDirectory'], remote)
                    self.assertEqual(summary['InitializationStatus'], 'FAILED')
                    self.assertEqual(summary['CleanupStatus'], status)
                    self.assertEqual(summary['RemainingTargets'], [remote] if status == 'PENDING' else [])
                    self.assertNotIn('PASS', [summary.get('BackupStatus'), summary.get('RestoreStatus')])
                    self.assertEqual((owned / 'unknown-staging.txt').read_text(), 'KEEP_UNKNOWN')
                    self.assertFalse((owned / 'pgpass').exists())
                    cleanup = [line.split('\t') for line in run['calls'] if '\trm\t' in line or '\trmdir\t' in line]
                    self.assertEqual(cleanup, [
                        ['docker', 'exec', 'fixture-container-id', 'rm', '-f',
                         remote + '/pgpass', remote + '/database.dump', remote + '/decrypted.dump'],
                        ['docker', 'exec', 'fixture-container-id', 'rmdir', remote]])
                    self.assertNotIn('CANARY_SECRET', run['stdout'] + run['stderr'] + json.dumps(summary) + '\n'.join(run['calls']))

    @unittest.skipUnless(os.name == 'nt' and CSC.is_file(), 'Windows external Docker/age executable doubles')
    def test_public_context_failure_does_not_overwrite_existing_evidence_or_mask_root_cause(self):
        for entry in ('backup-postgres.ps1', 'restore-postgres.ps1'):
            with self.subTest(entry=entry), native_failure_run(PWSH, None, ROOT, 'public-context-collision', public_entry=entry) as run:
                self.assertNotEqual(run['exit'], 0)
                self.assertIn('Server/client major mismatch', run['stderr'])
                evidence = run['root'] / 'output' / run['nested'] / 'operation-result.json'
                self.assertEqual(evidence.read_text(), 'KEEP_ORIGINAL_EVIDENCE')
                self.assertEqual(len(run['completion']), 1, 'Console recovery evidence must survive a refused overwrite')
                self.assertEqual(run['completion'][0]['CleanupStatus'], 'PENDING')
                self.assertEqual(run['completion'][0]['RemainingTargets'], ['/tmp/smartcattle-backup-' + run['nested']])
                self.assertNotIn('CANARY_SECRET', run['stdout'] + run['stderr'])

    def test_cli_stubs_never_write_into_the_callers_working_directory(self):
        with tempfile.TemporaryDirectory(prefix='smartcattle-backup-cwd-') as directory:
            run = run_owned([PWSH, '-NoProfile', '-File', str(HARNESS), '-Scenario', 'backup'],
                                 cwd=directory, text=True, capture_output=True, timeout=90)
            self.assertEqual(run.returncode, 0, run.stdout + run.stderr)
            self.assertTrue(json.loads(run.stdout)['ok'])
            self.assertEqual(list(Path(directory).iterdir()), [])

    def scenario(self, name):
        run = run_owned([PWSH, '-NoProfile', '-File', str(HARNESS), '-Scenario', name],
                             cwd=ROOT, text=True, capture_output=True, timeout=90)
        self.assertEqual(run.returncode, 0, run.stdout + run.stderr)
        return json.loads(run.stdout)

    def test_backup_uses_custom_archive_and_binary_safe_files(self):
        r = self.scenario('backup')
        self.assertTrue(r['ok'], r)
        dump = next(c for c in r['calls'] if c['tool'] == 'pg_dump')
        self.assertIn('--format=custom', dump['args'])
        self.assertTrue(any(a.startswith('--file=') for a in dump['args']))
        self.assertGreater(r['manifest']['bytes'], 0)
        self.assertEqual(len(r['manifest']['sha256']), 64)
        self.assertFalse(r['plaintextRemaining'])

    def test_real_backup_rejects_missing_age_before_dump(self):
        r = self.scenario('missing-age')
        self.assertFalse(r['ok'])
        self.assertFalse(any(c['tool'] == 'pg_dump' for c in r['calls']))

    def test_password_never_enters_args_logs_or_manifest(self):
        r = self.scenario('secret-failure')
        self.assertFalse(r['ok'])
        self.assertNotIn('CANARY_SECRET_123', json.dumps(r))

    def test_restore_rejects_existing_or_racing_target(self):
        for name in ('existing-target', 'racing-target'):
            r = self.scenario(name)
            self.assertFalse(r['ok'], name)
            self.assertFalse(any(c['tool'] == 'pg_restore' and any(a.startswith('--dbname=') for a in c['args']) for c in r['calls']))
            self.assertFalse(any(c['operation'] == 'drop_database' for c in r['calls']))

    def test_corrupt_ciphertext_wrong_identity_or_major_fails_before_createdb(self):
        for name in ('corrupt', 'wrong-key', 'major-mismatch', 'traversal-manifest'):
            r = self.scenario(name)
            self.assertFalse(r['ok'], name)
            self.assertFalse(any(c['operation'] == 'create_database' for c in r['calls']), name)

    def test_restore_is_new_database_single_transaction_and_explicit_target(self):
        r = self.scenario('restore')
        self.assertTrue(r['ok'], r)
        restore = next(c for c in r['calls'] if c['tool'] == 'pg_restore' and '--dbname=restore_fixture' in c['args'])
        for flag in ('--exit-on-error', '--single-transaction', '--no-owner', '--no-privileges'):
            self.assertIn(flag, restore['args'])
        self.assertIn('--dbname=restore_fixture', restore['args'])
        for flag in ('--clean', '--create', '--if-exists'):
            self.assertNotIn(flag, restore['args'])

    def test_reparse_escape_and_existing_output_are_rejected(self):
        for name in ('path-escape', 'junction', 'existing-output'):
            r = self.scenario(name)
            self.assertFalse(r['ok'], name)
            self.assertTrue(r['canaryPreserved'], name)

    def test_dry_run_creates_no_artifacts_and_cleans_nothing(self):
        r = self.scenario('dry-run')
        self.assertTrue(r['ok'], r)
        self.assertFalse(r['artifactsCreated'])
        self.assertFalse(any(c['operation'] in ('create_database', 'drop_database', 'mkdir', 'remove') for c in r['calls']))

    def test_identifier_injection_is_rejected_before_cli(self):
        r = self.scenario('injection')
        self.assertFalse(r['ok'])
        self.assertEqual(r['calls'], [])

    def test_process_timeout_output_cap_and_child_environment(self):
        r = self.scenario('process-boundaries')
        self.assertTrue(r['timeoutDetected'])
        self.assertTrue(r['boundedOutput'])
        self.assertTrue(r['environmentRestored'])

    def test_drill_refuses_other_container_and_output_before_mutation(self):
        script = HARNESS.parent.parent / 'verify-postgres-restore.ps1'
        for flags in (['-Container', 'some-other-project-pg'], ['-OutputDirectory', str(ROOT)]):
            run = run_owned([PWSH, '-NoProfile', '-File', str(script), *flags],
                                 cwd=ROOT, text=True, capture_output=True, timeout=20)
            self.assertNotEqual(run.returncode, 0)
            self.assertTrue('restricted' in run.stderr or 'Drill output' in run.stderr)

    def test_drill_cleanup_requires_marker_run_ledger_and_stopped_jobs(self):
        for name in ('cleanup-marker', 'cleanup-ledger', 'cleanup-active-job'):
            r = self.scenario(name)
            self.assertFalse(r['ok'], name)
            self.assertIn('ownership', r['error'].lower(), name)
            self.assertFalse(any(c['operation'] == 'drop_database' for c in r['calls']), name)

    def test_archive_versions_and_payload_are_checked_before_create(self):
        for name in ('archive-major', 'archive-payload'):
            r = self.scenario(name)
            self.assertFalse(r['ok'], name)
            self.assertFalse(any(c['operation'] == 'create_database' for c in r['calls']), name)
            if name == 'archive-payload':
                self.assertFalse(r['jobsStopped'])
                self.assertEqual(r['cleanup']['CleanupStatus'], 'PENDING')
        r = self.scenario('restore')
        decode = next(i for i, c in enumerate(r['calls']) if '--file=/dev/null' in c['args'])
        create = next(i for i, c in enumerate(r['calls']) if c['operation'] == 'create_database')
        self.assertLess(decode, create)

    def test_disconnected_job_with_no_backend_keeps_remote_artifacts_pending(self):
        r = self.scenario('delayed-job')
        self.assertFalse(r['ok'])
        self.assertFalse(r['jobsStopped'])
        self.assertEqual(r['cleanup']['CleanupStatus'], 'PENDING')
        self.assertFalse(any(c['operation'] == 'remove' for c in r['calls']))
        cancel = next(c for c in r['calls'] if any('pg_cancel_backend' in a for a in c['args']))
        sql = cancel['args'][0]
        self.assertIn("AND usename='test_user' AND datname='source_fixture'", sql)
        self.assertIn("application_name='sc_backup_", sql)
        self.assertNotIn('pg_terminate_backend', sql)

    def test_post_preflight_operations_pin_immutable_container_id(self):
        r = self.scenario('restore')
        self.assertTrue(r['ok'], r)
        for c in r['calls']:
            self.assertNotIn('test-pg', c['args'])
            self.assertFalse(any(a.startswith('test-pg:') for a in c['args']))

    def test_pending_cleanup_is_reported_as_failure_with_completed_operation(self):
        r = self.scenario('cleanup-pending-result')
        self.assertFalse(r['ok'])
        self.assertIn('cleanup pending', r['error'].lower())
        self.assertEqual(r['finalized']['BackupStatus'], 'PASS')
        self.assertEqual(r['finalized']['CleanupStatus'], 'PENDING')
        self.assertTrue(r['finalized']['RemainingTargets'])

    def test_lost_create_ack_records_uncertainty_without_claiming_ownership(self):
        r = self.scenario('lost-create-ack')
        self.assertFalse(r['ok'])
        self.assertIn('UNKNOWN', r['error'])
        self.assertIn('restore_fixture', r['error'])
        self.assertEqual(r['attempt']['targetDatabase'], 'restore_fixture')
        self.assertEqual(r['attempt']['creationState'], 'UNKNOWN')
        self.assertFalse(any(c['operation'] == 'drop_database' for c in r['calls']))

    def test_local_deletion_denial_keeps_evidence_and_continues_other_owned_cleanup(self):
        # Break caught: local denial aborts later targets and durable finalization.
        for file in ('pgpass', 'database.dump', 'decrypted.dump'):
            with self.subTest(file=file):
                r = self.scenario('cleanup-local-denied-' + file)
                self.assertFalse(r['ok'])
                self.assertIn('cleanup pending', r['error'].lower())
                local = r['localCleanup']
                self.assertEqual(local['attempts'], ['pgpass', 'database.dump', 'decrypted.dump'])
                self.assertEqual(local['remainingFiles'], [file])
                self.assertFalse(local['remoteCreated'])
                expected = [str(Path(local['runDirectory']) / file)]
                self.assertEqual(r['finalized']['CleanupStatus'], 'PENDING')
                self.assertEqual(r['finalized']['RemainingTargets'], expected)
                self.assertEqual(local['evidence']['RemainingTargets'], expected)
                self.assertEqual(local['evidence']['CleanupStatus'], 'PENDING')
                self.assertEqual(local['evidence']['BackupStatus'], 'PASS')
                self.assertEqual(json.loads(local['console']), local['evidence'])
                self.assertNotIn('CANARY_SECRET_123', json.dumps(r))
                self.assertTrue(r['canaryPreserved'])
                self.assertEqual([c['args'] for c in r['calls']], [
                    ['exec', 'test-container-id', 'rm', '-f', *[
                        local['remoteDirectory'] + '/' + f for f in ('pgpass', 'database.dump', 'decrypted.dump')]],
                    ['exec', 'test-container-id', 'rmdir', local['remoteDirectory']]])

    def test_local_cleanup_verifies_absence_even_when_delete_returns_success(self):
        r = self.scenario('cleanup-local-noop')
        self.assertFalse(r['ok'], 'A successful deletion call is not proof of absence')
        self.assertEqual(r['localCleanup']['remainingFiles'], ['pgpass'])
        self.assertEqual(r['localCleanup']['evidence']['CleanupStatus'], 'PENDING')

    def test_local_failure_does_not_bypass_remote_active_job_safety(self):
        r = self.scenario('cleanup-local-active-job')
        self.assertFalse(r['ok'])
        local = r['localCleanup']
        self.assertEqual(local['remainingFiles'], ['pgpass'])
        self.assertEqual(local['evidence']['RemainingTargets'], [
            str(Path(local['runDirectory']) / 'pgpass'), local['remoteDirectory']])
        self.assertTrue(local['remoteCreated'])
        self.assertEqual(r['calls'], [])

    def test_local_reparse_target_is_preserved_without_aborting_other_cleanup(self):
        r = self.scenario('cleanup-local-reparse')
        self.assertFalse(r['ok'])
        local = r['localCleanup']
        self.assertTrue(local['reparseTargetPreserved'])
        self.assertEqual(local['remainingFiles'], ['pgpass'])
        self.assertNotIn('pgpass', local['attempts'])
        self.assertEqual(local['evidence']['CleanupStatus'], 'PENDING')
        self.assertFalse(local['remoteCreated'])

    def test_local_cleanup_failure_records_pending_when_operation_result_is_lost(self):
        r = self.scenario('cleanup-local-null-result')
        self.assertFalse(r['ok'])
        self.assertIsNone(r['finalized'])
        self.assertIsNotNone(r['localCleanup']['evidence'], 'Pending cleanup must persist operation-result.json')
        self.assertEqual(r['localCleanup']['evidence']['CleanupStatus'], 'PENDING')
        self.assertNotIn('BackupStatus', r['localCleanup']['evidence'])
        self.assertNotIn('CANARY_SECRET_123', json.dumps(r))

    def test_public_scripts_exit_nonzero_when_cleanup_pending(self):
        r = self.scenario('public-cleanup-pending')
        self.assertTrue(r['ok'], r)
        self.assertEqual(len(r['publicResults']), 2)
        for result in r['publicResults']:
            self.assertNotEqual(result['exitCode'], 0, result['entry'])
            self.assertIn('cleanup pending', result['stderr'].lower())
            self.assertIn('PENDING', result['stdout'])
            self.assertIn('PASS', result['stdout'])

    def test_public_scripts_exit_nonzero_and_retain_evidence_on_local_deletion_denial(self):
        r = self.scenario('public-local-cleanup-denied')
        self.assertTrue(r['ok'], r)
        self.assertEqual(len(r['publicResults']), 2)
        for result in r['publicResults']:
            with self.subTest(entry=result['entry']):
                self.assertNotEqual(result['exitCode'], 0)
                self.assertIn('cleanup pending', result['stderr'].lower())
                summary = json.loads(result['stdout'])
                self.assertEqual(summary, result['evidence'])
                self.assertEqual(summary['CleanupStatus'], 'PENDING')
                self.assertEqual(result['remainingFiles'], ['pgpass'])
                self.assertEqual(len(summary['RemainingTargets']), 1)
                self.assertEqual(Path(summary['RemainingTargets'][0]).name, 'pgpass')
                operation = 'BackupStatus' if result['entry'] == 'backup-postgres.ps1' else 'RestoreStatus'
                self.assertEqual(summary[operation], 'PASS')
                self.assertEqual([call[2] for call in result['remoteCalls']], ['rm', 'rmdir'])
                self.assertNotIn('CANARY_SECRET_123', json.dumps(result))


if __name__ == '__main__':
    unittest.main()
