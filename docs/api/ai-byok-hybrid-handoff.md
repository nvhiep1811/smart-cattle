# Farm AI credentials — backend handoff

Scope: AI Agent only. Vision and MCP do not consume farm provider credentials. New flags default OFF; this document does not authorize production activation or claim FE/live-provider acceptance.

## Owner API

Base `/api/v1`; application bearer JWT, current verified account and Owner membership in the path farm. `X-Farm-Id`, when supplied, must match. Worker and platform admin are not credential administrators. [OpenAPI](openapi-ai-credentials-v1.yaml).

| Method / path | Body / query | Result |
| --- | --- | --- |
| GET `/farms/{farmId}/ai-settings` | None | Mode, policy revision, consent, supported provider names and configured/revoked key metadata |
| PUT `/farms/{farmId}/ai-settings` | `mode`, `expectedRevision`, optional `platformFallbackConsent` | Updated settings |
| PUT `/farms/{farmId}/ai-provider-keys/{provider}` | `key`, `expectedRevision` | Provider, credential revision, status, UTC `updatedAt` |
| DELETE `/farms/{farmId}/ai-provider-keys/{provider}` | Query `expectedRevision` | Revoked metadata; no automatic mode change |

Provider enum: `OPENAI`, `ANTHROPIC`, `GEMINI`, `DEEPSEEK`. `supportedProviders` describes adapter support, **not** operator route availability or verified credentials. Only operator-configured routes/models may be called; a configured primary farm key is required in BYOK/Hybrid. Clients cannot supply endpoint/model overrides.

PUT/DELETE require native HTTPS, even on development. Forwarded headers cannot substitute for TLS. Bodies are bounded to 8 KiB; key length 1–4096, nonblank, valid UTF-8, no control characters. Unknown fields are rejected. Responses are no-store. Key is write-only: never return a suffix, ciphertext, credential UUID or keyring paths. Do not add request logging, analytics or persistent FE form storage for the key input.

Rate limits use existing Redis IP + actor guards: metadata 30, mutations 10 per configured window, with separate settings/key prefixes. HTTP 400: invalid input/selector/transport; 403: not current Owner; 404: key never configured; 409: stale revision or invocation policy changed; 413: oversized body; 429: rate limit; 503: feature/keyring/provider unavailable. Errors use existing `ApiResponse` codes.

## Revisions and user flow

1. Read settings; a farm without settings is PLATFORM, policy revision 0.
2. Save key with credential `expectedRevision=0` for the first save. It returns credential revision 1. Saving also increments **policy** revision but does not enable BYOK.
3. Re-read settings. Select BYOK with the current policy revision; HYBRID additionally requires explicit `platformFallbackConsent=true`. Non-HYBRID consent must be false/omitted.
4. Never automatically retry a stale update using a newly read revision: ask the Owner to review the intervening change.
5. Replace using the latest credential revision; revoke uses that same revision and clears the current encrypted payload. A repeated revoke of that same version is safe, but cannot erase a newer replacement. Re-read policy after any key mutation.

`CONFIGURED` means stored securely, **not** provider-verified. Saving does not make an external validation call. A wrong key must be corrected by the Owner; it does not trigger platform fallback.

## Inference and billing boundaries

PLATFORM uses operator credentials. BYOK uses only matching farm keys. HYBRID tries farm routes before consented platform routes for eligible transient/structured-output failures. Authentication/configuration/input/business/permission failures do not switch payer. Operator failover OFF still permits only the first attempt. Maximum four attempts and at most 60 seconds **per Gateway generation**, as before; intent and advice are separate generations under the same policy snapshot, not separate commercial quota charges.

The server snapshots user version, farm role, policy revision and credential bindings. Before each physical dispatch it checks current authority and revisions. A change between intent/advice/fallback aborts, not silently switching keys. Already-dispatched work may finish or incur provider charges; revocation does not promise network cancellation/refund.

All modes retain commercial AGENT admission/settlement. Replay does not redispatch; failover does not consume extra business quota. Missing provider usage/cost stays UNKNOWN. Existing grounded-output validation and human approval of domain writes remain unchanged.

Per-Core model registry: 128 active + retiring entries, 5-minute idle eviction; physical calls hold capacity until finish. Farm circuits are credential-specific; global provider capacity remains bounded. Metrics add only closed `credential_source=FARM|PLATFORM`, never tenant/key labels.

## Operator and verification

See [runbook](../operations/ai-byok-hybrid-runbook.md) and [operator example](../../infrastructure/mcp/ai-credentials-operator.yaml.example). Feature shutdown preserves BYOK fail-closed behavior; old unaware binary rollback needs an explicit inference stop.

### Verified technical gates — 2026-10-15

| Gate | Actual result |
| --- | --- |
| Complete Core suite + executable/validator package | 445 test classes, 2,928 total: 2,892 executed successfully, 36 opt-in skipped; zero failures/errors |
| Post-review focused suite + package | 96/96; overlaps the full suite, do not add these counts |
| Provider-free architecture / backup / Compose | 10/10, 41/41, 3/3; synthetic/in-memory provider and owned local fixtures, not a real backup bucket |
| Native Agent fixture | Real JWT, PostgreSQL policy/key/receipts and Redis; native OpenAI SDK over loopback for read, draft/no-action, generated advice, replay, source isolation and policy/key/membership races |
| Official provider adapters | All four adapters with two fake keys each; no real vendor requests |

One fresh independent reviewer found three Important issues: premature UNKNOWN quota evidence, final authorization outlasting dispatch deadline, and ignored Java credential sources. All three were reproduced RED, fixed and included in the green full suite. The reviewer did not claim independent runtime execution; no second-review verdict is implied. The fixture for legacy mocks was updated without weakening permission/interaction assertions.

The full suite used Java 23 with release 21, dedicated PostgreSQL at loopback port 15432 and Redis 16379/db15, owned schemas/fake wrapping keys, configuration imports disabled and real-provider/live/workload opt-ins OFF. Repeat only in the equivalent isolated test environment; never point these tests at dev/production data.

The exact final JAR also passed the **Java 21.0.12+8** artifact gate: native TLS credential boundary, spoofed proto/plaintext denial, anonymous denial/no-store, actual tenant-aware Gateway/keyring startup, V108, readiness/private metrics, native MCP/OAuth/CSRF metadata. SHA256: `677236d44eaa33cda2224f953fddc02253f9adcbc63f00dc54a26d4393ed50d0`. All owned containers/schemas/generated fixture keys were removed; existing test services remained running. This artifact gate performs no inference or business writes, and is separate from native SDK inference fixtures above.

Loopback native SDK tests do not validate actual vendor keys, internet availability, provider billing or the FE secret-entry UX. Dedicated PostgreSQL/Redis tests are not a production rollout. Production TLS routing, wrapping-key custody/recovery, live vendors and FE/mobile remain separate operator/integration gates.

Next independent scopes: Worker→Owner delegated proposals and MCP Apps/Elicitation UX; neither is enabled by this feature.
