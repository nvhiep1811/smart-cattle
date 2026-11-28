# AI Gateway + MCP + Secure Approval — backend handoff

Status: Phases 0–5 backend technical gates passed, including independent review's one verified fix, final related regression, package and new-artifact Java 21 startup. This is the filtered backend handoff; no production activation is authorized. Do not interpret this file as permission to deploy or acceptance of all historical changes against `main`.

## What changes for integration

| Surface | Contract / authorization |
| --- | --- |
| Internal Agent | Existing REST interfaces, intent/draft/advice validators, approval, multi-tenant rules and AGENT quota remain. Optional Gateway routes to platform-managed OpenAI/Anthropic/Google GenAI/DeepSeek; OFF selects legacy Gemini. |
| MCP Read | Native Streamable HTTP `/api/v1/mcp`, stateless by default; optional bound session mode is documented separately. OAuth scope `mcp.read`, original grant, consenting user/farm and current permissions remain mandatory. The Owner-only assignee lookup also requires explicit `mcp.assignees.read` consent. See the [read handoff](mcp-read-handoff.md) for the catalog and verification scope. |
| MCP proposals | Ten explicitly registered `*.propose_create` tools, gated by `mcp.propose` and Write flag. Original eight keep their SELF/OWNER contract; added growth/movement are SELF-only. See the separate cattle-action handoff and verification boundary; historical Phase 0–5 artifact does not certify new code. |
| Proposal status | `proposal_get_status` is authenticated and bound to original user/farm/client/grant. Polling never confirms or executes. |
| Human approval | Core serves login, preview and CSRF-protected Approve/Reject. SELF requires the original authorized creator; optional OWNER delegation requires a currently authorized Owner of the same farm. MCP bearer/app JWT or elicitation responses cannot replace this separate browser session. |
| Vision | Separate existing pipeline/model/contract and VISION quota, unchanged by Gateway/MCP. |

Read/propose catalog is closed, not automatic service/REST export. The original mappings are work task, feeding/care/vaccination schedule, sale plan, care record, feeding log and vaccination record creation. Owner-only planning and assigned-worker actual-record permissions still apply. Added [growth/movement SELF proposals](cattle-action-proposals-handoff.md) reuse CattleService with immutable server basis: growth allows Owner/Worker; movement requires Owner. No finance write, payment, clinical diagnosis or delete tool is added.

## Approval walkthrough for FE/client teams

1. Register the actual public MCP client with the operator, exact redirect URI and permitted scopes. Authorization uses PKCE S256, explicit resource and per-farm consent; app login JWT is not an OAuth MCP token.
2. Submit a structured proposal with a UUID idempotency key. Replaying the same canonical input returns the same proposal; reuse with different content is a conflict. The original grant/client/user/farm/tool binding cannot be replaced.
3. Present the backend `approvalUrl` to the user. Its opaque UUID is a locator, not a credential. The user signs in on Core's own protected human page; no client/model submits a confirmation token on their behalf.
4. The page shows immutable server-stored input. GET performs no approval/rejection/domain mutation. POST requires CSRF and fresh account, farm/member, original grant/client scope, feature flags and expiry checks.
5. Approve executes the existing domain operation in a separately fenced transaction. Concurrency/retry/lost acknowledgement must produce one resource and one success audit, never two writes. Failed execution can only retry within the same valid proposal and original authority; it does not extend TTL. Reject or expiry does not execute.
6. Poll status using the original authorized client context. A different account/client/farm, revoked grant or expired session/token is not entitled to retrieve the result.

Human endpoints and errors: `docs/api/openapi-mcp-approval-v1.yaml`. No new FE pages are required to use the Core-hosted first version; optional FE/mobile navigation/deep links still need integration tests with the actual team.

## Defaults, configuration and rollback

- Gateway, MCP, MCP Write and Approval default OFF; operator farm allowlist defaults empty. Provider routing is not an authorization mechanism. Direct MCP does not invoke LLM or debit inference quota.
- Separate operator-protected OAuth signing/TLS keys, canonical HTTPS issuer/resource/approval URL and pre-registered client configuration are required. Do not use the application's JWT secret for MCP.
- Native SDK compatibility proved here is **2025-11-25**. A request for 2026-07-28 negotiates the supported revision; this is not implementation of an unsupported revision. No legacy SSE/manual JSON-RPC transport or dynamic registration is added.
- Public ingress/Core upstream TLS verification, Redis admission, bounded request/result limits and no raw protocol/provider logging remain mandatory. Single-replica human session continuity and explicit signing-key rotation limitations are documented; multi-replica deployment needs its own operator check.
- Gateway telemetry distinguishes logical evaluation, adapter entry, fallback evaluation, known/unknown usage and optional reviewed-price estimates. It is not provider billing or commercial quota. No public metrics endpoint is added.
- Additive migrations V104–V107 preserve old Agent rows and audit. Roll back flags/routes, not tables, data or applied Flyway files.

Configuration details: `docs/api/ai-provider-gateway-handoff.md`, `docs/api/mcp-read-handoff.md`, `infrastructure/mcp/mcp-operator.yaml.example`. Operations, incidents and non-destructive rollback: `docs/operations/ai-gateway-mcp-runbook.md`.

## Verification boundary

Extension groups A–D are backend-verified as of 18/10: 28 read tools, 10 proposal tools and status; narrow cattle SELF writes; optional session/Apps/URL navigation; and the reviewed fixes. Latest full Core/package: 495 report classes / 3,260 cases, with 3,234 executed and passed, 26 opt-in skipped and zero failures/errors. The same new JAR passed four Java 21 startup/security modes; local Core→FastAPI and packaged classifier tests passed 2/2 separately. See [the final gate, hashes, skips and remaining integration boundaries](mcp-session-apps-handoff.md#gate-cuối-nhóm-d--18102026) and [cattle rollout constraints](cattle-action-proposals-handoff.md). Historical Phase 0–5 counts/hashes below are not the final extension artifact. Defaults remain OFF; this does not authorize deployment or certify live clients/providers.

The development ledgers and temporary logs remain local, outside this handoff. Do not sum overlapping reruns or treat a skipped test as passed. Reproduce the final full Core gate without a test-name selector, using a sanitized test environment and dedicated PostgreSQL/Redis; do not use development or production credentials:

```text
mvn -B -ntp -Dspring.config.import= -Dspring.test.context.cache.maxSize=4 -Dgemini.smoke.enabled=false -Dai.provider.e2e.enabled=false -Dattachments.live=false -Dattachments.gateway.live=false -Dvision.scope.live=false -Dphase1c.demo=false -Dfarm.workload.enabled=false -Dsync.retention.benchmark=false -Dauth.throttle.redis.enabled=true package
```

Run from `services/core-service` in a clean checkout/source snapshot without root or Core `.env`. Include the versioned Core scripts and Maven wrapper as well as source/POM; runner-isolation tests exercise those scripts. Environment preparation and test-service isolation follow the existing `tools/ci/backend_gates.py`; an empty `spring.config.import` alone does not prevent imports declared by another YAML document. The command does not configure test credentials or authorize database resets. Leave local configuration untouched; fixtures supply their own Gateway/MCP flags and fake provider keys.

Pre-commit Core related regression and package: **103 classes / 714 tests — 708 executed, 6 live skipped, 0 failures/errors** (2026-10-14 15:53 +07). Earlier post-fix focused suite **75/75 + package** also passed. The freshly packaged JAR ran on **Java 21.0.12+8** with Gateway/MCP/OAuth/approval/TLS enabled using fake configuration. Verified handoff JAR SHA256: `4a566775cca565bd1c49e79e99cbd70613ff9f412716f13597e378a8bb7c6e92`. Fresh architecture **10/10**, provider-free backup **41/41**, Compose **3/3**; earlier separate Phase 5 Vision **85/85**, lean **4/4**, actual loopback smoke exit 0. These groups and reruns overlap; this is not a bare full Core suite or production load test. The initial sandbox backup rerun was blocked by fixture ACL permissions; the unchanged suite passed after rerunning with the required native permissions, without using a real bucket or changing backup policy.

One final independent reviewer covered the scoped package plus supplements; one Important issue was then reproduced with native wire fixtures and fixed (missing usage must remain UNKNOWN, never an implicit zero). No Critical or actionable Minor finding. The post-fix suite/artifact gates verify that fix; no second reviewer verdict is invented. All task-owned reviewer/test processes, fixture containers/schemas and generated keys were closed/cleaned; existing developer services remained running.

Already verified: native Spring AI provider adapters against loopback fake servers; routing/error/deadline/concurrency/unknown-dispatch and quota regression; real dedicated PostgreSQL/Redis permission and replay races; native OAuth/PKCE/CSRF/current rights; official MCP SDK over real loopback Core HTTPS; separate actual Nginx TLS fixtures; eight structured proposals, human decision/commit fencing and internal Agent lifecycle; packaged Vision ONNX and provider-free architecture/backup/Compose checks.

Not claimed: live commercial provider key/model/quota/billing/latency; ChatGPT/Claude/Cursor product-specific registration and UX; combined public ingress + operator Core certificates; production secret delivery/activation, load/multi-replica acceptance or FE/mobile navigation. These require separately authorized runtime configuration and integration, not a code change that bypasses the safeguards.

BYOK/Hybrid is now an additive backend extension, default OFF; see [farm AI credentials](ai-byok-hybrid-handoff.md) and its separate verification evidence. It does not change Vision, and this historical Phase 0–5 evidence does not certify the new extension.

Worker→Owner delegated proposals now have a separate [contract and FE/mobile handoff](delegated-proposals-handoff.md), default OFF. SELF remains separate; no MCP tool approves or executes. The delegated proposal extension does not add personnel directory access or expose private payloads. Use the extension's own verification evidence, not the historical counts above. Optional Apps/URL navigation is additive; native client approval replacing the Core session remains excluded.
