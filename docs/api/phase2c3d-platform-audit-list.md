# Phase 2C.3d — Platform audit metadata list (UC41 initial slice)

Current contract update: [Phase 2C.4c](phase2c4c-support-audit.md) adds the third source,
`SUPPORT_TICKET`. The two-source scope and verification below describe the original 2C.3d checkpoint.

## Scope

`GET /api/v1/admin/audit-logs` lists existing platform audit metadata from:

- `FARM_STATUS`: `farm_status_audit_logs`, action `CHANGE_STATUS`, target is a farm.
- `SERVICE_PLAN`: `service_plan_audit_logs`, actions `CREATE_DRAFT`, `UPDATE_DRAFT`,
  `CHANGE_STATUS`, target is a service plan.

`SUPER_ADMIN` is required at controller and service. Current platform authorization comes
from the existing JWT filter; an old token does not retain a revoked admin role. A farm owner
or worker cannot access this endpoint, even when specifying their own farm.

No migration, table/view creation, audit mutation, or external request is introduced.
This is an initial UC41 read slice, not a claim that all platform events are already audited.
Auth/role changes, support, payment events and other sources are not included here.

## Query and response

Optional query parameters (combined with AND):

| Parameter | Rules |
|---|---|
| `source` | Exactly `FARM_STATUS` or `SERVICE_PLAN`; omitted/empty means both |
| `targetId` | UUID of the audited object; use `source` as well to identify its type |
| `actorId` | UUID of the actor |
| `page` | Zero-based integer, default 0, minimum 0 |
| `size` | Integer 1..50, default 20 |

Response is `ApiResponse<PageResponse<PlatformAuditView>>`. Each item has exactly:
`id`, `source`, `targetId`, `actorId`, `action`, `createdAt` (UTC instant).

An event is identified by `(source, id)` because IDs originate in separate tables. No profile,
email, credential, raw service-plan `detail` JSON, suspension reason or operational farm data
is returned. For authorized farm-status detail use the dedicated per-farm status-history API.

Ordering is `created_at DESC, source ASC, id ASC`. Timestamp ties are deterministic, but this
list is not a causally ordered event stream across subsystems. Audit timestamps may represent
transaction start time. Use farm version ordering for the precise farm-status sequence.

Count and list share one repeatable-read transaction. Different page requests may see newly
committed events; offset pagination does not promise a fixed snapshot across requests.
Large offsets use `long` arithmetic. Empty matches return 200 with empty items/zero totals;
out-of-range pages retain the actual totals. An unknown valid actor/target UUID simply matches
no events; the endpoint does not separately query whether those objects exist.

Errors: 401 unauthenticated; 403 insufficient platform role; 400 / INVALID_INPUT for unknown
source, malformed UUID or invalid pagination.

## Implementation and handoff

The repository uses a fixed UNION ALL projection of the two allowlisted tables. User input
is bound as query parameters, never interpolated into SQL. List/count share the same filter
builder. Read-only behavior does not imply tamper-proof storage.

No new global indexes are added in this slice. Large-history latency and deep-offset behavior
have not been load-tested; query plans/indexes should be measured against realistic volume
before asserting production-scale audit performance.

Suggested logical commit: `feat(platform): list safe platform audit metadata`.
Scope: the four files in `domain/platform/audit`, `PlatformAuditIntegrationTest`, this contract
and roadmap checkpoint. Depends on existing audit persistence including V29; preserve other
staged work. General UC41 source coverage remains an explicit later integration task.

## Verification — 2026-09-14

Five endpoint tests failed before implementation because the route was absent. After the
implementation, Maven exited `0`: 6 platform-audit tests and 39 focused regression tests
passed (45 total, zero failures/errors/skips). Coverage includes metadata projection, two-source
ordering, combined filters, pagination bounds/large offsets, role denial, revoked admin and
direct service authorization. Scoped whitespace check passed.

Existing local PostgreSQL/Redis test containers were reused; no new migration or application
data change. The test Java process exited. Results cover the current working tree, not an
isolated commit or the entire backend suite. Existing Mockito/JVM warnings remain.

Independent review did not complete: its agent hit a usage limit before returning a verdict.
The main agent inspected the projection, parameter binding, filter parity and authorization
directly, but this is not an independent-review pass. The cleanup call reported the reviewer
ID no longer exists in the current agent manager; no replacement agent was launched.

### Follow-up verification — 2026-09-14, evening

The independent review was resumed and completed: no must-fix finding in the four Java
files, integration tests and contract. The reviewer checked authorization, allowlisted
projection, bound filter parameters, ordering and the transaction boundary. The reviewer
was closed after delivery. A fresh Maven regression run again passed all 45 selected tests
with zero failures/errors/skips; the test process exited and scoped whitespace checks passed.

Two non-blocking coverage improvements remain: exercise the repeatable-read snapshot without
the test class's outer transaction (including a concurrent writer), and test UUID tie-breaking
with multiple events from the same source at the same timestamp. Current implementation was
reviewed as correct; these behaviors are not claimed to have dedicated concurrency/tie tests.

### Coverage follow-up — 2026-09-14

Both above coverage notes are now exercised by `PlatformAuditSnapshotIntegrationTest`, with
no outer test transaction. A repository spy is used only as a scheduling hook before the real
count query; list/count still execute real SQL. A separate writer commits an event between
list and count. The test observes PostgreSQL read-only/repeatable-read settings, a consistent
one-event response, and two committed events outside the completed service transaction.
The second test inserts same-source, same-timestamp events in reverse UUID order and checks
their deterministic order across two pages.

Fresh Maven run passed 47 tests (the prior 45 plus these two), zero failures/errors/skips,
exit `0`. The writer executor terminated and UUID-scoped fixtures were removed by test cleanup;
the Java process exited. No production code, migration, staging or commit was changed for this
follow-up. Existing Mockito/JVM warnings remain; no full-suite or load-test claim is made.
