"""Production MCP activation remains opt-in, isolated from staging, and fail-closed."""

import json
import os
from pathlib import Path
import subprocess
import unittest

from infrastructure.nginx.tests.compose_contract_test import render
from tools.ci.tests.test_cd_contracts import find_posix_shell
from tools.ci.check_mcp_production_allowlist import valid_allowlist
from tools.ci.mcp_production_ingress_probe import verify_ingress


ROOT = Path(__file__).resolve().parents[3]
HOST = "mcp.smartcattle.id.vn"
ORIGIN = "https://" + HOST
FARMS = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa,bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb"


class McpProductionContracts(unittest.TestCase):
    def test_production_overlay_is_separate_and_explicitly_enables_approved_profile(self):
        base = render("docker-compose.prod.yml")
        self.assertEqual(base.returncode, 0, base.stderr)
        base_services = json.loads(base.stdout)["services"]
        self.assertNotIn("SPRING_APPLICATION_JSON", base_services["core-service"]["environment"])
        self.assertFalse(base_services["core-service"].get("volumes"))

        result = render("docker-compose.prod.yml", overrides={
            "MCP_PRODUCTION_DIR": str(ROOT / "test-mcp-production-material"),
            "MCP_PRODUCTION_HOST": HOST,
            "MCP_TLS_KEY_STORE_PASSWORD": "synthetic-not-a-secret",
            "APP_MCP_ACCESS_ALLOWED_FARMS": FARMS,
            "CORE_RELEASE_IMAGE": "ghcr.io/fixture/smartcattle-core@sha256:" + "a" * 64,
            "VISION_RELEASE_IMAGE": "ghcr.io/fixture/smartcattle-vision@sha256:" + "b" * 64,
            "GATEWAY_RELEASE_IMAGE": "ghcr.io/fixture/smartcattle-gateway@sha256:" + "c" * 64,
        }, extra_files=("docker-compose.prod.images.yml", "docker-compose.prod.mcp-production.yml"))
        self.assertEqual(result.returncode, 0, result.stderr)
        services = json.loads(result.stdout)["services"]
        core, gateway = services["core-service"], services["gateway"]
        self.assertFalse(core.get("ports"))
        flags = json.loads(core["environment"]["SPRING_APPLICATION_JSON"])["app"]["mcp"]
        self.assertTrue(flags["enabled"])
        self.assertTrue(flags["tls"]["enabled"])
        self.assertEqual(flags["proposals"], {
            "write-enabled": True, "approval-enabled": True,
            "approval-base-url": ORIGIN + "/api/v1/approvals/mcp",
        })
        self.assertEqual(flags["oauth"]["issuer"], ORIGIN + "/api/v1")
        self.assertEqual(flags["oauth"]["resource"], ORIGIN + "/api/v1/mcp")
        self.assertTrue(flags["oauth"]["advertise-offline-access-in-resource-metadata"])
        self.assertEqual(core["environment"]["APP_MCP_ACCESS_ALLOWED_FARMS"], FARMS)
        self.assertEqual({port["target"] for port in gateway["ports"]}, {80, 443})
        targets = {mount["target"] for mount in core["volumes"]}
        self.assertEqual(targets, {"/run/mcp-production/operator.yaml", "/run/mcp-production/signing.pem",
                                  "/run/mcp-production/upstream.p12"})
        for service in (core, gateway):
            for mount in service["volumes"]:
                self.assertTrue(mount["read_only"], mount["target"])
                self.assertIs(emitted_create_host_path(mount), False, mount["target"])
        gateway_targets = {mount["target"] for mount in gateway["volumes"]}
        self.assertTrue({"/etc/nginx/mcp-enabled/server.conf", "/run/mcp-production/upstream-ca.pem"} <= gateway_targets)
        nginx = (ROOT / "infrastructure/nginx/mcp-production.conf").read_text(encoding="utf-8")
        self.assertIn("server_name mcp.smartcattle.id.vn;", nginx)
        self.assertIn("proxy_ssl_name smartcattle-core;", nginx)
        self.assertIn("proxy_ssl_verify on;", nginx)
        self.assertIn("access_log off;", nginx)
        self.assertIn("location / { return 404; }", nginx)
        self.assertNotIn("ai-provider-keys", nginx)

    def test_workflow_keeps_production_mcp_manual_and_not_available_during_stage(self):
        workflow = (ROOT / ".github/workflows/cd.yml").read_text(encoding="utf-8")
        self.assertIn("mcp_production:", workflow)
        self.assertIn("default: false", workflow)
        self.assertIn("promote or rollback only", workflow)
        self.assertIn("MCP_PRODUCTION: ${{ inputs.mcp_production }}", workflow)
        self.assertIn('"$OPERATION" != stage || "$MCP_PRODUCTION" == false', workflow)
        self.assertIn("MCP_PRODUCTION=\"$7\"", workflow)
        self.assertIn("docker-compose.prod.mcp-production.yml", workflow)
        self.assertIn("mcp_production_ingress_probe.py", workflow)
        self.assertIn("check_mcp_production_allowlist.py", workflow)
        runner = (ROOT / "tools/ci/deploy_vps.sh").read_text(encoding="utf-8")
        self.assertIn('"$RELEASE_TARGET" == production', runner)
        self.assertIn('preflight_mcp_production "$CANDIDATE"', runner)

    def test_allowlist_requires_exactly_two_distinct_lowercase_uuid_values(self):
        import tempfile

        cases = (
            ("APP_MCP_ACCESS_ALLOWED_FARMS=" + FARMS, True),
            ("APP_MCP_ACCESS_ALLOWED_FARMS=" + FARMS.split(",")[0], False),
            ("APP_MCP_ACCESS_ALLOWED_FARMS=" + FARMS.split(",")[0] + "," + FARMS.split(",")[0], False),
            ("APP_MCP_ACCESS_ALLOWED_FARMS=" + FARMS + "," + "33333333-3333-4333-8333-333333333333", False),
            ("APP_MCP_ACCESS_ALLOWED_FARMS='" + FARMS + "'", False),
            ("APP_MCP_ACCESS_ALLOWED_FARMS=" + FARMS.upper(), False),
            ("APP_MCP_ACCESS_ALLOWED_FARMS=" + FARMS + "\nAPP_MCP_ACCESS_ALLOWED_FARMS=" + FARMS, False),
            ("APP_MCP_ACCESS_ALLOWED_FARMS=" + FARMS + "\nexport APP_MCP_ACCESS_ALLOWED_FARMS="
             + "cccccccc-cccc-4ccc-8ccc-cccccccccccc,dddddddd-dddd-4ddd-8ddd-dddddddddddd", False),
            ("APP_MCP_ACCESS_ALLOWED_FARMS=" + FARMS + "\n APP_MCP_ACCESS_ALLOWED_FARMS="
             + "cccccccc-cccc-4ccc-8ccc-cccccccccccc,dddddddd-dddd-4ddd-8ddd-dddddddddddd", False),
            ("APP_MCP_ACCESS_ALLOWED_FARMS=" + FARMS + "\nAPP_MCP_ACCESS_ALLOWED_FARMS = "
             + "cccccccc-cccc-4ccc-8ccc-cccccccccccc,dddddddd-dddd-4ddd-8ddd-dddddddddddd", False),
        )
        with tempfile.TemporaryDirectory(prefix="mcp-allowlist-") as temporary:
            path = Path(temporary) / ".env.prod"
            for content, expected in cases:
                with self.subTest(content=content):
                    path.write_text(content + "\n", encoding="utf-8")
                    self.assertEqual(valid_allowlist(path), expected)

    @unittest.skipUnless(os.name == "posix", "Protected file mode fixture requires native POSIX permissions")
    def test_real_runner_activates_only_after_production_preflight_and_public_probe(self):
        self.assert_runner_scenario("production-mcp-pass")

    @unittest.skipUnless(os.name == "posix", "Protected file mode fixture requires native POSIX permissions")
    def test_real_runner_rejects_production_allowlist_unless_it_has_exactly_two_farms(self):
        self.assert_runner_scenario("production-mcp-one-farm")

    @unittest.skipUnless(os.name == "posix", "Protected file mode fixture requires native POSIX permissions")
    def test_real_runner_rejects_hostname_mismatch_before_activation(self):
        self.assert_runner_scenario("production-mcp-wrong-host")

    def test_public_probe_requires_production_scopes_and_anonymous_resource_challenge(self):
        issuer = ORIGIN + "/api/v1"
        resource = issuer + "/mcp"
        metadata = issuer + "/.well-known/oauth-protected-resource"
        docs = {
            ("GET", "/.well-known/oauth-authorization-server/api/v1"): (200, {}, {
                "issuer": issuer, "authorization_endpoint": issuer + "/oauth2/authorize",
                "token_endpoint": issuer + "/oauth2/token",
            }),
            ("GET", "/.well-known/oauth-protected-resource/api/v1/mcp"): (200, {}, {
                "resource": resource, "authorization_servers": [issuer],
                "scopes_supported": ["mcp.read", "mcp.propose", "offline_access"],
            }),
            ("GET", "/api/v1/.well-known/oauth-protected-resource"): (200, {}, {
                "resource": resource, "authorization_servers": [issuer],
                "scopes_supported": ["mcp.propose", "offline_access", "mcp.read"],
            }),
            ("POST", "/api/v1/mcp"): (401, {
                "www-authenticate": f'Bearer resource_metadata="{metadata}"'
            }, {}),
        }

        def request(method, path):
            status, headers, body = docs[method, path]
            return status, headers, json.dumps(body).encode()

        verify_ingress(ORIGIN, request)
        docs[("GET", "/api/v1/.well-known/oauth-protected-resource")] = (200, {}, {
            "resource": resource, "authorization_servers": [issuer],
            "scopes_supported": ["mcp.read"],
        })
        with self.assertRaises(ValueError):
            verify_ingress(ORIGIN, request)

    def assert_runner_scenario(self, scenario):
        bash = find_posix_shell("bash")
        self.assertIsNotNone(bash, "A real POSIX shell is required for CD verification")
        result = subprocess.run([bash, "tools/ci/tests/deploy_vps_fixture.sh", "tools/ci/deploy_vps.sh", scenario],
                                cwd=ROOT, text=True, capture_output=True, timeout=40)
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertIn(f"Fixture passed: {scenario}", result.stdout)


def emitted_create_host_path(mount):
    return (mount.get("bind") or {}).get("create_host_path", False)


if __name__ == "__main__":
    unittest.main()
