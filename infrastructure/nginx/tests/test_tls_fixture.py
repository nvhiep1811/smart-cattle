"""TLS fixture setup must work without an ignored tmp directory in checkout."""

from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

from infrastructure.nginx.tests import gateway_smoke


class TlsFixtureSetupTest(unittest.TestCase):
    def test_tls_setup_creates_missing_scratch_parent_on_clean_checkout(self):
        scratch = gateway_smoke.ROOT / 'tmp'
        scratch.mkdir(exist_ok=True)
        with tempfile.TemporaryDirectory(prefix='sc-tls-parent-regression-', dir=scratch) as directory:
            checkout = Path(directory) / 'clean-checkout'
            checkout.mkdir()
            fixture = type('Fixture', (), {'tls_material': None})
            try:
                with patch.object(gateway_smoke, 'ROOT', checkout):
                    try:
                        gateway_smoke.GatewaySmoke.prepare_tls_material.__func__(fixture)
                    except FileNotFoundError:
                        self.fail('TLS fixture must create its scratch parent on a clean checkout')
                self.assertTrue((checkout / 'tmp').is_dir())
                self.assertTrue(fixture.ca_file.is_file())
                self.assertEqual(fixture.ca_file.parent.parent, checkout / 'tmp')
                self.assertIsNotNone(fixture.tls_context)
            finally:
                if fixture.tls_material is not None:
                    fixture.tls_material.cleanup()


if __name__ == '__main__':
    unittest.main(verbosity=2)
