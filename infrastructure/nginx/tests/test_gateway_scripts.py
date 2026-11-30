"""Unit tests for gateway entrypoint scripts (14-render-gateway-roles.sh & 17-render-runtime-config.sh)."""

import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[3]
ROLES_SCRIPT = ROOT / "infrastructure/nginx/docker-entrypoint.d/14-render-gateway-roles.sh"
RUNTIME_SCRIPT = ROOT / "infrastructure/nginx/docker-entrypoint.d/17-render-runtime-config.sh"
TEMPLATE = ROOT / "apps/web-admin/public/runtime-config.js"


def run_sh(script, extra_env):
    env = {"PATH": os.environ.get("PATH", "/usr/bin:/bin"), **extra_env}
    return subprocess.run(["sh", str(script)], env=env, capture_output=True, text=True, timeout=10)


class GatewayEntrypointScriptsTest(unittest.TestCase):
    def setUp(self):
        self.tmpdir = Path(tempfile.mkdtemp(prefix="sc-gateway-scripts-"))

    def tearDown(self):
        shutil.rmtree(self.tmpdir, ignore_errors=True)

    def test_roles_assigns_portal_to_app_and_admin_while_keeping_web_and_api_separate(self):
        roles_conf = self.tmpdir / "roles.conf"
        res = run_sh(ROLES_SCRIPT, {
            "GATEWAY_ROLES_CONF": str(roles_conf),
            "GATEWAY_API_DOMAIN": "api.smartcattle.id.vn",
            "GATEWAY_WEB_DOMAIN": "smartcattle.id.vn",
            "GATEWAY_APP_DOMAIN": "app.smartcattle.id.vn",
            "GATEWAY_ADMIN_DOMAIN": "admin.smartcattle.id.vn",
            "GATEWAY_EXTRA_DOMAINS": "staging.example.test",
        })
        self.assertEqual(res.returncode, 0, res.stderr)
        content = roles_conf.read_text(encoding="utf-8")
        self.assertIn("default unknown;", content)
        self.assertIn("api.smartcattle.id.vn api;", content)
        self.assertIn("smartcattle.id.vn web;", content)
        self.assertIn("app.smartcattle.id.vn portal;", content)
        self.assertIn("admin.smartcattle.id.vn portal;", content)
        self.assertIn("staging.example.test combined;", content)

    def test_roles_defaults_to_combined_when_no_domains_configured(self):
        roles_conf = self.tmpdir / "roles.conf"
        res = run_sh(ROLES_SCRIPT, {"GATEWAY_ROLES_CONF": str(roles_conf)})
        self.assertEqual(res.returncode, 0, res.stderr)
        self.assertIn("default combined;", roles_conf.read_text(encoding="utf-8"))

    def test_runtime_config_renders_all_split_domain_and_cookie_fields(self):
        config = self.tmpdir / "runtime-config.js"
        shutil.copyfile(TEMPLATE, config)
        res = run_sh(RUNTIME_SCRIPT, {
            "GATEWAY_WEB_ROOT": str(self.tmpdir),
            "GATEWAY_PUBLIC_API_URL": "https://api.smartcattle.id.vn",
            "GATEWAY_APP_DOMAIN": "app.smartcattle.id.vn",
            "GATEWAY_WEB_DOMAIN": "smartcattle.id.vn",
            "GATEWAY_AUTH_TRANSPORT": "cookie",
        })
        self.assertEqual(res.returncode, 0, res.stderr)
        text = config.read_text(encoding="utf-8")
        self.assertIn("apiBaseUrl: 'https://api.smartcattle.id.vn/api/v1',", text)
        self.assertIn("tenantPortalUrl: 'https://app.smartcattle.id.vn',", text)
        self.assertIn("websiteUrl: 'https://smartcattle.id.vn',", text)
        self.assertIn("authTransport: 'cookie',", text)

    def test_runtime_config_allows_cookie_transport_on_single_host_without_public_api_url(self):
        config = self.tmpdir / "runtime-config.js"
        shutil.copyfile(TEMPLATE, config)
        res = run_sh(RUNTIME_SCRIPT, {
            "GATEWAY_WEB_ROOT": str(self.tmpdir),
            "GATEWAY_AUTH_TRANSPORT": "cookie",
        })
        self.assertEqual(res.returncode, 0, res.stderr)
        text = config.read_text(encoding="utf-8")
        self.assertIn("apiBaseUrl: '',", text)
        self.assertIn("tenantPortalUrl: '',", text)
        self.assertIn("websiteUrl: '',", text)
        self.assertIn("authTransport: 'cookie',", text)

    def test_runtime_config_allows_bearer_rollback_override(self):
        config = self.tmpdir / "runtime-config.js"
        shutil.copyfile(TEMPLATE, config)
        res = run_sh(RUNTIME_SCRIPT, {
            "GATEWAY_WEB_ROOT": str(self.tmpdir),
            "GATEWAY_AUTH_TRANSPORT": "bearer",
        })
        self.assertEqual(res.returncode, 0, res.stderr)
        text = config.read_text(encoding="utf-8")
        self.assertIn("authTransport: 'bearer',", text)
        self.assertNotIn("authTransport: 'cookie',", text)

    def test_runtime_config_rejects_invalid_auth_transport(self):
        config = self.tmpdir / "runtime-config.js"
        shutil.copyfile(TEMPLATE, config)
        res = run_sh(RUNTIME_SCRIPT, {
            "GATEWAY_WEB_ROOT": str(self.tmpdir),
            "GATEWAY_AUTH_TRANSPORT": "invalid-mode",
        })
        self.assertNotEqual(res.returncode, 0)
        self.assertIn("GATEWAY_AUTH_TRANSPORT", res.stderr)


if __name__ == "__main__":
    unittest.main(verbosity=2)
