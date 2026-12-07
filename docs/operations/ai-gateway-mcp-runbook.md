# AI Gateway / MCP — operator runbook

Status: backend technical implementation and final related verification passed, summarized in `docs/api/ai-gateway-mcp-handoff.md`. This runbook does not authorize production activation; a passing component fixture is not evidence of a deployed public system.

## Separate controls

| Surface | Control | Consequence of disabling |
| --- | --- | --- |
| Explicit multi-provider routing | `app.ai.gateway.enabled` / `AI_GATEWAY_ENABLED` | A default platform Gemini route uses the same Gateway/Spring AI engine; missing platform key returns unavailable before dispatch. BYOK/Hybrid still require explicit routing. |
| Ordered provider fallback | `app.ai.gateway.failover-enabled` / `AI_GATEWAY_FAILOVER_ENABLED` | Only the primary route is attempted. |
| OAuth + MCP transport | `app.mcp.enabled` | No native OAuth/MCP beans are registered. Ordinary application APIs remain separate. |
| MCP refresh | `app.mcp.oauth.clients[].refresh-enabled` (default false) | The client cannot obtain or rotate refresh tokens; access-only OAuth remains available. |
| MCP refresh discovery | `app.mcp.oauth.advertise-offline-access-in-resource-metadata` (default false) | The protected-resource metadata omits the optional `offline_access` hint. The authorization-server and token policies are unchanged. |
| MCP proposal creation | `app.mcp.proposals.write-enabled` | Mutation tools must not be available; no domain write is performed through MCP. |
| Human approval | `app.mcp.proposals.approval-enabled` | Human proposal decisions are unavailable. Enabling this does not grant a client an approval tool. |
| Additional private Core TLS connector | `app.mcp.tls.enabled` | Existing REST connector is unchanged; MCP still requires trusted HTTPS. |
| Farm admission | `app.mcp.access.allowed-farms` | Empty list denies farm access, regardless of subscription metadata or ownership. |

Both Write/Approval flags must be enabled for the proposal flow; their Phase 4 technical implementation and scoped review have passed. Final roadmap and operator gates remain separate. They are not authorized merely by enabling inference or Read. Environment equivalents are `APP_MCP_PROPOSALS_WRITE_ENABLED` / `APP_MCP_PROPOSALS_APPROVAL_ENABLED`; the configured HTTPS `approval-base-url` is an opaque-locator prefix and must match the human ingress.

Flags are startup configuration, not a hot-reload API. Changing a file alone does not prove the running process has adopted it. Apply through the operator's reviewed restart/release process.

## Before activation

For the VPS staging-only read profile, use the [MCP staging acceptance checklist](mcp-staging-acceptance.md). This path cannot turn on MCP in production.

1. Record the backend commit/artifact digest, configuration revision, migration version and private operator configuration path. Do not put secret values in evidence.
2. Use protected platform keys only for routed providers. Configure all three capabilities (`INTENT`, `ACTION_DRAFT`, `ADVICE`) with actual available model IDs. Never treat an example model name as a provider availability guarantee.
3. Use exact HTTPS OAuth issuer/resource, locally protected RSA signing key and pre-registered public clients. Register exact redirects and only approved scopes. No wildcard redirects, dynamic registration, app JWT reuse or client-credentials grant pretending to be a user.
4. Populate only reviewed farm UUIDs. User consent, active account/farm/membership, token version and current client scope are required in addition to the allowlist.
5. Configure real public and private TLS certificates. The optional Nginx server verifies the Core upstream certificate and hostname; keep verification enabled. Restrict the private connector to the gateway network.
6. Verify RFC discovery URLs and the advertised resource-metadata challenge through the actual public ingress. Then test an actual registered client with its PKCE callback and consent UI.
7. Run final regression/package and review gates. Obtain separate approval for production configuration, FE/mobile acceptance and any live provider/billing checks. No test fixture creates that approval.

Templates: `infrastructure/mcp/mcp-operator.yaml.example`, `infrastructure/nginx/mcp-tls-server.conf.example`. Import the protected operator file explicitly; do not copy real credentials into either template or `.env.example`.

## Provider degradation

- Inspect low-cardinality attempt/outcome/latency metrics, not prompts or provider response bodies. A 429/5xx/network timeout, busy circuit or invalid structured output may use the next configured route within the same overall deadline.
- Monitor upstream 429 ratio via `smartcattle.ai.provider.attempts{outcome="RATE_LIMIT"}` divided by total `smartcattle.ai.provider.attempts` per `provider`/`model`/`capability`, alongside `smartcattle.ai.provider.latency` p95/p99 and `smartcattle.ai.provider.terminal.failures{error_code=...}`.
- Distinguish local caller admission budgets from upstream provider quota: caller `AGENT` quota or MCP rate-limit throttling returns HTTP `429`; upstream provider exhaustion/open-circuit returns sanitized HTTP `503` (`AI_PROVIDER_RATE_LIMITED`, `AI_PROVIDER_CIRCUIT_OPEN`, or `SERVICE_UNAVAILABLE`) with optional bounded `Retry-After` (`1..300` seconds) only when a trustworthy provider/cooldown hint exists.
- Authentication/configuration/input/authorization/business failures must not silently fall through to another provider. Correct the selected configuration or permission; do not disable validation.
- Timeout can mean the provider received and billed the request. A still-running physical call retains its concurrency slot. Do not classify timeout as guaranteed no dispatch or compensate business quota manually.
- Routes are limited to four distinct providers per capability. Each call has an output-token ceiling; deadline/concurrency/attempt limits are operational bounds, not an exact USD spending guarantee.
- If all routes are unavailable, a sanitized failure is expected. Disable fallback or Gateway through reviewed configuration if necessary; do not redirect traffic to arbitrary user-supplied endpoints.
- Usage without provider token counts remains unknown. Estimates, if configured, must identify the exact model and a reviewed price revision; they are not invoices and must not be substituted for unknown usage.

## OAuth/MCP incidents

| Symptom | Safe check / action |
| --- | --- |
| HTTP 426 / Core boundary rejection | Check real TLS, canonical host/port/path and ingress mounts. Do not trust forged forwarding headers or allow plaintext. |
| 401 after a previously valid token | Check expiry, original grant revocation, account/token version and exact issuer/audience. Reauthorize only after resolving the underlying cause. |
| 403 | Check current farm/member/client scope and operator allowlist; do not grant a global service identity. |
| 429 | Respect `Retry-After`; inspect configured user/farm/client windows. Do not increase commercial inference quota to address a protocol throttle. |
| 503 with Redis unavailable | Restore Redis and verify atomic admission. Do not fail open. |
| Approval link accessed by another account | Denial is expected. The opaque ID is a locator, not a bearer credential. |
| Decision response lost | Retry the same proposal/decision only after authenticated lookup. Never create a replacement domain action merely because an acknowledgement was lost. |

Core's connections page allows a signed-in user to revoke their own grant with CSRF-protected POST. GET does not revoke or approve. Revocation must deny the next MCP request; reauthorization must not resurrect an old proposal's original revoked grant.

Refresh requires fresh `offline_access` consent for an opted-in client. It
keeps the original farm, client, resource, business scopes and grant deadline
(24 hours by default). Access tokens are issued for at most five minutes.
`app.mcp.oauth.refresh-idle-timeout` defaults to `PT1H` and accepts `PT15M`
through `P30D`. The idle window starts when the refresh credential is issued or
rotated, not when a tool is called, and can never extend the original grant.
The new setting applies to future issuance and rotations; stored deadlines
do not change, and expired credentials require fresh consent. Reuse of a consumed
credential revokes that grant, even if a connector retried after a lost
response. Reconnect instead of replaying it. For an incident, turn off the
client's opt-in and explicitly revoke affected grants before re-enabling it
if those families must stay unusable.

The optional protected-resource discovery hint is shared across the MCP
endpoint. Enable it only on a client set whose members all opt in to refresh;
Core rejects an incompatible configuration at startup. It does not change
the resource challenge, granted business scopes, consent or tool authorization.

For unexpected reconnects, `mcp.oauth.refresh.requests` counts decisions that
reach Core's refresh rotation service. It is not an HTTP request total: malformed
forms, early client rejections and unexpected infrastructure failures are not
counted here. The only labels are `outcome` and `reason`. Use `idle_expired` to
check the configured idle window, `grant_expired` for the absolute deadline, and
`grant_revoked` or `access_denied` to check the grant and current permissions.
A replay emits one warning after the affected grant is revoked; ask the user to
reconnect and check whether the connector retried after a lost response. Other
decisions can be inspected temporarily at DEBUG for
`com.smartcattle.core_service.integration.mcp.McpOAuthRefreshTokens`. Neither
signal contains credentials or identifiers. Keep Nginx MCP access logs off and
do not expose a new public metrics or logging endpoint.

On the VPS, after this release is running, use your existing Docker operator
access to summarize only the normalized messages (not the complete Core log):

```bash
docker logs --since 15m smartcattle-core 2>&1 |
  grep -oE 'MCP OAuth refresh outcome=(rotated|rejected) reason=[a-z_]+' |
  sort | uniq -c
```

At normal log levels this shows replay warnings only. For a short diagnostic
window, set only `logging.level.com.smartcattle.core_service.integration.mcp.McpOAuthRefreshTokens`
to `DEBUG` in the protected operator configuration. Apply and remove the override
through the reviewed release process. An empty result means no matching message
was visible in the retained log window; it does not prove that no connector
attempted renewal. Keep the SDK, HTTP and gateway access log settings unchanged.

For an operator incident, remove the affected client's registration/farm admission, revoke affected grants or disable MCP in the reviewed release process. Preserve audit/history. Do not paste bearer tokens, codes, cookies, signing keys or tool results into logs or tickets.

## Signing-key rotation

The current configuration accepts one signing key/key ID. It does not provide an overlapping multi-key rotation window. Provision a replacement protected key and schedule Core recreation; outstanding access tokens signed by the previous key will fail validation. A still-eligible refresh credential is independent of the signing key and can obtain a new access token. For a compromise, explicitly revoke affected grants if renewal must also stop. Record only key IDs and timing; never use the application's JWT key for MCP.

Follow the [signing-key rotation checklist](mcp-signing-key-rotation.md) for
protected file replacement, Core recreation, verification and rollback.

Native authorization rows expired for more than 24 hours are removed in bounded batches; durable grants and business audit are retained. This retention is not a key-compromise remediation procedure.
Refresh credentials are persisted only as digests. Consumed digests remain
detectable through the original grant deadline, independent of native
authorization-row retention, and are then removed in bounded batches.
See [OAuth storage and cleanup](mcp-oauth-storage.md) for the native text
fields, backup boundaries and a counts-only diagnostic.

## Multiple Core replicas

The dedicated human session currently uses the servlet container's session store, not a proven distributed session deployment. A restart may require login again. Before scaling Core replicas, review human-route affinity/session continuity, shared signing/client/allowlist configuration, PostgreSQL grants and shared Redis admission. Do not assume stateless MCP transport makes login/consent/approval sessions stateless, and do not silently enable global Spring Session for ordinary application APIs.

## Logging and metrics perimeter

Native SDK logging stays OFF because diagnostics can echo supplied client metadata or input. Keep query/Referer out of ingress logs. Safe audit uses closed operation/tool labels and trusted metadata, never raw arguments/results/credentials.

MCP protocol counters are `mcp.protocol.requests` with closed operation/tool/outcome labels; admission metrics remain separate from inference quota. Proposal lifecycle audit is durable in the existing `agent_action_proposal_events`, joined to immutable MCP provenance in `agent_action_proposals`. Do not add a second lifecycle ledger or count a human POST as a successful write before its transaction commits.

For operator-only lifecycle observation, use the following read-only aggregates with the application's actual schema/search path. The first query measures current backlog/state (not cumulative traffic); the second counts committed lifecycle events in the last 24 hours. IDs, payloads, results and credentials are not exported. Expired state is derived without changing a row; polling does not expire/execute proposals.

```sql
BEGIN TRANSACTION READ ONLY;
SELECT CASE WHEN confirmation_status='PENDING' AND expires_at<=CURRENT_TIMESTAMP
            THEN 'EXPIRED' ELSE confirmation_status END AS confirmation_state,
       CASE WHEN execution_status='NOT_EXECUTED' AND expires_at<=CURRENT_TIMESTAMP
            THEN 'EXPIRED' ELSE execution_status END AS execution_state,
       count(*) AS proposals
FROM agent_action_proposals WHERE origin='MCP'
GROUP BY 1,2 ORDER BY 1,2;

SELECT e.event_type, count(*) AS committed_events
FROM agent_action_proposal_events e
JOIN agent_action_proposals p ON p.id=e.proposal_id
WHERE p.origin='MCP' AND e.created_at>=CURRENT_TIMESTAMP-INTERVAL '24 hours'
GROUP BY e.event_type ORDER BY e.event_type;
COMMIT;
```

CREATE/CONFIRM/REJECT/EXPIRE and EXEC_OK/EXEC_FAIL/EXEC_EXPIRE are existing closed audit types. This SQL is not a new API, automatic metrics exporter or broader permission for an MCP client. An internal collector requires separately configured operator access; avoid overlapping time-window counts being mistaken for monotonic counters.

MeterRegistry presence does not mean a public metrics endpoint is available. The existing application exposes health by default; do not add anonymous Actuator exposure. Configure an internal authenticated collection/export path separately, verify its authorization and keep high-cardinality tenant/user IDs out of metric tags.

For percentiles across replicas, use histogram-capable collection and aggregation rather than averaging individual p95 values. Reference: [Micrometer histograms and percentiles](https://docs.micrometer.io/micrometer/reference/concepts/histogram-quantiles.html), [Spring Boot metrics](https://docs.spring.io/spring-boot/reference/actuator/metrics.html).

### Gateway meters and optional reviewed prices

| Meter suffix (`smartcattle.ai.provider.`) | Meaning |
| --- | --- |
| `attempts`, `latency` | Logical route evaluation/outcome and bounded latency histogram. Admission rejection is not a billable request. |
| `invocations` | Adapter entry. Neither successful HTTP dispatch nor billing is guaranteed. |
| `fallbacks` | A fallback route was reached for evaluation; it may still be rejected by admission. |
| `circuit.state` | CLOSED=0, OPEN=1, HALF_OPEN=2, DISABLED=3, FORCED_OPEN=4, METRICS_ONLY=5. |
| `terminal.failures` | Terminal gateway failure counter after failover, tagged by `capability`, `error_code`, `evidence`, and closed `credential_source` when contextual. |
| `usage`, `tokens.input`, `tokens.output` | Closed direction/status counters; token sums only for reported nonnegative counts. Missing counts stay UNKNOWN. |
| `cost.estimates`, `cost.usd` | KNOWN/UNKNOWN estimate counts with reason/revision, plus known reported-token USD totals only. |

The optional catalog lives under `app.ai.gateway.pricing.prices` in protected Spring configuration, not a client API. Default is empty. Each entry requires exact `provider`, `model`, a reviewed `revision`, HTTPS `source-uri`, UTC `verified-at`, `effective-from`, `effective-until`, and nonnegative decimal `input-usd-per-million` / `output-usd-per-million`. At most 12 unique provider/model entries; the effective end is exclusive. Review rates against the provider's official page and own billing plan before configuring them; no example invented rates are shipped.

Only complete valid usage plus a matching currently effective entry yields an estimate. Otherwise reasons are USAGE_UNKNOWN, PRICE_UNAVAILABLE or PRICE_NOT_CURRENT. The estimate is `(input tokens × input rate + output tokens × output rate) / 1,000,000`. Caching discounts, extra reasoning usage, taxes, credits and other provider-specific billing may differ. Never turn unknown cost into zero or treat this counter as a strict budget, invoice or commercial quota ledger. Telemetry errors do not change inference, dispatch or business results.

## Rollback without data loss

1. Disable MCP Write/Approval first if the incident concerns mutation; Read may remain enabled only if independently trusted.
2. Disable MCP/OAuth altogether when identity or transport is suspect. Disabling explicit Gateway routing selects the default platform Gemini route, not the retired HTTP transport. BYOK/Hybrid remain unavailable rather than silently falling back. To roll back the engine itself, restore the previous verified release artifact/configuration; the flag cannot restore removed classes.
3. Remove the optional public MCP TLS virtual host if exposure must stop. Do not accidentally remove ordinary gateway/API routes.
4. Keep additive V104–V107 schemas, historical Agent conversations, grants, proposals and audit. Do not run Flyway clean, drop tables or rewrite applied migrations.
5. Verify the ordinary Agent/REST path and the intended disabled surfaces. Record denied requests, data preservation and artifact/config revisions before closing the incident.

For V110 growth/movement SELF proposals, follow the [additional reader/drain constraints](../api/cattle-action-proposals-handoff.md#triển-khai-và-rollback).
Keep V108–V110 as well. Once new command rows exist (even terminal), a pre-V110 binary cannot parse them;
do not downgrade blindly or delete proposal/audit data. Preserve a compatible reader and roll forward or prepare a reviewed compatibility release.

## Verified backend / remaining activation gates

- Latest extension A–D gate (18/10): full Core/package passed3234 executed cases,26 explicit opt-in skips,0failures/errors; the exact new Core JAR passed Java21 OFF/stateless/session-Apps/BYOK fixtures. Core→FastAPI/classifier2/2 also passed separately. Use the [current hashes and evidence boundaries](../api/mcp-session-apps-handoff.md#gate-cuối-nhóm-d--18102026); the older checkpoints below are historical, not the latest artifact. Test checkouts must contain no root/Core dotenv and must include Core scripts/wrapper, not just src/POM. This verification did not restart or certify the developer's Core container.
- Phase 4 human approval/roles/expiry/revocation/concurrency and final broader Agent/quota/Gateway/MCP regression passed. Final related suite: 708 executed, 6 live skips, zero failures/errors.
- Post-review usage fix passed wire fixtures; Core/validator package and the new Java21 runtime artifact passed. Separate actual Vision regression evidence and exact limits are in `docs/api/ai-gateway-mcp-handoff.md` and Phase 5 ledger.
- Actual operator TLS/client/provider setup and FE/mobile testing where applicable. These are deployment/integration gates, not claimed from local fixture results.
# Delegated extension

The optional Worker→Owner flow has a separate [runbook](delegated-approval-runbook.md).
MCP can remain OFF; native Core TLS and matching REST/probe topology must be configured
explicitly. Historical verification in this document does not certify that extension.

## Optional session / Apps transport

See [session, Apps and URL navigation](../api/mcp-session-apps-handoff.md) for flags,
protocol lifecycle/capacity, owning-node affinity, native-map reclamation, drain/reconnect
and rollback. This is not a distributed-session release or inline client authorization.
For transport incidents disable the session/UI flags only with client reinitialization;
for authority incidents disable the affected MCP/Write/Approval surface, not merely its view.
