"""Compose-only email configuration checks with synthetic credentials, no daemon."""
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[3]
DOCKER = shutil.which('docker')


@unittest.skipUnless(DOCKER, 'Docker CLI is required for Compose rendering checks')
class EmailTimeZoneTest(unittest.TestCase):
    def test_email_zone_defaults_and_overrides_reach_dev_and_prod(self):
        for name in ('dev', 'prod'):
            compose = ROOT / f'infrastructure/docker/docker-compose.{name}.yml'
            for zone in (None, 'America/New_York'):
                with self.subTest(environment=name, zone=zone), tempfile.TemporaryDirectory() as directory:
                    env = os.environ.copy()
                    env['DOCKER_CONFIG'] = directory
                    env.pop('EMAIL_DEFAULT_TIME_ZONE', None)
                    env.update({key: 'compose-test-value' for key in
                                re.findall(r'\$\{(\w+):\?', compose.read_text(encoding='utf-8'))})
                    if zone is not None:
                        env['EMAIL_DEFAULT_TIME_ZONE'] = zone
                    result = subprocess.run(
                        [DOCKER, 'compose', '--env-file', str(ROOT / '.env.example'), '-f', str(compose),
                         'config', '--format', 'json'], cwd=ROOT, env=env,
                        capture_output=True, text=True, timeout=30)
                    self.assertEqual(result.returncode, 0, 'Synthetic Compose configuration failed')
                    settings = json.loads(result.stdout)['services']['core-service']['environment']
                    self.assertEqual(settings.get('EMAIL_DEFAULT_TIME_ZONE'), zone or 'Asia/Ho_Chi_Minh')


if __name__ == '__main__':
    unittest.main()
