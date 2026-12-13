"""Exercise the Windows backup job's selected command and prerequisite gate."""

import os
from pathlib import Path
import re
import shlex
import shutil
import subprocess
import sys
import tempfile
import unittest


ROOT = Path(__file__).resolve().parents[3]
WORKFLOW = ROOT / '.github/workflows/backend-ci.yml'


class BackupBoundaryWorkflowTest(unittest.TestCase):
    def setUp(self):
        self.workflow = WORKFLOW.read_text(encoding='utf-8')
        match = re.search(r'^  backup-boundary:\n(.*?)(?=^  [\w-]+:|\Z)',
                          self.workflow, re.MULTILINE | re.DOTALL)
        self.assertIsNotNone(match, 'Missing repeatable Windows backup boundary job')
        self.job = match.group(1)

    def run_step(self, name):
        match = re.search(r'^      - name: ' + re.escape(name)
                          + r'\n(.*?)(?=^      - |\Z)', self.job,
                          re.MULTILINE | re.DOTALL)
        self.assertIsNotNone(match, f'Missing job step: {name}')
        lines = match.group(1).splitlines()
        for index, line in enumerate(lines):
            if line.startswith('        run: '):
                value = line.removeprefix('        run: ')
                if value != '|':
                    return value
                body = []
                for following in lines[index + 1:]:
                    if following and not following.startswith('          '):
                        break
                    body.append(following[10:])
                return '\n'.join(body)
        self.fail(f'Missing executable command: {name}')

    def test_job_is_bounded_read_only_and_has_no_live_services(self):
        self.assertIn('    runs-on: windows-2022\n', self.job)
        self.assertRegex(self.job, r'(?m)^    timeout-minutes: (?:[1-9]|1[0-5])$')
        self.assertIn('    permissions:\n      contents: read\n', self.job)
        self.assertIn('          persist-credentials: false\n', self.job)
        self.assertIn('        shell: pwsh\n', self.job)
        scope = "    needs: scope\n    if: needs.scope.outputs.backend == 'true'\n"
        self.assertTrue(self.job.startswith(scope))
        self.assertNotRegex(self.job[len(scope):], r'(?im)secrets\.|\bservices:|\benvironment:|'
                            r'continue-on-error:|\bif:|\bneeds:|\bdocker\b|'
                            r'\bmvn\b|\bdeploy\b|https?://')

    def test_selected_boundary_suite_executes_and_failure_fails_the_step(self):
        command = shlex.split(self.run_step('Backup boundary regressions (external CLI adapters stubbed)'))
        self.assertEqual(command[0], 'python')
        # A failing selected test must fail CI, not silently discover another suite.
        with tempfile.TemporaryDirectory(prefix='sc-backup-ci-contract-', dir=Path(__file__).parent) as directory:
            tests = Path(directory) / 'tools/database/tests'
            tests.mkdir(parents=True)
            selected = tests / 'test_postgres_backup.py'
            for assertion, expected_exit in [('self.fail("SELECTED_BOUNDARY")', 1),
                                              ('self.assertTrue(True)', 0)]:
                selected.write_text('import unittest\nclass Boundary(unittest.TestCase):\n'
                                    f'    def test_selected(self): {assertion}\n', encoding='utf-8')
                result = subprocess.run([sys.executable, *command[1:]], cwd=directory,
                                        capture_output=True, text=True, timeout=20)
                self.assertEqual(result.returncode, expected_exit, result.stdout + result.stderr)
                self.assertIn('Ran 1 test', result.stderr)

    @unittest.skipUnless(os.name == 'nt', 'Hosted Windows prerequisite execution')
    def test_hosted_pwsh_and_native_fixture_prerequisites_execute(self):
        result = self.prerequisites()
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)

    @unittest.skipUnless(os.name == 'nt', 'Hosted Windows prerequisite execution')
    def test_missing_native_fixture_compiler_fails_instead_of_skipping(self):
        with tempfile.TemporaryDirectory(prefix='sc-backup-ci-prereq-', dir=Path(__file__).parent) as directory:
            result = self.prerequisites(dict(os.environ, WINDIR=directory))
        self.assertNotEqual(result.returncode, 0)
        self.assertIn('native fixture compiler', result.stdout + result.stderr)

    def prerequisites(self, environment=None):
        pwsh = shutil.which('pwsh')
        self.assertIsNotNone(pwsh, 'PowerShell 7 must be on PATH; do not silently skip')
        return subprocess.run([pwsh, '-NoProfile', '-NonInteractive', '-Command',
                               self.run_step('Require hosted PowerShell and native fixture prerequisites')],
                              cwd=ROOT, env=environment, capture_output=True,
                              text=True, timeout=30)


if __name__ == '__main__':
    unittest.main()
