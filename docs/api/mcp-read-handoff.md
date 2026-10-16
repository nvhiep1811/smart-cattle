# MCP Read — operator and backend handoff

Status: Core OAuth/MCP Read, separate Write/Approval and final roadmap technical regression/artifact/review-fix gates are verified. MCP is OFF by default. Write/Approval acceptance has its own Phase 4 evidence, not these Read test results. Consolidated final evidence: `docs/api/ai-gateway-mcp-handoff.md`. This is not a production activation or external-client acceptance report.

## Trust boundaries

- Core owns human login, farm consent and connection revocation. It reuses SmartCattle password/account checks, but uses a separate 15-minute browser session with CSRF, Secure/HttpOnly/SameSite=Lax cookie, session ID rotation and current account/version checks.
- Application JWTs and browser cookies are not MCP credentials. MCP accepts only its short-lived signed OAuth access token, bound to a registered public client, consenting user and one allowed farm. Current membership, enabled account/farm, grant expiry/revocation and scope are checked again on requests/tools.
- Public clients are pre-registered, use authorization code + PKCE S256, exact redirects and an explicit `resource`. There is no dynamic registration, refresh/password/client-credentials grant, token passthrough or AI-client approval tool.
- Scope names are `mcp.read` and `mcp.propose`. Read discovery respects current permissions. The separately gated proposal tools require `mcp.propose`; they cannot confirm or execute through MCP. No LLM/provider is called by MCP and it does not consume Agent/Vision inference quota.

## Read surface

`cattle.get`, `cattle.list`, `cattle.growth`, `barn.list`, `barn.get`, `production_batch.list`, `production_batch.get`, `feeding.schedule.list`, `care.schedule.list`, `vaccination.schedule.list`, `work.list`.

Owners additionally see `herd.report`, `feeding.report`, `health.report`. Discovery is request-specific and callers cannot bypass the underlying role checks by naming hidden tools directly. Reads reuse domain services and bounded projections; client-provided farm/user/role fields are not authority. Financial/private notes are excluded from the MCP cattle/growth projections.

Official SDK transport: stateless Streamable HTTP at `/api/v1/mcp`, using native JSON-RPC handling. The tested SDK negotiates **2025-11-25**, including fallback from a request for 2026-07-28. Do not advertise unsupported protocol revisions. Resource/prompt/completion and automatic service/method export are disabled.

## Operator configuration — not automatic

1. Use `infrastructure/mcp/mcp-operator.yaml.example` as a template for an ACL-protected local configuration. Import it explicitly through Spring's additional configuration location. Supply a local PKCS#8 RSA signing key of at least 2048 bits, a stable key ID and exact HTTPS issuer/resource matching the public `/api/v1` path. Never copy secrets into committed examples or chat.
2. Register each actual public client and its exact redirect URI/scopes; populate the operator farm UUID allowlist. An empty allowlist denies farm access even when a user is an owner. Verify each target client's support for pre-registration and this flow; do not assume Claude, ChatGPT or Cursor has passed.
3. If using the repository gateway, enable the **additional** private Core TLS connector (default port 8443), with an operator PKCS#12 keystore and environment password. It leaves the existing REST connector/healthchecks unchanged. Do not publish this private port directly to the internet.
4. Mount the optional `infrastructure/nginx/mcp-tls-server.conf.example` at `/etc/nginx/mcp-enabled/server.conf`, with a real DNS server name and valid public leaf/chain/key. Mount the separate Core upstream CA at `/run/mcp-certs/upstream-ca.pem`; the upstream certificate must match the public DNS name used by `proxy_ssl_name`. Keep CA/hostname verification ON. Publish the TLS listener only after operator review; no production containers or certificates were changed by these tests.
5. Plain HTTP MCP/OAuth/approval/discovery ingress returns 426, even with forged forwarding headers. Core also requires canonical configured host/TLS/port. Do not enable arbitrary forwarded-header trust to make HTTP work.
6. Configure and verify the canonical resource metadata URL and root RFC discovery paths. The sample gateway maps `/.well-known/oauth-authorization-server/api/v1` and `/.well-known/oauth-protected-resource/api/v1/mcp` to native Core metadata. Access logs omit query/Referer; protocol ingress error logs suppress full-request diagnostics because those can contain OAuth credentials.
7. Keep MCP OFF until configuration, public HTTPS, client interoperability and the final roadmap regression/review are complete. Actual production certificate/secret delivery and client setup are separate operator gates.

## Operations

- OAuth codes expire after one minute; access tokens after five minutes, never after the grant. Grant default TTL is one day. No refresh grant means a client must repeat authorization; verify that UX with the actual client before activation.
- `GET /api/v1/mcp/connections` shows up to 100 recent own-account connections. CSRF-protected POST revokes only the current user's binding and is idempotent. GET never revokes or approves anything. Revocation blocks the next MCP request.
- Authenticated MCP requests have atomic Redis sliding windows per user/farm/client (defaults 60/240/600 per minute). Exceeding a window returns 429 + Retry-After; Redis failure fails closed with a sanitized 503. These operational limits are not subscription/inference quota. The three keys share a Redis hash tag; review hot-shard capacity if moving to a large cluster.
- Native protocol credentials expired for over 24 hours are removed in batches of up to 200, every 30 minutes after an initial five-minute delay. Pending rows use a stable server timestamp; row locks are skipped. Durable grants and business audit/history are not deleted by this job.
- Runtime/model logs must not expose Authorization headers, codes, sessions, raw input, tool results or private provider responses. Use bounded, safe audit/metrics; do not enable verbose framework protocol tracing in production without a privacy review.
- Native SDK package logging is OFF because its diagnostics can echo client metadata/validation input. `McpAuditRecorder` emits closed operation/tool names and trusted actor/client/farm IDs only; counters never use tenant/user IDs as tags. Removing a registered client's scope invalidates an old token on its next request; reauthorization must use the client's remaining permitted scopes.

## Verification and rollback

Reproduction commands and consolidated results are in `docs/api/ai-gateway-mcp-handoff.md`; development ledgers remain local. Verified test coverage includes native Core OAuth/PKCE/CSRF/replay/concurrency/current rights, tenant-separated reads, cookie delivery over real loopback HTTPS and the official SDK. Separate real-Nginx fixtures test TLS routing/CA/hostname/body limits; their fake Core is not Spring authorization proof.

Set `app.mcp.enabled=false`, remove the optional gateway TLS virtual host, and revoke affected grants/clients. Keep additive V104–V107 migrations and historical data; do not destructively roll back schemas. Shared proposals/Secure Approval and final related regression passed their separate technical gates, summarized in `docs/api/ai-gateway-mcp-handoff.md`. Operation/incident/rollback guidance is in `docs/operations/ai-gateway-mcp-runbook.md`.
