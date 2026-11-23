"""Check the production SSH boundary and non-deploying smoke contract."""

import os
from pathlib import Path
import subprocess
import sys
import unittest


ROOT = Path(__file__).resolve().parents[3]


class ProductionSshTest(unittest.TestCase):
    def test_requires_tailscale_ipv4(self):
        script = ROOT / "tools/ci/check_production_ssh_host.py"
        for host, allowed in [
            ("100.64.0.1", True), ("100.127.255.254", True),
            ("100.63.255.255", False), ("100.128.0.1", False),
            ("192.0.2.5", False), ("fd7a:115c:a1e0::1", False),
            ("example.com", False), ("", False),
        ]:
            with self.subTest(host=host):
                result = subprocess.run(
                    [sys.executable, str(script)], env=os.environ | {"VPS_HOST": host},
                    capture_output=True, timeout=10,
                )
                self.assertEqual(result.returncode == 0, allowed)

    def test_smoke_uses_production_identity_but_never_deploys(self):
        workflows = ROOT / ".github/workflows"
        smoke = (workflows / "production-ssh-smoke.yml").read_text()
        production = (workflows / "cd.yml").read_text().split("  deploy-production:", 1)[1]
        for workflow in (smoke, production):
            self.assertIn("check_production_ssh_host.py", workflow)
            self.assertIn("id-token: write", workflow)
            self.assertIn("tags: tag:smartcattle-prod-ci", workflow)
            self.assertIn("StrictHostKeyChecking=yes", workflow)
            self.assertNotIn("packages: write", workflow)
        self.assertIn("check_staging_promotion.py", smoke)
        self.assertIn('docker pull -- "$image"', smoke)
        for command in ("deploy_vps.sh", "docker compose up", "docker run", "docker push"):
            self.assertNotIn(command, smoke)


if __name__ == "__main__":
    unittest.main()
