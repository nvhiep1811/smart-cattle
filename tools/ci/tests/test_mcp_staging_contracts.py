import json
import os
from pathlib import Path
import subprocess
import unittest

from infrastructure.nginx.tests.compose_contract_test import render
from tools.ci.tests.test_cd_contracts import find_posix_shell


ROOT = Path(__file__).resolve().parents[3]
HOST = "mcp-staging.example.test"
ORIGIN = "https://" + HOST


class McpStagingContracts(unittest.TestCase):
    def test_browser_gate_runs_real_fixture_forms_and_approval_render(self):
        from tools.ci.backend_gates import plan

        steps = plan("mcp-browser", ROOT)
        self.assertEqual(len(steps), 1)
        step = steps[0]
        self.assertEqual(step["environment"]["SMARTCATTLE_MCP_BROWSER_SMOKE"], "1")
        self.assertIn("-DfailIfNoTests=true", step["command"])
        selection = next(argument for argument in step["command"] if argument.startswith("-Dtest="))
        self.assertIn("McpHttpsSdkIntegrationTest#chromeSubmitsSameOriginFormsAndReachesBothRegisteredCallbacks", selection)
        self.assertIn("McpProposalApprovalIntegrationTest#chromeRendersTheBoundFarmAndKeyboardFocusFromTheApprovalResponse", selection)

    def test_only_opt_in_overlay_mounts_material_and_does_not_publish_core_tls(self):
        def emitted_create_host_path(mount):
            return (mount.get("bind") or {}).get("create_host_path")

        # Compose versions omit different boolean defaults from `config --format json`.
        control = render("../nginx/tests/fixtures/compose-bind-create-host-path.yml")
        self.assertEqual(control.returncode, 0, control.stderr)
        reference = {
            mount["target"]: emitted_create_host_path(mount)
            for mount in json.loads(control.stdout)["services"]["bind-control"]["volumes"]
        }
        self.assertIsNot(reference["/disabled"], reference["/enabled"],
                         "Compose JSON must distinguish enabled and disabled host path creation")

        for enabled in (False, True):
            with self.subTest(enabled=enabled):
                overlays = ("docker-compose.prod.mcp.yml",) if enabled else ()
                result = render("docker-compose.prod.yml", overrides={
                    "MCP_STAGING_HOST": HOST, "MCP_STAGING_DIR": str(ROOT / "test-mcp-material"),
                }, extra_files=overlays)
                self.assertEqual(result.returncode, 0, result.stderr)
                services = json.loads(result.stdout)["services"]
                core, gateway = services["core-service"], services["gateway"]
                self.assertFalse(core.get("ports"))
                self.assertEqual({port["target"] for port in gateway["ports"]}, {80, 443})
                self.assertEqual(bool(core.get("volumes")), enabled)
                if enabled:
                    flags = json.loads(core["environment"]["SPRING_APPLICATION_JSON"])["app"]["mcp"]
                    self.assertTrue(flags["enabled"])
                    self.assertEqual(flags["proposals"], {"write-enabled": False, "approval-enabled": False})
                    for service in (core, gateway):
                        for mount in service["volumes"]:
                            self.assertEqual(mount["type"], "bind")
                            self.assertTrue(mount["read_only"])
                            self.assertIs(emitted_create_host_path(mount), reference["/disabled"], mount["target"])
                    self.assertEqual({Path(mount["source"]).name for mount in gateway["volumes"]
                                      if "mcp" in mount["target"]},
                                     {"gateway-chain.pem", "gateway-key.pem", "upstream-ca.pem", "mcp-staging.conf.template"})
                else:
                    self.assertNotIn("SPRING_CONFIG_ADDITIONAL_LOCATION", core["environment"])
                    self.assertEqual(len(gateway["volumes"]), 1)

    def test_release_input_cannot_request_mcp_for_production_or_rollback_drill(self):
        cd = (ROOT / ".github/workflows/cd.yml").read_text(encoding="utf-8")
        stage = (ROOT / ".github/workflows/deploy-staging-vps.yml").read_text(encoding="utf-8")
        runner = (ROOT / "tools/ci/deploy_vps.sh").read_text(encoding="utf-8")
        self.assertIn("mcp_staging: ${{ inputs.mcp_staging }}", cd)
        self.assertIn('"$OPERATION" == stage || "$MCP_STAGING" == false', cd)
        self.assertIn('"$MCP_STAGING" == false || ( "$CANDIDATE_RELEASE" == true && "$ROLLBACK_DRILL" == false )', stage)
        self.assertIn('"$RELEASE_TARGET" == staging-candidate', runner)
        self.assertIn('activate "$PREVIOUS" off', runner)

    def test_real_runner_rejects_production_opt_in_before_activation(self):
        self.assert_runner_scenario("production-reject-mcp")

    @unittest.skipUnless(os.name == "posix", "Protected file mode fixture requires native POSIX permissions")
    def test_real_runner_staging_probes_before_success_and_restores_previous_without_mcp(self):
        for scenario in ("staging-candidate-mcp-pass", "staging-candidate-mcp-reject", "staging-candidate-mcp-insecure-key"):
            with self.subTest(scenario=scenario):
                self.assert_runner_scenario(scenario)

    def assert_runner_scenario(self, scenario):
        bash = find_posix_shell("bash")
        self.assertIsNotNone(bash, "A real POSIX shell is required for CD verification")
        result = subprocess.run([bash, "tools/ci/tests/deploy_vps_fixture.sh", "tools/ci/deploy_vps.sh", scenario],
                                cwd=ROOT, text=True, capture_output=True, timeout=40)
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertIn(f"Fixture passed: {scenario}", result.stdout)

    def test_probe_follows_only_expected_discovery_and_requires_read_only_challenge(self):
        from tools.ci.mcp_ingress_probe import verify_ingress

        issuer = ORIGIN + "/api/v1"
        resource = issuer + "/mcp"
        metadata = issuer + "/.well-known/oauth-protected-resource"
        docs = {
            ("GET", "/.well-known/oauth-authorization-server/api/v1"): (200, {}, {
                "issuer": issuer, "authorization_endpoint": issuer + "/oauth2/authorize",
                "token_endpoint": issuer + "/oauth2/token",
            }),
            ("GET", "/.well-known/oauth-protected-resource/api/v1/mcp"): (200, {}, {
                "resource": resource, "authorization_servers": [issuer], "scopes_supported": ["mcp.read"],
            }),
            ("GET", "/api/v1/.well-known/oauth-protected-resource"): (200, {}, {
                "resource": resource, "authorization_servers": [issuer], "scopes_supported": ["mcp.read"],
            }),
            ("POST", "/api/v1/mcp"): (401, {"www-authenticate": f'Bearer resource_metadata="{metadata}"'}, {}),
        }

        def request(method, path):
            status, headers, body = docs[method, path]
            return status, headers, json.dumps(body).encode()

        verify_ingress(ORIGIN, request)
        for key, invalid in (
            (("POST", "/api/v1/mcp"), (302, {}, {})),
            (("POST", "/api/v1/mcp"), (401, {"www-authenticate": 'Bearer resource_metadata="https://wrong.test"'}, {})),
            (("GET", "/.well-known/oauth-protected-resource/api/v1/mcp"), (200, {}, {
                "resource": resource, "authorization_servers": [issuer], "scopes_supported": ["mcp.read", "mcp.propose"],
            })),
        ):
            with self.subTest(key=key, invalid=invalid):
                original = docs[key]
                docs[key] = invalid
                try:
                    with self.assertRaises(ValueError):
                        verify_ingress(ORIGIN, request)
                finally:
                    docs[key] = original


if __name__ == "__main__":
    unittest.main()
