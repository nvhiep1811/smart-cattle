# Gateway CORS smoke

Requires Python 3 standard library, a running Nginx Gateway and Core. This test
does not create accounts or business data, use credentials, or call Gemini.

```powershell
python infrastructure/nginx/tests/cors_smoke.py http://127.0.0.1:18081
```

The target Core must allow `http://localhost:5173` in `CORS_ALLOWED_ORIGINS` and
must not allow `https://cors-test.invalid`. Point the command at a test Gateway
using either `nginx.conf` or `nginx.prod.conf`; do not assume editing the bind-mounted
file reloads an already running Nginx process.

The five tests cover duplicate origins, explicit authorization headers in four
preflight routes (including PATCH), denied origins, a CORS-readable 401, and a
native request without Origin. They verify real HTTP headers, not a browser UI.
Core owns CORS for Core routes; its configured allowlist is not duplicated in
Nginx. Existing direct-AI route behavior is unchanged and is outside this suite.

Use `nginx -t` before reloading the intended Gateway. Gateway-generated errors
(for example infrastructure rate limits or an unavailable upstream) do not pass
through Core's CORS filter; FE must also handle generic network/CORS failures.

## Isolated Gateway / deployment regression

Run with Docker API permission and the cached `nginx:1.30.4-alpine3.24` image:

```powershell
python infrastructure/nginx/tests/compose_contract_test.py
python infrastructure/nginx/tests/gateway_smoke.py
```

The Compose test passes a synthetic, sanitized environment and `--env-file NUL`
(or `/dev/null` on Unix). It does not read `.env` or print rendered credentials.
The blackbox test creates a unique bridge, one lightweight Nginx Core HTTP fixture
and one real Gateway for each dev/prod configuration, using random localhost ports.
It never pulls images, starts Compose services, calls providers or writes business
data. Every Docker command has a 30-second timeout; startup is bounded to 10 seconds,
DNS recovery to 20 seconds, and HTTP requests to 5 seconds. Owned containers are
removed only after checking their unique names and ownership labels; the network
is removed only when owned and empty. Do not run against existing project containers.

Coverage: `nginx -t`, startup with no AI DNS record, Core URI/query preservation,
existing CORS smoke (against the HTTP fixture), all special body limits, internal
readiness/status forwarding, Core IP replacement without Gateway restart/reload,
and a paused Core timing out while Gateway liveness remains UP. This proves Gateway
proxy behavior, not real Spring security, DB/Redis readiness or AI inference.
`--seed-ai-dns` is a regression-debug option: it seeds only a DNS alias on the Core
fixture (not a real AI service), allowing older startup configs to reach later tests.

## Probes and release artifacts

`GET /health` is public Gateway liveness only, with no historical timestamp.
`GET /ready` is loopback-only and proxies Core's
`/api/v1/actuator/health/readiness` (Core's group includes readinessState, DB and Redis).
The public actuator readiness route is blocked at the Gateway to avoid bypassing
the internal probe. Connection timeout is 1 second, send/read timeouts are 2 seconds,
and retries are disabled. Compose checks `/ready` with a 4-second wget deadline.
Absent AI never gates Gateway startup; Core's healthy dependency remains required.

Production builds `apps/web-admin/Dockerfile --target gateway`, inheriting the existing
Web Admin runner and baking the production Nginx config into the same image. Set
`GATEWAY_IMAGE_TAG` to a **new, unique release version** before rendering/building
production Compose. Build and test that artifact in CI, push to your configured
registry, and deploy that exact image (prefer its digest; disable rebuilds for deploy).
Never overwrite/rebuild an already released tag. To roll back, select a previously
verified artifact without rebuilding. Registry tag immutability/digest promotion is
an operational gate, not something a local Compose tag can enforce.

There is no startup `cp`, shared static asset volume or production config bind mount:
assets and config change only when the Gateway container/image is replaced. Config
edits therefore require a new release artifact. The obsolete `web_static_data` volume
is no longer declared or mounted; existing volumes/data are **not deleted** by this
change. Any later removal needs a separate scoped inspection/approval.

Native approval extension: `gateway_smoke.py` also checks that forged Forwarded/proto
headers cannot proxy human login/logout/delegated preview or decisions to plaintext.
Run `python -m unittest infrastructure.nginx.tests.mcp_tls_smoke.McpTlsGateway` from the repo root for
isolated HTTPS→HTTPS CA trust, Host/Origin, client-IP replacement and 8 KiB form bounds.
Fixtures use cached images and fake certificates, not real accounts/providers.

Local verification 2026-10-09: full frontend+Gateway artifact built with pinned
builder dependencies; packaged assets/config and `nginx -t` passed. The isolated
runtime suite passed all 16 tests and removed its owned containers/networks.
The host blackbox probe also passed against the currently running Core/DB/Redis.
Remaining deployment gates: promote an immutable release tag/digest and verify
the newly deployed release's container-internal `/ready` in staging (including
the separate production PostgreSQL roles). Local fixture smoke is not deployment proof.
