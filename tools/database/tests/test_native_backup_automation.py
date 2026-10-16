"""Opt-in real PostgreSQL/age fixture drill. No Maven, app data, R2 or schedule calls."""
import json
import os
from pathlib import Path
import shutil
import unittest

from owned_process import run_owned

PWSH = shutil.which('pwsh')
ROOT = Path(__file__).resolve().parents[3]


@unittest.skipUnless(PWSH and os.environ.get('SMARTCATTLE_NATIVE_FIXTURE') == '1',
                     'Opt-in fixture Docker API permission and pwsh required')
class NativeBackupAutomationTest(unittest.TestCase):
    def test_real_dump_age_automation_verify_and_restore_in_new_native_fixture(self):
        harness = Path(__file__).with_name('powershell-automation-harness.ps1')
        migration_count = sum(1 for path in (ROOT / 'services/core-service/src/main/resources/db/migration').glob('V*__*.sql') if path.is_file())
        run = run_owned([PWSH, '-NoProfile', '-NonInteractive', '-File', str(harness),
                              '-Scenario', 'native-fixture'],
                             cwd=ROOT, capture_output=True, text=True, timeout=600)
        self.assertEqual(run.returncode, 0, run.stderr)
        result = json.loads(run.stdout)
        self.assertTrue(result['ok'], result)
        evidence = result['nativeFixture']
        self.assertEqual(evidence['Backup'], 'PASS')
        self.assertEqual(evidence['Restore'], 'PASS')
        self.assertTrue(evidence['DataAndConstraints'].startswith('PASS:'))
        self.assertTrue(evidence['ApplicationSchema'].startswith(f'PASS: {migration_count} repository SQL migrations,'))
        self.assertEqual(evidence['Cleanup'], 'PASS')
        self.assertEqual(evidence['RemainingTargets'], [])
        self.assertIn('FAKE CLI ONLY', evidence['Offsite'])
        print('Native fixture report:', evidence['ReportPath'], flush=True)


if __name__ == '__main__':
    unittest.main(verbosity=2)
