# MCP Read — operator and backend handoff

Status: the original Core OAuth/MCP Read and separate Write/Approval technical gates are recorded in `docs/api/ai-gateway-mcp-handoff.md`. The 17/10 additive read surface below has separate regression evidence; that earlier artifact does not certify it. MCP is OFF by default. This is not production activation, external-client acceptance or completion of the remaining extension roadmap.

## Trust boundaries

- Core owns human login, farm consent and connection revocation. It reuses SmartCattle password/account checks, but uses a separate 15-minute browser session with CSRF, Secure/HttpOnly/SameSite=Lax cookie, session ID rotation and current account/version checks.
- Application JWTs and browser cookies are not MCP credentials. MCP accepts only its short-lived signed OAuth access token, bound to a registered public client, consenting user and one allowed farm. Current membership, enabled account/farm, grant expiry/revocation and scope are checked again on requests/tools.
- Public clients are pre-registered, use authorization code + PKCE S256, exact redirects and an explicit `resource`. There is no dynamic registration, refresh/password/client-credentials grant, token passthrough or AI-client approval tool.
- Protected-resource discovery advertises `mcp.read` and adds `mcp.propose` only when both proposal flags are enabled. This advertises capabilities; it does not replace the per-client, per-farm or per-tool authorization checks. Proposal tools cannot confirm or execute through MCP. No LLM/provider is called by MCP and it does not consume Agent/Vision inference quota.

## Read surface

The closed catalog has **34 reads**: 26 member-visible subject to domain/assignment checks, seven Owner-only reads under `mcp.read`, and one Owner-only assignee lookup requiring the additional `mcp.assignees.read` scope. Naming a hidden tool never bypasses its permission check.

| Group | Exact tool names | Input / projection |
| --- | --- | --- |
| Cattle | `cattle_get`, `cattle_list`, `cattle_growth`, `cattle_history` | Detail, growth and history require exactly one of `resourceId` or `cattleCode`. List requires `search` (1–80 characters). Growth/history return at most ten rows. History includes intake/movement/growth events, not purchase price, supplier, creator, movement reason or private notes, even for Owner. |
| Catalog | `barn_list`, `barn_get`, `production_batch_list`, `production_batch_get` | Lists accept `{}`; details require `resourceId`; no generic CRUD dispatch. |
| Schedules | `feeding_schedule_list`, `feeding_schedule_get`, `care_schedule_list`, `care_schedule_get`, `vaccination_schedule_list`, `vaccination_schedule_get` | Lists accept `{}`; details require a schedule `resourceId`. Feeding/care lists also accept paired date bounds `[from,to)` up to seven days. Read `sourceKind` before reusing an ID: `FEEDING_SCHEDULE` and `CARE_SCHEDULE` are native schedules, `WORK_TASK` carries a work-task ID instead, and `LOT_CALENDAR_ITEM` has no usable ID. Native schedules include `durationMinutes` if available; vaccination also includes `scheduledTime` when available. Owner/current-assignee visibility remains. A schedule is not proof of physical completion. |
| Recorded actuals | `care_record_list`, `care_record_get`, `feeding_log_list`, `feeding_log_get`, `vaccination_record_list`, `vaccination_record_get` | Detail requires `resourceId`. Vaccination record list optionally selects one animal by `resourceId` or `cattleCode`; other lists accept `{}`. Exclude private notes, finance fields and vaccination evidence/reviewer metadata. Existing evidence ACLs remain separate. |
| Work | `work_list`, `work_get`, `work_availability` | List/detail retain assignment ACL. **Owner-only availability** requires `from`/`to` local timestamps, positive window ≤24h, first ten members. No names, staff selector, editing source or later-slot search. `UNVERIFIED` means timing is incomplete; null `nextFreeStart` is not a free slot. This is a snapshot, not a reservation. |
| Owner reports | `herd_report`, `feeding_report`, `health_report`, `growth_report` | Herd accepts `{}`. Others require `[from,to)` date bounds, 1–366 days, first ten details. Growth additionally permits optional same-farm cattle `resourceId`; omitted means farm-wide. ADG may be null, not zero. Existing scoped report aggregates are unchanged. |
| Operational FCR | `fcr_summary` | Same-farm member; batch `resourceId` plus historical `[from,to)` local timestamps ≤366 days. Returns only `fcr`, `totalFeedKg`, `totalGainKg`, `reasons`. Missing evidence remains null with reason codes; no boundary dump, cost or implicit feed-completeness confirmation. |
| Fattening | `fattening_summary` | Owner-only; batch `resourceId` plus historical local timestamp window up to 366 days. Includes scoped financial aggregates; not the member-visible FCR tool. |
| Stock | `stock_list`, `stock_get`, `stock_ledger` | List accepts optional `search`, not a separate kind parameter. For detail and Owner-only ledger, reuse `id` from a `sourceKind=TRACKED_STOCK` row. The Owner-only `INVENTORY_BALANCE` fallback carries a catalog `itemId`, not evidence of a tracked record or an available ledger. |
| Proposal lookups | `feed_type_list`, `work_assignee_list` | Both accept optional `search` (1–80 characters, case-insensitive literal substring), filter before the first ten rows, and report the total match count. Feed returns active `id`, `name`, `unit`; use `id` as `feedTypeId`. Assignees return `membershipId` and `displayName` for active memberships with an enabled user; use `membershipId` as `assignedMembershipId`. No login-name fallback, contact details or feed prices. A missing display name or ambiguous/truncated results require clarification. These reads neither assign work nor confirm availability. |

To enable the assignee lookup, explicitly register `mcp.assignees.read` alongside `mcp.read` for the intended client. The client must request both scopes and an Owner must approve a new grant for a farm they own. The optional scope is intentionally not advertised in the shared protected-resource defaults ([RFC 9728 §2](https://www.rfc-editor.org/rfc/rfc9728.html#section-2)). An existing grant stays unchanged, even if the client registration is edited. Approval and execution of proposals still require their existing scopes, role checks and human approval.

Date inputs are `YYYY-MM-DD`; business timestamps are `YYYY-MM-DDTHH:mm:ss`, without `Z` or offset. Dates/times follow the existing domain business clock, not an inferred timezone. All inputs are closed: clients cannot override farm, actor, role, page or size. Data output is capped at 64KiB. These reads call existing domain services; no provider, inference quota debit, proposal, reservation or domain mutation is created. Internal Agent uses the same adapters and validates stored READ/ADVICE visibility again on replay/history.

Successful MCP results declare an output schema and include the same authorized data in `structuredContent` and in a text block (summary followed by JSON). The combined result is capped at 128 KiB. Read results use the published MCP tool name; a proposal result's `toolName`, when present, is the internal command identifier for that proposal, not a callable name.

Use proposal `lifecycleStatus` for display. `EXECUTED` means the resulting record exists; legacy `status` remains the confirmation field and may still be `CONFIRMED_PENDING_EXECUTION` alongside `executionStatus=SUCCEEDED`.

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

17/10 additive-read checkpoint: **296/296 executed, 0 failures/errors/skips**, including official HTTPS SDK (11 cases), raw OAuth/discovery and actual Agent READ/ADVICE persistence/history/replay. Focused reporting gate **101/101** overlaps this selection; do not add the totals. Separate source-boundary tests **10/10** and CI-runner safety tests **23/23** passed. An independent scoped source review found no actionable read issue. The later combined group B gate passed550/550 and an additional last-place concurrency case passed1/1; see the [cattle SELF handoff](cattle-action-proposals-handoff.md) for the full scope and build evidence. These results do not certify session transport/Apps, fresh-artifact startup, the bare full Core suite or production/client activation.

Read regression selector (use the existing sanitized dedicated-test runner, not `.env`):

```text
-Dtest=BusinessTool*Test,AdditionalReadToolsContractTest,Mcp*Test,Agent*Read*Test,Agent*Advice*Test,GeminiIntent*Test,GatewayAgentRegressionTest,AgentReportingReadIntegrationTest,StructuredProposalHttpMessageConverterTest
```

Reproduction commands and consolidated results are in `docs/api/ai-gateway-mcp-handoff.md`; development ledgers remain local. Verified test coverage includes native Core OAuth/PKCE/CSRF/replay/concurrency/current rights, tenant-separated reads, cookie delivery over real loopback HTTPS and the official SDK. Separate real-Nginx fixtures test TLS routing/CA/hostname/body limits; their fake Core is not Spring authorization proof.

Set `app.mcp.enabled=false`, remove the optional gateway TLS virtual host, and revoke affected grants/clients. Keep additive V104–V107 migrations and historical data; do not destructively roll back schemas. Shared proposals/Secure Approval and final related regression passed their separate technical gates, summarized in `docs/api/ai-gateway-mcp-handoff.md`. Operation/incident/rollback guidance is in `docs/operations/ai-gateway-mcp-runbook.md`.
