"""Render Compose without reading .env; assert the gateway deployment contract."""

import json
import os
from pathlib import Path
import re
import subprocess
import unittest

ROOT = Path(__file__).resolve().parents[3]


def render(name, release=True, overrides=None, extra_files=()):
    paths = [ROOT / "infrastructure/docker" / item for item in (name, *extra_files)]
    # Pass only OS execution prerequisites, not user/project environment secrets.
    env = {key: value for key, value in os.environ.items()
           if key.upper() in {"PATH", "SYSTEMROOT", "WINDIR", "TEMP", "TMP", "COMSPEC", "PROGRAMFILES", "PROGRAMDATA", "USERPROFILE"}}
    for path in paths:
        for key in re.findall(r"\$\{([A-Z][A-Z0-9_]*)(?::\?[^}]*)?\}", path.read_text(encoding="utf-8")):
            env[key] = "synthetic-not-a-secret"
    env["GATEWAY_IMAGE_TAG"] = "architecture-smoke-v1"
    if not release:
        env.pop("GATEWAY_IMAGE_TAG", None)
    env.update(overrides or {})
    compose_args = []
    for path in paths:
        compose_args += ["-f", str(path)]
    result = subprocess.run(["docker", "compose", "--env-file", os.devnull,
                             *compose_args, "config", "--format", "json"],
                            env=env, capture_output=True, text=True, timeout=30)
    return result


class GatewayComposeContract(unittest.TestCase):
    def test_dev_published_services_are_private_unless_core_lan_is_explicit(self):
        for overrides, address in (({}, "127.0.0.1"), ({"DEV_CORE_BIND_IP": "192.0.2.1"}, "192.0.2.1")):
            result = render("docker-compose.dev.yml", overrides=overrides)
            self.assertEqual(result.returncode, 0, result.stderr)
            services = json.loads(result.stdout)["services"]
            self.assertEqual(services["core-service"]["ports"][0].get("host_ip"), address)
            for name, service in services.items():
                if name != "core-service":
                    for port in service.get("ports", []):
                        self.assertEqual(port.get("host_ip"), "127.0.0.1", name)

    def test_production_gateway_can_bind_existing_ports_without_capabilities(self):
        result = render("docker-compose.prod.yml")
        self.assertEqual(result.returncode, 0, result.stderr)
        gateway = json.loads(result.stdout)["services"]["gateway"]
        self.assertIn("ALL", gateway.get("cap_drop", []))
        self.assertFalse(gateway.get("cap_add"))
        self.assertNotIn("user", gateway)  # Keep the release image's unprivileged identity.
        self.assertEqual(str(gateway["sysctls"]["net.ipv4.ip_unprivileged_port_start"]), "80")
        self.assertEqual({(int(p["published"]), p["target"]) for p in gateway["ports"]},
                         {(80, 80), (443, 443)})

    def test_dev_database_and_redis_bind_only_to_loopback_and_preserve_port_overrides(self):
        for overrides, postgres, redis in (({}, 5432, 6379),
                                           ({"POSTGRES_PORT": "15432", "REDIS_PORT": "16379"}, 15432, 16379)):
            with self.subTest(overrides=overrides):
                result = render("docker-compose.dev.yml", overrides=overrides)
                self.assertEqual(result.returncode, 0, result.stderr)
                services = json.loads(result.stdout)["services"]
                for name, target, published in (("postgres", 5432, postgres), ("redis", 6379, redis)):
                    ports = services[name]["ports"]
                    self.assertEqual(len(ports), 1)
                    self.assertEqual(ports[0].get("host_ip"), "127.0.0.1")
                    self.assertEqual(ports[0]["target"], target)
                    self.assertEqual(int(ports[0]["published"]), published)

    def test_backend_recovery_kill_switch_and_tick_budgets_reach_core_container(self):
        overrides = {
            'PAYMENT_RECOVERY_ENABLED': 'false',
            'PAYMENT_RECOVERY_BATCH_SIZE': '7',
            'PAYMENT_RECOVERY_MAX_ATTEMPTS': '4',
            'PAYMENT_RECOVERY_INITIAL_BACKOFF': '45s',
            'PAYMENT_RECOVERY_MAX_BACKOFF': '3h',
            'PAYMENT_RECOVERY_LEASE': '3m',
            'PAYMENT_RECOVERY_DISPATCH_GRACE': '1m',
            'PAYMENT_RECOVERY_RECONCILIATION_SCAN_DELAY': 'PT2M',
            'NOTIFICATION_REMINDERS_MAX_FARMS_PER_TICK': '12',
            'NOTIFICATION_REMINDERS_MAX_TICK_DURATION': 'PT10S',
        }
        for name in ('docker-compose.dev.yml', 'docker-compose.prod.yml'):
            with self.subTest(compose=name):
                result = render(name, overrides=overrides)
                self.assertEqual(result.returncode, 0, result.stderr)
                actual = json.loads(result.stdout)['services']['core-service']['environment']
                for key, value in overrides.items():
                    self.assertEqual(actual.get(key), value, key)

    def test_core_is_required_but_optional_ai_cannot_gate_startup(self):
        for name in ("docker-compose.dev.yml", "docker-compose.prod.yml"):
            with self.subTest(compose=name):
                result = render(name)
                self.assertEqual(result.returncode, 0, result.stderr)
                gateway = json.loads(result.stdout)["services"]["gateway"]
                self.assertEqual(gateway["depends_on"]["core-service"]["condition"], "service_healthy")
                self.assertNotIn("vision-service", gateway["depends_on"])
                self.assertIn("http://127.0.0.1/ready", gateway["healthcheck"]["test"])

    def test_notification_and_upgrade_flags_are_opt_in_and_pass_operator_settings(self):
        defaults = {
            'NOTIFICATION_PUSH_REGISTRATION_ENABLED': 'false',
            'NOTIFICATION_PUSH_DELIVERY_ENABLED': 'false',
            'NOTIFICATION_EMAIL_ENABLED': 'false',
            'SUBSCRIPTION_UPGRADES_ENABLED': 'false',
        }
        overrides = {
            **dict.fromkeys(defaults, 'true'),
            'NOTIFICATION_PUSH_PROJECT_ID': '00000000-0000-4000-8000-000000000123',
            'NOTIFICATION_PUSH_ENVIRONMENT': 'staging-fixture',
            'NOTIFICATION_PUSH_ENCRYPTION_KEY': 'synthetic-not-a-secret',
            'NOTIFICATION_PUSH_ACCESS_TOKEN': 'synthetic-not-a-secret',
            'NOTIFICATION_PUSH_SCHEDULING_ENABLED': 'false',
            'NOTIFICATION_EMAIL_SCHEDULING_ENABLED': 'false',
            'NOTIFICATION_RETENTION_SCHEDULING_ENABLED': 'false',
            'NOTIFICATION_RETENTION_POLL_DELAY': 'PT10M',
            'NOTIFICATION_RETENTION_BATCH_SIZE': '25',
            'SUBSCRIPTION_UPGRADE_QUOTE_TTL': 'PT20M',
        }
        for name in ('docker-compose.dev.yml', 'docker-compose.prod.yml'):
            for inputs, expected in (({}, defaults), (overrides, overrides)):
                with self.subTest(compose=name, enabled=bool(inputs)):
                    result = render(name, overrides=inputs)
                    self.assertEqual(result.returncode, 0, result.stderr)
                    actual = json.loads(result.stdout)['services']['core-service']['environment']
                    for key, value in expected.items():
                        self.assertEqual(actual.get(key), value, key)

    def test_production_uses_release_artifact_not_mutable_shared_assets(self):
        result = render("docker-compose.prod.yml")
        self.assertEqual(result.returncode, 0, result.stderr)
        config = json.loads(result.stdout)
        gateway = config["services"]["gateway"]
        self.assertEqual(gateway["image"], "smartcattle-gateway:architecture-smoke-v1")
        self.assertEqual(gateway["build"]["target"], "gateway")
        self.assertNotIn("web-admin-builder", config["services"])
        self.assertNotIn("web_static_data", config.get("volumes", {}))
        mounts = gateway.get("volumes", [])
        self.assertEqual(len(mounts), 1)
        self.assertEqual(mounts[0]['type'], 'bind')
        self.assertEqual(mounts[0]['target'], '/run/gateway-certs')
        self.assertTrue(mounts[0]['read_only'])
        # Compose versions differ on whether false create_host_path is emitted in JSON.
        self.assertFalse(mounts[0].get('bind', {}).get('create_host_path', False))
        prod_compose = (ROOT / "infrastructure/docker/docker-compose.prod.yml").read_text(encoding="utf-8")
        self.assertRegex(
            prod_compose,
            r"target:\s*/run/gateway-certs\s+read_only:\s*true\s+bind:\s+create_host_path:\s*false",
        )

    def test_production_requires_explicit_certificate_directory_and_publishes_https(self):
        missing = render('docker-compose.prod.yml', overrides={'GATEWAY_TLS_CERT_DIR': ''})
        self.assertNotEqual(missing.returncode, 0)
        self.assertIn('GATEWAY_TLS_CERT_DIR', missing.stderr)
        result = render('docker-compose.prod.yml')
        self.assertEqual(result.returncode, 0, result.stderr)
        gateway = json.loads(result.stdout)['services']['gateway']
        self.assertEqual({port['target'] for port in gateway['ports']}, {80, 443})
        development = render('docker-compose.dev.yml')
        self.assertEqual(development.returncode, 0, development.stderr)
        dev_gateway = json.loads(development.stdout)['services']['gateway']
        self.assertNotIn('/run/gateway-certs', [mount['target'] for mount in dev_gateway.get('volumes', [])])

    def test_production_requires_explicit_release_version(self):
        result = render("docker-compose.prod.yml", release=False)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("GATEWAY_IMAGE_TAG", result.stderr)

    def test_native_human_approval_has_no_plaintext_catchall_and_uses_native_tls_upstream(self):
        for filename in ("nginx.conf", "nginx.prod.conf"):
            with self.subTest(config=filename):
                config = (ROOT / "infrastructure/nginx" / filename).read_text(encoding="utf-8")
                self.assertIn("approvals/(login|logout|delegated($|/)|mcp/)", config)
        tls = (ROOT / "infrastructure/nginx/mcp-tls-server.conf.example").read_text(encoding="utf-8")
        self.assertIn("approvals/(login|logout|delegated/|mcp/)", tls)
        self.assertIn("proxy_pass https://mcp_tls_core", tls)
        self.assertIn("proxy_ssl_verify on", tls)
        self.assertIn("access_log off", tls)

    def test_production_images_override_uses_digests_without_build_or_ai_source_mount(self):
        result = render(
            "docker-compose.prod.yml",
            extra_files=("docker-compose.prod.images.yml",),
            overrides={
                "CORE_RELEASE_IMAGE": "ghcr.io/example/core@sha256:" + "a" * 64,
                "VISION_RELEASE_IMAGE": "ghcr.io/example/vision@sha256:" + "b" * 64,
                "GATEWAY_RELEASE_IMAGE": "ghcr.io/example/gateway@sha256:" + "c" * 64,
                "GATEWAY_IMAGE_TAG": "deadbeef1234",
                "GATEWAY_API_DOMAIN": "api.smartcattle.com",
                "GATEWAY_ADMIN_DOMAIN": "admin.smartcattle.com",
                "GATEWAY_APP_DOMAIN": "app.smartcattle.com",
                "GATEWAY_TRUST_CLOUDFLARE_REALIP": "true",
            },
        )
        self.assertEqual(result.returncode, 0, result.stderr)
        services = json.loads(result.stdout)["services"]
        for service, component, digest_byte in (("core-service", "core", "a"), ("vision-service", "vision", "b"),
                                                 ("gateway", "gateway", "c")):
            self.assertEqual(services[service]["image"], f"ghcr.io/example/{component}@sha256:" + digest_byte * 64)
            self.assertNotIn("build", services[service])
            self.assertEqual(services[service]["pull_policy"], "never")
        self.assertEqual(services["vision-service"].get("volumes", []), [])
        self.assertEqual(services["gateway"]["environment"].get("GATEWAY_API_DOMAIN"), "api.smartcattle.com")
        self.assertEqual(services["gateway"]["environment"].get("GATEWAY_ADMIN_DOMAIN"), "admin.smartcattle.com")
        self.assertEqual(services["gateway"]["environment"].get("GATEWAY_APP_DOMAIN"), "app.smartcattle.com")
        self.assertEqual(services["gateway"]["environment"].get("GATEWAY_TRUST_CLOUDFLARE_REALIP"), "true")
        self.assertEqual(services["gateway"]["volumes"][0]["target"], "/run/gateway-certs")
        core_env = services["core-service"]["environment"]
        for var in ("AI_GATEWAY_ENABLED", "OPENAI_API_KEY", "DELEGATED_PROPOSALS_CREATION_ENABLED", "SUPPORT_ZONE"):
            self.assertIn(var, core_env)

    def test_web_cookie_transport_and_auth_cookie_settings_reach_containers(self):
        prod_default = render("docker-compose.prod.yml")
        self.assertEqual(prod_default.returncode, 0, prod_default.stderr)
        prod_services = json.loads(prod_default.stdout)["services"]
        self.assertEqual(prod_services["gateway"]["environment"].get("GATEWAY_AUTH_TRANSPORT"), "cookie")
        self.assertEqual(prod_services["core-service"]["environment"].get("AUTH_COOKIE_SECURE"), "true")
        self.assertEqual(prod_services["core-service"]["environment"].get("AUTH_COOKIE_ACCESS_NAME"), "__Secure-sc_at")
        self.assertEqual(prod_services["core-service"]["environment"].get("AUTH_COOKIE_REFRESH_NAME"), "__Secure-sc_rt")

        prod_override = render("docker-compose.prod.yml", overrides={
            "GATEWAY_AUTH_TRANSPORT": "bearer",
            "GATEWAY_TENANT_PORTAL_URL": "https://app.smartcattle.id.vn",
            "GATEWAY_WEBSITE_URL": "https://smartcattle.id.vn",
        })
        self.assertEqual(prod_override.returncode, 0, prod_override.stderr)
        gw_env = json.loads(prod_override.stdout)["services"]["gateway"]["environment"]
        self.assertEqual(gw_env.get("GATEWAY_AUTH_TRANSPORT"), "bearer")
        self.assertEqual(gw_env.get("GATEWAY_TENANT_PORTAL_URL"), "https://app.smartcattle.id.vn")
        self.assertEqual(gw_env.get("GATEWAY_WEBSITE_URL"), "https://smartcattle.id.vn")

        dev_default = render("docker-compose.dev.yml")
        self.assertEqual(dev_default.returncode, 0, dev_default.stderr)
        dev_core = json.loads(dev_default.stdout)["services"]["core-service"]["environment"]
        self.assertEqual(dev_core.get("AUTH_COOKIE_SECURE"), "false")
        self.assertEqual(dev_core.get("AUTH_COOKIE_ACCESS_NAME"), "sc_at")
        self.assertEqual(dev_core.get("AUTH_COOKIE_REFRESH_NAME"), "sc_rt")


if __name__ == "__main__":
    unittest.main(verbosity=2)
