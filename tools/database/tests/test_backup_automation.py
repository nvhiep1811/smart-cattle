"""Run actual PowerShell automation against an in-memory S3 CLI boundary, no providers."""
import json
import os
from pathlib import Path
import shutil
import unittest

from native_failure_fixture import CSC, native_failure_run
from owned_process import run_owned

ROOT = Path(__file__).resolve().parents[3]
PWSH = shutil.which('pwsh')
HARNESS = Path(__file__).with_name('powershell-automation-harness.ps1')


@unittest.skipUnless(PWSH, 'PowerShell 7 (pwsh) is required for backup automation behavior tests')
class BackupAutomationTests(unittest.TestCase):
    def scenario(self, name):
        run = run_owned([PWSH, '-NoProfile', '-NonInteractive', '-File', str(HARNESS), '-Scenario', name],
                             cwd=ROOT, capture_output=True, text=True, timeout=90)
        self.assertEqual(run.returncode, 0, run.stdout + run.stderr)
        return json.loads(run.stdout)

    @unittest.skipUnless(os.name == 'nt' and CSC.is_file(), 'Windows external Docker/age executable doubles')
    def test_native_nested_pending_completion_preserves_recovery_evidence_after_outer_cleanup(self):
        # Break caught: outer cleanup trusts only its control context, reports PASS,
        # then deletes a nested run whose real Complete-BackupResult threw PENDING.
        for mode, backup in (('cleanup-failed', 'PASS'), ('job-failed', 'FAILED')):
            with self.subTest(mode=mode), native_failure_run(PWSH, HARNESS, ROOT, mode) as run:
                self.assertEqual(run['exit'], 0, run['stderr'])
                self.assertIsNotNone(run['result'], run['stderr'])
                r = run['result']
                self.assertFalse(r['ok'])
                self.assertIn('Owned staging cleanup pending', r['error'])
                self.assertEqual(run['completion'][0]['CleanupStatus'], 'PENDING')
                self.assertEqual(r['nativeFixture']['Cleanup'], 'PENDING')
                self.assertEqual(r['nativeFixture']['Status'], 'FAILED')
                self.assertEqual(r['nativeFixture']['Backup'], backup)
                self.assertEqual(r['nativeFixture']['Restore'], 'NOT_RUN')
                self.assertEqual(r['calls'], [])
                nested = run['root'] / 'output' / run['nested']
                self.assertTrue(nested.is_dir(), 'Nested recovery directory must survive outer cleanup')
                completion = json.loads((nested / 'operation-result.json').read_text(encoding='utf-8'))
                self.assertEqual(completion, run['completion'][0], 'Original completion evidence must not be rewritten')
                self.assertEqual(completion['RunId'], run['nested'])
                self.assertEqual(completion['RemainingTargets'], ['/tmp/smartcattle-backup-' + run['nested']])
                self.assertIn(completion['RemainingTargets'][0], r['nativeFixture']['RemainingTargets'])
                self.assertEqual((nested / 'unknown-staging.txt').read_text(), 'KEEP_UNKNOWN')
                report = json.loads(Path(r['nativeFixture']['ReportPath']).read_text(encoding='utf-8'))
                self.assertEqual(report['Cleanup'], 'PENDING')
                self.assertEqual(report['FailureMessage'], r['error'])
                self.assertEqual(report['RemainingTargets'], r['nativeFixture']['RemainingTargets'])
                self.assertEqual(Path(report['RecoveryRoot']), run['root'])
                self.assertEqual(report['NestedRuns'][0]['RunId'], run['nested'])
                self.assertEqual(report['NestedRuns'][0]['CleanupStatus'], 'PENDING')
                self.assertNotIn('CANARY_SECRET', run['stdout'] + run['stderr'] + json.dumps(report))

    @unittest.skipUnless(os.name == 'nt' and CSC.is_file(), 'Windows external Docker/age executable doubles')
    def test_native_nested_context_failure_without_completion_preserves_uncertain_run(self):
        # A context that never reaches the entrypoint still owns remote staging;
        # its exact recovery targets must survive the outer cleanup.
        with native_failure_run(PWSH, HARNESS, ROOT, 'context-failed') as run:
            self.assertEqual(run['exit'], 0, run['stderr'])
            r = run['result']
            self.assertIsNotNone(r, run['stderr'])
            self.assertFalse(r['ok'])
            self.assertIn('Server/client major mismatch', r['error'])
            self.assertEqual(r['nativeFixture']['Cleanup'], 'PENDING')
            self.assertEqual(r['nativeFixture']['Status'], 'FAILED')
            self.assertEqual(r['calls'], [])
            nested = run['root'] / 'output' / run['nested']
            self.assertTrue(nested.is_dir(), 'Uncertain run must not be recursively removed')
            self.assertTrue((nested / 'operation-result.json').exists())
            completion = json.loads((nested / 'operation-result.json').read_text(encoding='utf-8'))
            self.assertEqual(completion, run['completion'][0])
            self.assertEqual(completion['InitializationStatus'], 'FAILED')
            self.assertEqual(completion['ContainerId'], 'fixture-container-id')
            self.assertEqual(completion['CleanupStatus'], 'PENDING')
            self.assertEqual(completion['RemainingTargets'], ['/tmp/smartcattle-backup-' + run['nested']])
            self.assertIn(completion['RemainingTargets'][0], r['nativeFixture']['RemainingTargets'])
            self.assertEqual((nested / 'unknown-staging.txt').read_text(), 'KEEP_UNKNOWN')
            self.assertIn('uncertain-nested-backup-run:' + run['nested'], r['nativeFixture']['RemainingTargets'])
            report = json.loads(Path(r['nativeFixture']['ReportPath']).read_text(encoding='utf-8'))
            self.assertEqual(report['Cleanup'], 'PENDING')
            self.assertEqual(report['FailureMessage'], r['error'])
            self.assertEqual(Path(report['RecoveryRoot']), run['root'])
            self.assertEqual(report['NestedRuns'][0]['RunId'], run['nested'])
            self.assertEqual(report['NestedRuns'][0]['CleanupStatus'], 'PENDING')
            self.assertNotIn('CANARY_SECRET', run['stdout'] + run['stderr'] + json.dumps(report))

    @unittest.skipUnless(os.name == 'nt' and CSC.is_file(), 'Windows external Docker/age executable doubles')
    def test_clean_nested_backup_does_not_become_cleanup_pending_when_restore_fails(self):
        # Characterization: a real completed local backup has an owned PASS
        # ledger; an unrelated restore failure must not imply pending staging.
        # Decrypt deliberately fails in the external fake. This is NOT evidence
        # of a successful native PostgreSQL/age restore.
        with native_failure_run(PWSH, HARNESS, ROOT, 'restore-failed') as run:
            self.assertEqual(run['exit'], 0, run['stderr'])
            r = run['result']
            self.assertIsNotNone(r, run['stderr'])
            self.assertFalse(r['ok'])
            self.assertIn('Restore failed; creationState=NOT_CREATED', r['error'])
            self.assertEqual(r['nativeFixture']['Backup'], 'PASS')
            self.assertEqual(r['nativeFixture']['Cleanup'], 'PASS')
            self.assertEqual(r['nativeFixture']['Status'], 'FAILED')
            self.assertEqual(r['nativeFixture']['RemainingTargets'], [])
            self.assertEqual(r['nativeFixture']['NestedRuns'][0]['CleanupStatus'], 'PASS')
            self.assertFalse(run['root'].exists(), 'Confirmed clean synthetic run should retain normal cleanup')
            report = json.loads(Path(r['nativeFixture']['ReportPath']).read_text(encoding='utf-8'))
            self.assertEqual(report['FailureMessage'], r['error'])
            self.assertNotIn('CANARY_SECRET', run['stdout'] + run['stderr'] + json.dumps(report))

    def test_upload_encrypts_locally_and_publishes_manifest_after_ciphertext_verification(self):
        r = self.scenario('backup')
        self.assertTrue(r['ok'], r)
        self.assertEqual(r['result']['Status'], 'PASS')
        puts = [c for c in r['calls'] if c['op'] == 'put-object']
        self.assertEqual([p['key'].split('/')[-1] for p in puts], ['database.dump.age', 'manifest.json'])
        self.assertTrue(all(p['conditional'] == '*' for p in puts))
        archive_get = next(i for i, c in enumerate(r['calls']) if c['op'] == 'get-object' and c['key'].endswith('.age'))
        manifest_put = next(i for i, c in enumerate(r['calls']) if c['op'] == 'put-object' and c['key'].endswith('manifest.json'))
        self.assertLess(archive_get, manifest_put)
        self.assertEqual(r['backupCalls'], 1)
        self.assertNotIn('CANARY_SECRET', json.dumps(r))

    def test_dedicated_backup_bucket_can_publish_without_accessing_app_bucket(self):
        # Break caught: config still pins the app attachment bucket, preventing
        # the separately authorized backup bucket from reaching the uploader.
        r = self.scenario('dedicated-bucket')
        self.assertTrue(r['ok'], r)
        self.assertEqual(r['result']['Offsite'], 'VERIFIED_DOWNLOAD_SHA256')
        self.assertTrue(r['calls'])
        self.assertTrue(all(c['bucket'] == 'smartcattle-backups' for c in r['calls']))

    def test_fixture_root_has_operator_permissions_before_secret_files_are_created(self):
        r = self.scenario('backup')
        self.assertTrue(r['ok'], r)
        self.assertTrue(r['fixtureRootProtected'])

    def test_shared_app_bucket_is_rejected_before_dump_or_provider_io(self):
        r = self.scenario('shared-app-bucket')
        self.assertFalse(r['ok'], r)
        self.assertEqual(r['backupCalls'], 0)
        self.assertEqual(r['calls'], [])

    def test_live_fixture_requires_explicit_approval_before_reading_operator_config(self):
        run = run_owned([PWSH, '-NoProfile', '-NonInteractive', '-File', str(HARNESS),
                              '-Scenario', 'native-fixture', '-LiveR2ConfigPath',
                              str(ROOT / 'backups/operator/backup-automation.local.json')],
                             cwd=ROOT, capture_output=True, text=True, timeout=30)
        self.assertNotEqual(run.returncode, 0)
        self.assertIn('Live R2 fixture requires explicit approval', run.stderr)

    def test_live_fixture_does_not_accept_approval_for_non_native_scenarios(self):
        run = run_owned([PWSH, '-NoProfile', '-NonInteractive', '-File', str(HARNESS),
                              '-Scenario', 'backup', '-LiveR2ConfigPath',
                              str(ROOT / 'backups/operator/backup-automation.local.json'), '-ApproveLiveR2'],
                             cwd=ROOT, capture_output=True, text=True, timeout=30)
        self.assertNotEqual(run.returncode, 0)
        self.assertIn('Live R2 fixture requires explicit approval', run.stderr)

    def test_live_canary_confirms_conditions_and_cleans_only_its_owned_key(self):
        r = self.scenario('live-canary')
        self.assertTrue(r['ok'], r)
        self.assertEqual(r['result']['DeleteMismatch'], 'REJECTED_412_BYTES_PRESERVED')
        self.assertTrue(r['liveCanary']['ConditionalDeleteVerified'])
        self.assertEqual(r['liveCanary']['ObjectsRemaining'], 0)

    def test_live_canary_detects_provider_ignoring_delete_condition_without_pruning(self):
        r = self.scenario('live-canary-ignore-delete')
        self.assertTrue(r['ok'], r)
        self.assertEqual(r['result']['DeleteMismatch'], 'IGNORED_OBJECT_REMOVED')
        self.assertFalse(r['liveCanary']['ConditionalDeleteVerified'])
        self.assertEqual(len([c for c in r['calls'] if c['op'] == 'delete-object']), 1)

    def test_live_canary_delete_denied_keeps_recovery_object_and_never_falls_back(self):
        r = self.scenario('live-canary-delete-denied')
        self.assertFalse(r['ok'], r)
        self.assertFalse(r['liveCanary']['ConditionalDeleteVerified'])
        self.assertEqual(r['liveCanary']['ObjectsRemaining'], 1)
        self.assertEqual(len([c for c in r['calls'] if c['op'] == 'delete-object']), 1)

    def test_lost_upload_ack_reconciles_identical_object_without_overwriting(self):
        r = self.scenario('lost-ack')
        self.assertTrue(r['ok'], r)
        self.assertEqual(len([c for c in r['calls'] if c['op'] == 'put-object']), 2)

    def test_transient_failures_retry_same_object_with_bounded_attempts(self):
        r = self.scenario('retry')
        self.assertTrue(r['ok'], r)
        puts = [c for c in r['calls'] if c['op'] == 'put-object' and c['key'].endswith('.age')]
        self.assertEqual(len(puts), 3)
        self.assertEqual(len({c['key'] for c in puts}), 1)

    def test_resume_uses_owned_pending_run_not_a_new_dump(self):
        r = self.scenario('resume')
        self.assertTrue(r['firstFailed'], r)
        self.assertTrue(r['ok'], r)
        self.assertEqual(r['backupCalls'], 1)
        self.assertEqual(r['result']['RunId'], r['runId'])

    def test_verified_run_cannot_be_recreated_after_remote_retirement_or_loss(self):
        r = self.scenario('verified-removed')
        self.assertFalse(r['ok'], r)
        self.assertEqual(r['backupCalls'], 1)
        self.assertFalse(any(c['op'] == 'put-object' for c in r['calls']))

    def test_verification_cleanup_preserves_unexpected_files_and_fails(self):
        r = self.scenario('verification-cleanup')
        self.assertFalse(r['ok'], r)
        self.assertNotEqual(r['ledgerStatus'], 'VERIFIED')

    def test_registration_refuses_existing_task_without_overwriting(self):
        r = self.scenario('task-exists')
        self.assertFalse(r['ok'], r)
        self.assertEqual(r['taskWrites'], 0)

    def test_head_permission_errors_are_never_treated_as_missing(self):
        r = self.scenario('head-denied')
        self.assertFalse(r['ok'])
        self.assertFalse(any(c['op'] == 'put-object' for c in r['calls']))

    def test_foreign_or_changed_existing_objects_are_preserved(self):
        r = self.scenario('collision')
        self.assertFalse(r['ok'])
        self.assertTrue(r['foreignPreserved'])
        self.assertFalse(any(c['op'] in ('put-object', 'delete-object') for c in r['calls']))

    def test_hash_metadata_alone_cannot_claim_verified_upload(self):
        for scenario in ('corrupt-download', 'manifest-corrupt'):
            r = self.scenario(scenario)
            self.assertFalse(r['ok'], r)
            self.assertNotEqual(r['ledgerStatus'], 'VERIFIED')

    def test_plaintext_corrupt_or_unowned_local_input_never_uploads(self):
        for scenario in ('plaintext', 'local-corrupt', 'unowned-resume'):
            r = self.scenario(scenario)
            self.assertFalse(r['ok'], r)
            self.assertFalse(any(c['op'] == 'put-object' for c in r['calls']))

    def test_cleanup_pending_blocks_upload_even_after_successful_dump(self):
        r = self.scenario('cleanup-pending')
        self.assertFalse(r['ok'])
        self.assertFalse(r['calls'])

    def test_monitor_uses_remote_verified_snapshot_not_local_success(self):
        for scenario, expected in (('monitor-fresh', 'FRESH'), ('monitor-stale', 'STALE'), ('monitor-missing', 'MISSING')):
            r = self.scenario(scenario)
            self.assertTrue(r['ok'], r)
            self.assertEqual(r['result']['Status'], expected, r)
            self.assertEqual(r['backupCalls'], 0)
            self.assertNotIn('source_fixture', json.dumps(r['result']))

    def test_retention_keeps_last_known_good_and_deletes_only_verified_old_owned_pair(self):
        r = self.scenario('retention')
        self.assertTrue(r['ok'], r)
        self.assertTrue(r['newestPreserved'])
        deletes = [c for c in r['calls'] if c['op'] == 'delete-object']
        self.assertEqual(len(deletes), 2)
        self.assertTrue(all(c['conditional'] not in (None, '*', '') for c in deletes))
        self.assertTrue(all(c['key'].startswith('db-backups/' + 'a' * 32 + '/') for c in deletes))
        self.assertTrue(r['localPreserved'])

    def test_remote_pruning_requires_explicit_provider_conditional_delete_verification(self):
        r = self.scenario('retention-capability-unverified')
        self.assertFalse(r['ok'], r)
        self.assertIn('Conditional DELETE capability', r['error'])
        self.assertFalse(any(c['op'] in ('put-object', 'delete-object') for c in r['calls']))

    def test_uncertain_retention_preserves_objects_and_fails_cleanup(self):
        for scenario in ('retention-incomplete', 'retention-foreign', 'retention-corrupt', 'retention-delete-failed'):
            r = self.scenario(scenario)
            self.assertFalse(r['ok'], r)
            self.assertTrue(r['newestPreserved'])
            self.assertTrue(r['uncertainPreserved'])

    def test_dry_run_has_no_database_bucket_secret_or_task_side_effects(self):
        r = self.scenario('dry-run')
        self.assertTrue(r['ok'], r)
        self.assertEqual(r['result']['Status'], 'DRY_RUN')
        self.assertEqual(r['calls'], [])
        self.assertEqual(r['backupCalls'], 0)

    def test_public_job_rejects_unprovisioned_example_with_nonzero_sanitized_failure(self):
        entry = HARNESS.parent.parent / 'run-backup-automation.ps1'
        example = entry.with_name('backup-automation.example.json')
        run = run_owned([PWSH, '-NoProfile', '-NonInteractive', '-File', str(entry),
                              '-ConfigPath', str(example), '-Mode', 'Backup'],
                             cwd=ROOT, capture_output=True, text=True, timeout=30)
        self.assertEqual(run.returncode, 1)
        self.assertIn('FAILED/PENDING', run.stderr)
        self.assertEqual(run.stdout.strip(), '')
        self.assertNotIn('OperatorSecrets', run.stderr)

    def test_path_prefix_bucket_endpoint_and_secret_source_guards(self):
        for scenario in ('bad-prefix', 'bad-bucket', 'bad-endpoint', 'traversal', 'app-env', 'unsafe-secret', 'duplicate-config'):
            r = self.scenario(scenario)
            self.assertFalse(r['ok'], r)
            self.assertEqual(r['calls'], [])
            self.assertEqual(r['backupCalls'], 0)

    def test_overlap_lock_blocks_second_job_without_touching_its_owner(self):
        r = self.scenario('locked')
        self.assertFalse(r['ok'], r)
        self.assertEqual(r['backupCalls'], 0)
        self.assertEqual(r['calls'], [])

    def test_scheduler_plan_is_opt_in_with_backup_and_monitor_and_no_secrets(self):
        r = self.scenario('schedule-plan')
        self.assertTrue(r['ok'], r)
        self.assertEqual(r['taskWrites'], 0)
        self.assertEqual(len(r['result']['Tasks']), 2)
        self.assertEqual({t['Mode'] for t in r['result']['Tasks']}, {'Backup', 'Monitor'})
        self.assertNotIn('CANARY_SECRET', json.dumps(r['result']))

    def test_cli_child_environment_does_not_inherit_app_aws_or_database_credentials(self):
        r = self.scenario('child-env')
        self.assertTrue(r['ok'], r)
        self.assertTrue(r['environmentRestored'])
        self.assertEqual(r['child']['AWS_ACCESS_KEY_ID'], None)
        self.assertEqual(r['child']['PGPASSWORD'], None)
        self.assertEqual(r['child']['AWS_EC2_METADATA_DISABLED'], 'true')
        self.assertEqual(r['child']['AWS_CONFIG_FILE'], r['emptyConfig'])

    def test_local_retention_deletes_only_old_ciphertext_preserving_metadata_and_latest(self):
        r = self.scenario('local-retention')
        self.assertTrue(r['ok'], r)
        self.assertFalse(r['localRetention']['oldExists'])
        self.assertTrue(r['localRetention']['newExists'])
        self.assertTrue(r['localRetention']['manifestUnchanged'])
        self.assertTrue(r['localRetention']['ledgerUnchanged'])
        self.assertFalse(any(c['op'] in ('put-object', 'delete-object') for c in r['calls']))
        self.assertTrue(any(c['op'] == 'get-object' and c['key'].endswith('.age') for c in r['calls']))

    def test_local_retention_keeps_weekly_minimum_age_and_protected_runs(self):
        r = self.scenario('local-retention-policy')
        self.assertTrue(r['ok'], r)
        self.assertFalse(r['localRetention']['oldExists'])
        for key in ('newExists', 'weeklyPreserved', 'youngPreserved', 'protectedPreserved'):
            self.assertTrue(r['localRetention'][key], r)
        r = self.scenario('local-retention-weekly')
        self.assertTrue(r['ok'], r)
        self.assertTrue(r['localRetention']['oldExists'], r)
        r = self.scenario('local-retention-min-age')
        self.assertTrue(r['ok'], r)
        self.assertTrue(r['localRetention']['oldExists'], r)
        r = self.scenario('local-retention-keep-last')
        self.assertTrue(r['ok'], r)
        self.assertTrue(r['localRetention']['newExists'], r) # Older than min-age: keep-last protects it.
        self.assertFalse(r['localRetention']['oldExists'], r)

    def test_local_retention_requires_its_own_opt_in_and_dry_run_never_deletes(self):
        for scenario in ('local-retention-disabled', 'local-retention-dry-run'):
            r = self.scenario(scenario)
            self.assertEqual(r['ok'], scenario.endswith('dry-run'), r)
            self.assertTrue(r['localRetention']['oldExists'])
            self.assertTrue(r['localRetention']['newExists'])
            self.assertEqual(r['calls'], [])

    def test_local_retention_preserves_uncertain_mismatch_and_extra_files_without_deletion(self):
        for scenario in ('local-retention-missing', 'local-retention-foreign', 'local-retention-pending',
                         'local-retention-corrupt', 'local-retention-extra', 'local-retention-outside',
                         'local-retention-bundle-link', 'local-retention-remote-corrupt',
                         'local-retention-remote-race', 'local-retention-local-race'):
            r = self.scenario(scenario)
            self.assertFalse(r['ok'], r)
            self.assertTrue(r['localRetention']['oldExists'])
            self.assertTrue(r['localRetention']['newExists'])
            self.assertTrue(r['localRetention']['manifestUnchanged'])
            self.assertTrue(r['localRetention']['ledgerUnchanged'])
            self.assertFalse(any(c['op'] in ('put-object', 'delete-object') for c in r['calls']))
            if scenario.endswith('extra'):
                self.assertTrue(r['localRetention']['unknownPreserved'])
            if scenario.endswith(('outside', 'bundle-link')):
                self.assertTrue(r['localRetention']['outsidePreserved'])

    def test_local_retention_runs_before_offsite_prune_when_both_are_enabled(self):
        r = self.scenario('local-retention-combined')
        self.assertTrue(r['ok'], r)
        self.assertFalse(r['localRetention']['oldExists'])
        self.assertFalse(r['uncertainPreserved'])
        self.assertTrue(r['localRetention']['newExists'])
        self.assertTrue(r['localRetention']['manifestUnchanged'])
        self.assertTrue(r['localRetention']['ledgerUnchanged'])
        self.assertEqual(r['result']['LocalRetention']['DeletedArchives'], 1)

    def test_local_retention_public_entrypoint_fails_nonzero_without_opt_in(self):
        r = self.scenario('local-retention-entrypoint')
        self.assertTrue(r['ok'], r)
        self.assertEqual(r['result']['ExitCode'], 1)
        self.assertEqual(r['result']['Stdout'].strip(), '')
        self.assertIn('FAILED/PENDING', r['result']['Stderr'])
        self.assertTrue(r['localRetention']['oldExists'])
        self.assertTrue(r['localRetention']['newExists'])
        self.assertEqual(r['calls'], [])

    def test_backup_job_applies_local_retention_only_after_verified_publish(self):
        r = self.scenario('local-retention-backup')
        self.assertTrue(r['ok'], r)
        self.assertEqual(r['backupCalls'], 1)
        self.assertEqual(r['ledgerStatus'], 'VERIFIED')
        self.assertEqual(r['result']['LocalRetention']['DeletedArchives'], 1)
        self.assertFalse(r['localRetention']['oldExists'])
        self.assertTrue(r['localRetention']['newExists'])
        self.assertTrue(r['localRetention']['manifestUnchanged'])
        self.assertTrue(r['localRetention']['ledgerUnchanged'])

    @unittest.skipUnless(os.name == 'nt', 'Windows delete-denied file-sharing fixture')
    def test_local_retention_delete_failure_preserves_archive_and_metadata(self):
        r = self.scenario('local-retention-delete-failed')
        self.assertFalse(r['ok'], r)
        self.assertTrue(r['localRetention']['oldExists'])
        self.assertTrue(r['localRetention']['manifestUnchanged'])
        self.assertTrue(r['localRetention']['ledgerUnchanged'])


if __name__ == '__main__':
    unittest.main(verbosity=2)
