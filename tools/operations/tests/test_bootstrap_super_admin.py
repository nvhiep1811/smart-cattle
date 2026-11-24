import os
from pathlib import Path
import shutil
import subprocess
import unittest

SCRIPT = Path(__file__).resolve().parents[1] / 'bootstrap-super-admin.sh'
BASH = shutil.which('bash')


@unittest.skipUnless(BASH, 'Bash unavailable on this host')
class BootstrapSuperAdminValidationTest(unittest.TestCase):
    """Input validation runs before any Docker or database call, so these need no services."""

    def run_script(self, password, **overrides):
        env = {k: v for k, v in os.environ.items() if k in {'PATH', 'SYSTEMROOT', 'TEMP', 'TMP'}}
        env.update({'BOOTSTRAP_ADMIN_USERNAME': 'ops.lead', 'BOOTSTRAP_ADMIN_EMAIL': 'ops.lead@smartcattle.id.vn'})
        env.update(overrides)
        return subprocess.run([BASH, str(SCRIPT), '--password-stdin', '--apply'], input=password + '\n', env=env,
                              capture_output=True, text=True, timeout=30)

    def assertRejected(self, result, fragment):
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(fragment, result.stderr)
        self.assertNotIn('Super Admin created', result.stdout)

    def test_script_parses(self):
        self.assertEqual(subprocess.run([BASH, '-n', str(SCRIPT)], capture_output=True).returncode, 0)

    def test_rejects_unsafe_or_guessable_usernames(self):
        for username in ("x';drop table users;--", 'demo.admin', 'admin', 'root', 'AB', 'Upper.Case'):
            with self.subTest(username=username):
                self.assertRejected(self.run_script('Correct-Horse-Battery-9', BOOTSTRAP_ADMIN_USERNAME=username), 'sername')

    def test_rejects_placeholder_and_malformed_emails(self):
        for email in ('a@example.test', 'a@example.com', 'not-an-email', "a'b@x.com"):
            with self.subTest(email=email):
                self.assertRejected(self.run_script('Correct-Horse-Battery-9', BOOTSTRAP_ADMIN_EMAIL=email), 'mail')

    def test_rejects_weak_passwords(self):
        for password, fragment in (('short1A!', '12-72'), ('alllowercaseletters', 'three of'),
                                   ('x' * 73 + 'A1!', '12-72'), ('ops.lead-Passw0rd!', 'must not contain')):
            with self.subTest(password=len(password)):
                self.assertRejected(self.run_script(password), fragment)

    def test_rejects_display_names_that_could_break_the_sql_script(self):
        for name in ("x'; drop", 'a"b', 'a;b', 'a\b', 'a$b'):
            with self.subTest(name=name):
                self.assertRejected(self.run_script('Correct-Horse-Battery-9', BOOTSTRAP_ADMIN_DISPLAY_NAME=name), 'isplay name')


if __name__ == '__main__':
    unittest.main()
