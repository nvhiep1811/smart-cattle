"""Read-only HTTP CORS regression against a running Gateway and Core.

Run: python infrastructure/nginx/tests/cors_smoke.py http://127.0.0.1:18081
Core must allow http://localhost:5173 and reject https://cors-test.invalid.
No JWT, database writes or third-party requests are needed.
"""

import ssl
import sys
import unittest
from urllib.error import HTTPError
from urllib.request import Request, urlopen

BASE_URL = sys.argv.pop(1).rstrip("/") if len(sys.argv) > 1 else "http://127.0.0.1:18081"
TLS_CONTEXT = None
if '--ca-file' in sys.argv:
    ca_index = sys.argv.index('--ca-file')
    TLS_CONTEXT = ssl.create_default_context(cafile=sys.argv[ca_index + 1])
    del sys.argv[ca_index:ca_index + 2]
ORIGIN = "http://localhost:5173"


def request(path, method="GET", **headers):
    req = Request(BASE_URL + "/api/v1" + path, method=method, headers=headers)
    try:
        response = urlopen(req, timeout=10, context=TLS_CONTEXT)
    except HTTPError as error:
        response = error
    with response:
        return response.status, response.headers


class GatewayCorsTest(unittest.TestCase):
    def assert_allowed(self, headers):
        self.assertEqual(headers.get_all("Access-Control-Allow-Origin"), [ORIGIN])
        self.assertEqual(headers.get_all("Access-Control-Allow-Credentials"), ["true"])
        self.assertIn("origin", ",".join(headers.get_all("Vary", [])).lower())

    def test_health_has_one_origin(self):
        status, headers = request("/actuator/health", Origin=ORIGIN)
        self.assertEqual(status, 200)
        self.assert_allowed(headers)

    def test_auth_and_core_preflights_reach_core_policy(self):
        for path, method in (("/auth/login", "POST"),
                             ("/auth/passkey/register-verify", "POST"),
                             ("/agent/conversations", "POST"),
                             ("/cattle/11111111-1111-4111-8111-111111111111", "PATCH")):
            with self.subTest(path=path, method=method):
                status, headers = request(path, "OPTIONS", **{
                    "Origin": ORIGIN,
                    "Access-Control-Request-Method": method,
                    "Access-Control-Request-Headers": "authorization,content-type,x-farm-id,idempotency-key",
                })
                self.assertIn(status, (200, 204))
                self.assert_allowed(headers)
                allowed = {item.strip().lower() for item in headers.get("Access-Control-Allow-Headers", "").split(",")}
                self.assertTrue({"authorization", "content-type", "x-farm-id", "idempotency-key"} <= allowed)
                self.assertIn(method, headers.get("Access-Control-Allow-Methods", "").split(","))

    def test_disallowed_origin_preflight_is_rejected(self):
        status, headers = request("/agent/conversations", "OPTIONS", **{
            "Origin": "https://cors-test.invalid",
            "Access-Control-Request-Method": "POST",
            "Access-Control-Request-Headers": "authorization,x-farm-id",
        })
        self.assertEqual(status, 403)
        self.assertIsNone(headers.get("Access-Control-Allow-Origin"))

    def test_unauthenticated_response_preserves_cors_without_bypassing_jwt(self):
        status, headers = request("/auth/me", Origin=ORIGIN)
        self.assertEqual(status, 401)
        self.assert_allowed(headers)

    def test_native_request_does_not_need_origin(self):
        status, headers = request("/auth/me")
        self.assertEqual(status, 401)
        self.assertIsNone(headers.get("Access-Control-Allow-Origin"))


if __name__ == "__main__":
    unittest.main(verbosity=2)
