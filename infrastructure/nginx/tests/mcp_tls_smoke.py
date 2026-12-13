"""Real Nginx TLS ingress/upstream and RFC routing; fake Core, not Spring authorization acceptance."""

import json
from pathlib import Path
import shutil
import ssl
import subprocess
import tempfile
import unittest
from urllib.error import HTTPError
from urllib.request import Request, urlopen
import uuid

from infrastructure.nginx.tests.gateway_smoke import GatewaySmoke, ROOT, docker


class McpTlsGateway(GatewaySmoke):
    # Native protocol TLS is tested independently of the production REST TLS listener.
    # The offline suite also checks coexistence with production configuration.
    config = ROOT / "infrastructure/nginx/nginx.conf"
    extra_ports = (443,)
    temporary = None
    staging_host = None
    production_host = None

    @classmethod
    def setUpClass(cls):
        executable = shutil.which("openssl")
        if not executable:
            git = shutil.which("git")
            candidate = Path(git).parent.parent / "usr/bin/openssl.exe" if git else None
            if candidate and candidate.is_file():
                executable = str(candidate)
        if not executable:
            raise AssertionError("Install/configure OpenSSL for the private TLS fixture; no automatic download")
        (ROOT / 'tmp').mkdir(exist_ok=True)
        cls.temporary = tempfile.TemporaryDirectory(prefix="mcp-gateway-tls-", dir=ROOT / "tmp")
        cls.material = Path(cls.temporary.name)
        certificate, key = cls.material / "cert.pem", cls.material / "key.pem"
        started = False
        try:
            subprocess.run([executable, "req", "-x509", "-newkey", "rsa:2048", "-nodes", "-sha256", "-days", "1",
                            "-subj", "/CN=127.0.0.1", "-addext",
                            "subjectAltName=IP:127.0.0.1,DNS:127.0.0.1,DNS:localhost,DNS:smartcattle-core",
                            "-keyout", str(key), "-out", str(certificate)], check=True, timeout=20,
                           stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
            # The frontend client checks IP SAN; Nginx's proxy_ssl_name uses OpenSSL hostname matching.
            subprocess.run([executable, "verify", "-CAfile", str(certificate), "-verify_hostname", "127.0.0.1", str(certificate)],
                           check=True, timeout=5, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
            cls.trust = ssl.create_default_context(cafile=str(certificate))
            cls.core_config = cls.material / "core.conf"
            original = (Path(__file__).parent / "fixtures/core.conf").read_text(encoding="utf-8")
            cls.core_config.write_text(original.replace("listen 8080;", "listen 8080;\n        listen 8443 ssl;\n"
                                  "        ssl_certificate /run/mcp-certs/cert.pem;\n        ssl_certificate_key /run/mcp-certs/key.pem;"), encoding="utf-8")
            cls.core_mounts = ((certificate, "/run/mcp-certs/cert.pem"), (key, "/run/mcp-certs/key.pem"))
            cls.gateway_mounts = cls.core_mounts + ((certificate, "/run/mcp-certs/upstream-ca.pem"),
                (ROOT / "infrastructure/nginx/mcp-tls-server.conf.example", "/etc/nginx/mcp-enabled/server.conf"))
            if cls.staging_host:
                cls.gateway_mounts = (
                    (certificate, "/run/gateway-certs/fullchain.pem"), (key, "/run/gateway-certs/privkey.pem"),
                    (certificate, "/run/mcp-staging/gateway-chain.pem"), (key, "/run/mcp-staging/gateway-key.pem"),
                    (certificate, "/run/mcp-staging/upstream-ca.pem"),
                    (ROOT / "infrastructure/nginx/mcp-staging.conf.template",
                     "/etc/nginx/templates/smartcattle-mcp-staging.conf.template"),
                )
            elif cls.production_host:
                cls.gateway_mounts = (
                    (certificate, "/run/gateway-certs/fullchain.pem"), (key, "/run/gateway-certs/privkey.pem"),
                    (certificate, "/run/mcp-production/upstream-ca.pem"),
                    (ROOT / "infrastructure/nginx/mcp-production.conf", "/etc/nginx/mcp-enabled/server.conf"),
                )
            super().setUpClass()
            started = True
            state = json.loads(docker("inspect", cls.gateway).stdout)[0]
            cls.tls_base = "https://127.0.0.1:" + state["NetworkSettings"]["Ports"]["443/tcp"][0]["HostPort"]
        except BaseException:
            try:
                if started:
                    super().tearDownClass()
            finally:
                cls._clean_material()
            raise

    @classmethod
    def _clean_material(cls):
        if cls.temporary:
            target = Path(cls.temporary.name).resolve()
            if target.parent != (ROOT / "tmp").resolve() or not target.name.startswith("mcp-gateway-tls-"):
                raise AssertionError("Refusing cleanup outside exact owned TLS fixture directory")
            cls.temporary.cleanup()
            cls.temporary = None

    @classmethod
    def tearDownClass(cls):
        try:
            super().tearDownClass()
        finally:
            cls._clean_material()

    @classmethod
    def request_tls(cls, path, method="GET", data=None, **headers):
        try:
            response = urlopen(Request(cls.tls_base + path, data=data, method=method, headers=headers), context=cls.trust, timeout=5)
        except HTTPError as error:
            response = error
        with response:
            return response.status, response.headers, response.read()

    def test_tls_rfc_discovery_and_normal_mcp_paths_preserve_canonical_core_routes(self):
        for requested, upstream in (("/.well-known/oauth-authorization-server/api/v1", "/api/v1/.well-known/oauth-authorization-server"),
                                    ("/.well-known/oauth-protected-resource/api/v1/mcp", "/api/v1/.well-known/oauth-protected-resource"),
                                    ("/api/v1/mcp", "/api/v1/mcp"), ("/api/v1/mcp/login", "/api/v1/mcp/login")):
            with self.subTest(path=requested):
                status, _, body = self.request_tls(requested)
                self.assertEqual(status, 200)
                self.assertEqual(json.loads(body)["uri"], upstream)

    def test_approval_frame_policy(self):
        for path in ("/api/v1/approvals/login", "/api/v1/approvals/delegated/example",
                     "/api/v1/approvals/mcp/example"):
            with self.subTest(path=path):
                status, headers, _ = self.request_tls(path)
                self.assertEqual(status, 200)
                self.assertEqual(headers.get("Content-Security-Policy"), "frame-ancestors 'none'")
                self.assertEqual(headers.get("Cache-Control"), "no-store")
                self.assertEqual(headers.get("Strict-Transport-Security"), "max-age=31536000")
        self.assertNotIn("Content-Security-Policy", self.request_tls("/api/v1/mcp")[1])

    def test_tls_bounds_body_and_checks_upstream_hostname_without_logging_query_credentials(self):
        for path, maximum in (("/api/v1/mcp", 65536), ("/api/v1/oauth2/token", 16384), ("/api/v1/mcp/login", 16384)):
            with self.subTest(path=path):
                self.assertEqual(self.request_tls(path, "POST", **{"Content-Length": str(maximum + 1)})[0], 413)
        marker = "FAKE_TLS_QUERY_" + uuid.uuid4().hex
        self.assertEqual(self.request_tls("/api/v1/oauth2/authorize?state=" + marker, Host="evil.example.test")[0], 502)
        logged = docker("logs", self.gateway)
        self.assertNotIn(marker, logged.stdout + logged.stderr)

    def test_native_human_tls_preserves_host_origin_and_replaces_untrusted_proxy_headers(self):
        status, _, body = self.request_tls("/api/v1/approvals/login", Origin=self.tls_base,
                **{"Forwarded": "proto=http;host=evil.invalid", "X-Forwarded-Proto": "https", "X-Forwarded-For": "198.51.100.17"})
        self.assertEqual(status, 200)
        observed = json.loads(body)
        self.assertEqual(observed["host"], self.tls_base.removeprefix("https://"))
        self.assertEqual(observed["origin"], self.tls_base)
        self.assertEqual(observed["scheme"], "https")
        self.assertEqual(observed["forwarded"], "")
        self.assertEqual(observed["proto"], "")
        self.assertNotEqual(observed["client"], "198.51.100.17")
        for path in ("/api/v1/approvals/login", "/api/v1/approvals/logout",
                     "/api/v1/approvals/delegated/00000000-0000-0000-0000-000000000001/approve"):
            with self.subTest(path=path):
                self.assertEqual(self.request_tls(path, "POST", **{"Content-Length": "8193"})[0], 413)


class StagingMcpTlsGateway(unittest.TestCase):
    def test_staging_route_uses_production_gateway_template_and_verified_core_tls(self):
        class Fixture(McpTlsGateway):
            config = ROOT / "infrastructure/nginx/nginx.prod.conf"
            staging_host = "mcp-staging.example.test"
            gateway_environment = (f"MCP_STAGING_HOST={staging_host}", "NGINX_ENVSUBST_FILTER=^MCP_STAGING_HOST$")

        Fixture.setUpClass()
        self.addCleanup(Fixture.tearDownClass)
        for path, upstream in (
            ("/.well-known/oauth-authorization-server/api/v1", "/api/v1/.well-known/oauth-authorization-server"),
            ("/.well-known/oauth-protected-resource/api/v1/mcp", "/api/v1/.well-known/oauth-protected-resource"),
            ("/api/v1/mcp", "/api/v1/mcp"), ("/api/v1/mcp/consent", "/api/v1/mcp/consent"),
        ):
            with self.subTest(path=path):
                status, headers, body = Fixture.request_tls(path, Host=Fixture.staging_host)
                self.assertEqual(status, 200)
                self.assertEqual(json.loads(body)["uri"], upstream)
                self.assertEqual(headers.get("Cache-Control"), "no-store")
        for path in ("/api/v1/approvals/mcp/example", "/api/v1/farms/sample/ai-settings", "/api/v1/admin/users"):
            self.assertEqual(Fixture.request_tls(path, Host=Fixture.staging_host)[0], 404)
        self.assertEqual(Fixture.request_tls("/api/v1/mcp", Host="other.example.test")[0], 426)


class ProductionMcpTlsGateway(unittest.TestCase):
    def test_production_route_uses_production_gateway_conf_and_verified_core_tls(self):
        class Fixture(McpTlsGateway):
            config = ROOT / "infrastructure/nginx/nginx.prod.conf"
            production_host = "mcp.smartcattle.id.vn"

        Fixture.setUpClass()
        self.addCleanup(Fixture.tearDownClass)
        for path, upstream in (
            ("/.well-known/oauth-authorization-server/api/v1", "/api/v1/.well-known/oauth-authorization-server"),
            ("/.well-known/oauth-protected-resource/api/v1/mcp", "/api/v1/.well-known/oauth-protected-resource"),
            ("/api/v1/mcp", "/api/v1/mcp"),
            ("/api/v1/mcp/consent", "/api/v1/mcp/consent"),
            ("/api/v1/approvals/mcp/example", "/api/v1/approvals/mcp/example"),
            ("/api/v1/approvals/login", "/api/v1/approvals/login"),
        ):
            with self.subTest(path=path):
                status, headers, body = Fixture.request_tls(path, Host=Fixture.production_host)
                self.assertEqual(status, 200)
                self.assertEqual(json.loads(body)["uri"], upstream)
                self.assertEqual(headers.get("Cache-Control"), "no-store")
                if path.startswith("/api/v1/approvals/"):
                    self.assertEqual(headers.get("Content-Security-Policy"), "frame-ancestors 'none'")
                    self.assertEqual(headers.get("Strict-Transport-Security"), "max-age=31536000")
                if path == "/api/v1/mcp":
                    self.assertNotIn("Content-Security-Policy", headers)
        for path in ("/api/v1/farms/sample/ai-settings", "/api/v1/admin/users"):
            self.assertEqual(Fixture.request_tls(path, Host=Fixture.production_host)[0], 404)
        self.assertEqual(Fixture.request_tls("/api/v1/mcp", Host="other.example.test")[0], 426)


if __name__ == "__main__":
    unittest.main(verbosity=2)
