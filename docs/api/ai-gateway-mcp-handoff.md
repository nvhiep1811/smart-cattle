# AI Gateway + MCP + Secure Approval — backend handoff

Status: Phases 0–5 backend technical gates passed, including independent review's one verified fix, final related regression, package and new-artifact Java 21 startup. This is the filtered backend handoff; no production activation is authorized. Do not interpret this file as permission to deploy or acceptance of all historical changes against `main`.

## What changes for integration

| Surface | Contract / authorization |
| --- | --- |
| Internal Agent | Existing REST interfaces, intent/draft/advice validators, approval, multi-tenant rules and AGENT quota remain. Optional Gateway routes to platform-managed OpenAI/Anthropic/Google GenAI/DeepSeek; OFF selects legacy Gemini. |
| MCP Read | Native stateless Streamable HTTP `/api/v1/mcp`; OAuth scope `mcp.read`, original grant, consenting user/farm and current permissions. Eleven general reads plus three owner-only reports. |
| MCP proposals | Eight explicitly registered `*.propose_create` tools, gated by `mcp.propose` and Write flag. Structured input is domain-validated. Returns proposal locator/status/expiry/approval URL; no domain resource exists yet. |
| Proposal status | `proposal.get_status` is authenticated and bound to original user/farm/client/grant. Polling never confirms or executes. |
| Human approval | Core serves login, preview and CSRF-protected Approve/Reject. Only the original creator may decide while still authorized. MCP bearer/app JWT cannot replace the browser session. |
| Vision | Separate existing pipeline/model/contract and VISION quota, unchanged by Gateway/MCP. |

Read/propose catalog is closed, not automatic service/REST export. The proposal mappings are work task, feeding/care/vaccination schedule, sale plan, care record, feeding log and vaccination record creation. Owner-only planning and assigned-worker actual-record permissions still apply. No finance write, payment, clinical diagnosis or delete tool is added.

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

The development ledgers and temporary logs remain local, outside this handoff. Do not sum overlapping reruns or treat a skipped live test as passed. Reproduce the related Core suite with the selector below using a sanitized test environment and dedicated PostgreSQL/Redis; do not use development or production credentials:

```text
mvn -B -ntp -Dspring.config.import= -Dspring.test.context.cache.maxSize=4 -Dgemini.smoke.enabled=false -Dai.provider.e2e.enabled=false -Dattachments.live=false -Dattachments.gateway.live=false -Dvision.scope.live=false -Dphase1c.demo=false -Dfarm.workload.enabled=false -Dsync.retention.benchmark=false "-Dtest=AiGateway*Test,SpringAiProviderAdapterTest,GatewayAgentRegressionTest,Gemini*Test,Agent*Test,AiMeteredAgent*Test,AiMeteredDraft*Test,AiUsage*Test,Mcp*Test,SharedProposal*Test,BusinessTool*Test,AuthServiceTest,Vision*ContractTest,HttpVisionClientTest,WorkTimeAgent*Test" package
```

Run from `services/core-service`. Environment preparation and test-service isolation follow the existing `tools/ci/backend_gates.py`; the command alone does not configure test credentials or authorize database resets. Gateway/MCP flags and provider keys for integration fixtures are supplied by the tests, not by `.env`.

Pre-commit Core related regression and package: **103 classes / 714 tests — 708 executed, 6 live skipped, 0 failures/errors** (2026-10-14 15:53 +07). Earlier post-fix focused suite **75/75 + package** also passed. The freshly packaged JAR ran on **Java 21.0.12+8** with Gateway/MCP/OAuth/approval/TLS enabled using fake configuration. Verified handoff JAR SHA256: `4a566775cca565bd1c49e79e99cbd70613ff9f412716f13597e378a8bb7c6e92`. Fresh architecture **10/10**, provider-free backup **41/41**, Compose **3/3**; earlier separate Phase 5 Vision **85/85**, lean **4/4**, actual loopback smoke exit 0. These groups and reruns overlap; this is not a bare full Core suite or production load test. The initial sandbox backup rerun was blocked by fixture ACL permissions; the unchanged suite passed after rerunning with the required native permissions, without using a real bucket or changing backup policy.

One final independent reviewer covered the scoped package plus supplements; one Important issue was then reproduced with native wire fixtures and fixed (missing usage must remain UNKNOWN, never an implicit zero). No Critical or actionable Minor finding. The post-fix suite/artifact gates verify that fix; no second reviewer verdict is invented. All task-owned reviewer/test processes, fixture containers/schemas and generated keys were closed/cleaned; existing developer services remained running.

Already verified: native Spring AI provider adapters against loopback fake servers; routing/error/deadline/concurrency/unknown-dispatch and quota regression; real dedicated PostgreSQL/Redis permission and replay races; native OAuth/PKCE/CSRF/current rights; official MCP SDK over real loopback Core HTTPS; separate actual Nginx TLS fixtures; eight structured proposals, human decision/commit fencing and internal Agent lifecycle; packaged Vision ONNX and provider-free architecture/backup/Compose checks.

Not claimed: live commercial provider key/model/quota/billing/latency; ChatGPT/Claude/Cursor product-specific registration and UX; combined public ingress + operator Core certificates; production secret delivery/activation, load/multi-replica acceptance or FE/mobile navigation. These require separately authorized runtime configuration and integration, not a code change that bypasses the safeguards.

Future scope is documentation only: BYOK/Hybrid credentials, delegated approvals and Native MCP Apps/Elicitation approval. None is implemented or implicitly enabled.
