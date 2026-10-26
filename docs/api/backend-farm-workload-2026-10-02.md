# BE farm workload probe — 02/10/2026

## Scope

Two synthetic farms, evaluated separately: 100 and 500 cattle per farm, four
concurrent clients. This is not 500 farms, 500 concurrent users, a veterinary
workload prediction, a commercial quota recommendation or a production SLA.
The initial probe changed only test code, runner, Git ignore rules and documentation.
An approved follow-up corrects `AgentConversationRepository.get` in production;
the public contract, production pool configuration and commercial policy are unchanged.

The measured path is loopback HTTP → embedded Core server → real security,
controllers/domain services → existing dedicated PostgreSQL/Redis. It does
not traverse Gateway, FE/mobile or a real provider. The external Agent planner
is replaced by a deterministic cattle-list intent with a 100 ms delay;
authorization, tool execution, monthly usage and persistence remain real.
SMTP, PayOS, Vision and real Gemini are disabled.

For each farm:

- Four simultaneous submissions use the same key/payload. A completed result
  is required; any pending response must be `409 AI_REQUEST_IN_PROGRESS`.
  An additional replay returns that same message. SQL must contain one exchange,
  `used=1`, `reserved=0`; HTTP 500 always fails the probe.
- After four warm-up reads, 100 measured GET requests run through four workers:
  25 each for cattle pagination, cattle detail, entitlements and own AI status.
  Assertions check farm IDs, 100/500 total cattle, result identity and counters.
- Per-route p50/p95 use nearest-rank samples and exclude worker-queue wait;
  wall-time throughput covers the entire measured read batch. The 25 samples
  per route and one local machine are insufficient for a capacity guarantee.
- The test server trusts loopback as a proxy only in this test context, allowing
  one fixture-owned synthetic IP per farm without borrowing shared limiter keys.
  It binds to `127.0.0.1`; production proxy settings are untouched.

## Historical failure: nested JDBC reads starved the connection pool

The original four-connection test pool intermittently returned four HTTP 500s
for same-key submissions. The initial failed invocation is retained, and a
diagnostic repeat reproduced `Failed to obtain JDBC Connection` with
`total=4, active=4, idle=0` after approximately five seconds:

`.superpowers/farm-workload/c22ab2b46c3143e4a05e54efbc192b89/`.

In [AgentConversationRepository.get](../../services/core-service/src/main/java/com/smartcattle/core_service/domain/agent/dialogue/AgentConversationRepository.java),
the original outer `JdbcTemplate.query` row mapper called `messages`, which performed
another query while the first connection is still held. The `send` service
path is not wrapped in a shared read transaction at this point. Four callers
can therefore hold four connections and each wait for an additional one.
This is not proof of an idempotency double-charge; the failure occurs before
the usage admission boundary.

The normal application currently does not configure a four-connection pool;
the value comes from test resources. Nevertheless, the nested acquisition
pattern existed in production source and could reappear when concurrent readers
filled its pool. Increasing the probe pool did **not** fix that design problem.

The initial runner defaulted explicitly to eight connections for a baseline,
not a remedy. Following the approved source correction, the runner and test now
default to four connections; eight remains an explicit optional baseline.
Every successful metric record includes `connectionPoolSize`.

## Approved production correction

The header row mapper no longer queries messages. `get` finishes that query,
requires an owner/farm-matching conversation, and only then loads the same
latest-twenty chronological message window. Existing enclosing transactions
remain supported; no transaction is added around provider calls.

[AgentConversationSmallPoolIntegrationTest](../../services/core-service/src/test/java/com/smartcattle/core_service/integration/agent/AgentConversationSmallPoolIntegrationTest.java)
uses real PostgreSQL, the existing Flyway fixture and an owned one-connection
Hikari pool without an outer transaction. Before the fix, two of three cases
failed with nested acquisition (`total=1, active=1, idle=0`, about 500 ms timeout).
After the fix, all three passed at `2026-10-02T06:34:51Z`: recent-history ordering/
limit, empty-conversation create/read, and rejection of wrong farm/actor/missing ID.
Each pool is closed after its test; the fixture drops its own random schema.
RED/GREEN receipts and copied XML are retained locally under
`.superpowers/sdd/2026-10-01-ai-monthly-usage-quotas/agent-small-pool-{red,green}-20261002.*`.
The focused independent reviewer found no actionable introduced issue and was closed.

After the fix, three independent invocations using four clients and four
connections passed both 100/500-cattle scenarios: **6/6 cases**, zero failures,
errors or skips. Across these runs, 600 measured GETs and 24 simultaneous
same-key POSTs produced no HTTP 500; every fixture retained one exchange,
`used=1`, `reserved=0`, and replay returned the same persisted reply.
Fresh receipts are retained under `.superpowers/farm-workload/`:

- `beb8967a7c004226ba627204bf16ebf0/exit.json`, `2026-10-02T06:38:13Z`.
- `29eba5b554d649e784d306f6ac29ae2c/exit.json`, `2026-10-02T06:40:22Z`.
- `8d9ad388906949edabaf4b835bd1dbcb/exit.json`, `2026-10-02T06:43:08Z`.

These bounded stub-provider runs corroborate the deterministic single-connection
RED/GREEN regression; they are not a production SLA or commercial quota study.

## Run on Windows

Start the existing `smartcattle-phase2c-pg` (55432, `smartcattle_test`) and
`smartcattle-phase2c-redis` (16379). No new containers or dev DB are needed.
From the repository root:

```powershell
pwsh -NoProfile -File services/core-service/scripts/test-farm-workload.ps1 -Run
```

The opt-in probe is skipped by ordinary `mvn test`. The runner reads only
the test-container settings in memory, does not read `.env`, imports no provider
keys, restores process environment and verifies a fresh report with two tests,
zero failures/errors/skips plus both scenario metrics. Redis test may have no
password; PostgreSQL credentials are required. A local verification POM may be
selected with `-PomPath`; Maven resolves its effective build directory, which
must stay inside the workspace with the standard Surefire report layout.

The default now exercises the original four-connection pressure case. Use
`-ConnectionPoolSize 8` only for an explicitly labelled baseline; historical
failures remain available and are not erased by later successful invocations.

## Evidence and cleanup

The explicit eight-connection baseline passed two tests with zero failures,
errors or skips after the reviewer guard/cleanup corrections, at
`2026-10-02T05:42:26Z` (12:42:26 Vietnam). Receipt:
`.superpowers/farm-workload/407c286fcc034c1189c3d9ad9fa44bff/exit.json`.

| Cattle | Clients / pool | Measured reads | Reads/s | Page p95 | Detail p95 | Entitlements p95 | Private status p95 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 100 | 4 / 8 | 100 | 75.32 | 48.05 ms | 52.95 ms | 114.71 ms | 69.67 ms |
| 500 | 4 / 8 | 100 | 73.79 | 126.09 ms | 44.69 ms | 87.92 ms | 50.54 ms |

No measured read returned HTTP 500. Same-key submission p95 was 741.69 ms
and 238.66 ms respectively, including the synthetic planner delay, with one
persisted exchange and one used unit per farm. These are one-run observations,
not stability proof or real-model performance. This earlier baseline did not
close the finding; it predates the approved production correction above.

Independent review identified two harness defects, both corrected: inherited
Redis URL/Spring JSON is rejected before Docker/Maven dispatch, and the effective
standalone Redis host/port/DB are checked before fixtures. Redis teardown failure
no longer skips schema teardown; both cleanup errors remain visible. Three
cleanup unit tests first failed two cases, then passed all three. An intermediate
startup failure caused by an invalid empty Redis URL was corrected; its exact
owned schema contained zero farms and was separately dropped after catalog checks.
Logs for that failure remain local. No shared schema or Redis data was removed.

The default Core regression completed at `2026-10-02T05:43:08Z`: 245 suites,
1,756 tests, zero failures/errors, 13 skipped; receipt
`.superpowers/sdd/2026-10-01-ai-monthly-usage-quotas/be-farm-workload-full-20261002.log.exit.json`.
It ran the unchanged production source and the initial opt-in workload class,
with that class disabled. The later reviewer corrections were compiled and
verified separately by the latest two-case opt-in run above and three cleanup
unit tests. Do not combine these invocations into a single all-cases run or
interpret skipped workload coverage as proof that the known pool issue is fixed.

Final source verification at `2026-10-02T05:46:25Z` passed the three cleanup
unit tests and confirmed the workload class is skipped without opt-in (one
disabled-class entry). Read-only catalog checks found none of the seven exact
schemas allocated by the workload invocations remaining; task-owned Maven/
workload JVM workers were absent. The single reviewer was closed. Both shared
test containers were left running; no `.env`, production source, Git index,
commit or remote was changed by that initial probe slice.

Logs, receipts and copied Surefire XML stay under ignored
`.superpowers/farm-workload/<run-id>/`. Do not publish raw logs/XML/configuration.
The existing provider evidence directory is now ignored as well; source tests
and runner scripts remain versionable. Neither directory is deleted.

Fixtures live in one random `agent_quota_it_<UUID>` schema, with explicitly
synthetic policies, `example.test` emails and committed cattle/intake records.
Worker futures have a bounded deadline and executors are stopped; HTTP clients
are closed. Cleanup deletes only Redis keys containing allocated fixture
IP/actor identities, never shared loopback keys or FLUSH, then drops the owned
schema after verifying its database/name. Shared containers are left running.

## Final verification after the production correction

The latest-source default Core regression finished at `2026-10-02T06:52:58Z`
(13:52:58 Vietnam): **247 suites, 1,762 tests, zero failures/errors, 13 skipped**.
It includes the three single-connection regression cases and three cleanup unit
cases; opt-in provider/workload/stress tests remain disabled in this invocation.
The six explicitly enabled workload cases are the separate runs recorded above.
Completion receipt:
`.superpowers/sdd/2026-10-01-ai-monthly-usage-quotas/agent-small-pool-full-20261002.log.exit.json`.

The actual Core POM also packaged successfully at `2026-10-02T06:44:38Z`.
The fresh JAR retains Spring Boot **4.1.1**, contains the corrected repository
bytecode matching the fresh compiled class, and contains no `.env`, fixture
controller or new test harness. No application container was rebuilt/restarted
or deployed by this correction.

Final read-only checks covered 83 exact random schema names recorded by the
RED/GREEN/full/workload logs: none remained in the dedicated test database.
Owned Java/cmd verification workers were absent, and the one reviewer was closed.
Both existing PostgreSQL/Redis test containers were left running. No new
container, database reset, shared-schema deletion, credential change, provider
call, `.env` edit, staging, commit or push was performed.

Commercial quota sizing still needs active-user frequency, intentional Agent
exchanges, distinct Vision previews, provider/storage/compute costs and headroom.
These synthetic measurements cannot supply those business inputs.
