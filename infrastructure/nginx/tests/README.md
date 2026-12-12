# Gateway regression checks

## Production HTTPS-only verification — 2026-10-30

Production now serves ordinary REST on native HTTPS/443. HTTP/80 permits only exact
Gateway liveness and loopback-private readiness; other paths return426 before Core
forwarding, including requests with forged forwarding headers. Dev/LAN remains HTTP.
The release requires operator-supplied `fullchain.pem` and `privkey.pem` through the
read-only `GATEWAY_TLS_CERT_DIR` mount; no test key is packaged. Missing TLS material
fails startup instead of exposing an HTTP API fallback. See
[operator setup and rollback](../../../docs/operations/production-transport-readiness.md).

Fresh results for this change:

- TDD RED: existing244 assertions passed;3new assertions failed because production
  HTTP login/me still reached Core and increased its dummy request count.
- `python -B infrastructure/nginx/tests/gateway_smoke.py --offline-security`:
  **269 assertions passed,0failed**; both real `nginx -t` checks passed. Dev sent24
  dummy Core requests and production25; neither sent any to the AI sentinel.
- `python -B infrastructure/nginx/tests/compose_contract_test.py`: **7tests passed**.
- `python -B infrastructure/nginx/tests/gateway_smoke.py`: **23tests passed** using
  HTTP for dev and verified dummy-certificate HTTPS for production. This includes
  DNS churn, internal readiness, CORS and upload limits, not Spring authentication.
- `python -B -m unittest infrastructure.nginx.tests.mcp_tls_smoke.McpTlsGateway -v`:
  **14tests passed**, including native upstream CA/hostname and approval boundaries.
- `python -B -m unittest infrastructure.nginx.tests.test_tls_fixture -v`:
  **1test passed** using a simulated clean checkout and real dummy certificate.
  Independent review found that ignored `tmp/` might not exist on a fresh checkout;
  this regression first failed, then passed after fixture entrypoints were made to
  create their parent directory. Cleanup still removes only owned random children.

The offline fixture runs both TLS vhosts together on one port with separate names.
With a default production REST vhost, an unknown Host is refused early with426
instead of reaching the native upstream and failing502. Tests assert that refusal
and separately force a wrong native upstream SNI with the correct public Host,
requiring502; wrong-CA checks remain separate. TLS verification was not disabled
to obtain a green result. The isolated native-MCP bridge fixture uses the dev base
config so that its existing protocol checks remain independent of REST certificates.

The offline shell fixture is LF-pinned in `.gitattributes` for Windows checkouts.
Owned fixture containers, networks and dummy certificate directories were removed.
These are component regressions; no current app containers, real certificates,
Cloudflare settings, external providers or production accounts were used. The complete
frontend/Gateway image was initially not rebuilt in this scoped change.
Follow-up packaging verification built the complete production `gateway` target
from339tracked source inputs (all matched the working tree), with no env files or
real keys in the minimal context. TypeScript/Vite and the final image export passed;
the packaged NGINX config hash matched source and ports80/443 were declared.
The exact image's default entrypoint served verified dummy-certificate HTTPS/static
assets, refused plaintext API requests, returned HSTS and failed closed without
certificates. The269assertion offline suite also passed against that built image.
Normal build networking was required for uncached pinned Corepack/pnpm packages;
lockfile/manifests were not changed. Build diagnostics included an optional workerd
local-development binary warning on Alpine and a Vite bundle-size warning; neither
blocked the static build or was hidden by changing dependencies or thresholds.
This unsigned local verification image is not an approved production release;
real certificate/Cloudflare/staging acceptance and release promotion remain gates.

## Offline security regression (preferred for local audit)

```powershell
python -B infrastructure/nginx/tests/gateway_smoke.py --offline-security
```

This dispatches only `tools/ci/gateway_security_smoke.py`; it does not execute the
legacy bridge harness or modify the shared CI runner. Prerequisites: Python 3 stdlib,
local OpenSSL (Git for Windows is detected), Docker API access and **already cached**
`nginx:1.30.9-alpine3.24`. Missing prerequisites fail explicitly; nothing is downloaded.

The host only launches Docker and uses fixed OpenSSL arguments to generate one-day
dummy certificates under a uniquely owned workspace `tmp/sc-gateway-offline-*` directory.
Those are public test material, not application credentials, and are removed afterward.
All target-controlled configs, HTTP clients, fixture servers and behavioral tests run
in **one non-root container**: `--network none`, no published ports, read-only root
and source mounts, no Docker socket, dropped capabilities and no-new-privileges.
Only a 192 MiB noexec/nosuid/nodev scratch tmpfs is writable. Limits: 1 CPU, 192 MiB
RAM/swap total, 48 PIDs, 256 open files, 16 MiB per file, no core dumps; 150-second
fixture deadline, 170-second host deadline, 5-second HTTP deadline and 256 KiB maximum
returned fixture output. The host passes an OS-prerequisite-only environment; the
container uses `env -i`. No `.env`, shared containers/DB, external services or agents.
Cleanup is restricted to the random exact container name plus matching ownership label.

Dev/prod configs are adapted **only** for loopback addresses, non-privileged ports and
scratch/certificate paths. Locations, body policies, CORS ownership, TLS verification
and native forwarding policy are exercised by real Nginx. Separate loopback Core/AI
vhosts identify selected upstreams and count requests. Core PUT fixtures consume and
persist bodies, allowing byte-count assertions for real 10 MiB chunked attachments.

### Findings and deliberately limited conclusions

- **Confirmed routing/exposure defect:** public `/api/v1/ai/*` and `/api/v1/vision/*`
  reached internal AI with wildcard CORS. Keep `/api/v1/ai/diagnose` routed to Core;
  deny private aliases, including GET health/readiness, without wildcard preflights.
  AI's `VisionBoundary` protects POST before multipart parsing, so this is **not**
  evidence of unauthenticated diagnosis. GET readiness exposes configured/model
  status; it does not authenticate callers. The maintained Core workflow in this
  checkout is `/diagnoses/preview` (`DiagnosisController`), protected separately by
  a 12 MiB transport limit. The parent-designated `/ai/diagnose` compatibility route
  is preserved at the gateway; its real Core handler/runtime is not certified here.
- **Confirmed ingress cap defect / defense in depth:** the inherited 50 MiB budget
  applied to ordinary API/unknown/public paths. Default is now 1 MiB; small auth,
  email verification, invitation acceptance, farm creation and attachment metadata
  retain 16 KiB; passkey verification retains 1 MiB; webhook gets 64 KiB. Core already
  has bounded auth/webhook filters, so this is not a Core parsing/authentication bypass.
  Diagnosis multipart retains 12 MiB, raw user/admin attachments retain 10 MiB.
- **BYOK reachability defect / edge hardening:** HTTP lacked 426 and opt-in TLS returned
  404 for settings/provider-key routes. Core already rejects insecure PUT/DELETE
  (`FarmAiRequestBoundaryFilter`), including forged Forwarded headers. Gateway now
  returns 426 and routes native HTTPS to verified native HTTPS Core with an 8 KiB cap.
- **TLS hardening found by regression:** after a successful native TLS request, a
  different Host reused the existing upstream connection and returned 200 instead
  of failing hostname verification. `Connection close` forces a fresh connection per
  request when `proxy_ssl_name $host` varies. Cold and warm wrong-host tests both
  require 502; an unrelated CA also requires 502. Merely disabling TLS session reuse
  did not fix upstream **connection** reuse and was not retained. CA/SNI verification,
  Host/Origin preservation, client-IP replacement and approval/OAuth/MCP caps remain.

### RED / GREEN evidence, 2026-10-25

The command above was run against unchanged gateway configs after adding the
behavioral tests: **140 passed / 94 failed** (exit 1), Core=31 and AI=6 requests for
each config. After the gateway fixes: **234 passed / 0 failed** (exit 0), Core=23
and **AI=0** for each config. Both variants pass real `nginx -t`. Coverage also
includes denied/allowed CORS/preflights, encoded route matching, declared/chunked
body limits, duplicate Content-Length / CL+TE rejection, liveness/readiness and
public actuator denial, native approval/OAuth/MCP paths and BYOK 8 KiB boundaries.

These are local proxy fixtures, **not** Spring security, live AI/model, browser,
Docker DNS churn, production PKI, packaged release or deployment acceptance.
The legacy bridge/Compose/live-Core suites below were not run for this offline audit.
No Core/AI/dependency/root runner changes, staging, commits or pushes were made.

### Resumed verification, 2026-10-25

The persisted RED/GREEN counts above are historical notes. Their original scratch
receipts were not recovered during this continuation; they are not independently
re-certified here. No existing fixes were reverted or rewritten to recreate them.

Fresh runs of the offline command above returned exit 0: first **234 passed / 0
failed**, then **244 passed / 0 failed** after adding Core 401/CORS passthrough and
exact raw-upload **10 MiB + 1 byte** rejection checks. The final run passed both
real `nginx -t` checks; each configuration recorded **Core=24, AI=0**. Existing
10 MiB chunked user/admin attachment PUTs were consumed and persisted with exactly
10,485,760 bytes per file. BYOK HTTP 426, native HTTPS forwarding, 8 KiB boundaries,
cold/warm wrong-host rejection, unrelated-CA rejection, framing and existing
MCP/approval routes also passed. Both runs reported removal of their exact owned
fixture containers; disposable dummy certificate directories were removed.

Current Vision source was inspected read-only: `VisionBoundary.__call__` protects
POST with exactly one valid service token before reading the body, while GET
readiness does not authenticate callers. This is source evidence, not a live
Vision/model execution result; the offline AI vhost is only an upstream sentinel.
The Core 401 fixture likewise verifies proxy/CORS passthrough, not Spring auth.
Superpowers TDD/verification and the project OWASP guidance were used; no new
production defect or additional configuration change was needed in this turn.

## Standalone CORS smoke (requires a separately authorized running test stack)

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
Nginx. Public diagnosis now reaches Core; private AI aliases are denied.

Use `nginx -t` before reloading the intended Gateway. Gateway-generated errors
(for example infrastructure rate limits or an unavailable upstream) do not pass
through Core's CORS filter; FE must also handle generic network/CORS failures.

## Legacy Gateway / deployment regression (not the offline audit sandbox)

Run with Docker API permission and the cached `nginx:1.30.9-alpine3.24` image:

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
