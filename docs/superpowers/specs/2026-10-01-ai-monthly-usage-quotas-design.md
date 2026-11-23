# AI monthly usage quotas — approved design

Status: the user approved the direction on 2026-10-01: monthly AI allowances
shared by a farm, with separate Agent and Vision meters, including a limited
free-plan allowance. The user approved this written spec on 2026-10-01 for
implementation planning, not execution, deployed enforcement or a confirmed
commercial quota matrix.
The user also approved farm-wide pooling rather than mandatory per-person
monthly allocations. This revision records that allocation decision; numerical
allowances still require separate approval before real numerical enforcement.

## 1. Purpose and agreed boundaries

SmartCattle initially targets farms with 100–500 cattle. Free users should be
able to experience AI; paid plans should offer greater capacity without promising
unlimited inference. A farm's owner and authorized workers share its allowance;
adding users, conversations or devices must not multiply that allowance.

The previous [entitlement design](2026-09-30-subscription-entitlement-enforcement-design.md)
and [current implemented handoff](../../api/subscription-entitlements-handoff.md)
remain authoritative for capacity, RBAC, paid-term snapshots and rollout. This
extension adds usage metering to UC10/UC11 and policy/usage presentation to
UC34/UC38; it does not introduce a new payment flow or independently add a UC.

The suggested free allowance of 20 Agent operations and 10 Vision images per
month remains an **illustrative pilot proposal**. This approval does not select
those numbers, cattle/worker capacities, paid allowances or prices. Operator-
approved values are required before selling/enforcing metered policies.

Non-goals: token-based billing, overage charging, purchased credit packs, rollover,
new providers/SDKs, per-worker commercial quotas, clinical diagnosis, changes to
the approved payment/cancellation rules, or a guaranteed provider spending cap.
Existing rate, timeout, bulkhead, image and response-size safeguards remain.

### 1.1 Shared allowance versus individual protection

The commercial allowance belongs to the farm, not a user, seat, conversation or
device. Owner and workers draw from the same Agent pool and the same separate
Vision pool. Do not divide either pool equally among members, reserve unused
personal shares, or multiply the grant when memberships change. A user belonging
to multiple farms consumes the selected, authorized farm's allowance only.

Keep individual technical throttling separate from monthly accounting. Verify
the existing rate-limit key scope during implementation; a per-route/global
limit is not automatically a per-user limit. Preserve legitimate mobile retries
through operation idempotency. These controls protect bursts and resource abuse;
they do not guarantee fair monthly distribution or prevent one authorized member
from consuming most of a shared pool over time.

Owner-configurable personal monthly ceilings are a possible later extension,
not part of this approved slice. They would restrict access to the farm pool,
never mint extra allowance or change its total. Such an extension requires its
own permission, usage-visibility and membership-change design; no worker quota
table, distribution endpoint or personal reporting UI is implied here.

### 1.2 Sizing the pool before numerical enforcement

The choice of pooling must not justify an unusably small allowance. Free AI is a
limited recurring experience, not a promise to cover all operations of a
100–500-cattle farm. Paid allowances must be evaluated against realistic work,
not copied from the illustrative 20/10 trial figures or multiplied automatically
by the farm's headcount/cattle count at runtime.

Before approving the quota matrix, record separate workload and cost estimates:

- Agent: active AI users, usage days and intentional message/draft exchanges per
  active user/day. Multiple model calls inside one logical exchange remain one
  commercial unit, but their total cost belongs in the estimate.
- Vision: distinct image previews needed for suspected cases and follow-up;
  distinguish deliberate new previews from transport retries and record saves.
- Evaluate 100- and 500-cattle scenarios, varying staff activity and busy periods,
  with explicit operating headroom. These are workload scenarios, not veterinary
  thresholds or an automatic entitlement formula.
- Compare OBSERVE-period completed/reserved usage and projected rejections with
  provider/storage/compute costs, including failed calls that are not charged to
  the commercial quota. Do not depend on temporary free-provider API limits.

Only explicitly approved catalog/default policy values become enforceable.
Implementation and OBSERVE can proceed after their own review gates without
inventing numerical production defaults; real ENFORCE awaits quota approval and
the existing readiness checks. A quota increase is a sizing decision, not a
reason to switch to per-person grants.

## 2. Source observations, not implemented monthly behavior

- `EntitlementPolicyCodec` and Flyway V72 currently accept schema 1, with exactly
  `activeCattle` and `workerSeats`; neither stores monthly AI allowances.
- `SubscriptionFeatureGuard` currently checks AI capabilities, not consumption.
- `AgentConversationService.send` and `AgentActionDraftService.draft` call their
  planner and persist an exchange. Their HTTP routes currently have no retry key.
- `DiagnosisService.preview` invokes Vision, records an upload intent, uploads to
  R2 and finalizes a preview. Its HTTP route also has no inference retry key;
  saving an existing preview is a separate, already guarded operation.
- `GeminiHttpExchange` uses a bounded HTTP exchange; `HttpVisionClient` also has
  bounded calls and typed failures. A generic unavailable/timeout exception does
  not establish whether an upstream request executed or incurred cost.
- Agent conversations/proposals and Vision previews already have resource
  authorization, expiry and persistence boundaries. Metering must join these
  boundaries rather than create an alternative business-write path.

These observations were checked against current source, not solely the
GitNexus index. Implementation must run fresh upstream impact checks first.

## 3. Approach selection

| Approach | Advantage | Limitation | Selection |
| --- | --- | --- | --- |
| PostgreSQL operation ledger plus monthly buckets | Durable admission, quota and business-result commit can share a transaction | Adds small tables and recovery handling | Recommended |
| Redis-only monthly counters | Fast increments and expiry | Cannot atomically commit quota with SQL results; restart/expiry and compensation can lose evidence | Keep Redis for technical throttling, not commercial truth |
| Token/credit wallet or external billing meter | Supports variable-cost charging | Requires pricing, token reconciliation and more provider-specific rules | Outside this slice |

Use existing Spring/JDBC transactions, PostgreSQL constraints and scheduler
patterns. No Kafka, message broker, separate metering service or LLM library is
needed. Network and R2 calls never hold a farm, bucket or conversation DB lock.

## 4. Policy versioning and purchased-right compatibility

Introduce schema 2 with the same capabilities and capacity fields, plus two
required finite nonnegative integer limits: `aiAgentMonthly` and
`aiVisionMonthly`. Zero means no new allowance. For a capability absent from the
policy its corresponding monthly limit must be zero; having a capability with a
zero allowance is valid. Missing values and null are invalid for these new
monthly keys; `activeCattle`/`workerSeats` retain explicit-null semantics.

Readers, snapshot validation and a **new** Flyway migration must support schema
1 and 2. Preserve applied V72–V75 checksums and every purchased snapshot. Do not
append fields to schema 1 or derive monthly values from marketing metadata.
Migration must validate existing documents before replacing the version-aware
validator; it must not rewrite catalog, orders, terms, payments or old inventory.

Under ENFORCE after this extension, default and active offers must have explicit
schema-2 policy before startup passes the new readiness check. New preparation
and checkout require a schema-2 offer policy independently of OFF/OBSERVE; old
not-yet-dispatched preparations must be refreshed through the existing offer
validation flow. Already dispatched/paid schema-1 orders and terms remain
reconcilable and retain their previously purchased rights.

An effective purchased schema-1 term, or reviewed `LEGACY_COMPAT` paid coverage,
is reported as `LEGACY_UNMETERED`, with null monthly limits/remaining and a finite
paid coverage boundary. This is intentional grandfathering, **not** the
interpretation of a missing default policy. Capture usage for observation, but
do not retroactively impose monthly caps on these paid rights. Their newly
purchased schema-2 renewal/change takes effect at its own recorded boundary.

Default schema-1/unconfigured AI limits have state `UNCONFIGURED`, never an
invented free allowance. Protected new work fails with policy unavailable under
ENFORCE; OFF/OBSERVE retain their documented nonblocking commercial behavior.
No capability grants additional tools or overrides tenant/account checks.

## 5. Calendar, units and plan changes

Proposed calendar: UTC calendar months, half-open `[monthStart, nextMonthStart)`.
Persist boundaries as `Instant`; calculate with a testable `Clock`. All farms
share this calendar, independently of UI language, client time zone or billing
anniversary. FE displays the exact reset instant in the user's local time zone.
This is a proposed design choice, not a change already made to billing dates.

Create the current bucket lazily; never zero an old bucket with a reset cron.
An operation belongs to its admission month even if it finishes next month.
Unused allowance does not carry forward, and new members get no extra pool.

| Operation | Monthly unit | No extra unit |
| --- | --- | --- |
| Agent message inference | One durably completed logical message exchange | Reading conversation/history, authorized replay |
| Agent action-draft inference | One durably completed draft, including safe clarification/unsupported outcomes | Creating a proposal from that admitted draft; its confirmation/execution without another inference |
| Vision preview inference | One valid, durably ready image preview | Saving the valid preview, viewing history or authorized replay |

Creating an empty conversation and direct non-inference proposal APIs remain
subject to existing capability/role controls, but do not consume a monthly unit.
New provider/model calls added later must explicitly use one of these meters.

At admission, resolve the effective purchased/default policy and freeze its
revision and month with the operation. `remaining = max(0, limit - used - reserved)`
for explicit limits, using subtraction-safe arithmetic. Finalization uses the
admitted policy/month, not a newly downgraded limit.

Changing/renewing a plan within a month does **not** reset usage. A higher effective
limit increases remaining by the difference; a lower one blocks new work when
usage already exceeds it. No proration or extra monthly grant is inferred. Usage
from a legacy/unmetered part of the same month also contributes when explicit
rights later become effective. Existing paid changes still follow the approved
end-of-term/no-proration rules; free-to-paid begins after verified payment.

## 6. Durable admission and operation lifecycle

Proposed tables within Core:

- `farm_ai_usage_buckets`: unique `(farm_id, meter, period_start)`, period end,
  nonnegative `used`/`reserved` counters. Foreign-key farm binding and consistent
  UTC month boundaries are checked; no floating-point counters.
- `farm_ai_operations`: server UUID, farm/actor, opaque retry key, operation kind,
  target identifiers, request fingerprint, month/meter, admitted policy binding,
  state, attempt fence, creation/deadline/completion instants, result reference
  and sanitized failure code. Unique `(farm_id, actor_id, request_key)`; operation
  kind and targets are part of the fingerprint, not separate duplicate pools.

No image bytes, prompts, API keys, raw provider output or ticket/payment data go
into the ledger. Agent outcomes reference persisted assistant messages; drafts
retain bounded safe decision metadata and proposal/message references. Vision
outcomes reference existing previews. Do not copy report/tool payloads into a
second generic cache. A structured server-generated admission handle is internal
only; request/provider fields cannot fabricate it.

Admission transaction: authenticate/authorize and validate request; discover any
existing key without a row lock, then acquire the existing farm lock. Lock the
existing operation's original bucket, or the current month bucket for a new key,
and reread the operation under its unique key. Return authorized replay or
conflict **before resolving new commercial eligibility**; a later downgrade or
unavailable current policy must not lose an already committed authorized result.
Only for new work resolve current policy/month and atomically add one reservation
and insert `RESERVED`; reject without a provider/R2 call when `used + reserved`
would exceed the effective limit in ENFORCE. The locked reread, not the initial
discovery, decides whether this is new work.

The dispatch transaction fences `RESERVED -> DISPATCHED` before invoking the
provider. Only its owner proceeds, at most once. A crash between this transition
and the network send is uncertain; never reconstruct permission to resend from
an expired lease. A local guard that demonstrably rejects before dispatch may
release a reservation; generic provider exceptions are not such evidence.

Successful finalization checks the active fence/deadline, current tenant/actor
authorization and resource invariants. Persist the business result and
`SUCCEEDED`, decrement reserved and increment used **in the same transaction**.
Extend the existing Agent transaction/receipt boundaries to provide stable
resource IDs. Vision joins this transition to making the uploaded preview READY,
not to saving a diagnosis record later. Existing R2 upload-intent cleanup still
owns orphan cleanup; metering never deletes a potentially referenced object.

Lock order: farm when needed -> meter buckets in fixed meter order -> operation
-> conversation/business rows. Recovery may discover candidates without locks,
then take bucket/operation locks in that order and recheck state/fence. It must
not hold an operation lock while waiting for a farm/bucket lock. Never take a DB
transaction through planner, Vision, R2 or SMTP I/O.

## 7. Failure and uncertain outcomes

| Evidence/state | Quota treatment | Retry behavior |
| --- | --- | --- |
| Validation/RBAC rejection before reservation | No reservation or unit | Existing error; fix request first |
| Definitive no-result failure | `FAILED`; release reservation once | Same key returns recorded failure, no provider replay |
| Provider timeout, disconnect/crash, or failed SQL commit after external work | `UNCERTAIN`; keep reservation while outcome can be reconciled | Same key never dispatches again |
| Durable successful result and ledger commit; HTTP response lost | One used unit | Replay persisted result, no new unit or provider call |
| Unresolved deadline reached with no durable usable result | `ABANDONED`; release once, fence late completion | Same key returns terminal unavailable; a deliberate new request uses a new key |

Proposed recovery deadline: 15 minutes from admission, configurable within
validated bounds and strictly longer than configured provider/storage timeouts.
The deadline is not extended by client retries. A bounded scheduled recovery
scan every minute examines at most 100 candidates; multiple instances use CAS
fencing and short transactions. Startup/read paths may request the same bounded
reconciliation, but no API performs a repository-wide scan.

Provider adapters must expose sanitized dispatch/outcome evidence to metering:
local rejection before HTTP send, complete failed/invalid response, valid decoded
result, or uncertain transport/commit outcome. Existing generic planner 503s are
insufficient to classify these. Do not infer a safe refund from exception text,
HTTP cancellation or a locally expired lease. A `RESERVED` operation proven never
dispatched can expire directly to `FAILED` and release once.

Recovery first checks typed durable resource evidence. If a valid result already
committed, complete/reconcile without another inference; otherwise never invent
success. The atomic result/ledger transaction should make such mismatches rare;
tests must include ambiguous commit acknowledgement and interrupted R2 work.
Abandoned work cannot later mutate a conversation/proposal or make a preview
READY; existing image cleanup compensates uploaded-but-unaccepted objects.

This proposal charges **durably usable outcomes**, not failed attempts. A safe
clarification/unsupported answer is a successful outcome. It cannot guarantee
zero upstream cost on failures or exactly-once execution at an external provider.
Repeated failed new requests still need existing technical abuse controls and
provider/project spending safeguards. Do not advertise this quota as a monetary
budget or automatically return a timeout's reservation before checking state.

## 8. HTTP retry identity and FE contract

Add a required `Idempotency-Key` to the three inference POST routes: Agent
messages, Agent action-drafts and diagnosis preview. Proposed format is
`YYYY-MM:<UUID>`: an opaque operation UUID with the UTC creation month. This
explicit format supports bounded key retention without silently redispatching
an old expired key. FE generates it once per intended inference and keeps the
key and unchanged payload on transport retry. It is **not implemented yet** and
is a coordinated FE contract change, including CORS/Gateway forwarding checks.

Authorize before looking up another actor's key. Fingerprint operation kind,
conversation/cattle target and normalized content; for Vision include image
SHA-256, media type and normalized note, not multipart boundaries/filename. A
key cannot be reused with different operation kind/targets/content. Agent history
and admitted policy are server snapshots, not mutable client fingerprint inputs.

New keys must name the server's current UTC month. Already-recorded keys can
replay across month boundaries, without charging the new month's pool. An
unknown past/future-month key is rejected, not admitted as new work. Keep minimal
key tombstones for 90 days after their month ends; purging them cannot allow
another dispatch because their month is no longer admissible. Result expiry and
authorization still limit access well before tombstone removal.

Proposed outcomes in the existing `ApiResponse` structure:

- Missing/malformed key: `400 INVALID_INPUT`.
- Key/payload conflict or unknown expired-month key: `409 CONFLICT`.
- `409 AI_REQUEST_IN_PROGRESS` with `Retry-After` and own operation ID for pending
  work; `409 AI_REQUEST_EXPIRED` for unusable expired/abandoned results. No automatic
  retry with a new key. Quota exhaustion: `409 AI_USAGE_LIMIT_EXCEEDED`.
- Current `403 FEATURE_NOT_INCLUDED`, BOLA/role errors and technical HTTP 429 remain
  distinct. Unresolved commercial policy blocks new work under ENFORCE with the
  existing policy-unavailable 503; OFF/OBSERVE retain nonblocking policy behavior.
  Unavailable ledger/accounting returns sanitized HTTP 503 before dispatch in
  every mode, independently of commercial eligibility.
- Successful POST replay returns the original resource/result without another
  inference. History remains readable after downgrade; a revoked actor cannot
  obtain a replay by presenting a key. Saving/confirming/executing a resource still
  follows current expiry and mutation guards.

Add authenticated read-only
`GET /api/v1/farms/{farmId}/ai-requests/{operationId}` for the owning actor only.
Return kind, state, period, pending deadline and safe result reference/error code;
no prompt, image, provider response or another member's operation details. This
lets FE poll pending work without resending image data. It is not a dispatch,
quota adjustment or worker-distribution endpoint.

Extend the existing member entitlement GET with `aiUsage`: UTC period/reset,
accounting policy state and per-meter limit/used/reserved/remaining. Aggregate
usage is available to authorized farm members; individual prompts/actors are not.
Read policy and counters in one consistent snapshot. Missing current bucket means
zero use, not missing policy. Pending operations from older periods do not consume
the new period. FE copy must distinguish pending reservation from completed use.

## 9. Rollout and operational safety

Reuse OFF/OBSERVE/ENFORCE rather than introduce an independent commercial mode.
All modes still require secure retry identity, durable operation fencing and
one-time result finalization. Record real usage in OFF/OBSERVE; only OBSERVE emits
bounded would-deny metrics, and neither blocks by numeric monthly allowance.
DB/ledger unavailability fails closed before dispatch even in OFF, because
idempotency is a safety boundary, not a paid feature.

Additive migration first; old Core instances must stop before accepting these
three inference routes with the new contract. During rollback, OFF/OBSERVE can
disable numeric rejection but cannot undo operations/snapshots or bypass retry
safety. An old unmetered binary must not run concurrently after activation.

Before real ENFORCE: product approves numerical default/paid policies; operator
configures them explicitly through the versioned policy API; existing paid rights
and preparations are reviewed without destructive reset; OBSERVE shows current
usage, pending failure behavior and projected denials; FE reviews key/reset/error
UX. Update canonical/modular OpenAPI, handoff and deployment docs only during
approved implementation. No implicit 20/10 defaults, dev seed, real `.env` change,
provider request, DB reset or commit/push is authorized by this spec.

Meter metrics use bounded meter/state/reason labels, never farm/actor/key/prompt.
Recovery summaries avoid PII. Alert on unresolved reservations or counter drift;
reconcile from durable operations under the same locks rather than zeroing usage.

## 10. Verification required before handoff

1. Codec/SQL schema-1 compatibility and strict schema-2 keys/values; upgrade of
   existing snapshots and V72–V75 checksums preserved; new offer readiness.
2. Owner/worker shared pool, last-unit concurrency across members/nodes, separate
   Agent/Vision meters, cross-farm isolation and overflow-safe arithmetic; adding,
   disabling or removing a member cannot reset usage or create extra allowance.
3. Same-key concurrent calls dispatch once; changed payload conflicts; distinct
   intentional operations count separately; conversation history changes do not
   invalidate a previously admitted retry.
4. UTC month rollover, leap year, response completing next month, delayed scheduler,
   quota-zero, usage-over-limit and renew/change/default downgrade without reset.
5. Paid schema-1/prepaid/legacy coverage remains unmetered until its correct
   boundary; new schema-2 terms do not rewrite earlier rights.
6. Invalid images/private prompt rejection, disabled/unconfigured providers,
   bulkhead/circuit rejection, definitive failure, timeout/disconnect, crash before
   and after dispatch, R2 failure and uncertain SQL commit acknowledgement.
7. One-time consume/release, two recovery workers, no late result after abandonment,
   terminal failure replay, result expiry, lost HTTP response and no automatic
   provider redispatch. Assert no DB transaction is open during external I/O.
8. Existing Agent admission/proposal/confirmation/execute, diagnosis save/history,
   account revocation, BOLA, technical throttling and offline retry regressions.
9. API envelopes and stable errors, actor-only status GET, aggregate usage without
   PII, required key/CORS/Gateway behavior and retention refusing old unknown keys.
10. Full Core tests/package, AI boundary tests where affected, OpenAPI reference
    validation and dummy dev/prod Compose checks. Separate these from real provider
    smoke, FE/mobile retry UX and production acceptance; never claim those from
    isolated tests.

## 11. External references and inference boundaries

- [Notion complimentary responses](https://www.notion.com/help/complimentary-ai-responses)
  shows limited free AI and counts intentionally requested new responses. It does
  not establish a monthly renewal or the right SmartCattle allowance. Monthly
  renewal here is the user's approved SmartCattle direction.
- [Stripe usage recording](https://docs.stripe.com/billing/subscriptions/usage-based/recording-usage-api)
  recommends event identity/idempotency to avoid duplicate usage and describes
  asynchronously aggregated meters. This supports explicit request identity, not
  using an eventual external summary for SmartCattle's concurrent admission.
- [Existing entitlement research](2026-09-30-subscription-entitlement-enforcement-design.md)
  supplies the livestock-capacity and purchased-right rationale. Preserve it;
  this slice only supersedes its deliberate exclusion of monthly AI metering.

No competitor quota, sample policy, legal farm-size label or free provider API
quota is used as a commercial entitlement. Written-spec review is complete;
the written implementation plan and execution method are the next review gate.
