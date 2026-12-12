"""Bounded blackbox tests of real Nginx; only uniquely owned cached-image containers.

No Compose startup, secrets, live Core/AI/providers or project container mutations.
The lightweight Core HTTP fixture verifies proxy behavior, not Spring security.
"""

from contextlib import ExitStack
from http.client import HTTPSConnection, RemoteDisconnected
import ipaddress
import json
from pathlib import Path
import shutil
import ssl
import subprocess
import sys
import tempfile
import time
import unittest
from urllib.error import HTTPError, URLError
from urllib.parse import urlsplit
from urllib.request import Request, urlopen
import uuid

ROOT = Path(__file__).resolve().parents[3]
IMAGE = "nginx:1.30.9-alpine3.24"
LABEL = "smartcattle.gateway-smoke"
SEED_AI_DNS = "--seed-ai-dns" in sys.argv


def docker(*args, check=True):
    result = subprocess.run(["docker", *args], capture_output=True, text=True, timeout=30)
    if check and result.returncode:
        raise AssertionError(f"docker {' '.join(args)} failed: {result.stderr}")
    return result


def create_ephemeral_tls_material():
    """Generate short-lived self-signed TLS certs for isolated nginx syntax/runtime smoke."""
    executable = shutil.which('openssl')
    if not executable:
        git = shutil.which('git')
        candidate = Path(git).parent.parent / 'usr/bin/openssl.exe' if git else None
        if candidate and candidate.is_file():
            executable = str(candidate)
    if not executable:
        raise AssertionError('Local OpenSSL required for dummy TLS fixture; no downloads')
    (ROOT / 'tmp').mkdir(exist_ok=True)
    tls_material = tempfile.TemporaryDirectory(prefix='sc-gateway-tls-', dir=ROOT / 'tmp')
    material = Path(tls_material.name)
    ca_file = material / 'fullchain.pem'
    key = material / 'privkey.pem'
    try:
        subprocess.run([executable, 'req', '-x509', '-newkey', 'rsa:2048', '-nodes', '-sha256',
                        '-days', '1', '-subj', '/CN=127.0.0.1', '-addext',
                        'subjectAltName=IP:127.0.0.1,DNS:127.0.0.1,DNS:localhost',
                        '-keyout', str(key), '-out', str(ca_file)], check=True, timeout=20,
                       stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    except BaseException:
        cleanup_tls_material(tls_material)
        raise
    return tls_material, material, ca_file


def cleanup_tls_material(tls_material):
    """Remove only repo-local sc-gateway-tls-* temporary cert directories."""
    if not tls_material:
        return
    material = Path(tls_material.name).resolve()
    if material.parent != (ROOT / 'tmp').resolve() or not material.name.startswith('sc-gateway-tls-'):
        raise AssertionError('Unexpected TLS fixture cleanup target')
    tls_material.cleanup()


def choose_isolated_subnet():
    """Return an unused RFC1918 /24 subnet so Docker accepts explicit container --ip bindings."""
    used = []
    network_ids = docker("network", "ls", "-q").stdout.split()
    if network_ids:
        networks = json.loads(docker("network", "inspect", *network_ids).stdout)
        for network in networks:
            for entry in network.get("IPAM", {}).get("Config") or []:
                cidr = entry.get("Subnet")
                if cidr:
                    network_cidr = ipaddress.ip_network(cidr, strict=False)
                    if network_cidr.version == 4:
                        used.append(network_cidr)
    for prefix in ("172.30", "10.200"):
        for third in range(256):
            candidate = ipaddress.ip_network(f"{prefix}.{third}.0/24")
            if not any(candidate.overlaps(existing) for existing in used):
                return candidate
    raise AssertionError("No isolated /24 test subnet available for gateway smoke network")


def smoke_release_image(image='smartcattle-ci-gateway'):
    """Exercise the image user, entrypoint, runtime mounts, listeners and assets without a live Core."""
    if not image or image.startswith('-'):
        raise ValueError(f'Invalid gateway release image: {image!r}')
    tls_material, material, _ = create_ephemeral_tls_material()
    try:
        # Only the generated one-day fixture: let the container traverse/read via
        # the test runner's group on Linux. Windows bind mounts use Docker Desktop.
        group = []
        if sys.platform.startswith('linux'):
            material.chmod(0o710)
            (material / 'fullchain.pem').chmod(0o640)
            (material / 'privkey.pem').chmod(0o640)
            group = ['--group-add', str(material.stat().st_gid)]
        template = ROOT / 'infrastructure/nginx/mcp-staging.conf.template'
        docker(
            "run", "--rm", "--network", "none",
            "--mount", f"type=bind,source={material},target=/run/gateway-certs,readonly",
            "--mount", f"type=bind,source={template},target=/etc/nginx/templates/smartcattle-mcp-staging.conf.template,readonly",
            "--mount", f"type=bind,source={material / 'fullchain.pem'},target=/run/mcp-staging/gateway-chain.pem,readonly",
            "--mount", f"type=bind,source={material / 'privkey.pem'},target=/run/mcp-staging/gateway-key.pem,readonly",
            "--mount", f"type=bind,source={material / 'fullchain.pem'},target=/run/mcp-staging/upstream-ca.pem,readonly",
            "--cap-drop", "ALL", "--security-opt", "no-new-privileges",
            "--sysctl", "net.ipv4.ip_unprivileged_port_start=80", *group,
            "--env", "GATEWAY_APP_DOMAIN=app.example.test",
            "--env", "GATEWAY_TRUST_CLOUDFLARE_REALIP=true",
            "--env", "GATEWAY_AUTH_TRANSPORT=bearer",
            "--env", "MCP_STAGING_HOST=mcp.example.test",
            "--env", "NGINX_ENVSUBST_FILTER=^MCP_STAGING_HOST$",
            "--entrypoint", "sh", image, "-ec",
            'test "$(id -u)" != 0 || { echo "Gateway runs as root" >&2; exit 1; }\n'
            '/docker-entrypoint.sh nginx -t\n'
            '/docker-entrypoint.sh nginx\n'
            'grep -q "app.example.test portal;" /etc/nginx/gateway-roles.d/roles.conf\n'
            'grep -q "server_name mcp.example.test;" /etc/nginx/conf.d/smartcattle-mcp-staging.conf\n'
            'grep -q "authTransport: .bearer." /usr/share/nginx/html/runtime-config.js\n'
            'grep -q "real_ip_header CF-Connecting-IP;" "$GATEWAY_NGINX_CONF"\n'
            'grep -q "server_name app.example.test;" "$GATEWAY_NGINX_CONF"\n'
            'wget -qO- -T 4 http://127.0.0.1/health | grep -q UP\n'
            'wget -S -O- -T 5 http://127.0.0.1/ready 2>&1 | grep -Eq "HTTP/1.[01] 50[24]"\n'
            "test -s /usr/share/nginx/html/index.html && "
            "test -n \"$(find /usr/share/nginx/html/assets -type f -name '*.js' -size +0c -print -quit)\" && "
            "test -n \"$(find /usr/share/nginx/html/assets -type f -name '*.css' -size +0c -print -quit)\"",
        )
    finally:
        cleanup_tls_material(tls_material)


class GatewaySmoke(unittest.TestCase):
    config = None
    core_config = Path(__file__).parent / "fixtures/core.conf"
    gateway_mounts = ()
    gateway_environment = ()
    core_mounts = ()
    extra_ports = ()
    main_tls = False
    tls_material = None
    tls_context = None

    @classmethod
    def setUpClass(cls):
        docker("image", "inspect", IMAGE)  # Never pull missing images.
        cls.prefix = "sc-gateway-smoke-" + uuid.uuid4().hex[:12]
        cls.network = cls.prefix + "-net"
        cls.core = cls.prefix + "-core"
        cls.gateway = cls.prefix + "-gateway"
        cls.owned = []
        cls.created_network = False
        try:
            if cls.main_tls:
                cls.prepare_tls_material()
            subnet = choose_isolated_subnet()
            docker("network", "create", "--subnet", str(subnet), "--label", f"{LABEL}={cls.prefix}", cls.network)
            cls.created_network = True
            cls.addresses = [str(subnet.network_address + n) for n in (10, 11)]
            cls.start_core(cls.addresses[0])
            cls.owned.append(cls.gateway)
            optional = []
            for source, target in cls.gateway_mounts:
                optional += ["--mount", f"type=bind,source={source},target={target},readonly"]
            for value in cls.gateway_environment:
                optional += ["--env", value]
            for port in cls.extra_ports:
                optional += ["-p", f"127.0.0.1::{port}"]
            result = docker("run", "-d", "--pull=never", "--name", cls.gateway,
                            "--label", f"{LABEL}={cls.prefix}", "--network", cls.network,
                            "--add-host", "host.docker.internal:127.0.0.1",
                            "-p", "127.0.0.1::80", "--memory", "128m", "--pids-limit", "64",
                            "--mount", f"type=bind,source={cls.config},target=/etc/nginx/nginx.conf,readonly",
                            *optional, IMAGE)
            cls.container_id = result.stdout.strip()
            # Both syntax and startup must work with no smartcattle-vision DNS record.
            deadline = time.monotonic() + 10
            while time.monotonic() < deadline:
                state = json.loads(docker("inspect", cls.gateway).stdout)[0]
                if not state["State"]["Running"]:
                    raise AssertionError("Gateway must start without optional AI: " + docker("logs", cls.gateway).stderr)
                ports = state["NetworkSettings"]["Ports"].get("80/tcp")
                if ports:
                    cls.base = "http://127.0.0.1:" + ports[0]["HostPort"]
                    try:
                        if cls.request("/health")[0] == 200:
                            break
                    except (URLError, OSError):
                        pass
                time.sleep(0.2)
            else:
                raise AssertionError("Gateway startup exceeded 10 seconds")
            docker("exec", cls.gateway, "nginx", "-t")
            if cls.main_tls:
                cls.http_base = cls.base
                state = json.loads(docker('inspect', cls.gateway).stdout)[0]
                cls.base = 'https://127.0.0.1:' + state['NetworkSettings']['Ports']['443/tcp'][0]['HostPort']
        except BaseException:
            cls.tearDownClass()
            raise

    @classmethod
    def prepare_tls_material(cls):
        cls.tls_material, material, cls.ca_file = create_ephemeral_tls_material()
        cls.tls_context = ssl.create_default_context(cafile=str(cls.ca_file))
        cls.gateway_mounts = ((material, '/run/gateway-certs'),)

    @classmethod
    def start_core(cls, address):
        if cls.core not in cls.owned:
            cls.owned.append(cls.core)
        alias = ["--network-alias", "smartcattle-vision"] if SEED_AI_DNS else []
        optional = []
        for source, target in cls.core_mounts:
            optional += ["--mount", f"type=bind,source={source},target={target},readonly"]
        docker("run", "-d", "--pull=never", "--name", cls.core,
               "--label", f"{LABEL}={cls.prefix}", "--network", cls.network,
               "--network-alias", "smartcattle-core", *alias, "--ip", address,
               "--memory", "64m", "--pids-limit", "64", "--mount",
               f"type=bind,source={cls.core_config},target=/etc/nginx/nginx.conf,readonly", *optional, IMAGE)

    @classmethod
    def remove_owned(cls, name):
        if name not in cls.owned or not name.startswith(cls.prefix + "-"):
            raise AssertionError("Refusing cleanup outside owned scope")
        inspected = docker("inspect", name, check=False)
        if inspected.returncode == 0:
            metadata = json.loads(inspected.stdout)[0]
            if metadata["Config"]["Labels"].get(LABEL) != cls.prefix:
                raise AssertionError("Refusing cleanup without ownership label")
            docker("rm", "-f", name)

    @classmethod
    def tearDownClass(cls):
        failures = []
        for name in reversed(cls.owned):
            try:
                cls.remove_owned(name)
            except Exception as error:
                failures.append(str(error))
        if cls.created_network:
            metadata = json.loads(docker("network", "inspect", cls.network).stdout)[0]
            if metadata["Labels"].get(LABEL) != cls.prefix or metadata["Containers"]:
                failures.append("Refusing cleanup of unowned or non-empty network")
            else:
                docker("network", "rm", cls.network)
        if cls.tls_material:
            cleanup_tls_material(cls.tls_material)
            cls.tls_material = None
        if failures:
            raise AssertionError("Cleanup failed: " + "; ".join(failures))
        print(f"Cleaned owned containers/network: {cls.prefix}", flush=True)

    @classmethod
    def request(cls, path, method="GET", data=None, **headers):
        try:
            response = urlopen(Request(cls.base + path, data=data, method=method, headers=headers),
                               timeout=5, context=cls.tls_context)
        except HTTPError as error:
            response = error
        with response:
            return response.status, response.headers, response.read()

    def test_01_liveness_is_current_and_exact(self):
        status, headers, body = self.request("/health")
        self.assertEqual(status, 200)
        self.assertEqual(json.loads(body)["status"], "UP")
        self.assertNotIn("timestamp", json.loads(body))
        self.assertEqual(headers.get_all("Content-Type"), ["application/json"])
        self.assertNotEqual(self.request("/health-extra")[2], body)

    def test_02_absent_ai_leaves_core_routes_available(self):
        status, _, body = self.request("/api/v1/cattle?limit=1")
        self.assertEqual(status, 200)
        self.assertEqual(json.loads(body)["uri"], "/api/v1/cattle?limit=1")
        self.assertEqual(self.request("/api/v1/ai/ready")[0], 404)
        self.assertEqual(self.request("/api/v1/vision/predict")[0], 404)
        status, _, body = self.request("/api/v1/ai/diagnose", "POST", data=b"{}")
        self.assertEqual(status, 200)
        self.assertEqual(json.loads(body)["uri"], "/api/v1/ai/diagnose")

    def test_03_core_cors_is_not_overwritten(self):
        command = [sys.executable, str(Path(__file__).with_name("cors_smoke.py")), self.base]
        if self.main_tls:
            command += ['--ca-file', str(self.ca_file)]
        result = subprocess.run(command,
                                capture_output=True, text=True, timeout=30)
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)

    def burst_statuses(self, path, count, method="GET", data=None):
        from concurrent.futures import ThreadPoolExecutor
        def one(_):
            try:
                return self.request(path, method=method, data=data)[0]
            except (URLError, OSError):
                return 0
        with ThreadPoolExecutor(max_workers=count) as pool:
            return list(pool.map(one, range(count)))

    def test_04_dashboard_load_burst_is_not_rate_limited_but_login_is(self):
        if self.config.name != "nginx.prod.conf":
            self.skipTest("the development gateway keeps its simple single-zone limits")
        # A single page load fires dozens of parallel API calls from one client IP.
        general = self.burst_statuses("/api/v1/cattle?limit=1", 90)
        self.assertNotIn(429, general, general)
        # Credential endpoints keep the strict limit.
        login = self.burst_statuses("/api/v1/auth/login", 90, method="POST", data=b"{}")
        self.assertIn(429, login, login)

    def test_04_body_limits_preserve_route_precedence(self):
        for path, size in (("/api/v1/auth/login", 16 * 1024 + 1),
                           ("/api/v1/attachments", 16 * 1024 + 1),
                           ("/api/v1/attachment-drafts", 16 * 1024 + 1),
                           ("/api/v1/auth/passkey/register-verify", 1024 * 1024 + 1),
                           ("/api/v1/attachments/id/content", 10 * 1024 * 1024 + 1),
                           ("/api/v1/ai/diagnose", 12 * 1024 * 1024 + 1),
                           ("/api/v1/diagnoses/preview", 12 * 1024 * 1024 + 1)):
            with self.subTest(path=path):
                # Only headers are sent: rejection must occur before any body/proxy I/O.
                self.assertEqual(self.request(path, "POST", **{"Content-Length": str(size)})[0], 413)
        self.assertEqual(self.request("/api/v1/auth/login", "POST", data=b"{}")[0], 200)
        self.assertEqual(self.request("/api/v1/admin/attachments/id/content", "POST", data=b"x" * 20000)[0], 200)

    def test_04_mcp_plaintext_ingress_never_trusts_forwarded_https(self):
        for path in ("/api/v1/mcp", "/api/v1/mcp/login", "/api/v1/oauth2/authorize", "/api/v1/approvals/mcp/fixture",
                     "/.well-known/oauth-authorization-server/api/v1", "/.well-known/oauth-protected-resource/api/v1/mcp"):
            with self.subTest(path=path):
                self.assertEqual(self.request(path, **{"X-Forwarded-Proto": "https"})[0], 426)

    def test_04_native_human_approval_never_reaches_a_plaintext_upstream(self):
        for path in ("/api/v1/approvals/login", "/api/v1/approvals/logout", "/api/v1/approvals/delegated",
                     "/api/v1/approvals/delegated/00000000-0000-0000-0000-000000000001",
                     "/api/v1/approvals/delegated/00000000-0000-0000-0000-000000000001/approve"):
            with self.subTest(path=path):
                self.assertEqual(self.request(path, **{"X-Forwarded-Proto": "https", "Forwarded": "proto=https"})[0], 426)

    def test_04_oauth_query_and_referer_credentials_are_not_access_logged(self):
        marker = "FAKE_QUERY_SECRET_" + uuid.uuid4().hex
        self.request("/api/v1/oauth2/authorize?state=" + marker, Referer="https://fixture.invalid/?token=" + marker)
        logged = docker("logs", self.gateway)
        self.assertNotIn(marker, logged.stdout + logged.stderr)

    def test_05_readiness_is_internal_and_core_backed(self):
        self.assertEqual(self.request("/ready")[0], 403)
        output = docker("exec", self.gateway, "wget", "-qO-", "-T", "4", "http://127.0.0.1/ready").stdout
        self.assertEqual(json.loads(output), {"status": "UP"})
        unready = docker("exec", self.gateway, "wget", "-S", "-O-", "-T", "4",
                         "http://127.0.0.1/ready?unready=1", check=False)
        self.assertIn("503 Service", unready.stderr)

    def test_05_readiness_has_no_public_actuator_bypass(self):
        for path in ("/api/v1/actuator/health/readiness", "/api/v1/actuator/health/readiness/"):
            with self.subTest(path=path):
                self.assertEqual(self.request(path)[0], 404)

    def test_06_core_ip_churn_recovers_without_gateway_reload(self):
        self.assertEqual(json.loads(self.request("/api/v1/cattle")[2])["upstream"], self.addresses[0])
        self.remove_owned(self.core)
        self.start_core(self.addresses[1])
        deadline = time.monotonic() + 20
        while time.monotonic() < deadline:
            try:
                status, _, body = self.request("/api/v1/cattle")
                if status == 200 and json.loads(body)["upstream"] == self.addresses[1]:
                    break
            except (URLError, OSError):
                pass  # In-flight traffic may fail during the deliberately induced outage.
            time.sleep(0.5)
        else:
            self.fail("Docker DNS IP churn did not recover within 20 seconds")
        state = json.loads(docker("inspect", self.gateway).stdout)[0]
        self.assertEqual(state["Id"], self.container_id)
        self.assertEqual(state["RestartCount"], 0)

    def test_07_core_failure_keeps_liveness_but_not_readiness(self):
        docker("pause", self.core)
        try:
            self.assertEqual(self.request("/health")[0], 200)
            started = time.monotonic()
            result = docker("exec", self.gateway, "wget", "-S", "-O-", "-T", "4", "http://127.0.0.1/ready", check=False)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("504 Gateway", result.stderr)
            self.assertLess(time.monotonic() - started, 5)
        finally:
            docker("unpause", self.core)


class DevelopmentGateway(GatewaySmoke):
    config = ROOT / "infrastructure/nginx/nginx.conf"


class ProductionGateway(GatewaySmoke):
    config = ROOT / "infrastructure/nginx/nginx.prod.conf"
    main_tls = True
    extra_ports = (443,)

    def test_00_plaintext_rest_is_refused_without_trusting_forwarded_headers(self):
        for path in ('/api/v1/auth/login', '/api/v1/auth/refresh', '/api/v1/cattle', '/health-extra'):
            with self.subTest(path=path):
                try:
                    response = urlopen(Request(self.http_base + path, data=b'{}',
                        headers={'X-Forwarded-Proto': 'https', 'Forwarded': 'proto=https'}), timeout=5)
                except HTTPError as error:
                    response = error
                with response:
                    self.assertEqual(response.status, 426)


class ProductionGatewayHostRoles(ProductionGateway):
    """api serves only the API; web (marketing) never exposes /api; portal (app/admin) serves UI + /api/v1."""

    roles_dir = None

    @classmethod
    def setUpClass(cls):
        cls.roles_dir = tempfile.mkdtemp(prefix="sc-gateway-roles-")
        (Path(cls.roles_dir) / "roles.conf").write_text(
            "\n".join(("default unknown;", "api.example.test api;", "app.example.test portal;",
                       "admin.example.test portal;", "example.test web;", "staging.example.test combined;",
                       "127.0.0.1 combined;")) + "\n",
            encoding="utf-8")
        try:
            super().setUpClass()
        except BaseException:
            shutil.rmtree(cls.roles_dir, ignore_errors=True)
            raise

    @classmethod
    def prepare_tls_material(cls):
        super().prepare_tls_material()
        cls.gateway_mounts += ((cls.roles_dir, "/etc/nginx/gateway-roles.d"),)

    @classmethod
    def tearDownClass(cls):
        super().tearDownClass()
        if cls.roles_dir:
            shutil.rmtree(cls.roles_dir, ignore_errors=True)

    def status(self, host, path, method="GET", data=None):
        return self.request(path, method=method, data=data, Host=host)[0]

    def test_portal_frame_policy(self):
        for host in ("app.example.test", "admin.example.test", "staging.example.test"):
            for path in ("/", "/index.html", "/login", "/app/approvals"):
                with self.subTest(host=host, path=path):
                    status, headers, _ = self.request(path, Host=host)
                    self.assertEqual(status, 200)
                    self.assertEqual(headers.get("Content-Security-Policy"), "frame-ancestors 'none'")
                    self.assertEqual(headers.get("X-Frame-Options"), "DENY")
                    self.assertEqual(headers.get_all("Strict-Transport-Security"), ["max-age=31536000"])

    def test_shared_upload_budget(self):
        # Eight devices behind one NAT. Expect/Continue confirms admission without
        # timing races or sending large bodies. Only use this fixture's loopback TLS port.
        port = urlsplit(self.base).port
        path = "/api/v1/diagnoses/preview"
        with ExitStack() as stack:
            for _ in range(8):
                client = HTTPSConnection("127.0.0.1", port, timeout=5, context=self.tls_context)
                stack.callback(client.close)
                client.putrequest("POST", path, skip_host=True)
                client.putheader("Host", "api.example.test")
                client.putheader("Content-Length", "2")
                client.putheader("Expect", "100-continue")
                client.endheaders()
                with client.sock.makefile("rb") as response:
                    self.assertIn(b" 100 ", response.readline())
                    self.assertEqual(response.readline(), b"\r\n")
            for route in (path, "/api/v1/ai/diagnose", "/api/v1/attachments/id/content",
                          "/api/v1/admin/attachments/id/content",
                          "/api/v1/work-tasks/readings/side-photos",
                          "/api/v1/work-tasks/id/intake/lines/1/photos",
                          "/api/v1/work-tasks/id/intake/lines/1/scans"):
                with self.subTest(route=route):
                    status, _, _ = self.request(route, "POST", data=b"{}", Host="app.example.test",
                                                **{"CF-Connecting-IP": "192.0.2.47",
                                                   "X-Forwarded-For": "192.0.2.47"})
                    self.assertEqual(status, 429)
            # A streaming iterable uses chunked transfer instead of Content-Length.
            self.assertEqual(self.request(path, "POST", data=iter([b"{}"]))[0], 429)
            self.assertEqual(self.request("/api/v1/attachments/id/content")[0], 200)
            self.assertEqual(self.request("/health")[0], 200)
            self.assertEqual(self.request("/api/v1/cattle")[0], 200)
            self.assertEqual(self.request("/api/v1/auth/login", "POST", data=b"{}")[0], 200)
            client.send(b"{}")
            self.assertEqual(client.getresponse().status, 200)
        self.assertEqual(self.request(path, "POST", data=b"{}")[0], 200)

    def test_upload_body_timeout(self):
        # One stalled request and one progressing upload, both on disposable loopback TLS.
        port = urlsplit(self.base).port
        with ExitStack() as stack:
            stalled, mobile = (HTTPSConnection("127.0.0.1", port, timeout=26, context=self.tls_context)
                               for _ in range(2))
            for client in (stalled, mobile):
                stack.callback(client.close)
                client.request("POST", "/api/v1/diagnoses/preview", body=b"a", headers={"Content-Length": "4"})
            for _ in range(3):
                time.sleep(7)
                mobile.send(b"b")
            self.assertEqual(mobile.getresponse().status, 200)
            stalled.sock.settimeout(5)
            try:
                self.assertEqual(stalled.getresponse().status, 408)
            except RemoteDisconnected:
                pass  # NGINX may close an idle body without sending a final response.
            except TimeoutError:
                self.fail("Idle upload still connected after 26 seconds")

    def test_api_host_serves_only_the_api_and_liveness(self):
        for path in ("/api/v1/cattle", "/api/v1/service-plans", "/health"):
            with self.subTest(path=path):
                self.assertEqual(self.status("api.example.test", path), 200)
        for path in ("/", "/index.html", "/assets/app.js", "/runtime-config.js", "/login", "/robots.txt"):
            with self.subTest(path=path):
                self.assertEqual(self.status("api.example.test", path), 404)

    def test_marketing_host_never_exposes_the_backend(self):
        for path in ("/api/v1/cattle", "/api/v1/webhooks/payos", "/api/v1/auth/forgot-password",
                     "/api/v1/actuator/health", "/api", "/api/", "/api/anything",
                     "//api/v1/cattle", "/%61pi/v1/cattle", "/x/../api/v1/cattle"):
            with self.subTest(path=path):
                self.assertEqual(self.status("example.test", path), 404)
        self.assertEqual(self.status("example.test", "/"), 200)
        self.assertEqual(self.status("example.test", "/health"), 200)

    def test_portal_hosts_serve_frontend_and_only_v1_api_with_host_only_cookies(self):
        for host in ("app.example.test", "admin.example.test"):
            with self.subTest(host=host):
                self.assertEqual(self.status(host, "/"), 200)
                self.assertEqual(self.status(host, "/health"), 200)
                self.assertEqual(self.status(host, "/api/v1/cattle"), 200)

                status, headers, _ = self.request("/api/v1/auth/login", method="POST", data=b"{}", Host=host)
                self.assertEqual(status, 200)
                cookies = headers.get_all("Set-Cookie") or []
                self.assertTrue(any("__Secure-sc_at=" in c and "HttpOnly" in c and "SameSite=Strict" in c
                                    and "Domain=" not in c for c in cookies), cookies)

                for blocked in ("/api", "/api/", "/api/v2/cattle", "/api/anything",
                                "/api/v1/ai/ready", "/api/v1/actuator/health/readiness"):
                    self.assertEqual(self.status(host, blocked), 404, f"{host}{blocked}")
                for native_tls_only in ("/api/v1/mcp", "/api/v1/approvals/login"):
                    self.assertEqual(self.status(host, native_tls_only), 426, f"{host}{native_tls_only}")

    def test_frontend_hosts_still_serve_cacheable_static_assets_and_uncached_runtime_config(self):
        status, headers, _ = self.request("/runtime-config.js", Host="app.example.test")
        self.assertIn(status, (200, 404))  # the bare nginx image has no frontend bundle
        self.assertEqual(headers.get("Cache-Control"), "no-store")

    def test_missing_web_chunk_does_not_fall_back_to_uncached_spa_shell(self):
        host = "app.example.test"
        status, headers, _ = self.request("/assets/AssistantPage-obsolete-test.js", Host=host)
        self.assertEqual(status, 404)
        self.assertEqual(headers.get("Cache-Control"), "no-store")
        self.assertIsNotNone(headers.get("Strict-Transport-Security"))

        for path in ("/", "/index.html", "/app/assistant"):
            with self.subTest(path=path):
                status, headers, _ = self.request(path, Host=host)
                self.assertEqual(status, 200)
                self.assertIn("text/html", headers.get("Content-Type", ""))
                self.assertIn("no-cache", headers.get("Cache-Control", ""))

    def test_previous_release_chunk_survives_gateway_replacement(self):
        # A browser tab still running release N requests this after N+1 starts.
        name = "AssistantPage-previous1.js"
        old_module = "export const release = 'previous';"
        docker("exec", self.gateway, "sh", "-ec",
               'mkdir -p /run/sc-retained-web/active/assets; '
               'printf %s "$1" > "/run/sc-retained-web/active/assets/$2"',
               "fixture", old_module, name)
        for host in ("app.example.test", "admin.example.test", "example.test"):
            with self.subTest(host=host):
                status, headers, body = self.request("/assets/" + name, Host=host)
                self.assertEqual(status, 200)
                self.assertIn("javascript", headers.get("Content-Type", ""))
                self.assertIn("immutable", headers.get("Cache-Control", ""))
                self.assertIsNotNone(headers.get("Strict-Transport-Security"))
                self.assertEqual(body.strip(), old_module.encode())
        self.assertEqual(self.status("api.example.test", "/assets/" + name), 404)

    def test_combined_host_keeps_single_host_behavior(self):
        self.assertEqual(self.status("staging.example.test", "/api/v1/cattle"), 200)
        self.assertEqual(self.status("staging.example.test", "/"), 200)

    def test_unknown_host_only_answers_liveness(self):
        self.assertEqual(self.status("evil.example.test", "/health"), 200)
        for path in ("/", "/api/v1/cattle", "/index.html"):
            with self.subTest(path=path):
                self.assertEqual(self.status("evil.example.test", path), 404)


if __name__ == "__main__":
    if "--offline-security" in sys.argv:
        # No legacy bridge/network/container setup is executed in this audit mode.
        sys.path.insert(0, str(ROOT / "tools/ci"))
        from gateway_security_smoke import main
        sys.exit(main())
    if "--release-image" in sys.argv:
        index = sys.argv.index("--release-image")
        image = sys.argv[index + 1] if index + 1 < len(sys.argv) else "smartcattle-ci-gateway"
        smoke_release_image(image)
        print(f"Verified non-root gateway startup, rendering, readiness without Core and assets: {image}", flush=True)
        sys.exit(0)
    suite = unittest.TestSuite(unittest.defaultTestLoader.loadTestsFromTestCase(cls)
                               for cls in (DevelopmentGateway, ProductionGateway, ProductionGatewayHostRoles))
    result = unittest.TextTestRunner(verbosity=2).run(suite)
    sys.exit(not result.wasSuccessful())
