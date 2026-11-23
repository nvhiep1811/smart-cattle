# Post-merge backend remediation

## Support migrations: preserve existing databases

V30 and V32 are restored byte-for-byte to the pre-platform-admin versions. V125 adds ticket resolution/rating fields and system auto-close audit support without replacing ticket data. Old `resolved_at`/`closed_at` values remain unknown (`NULL`); migration does not invent deadlines or close old tickets.

| Database history | Action |
| --- | --- |
| Original V30 checksum `-787932178`, V32 `-997884769` | Normal validated migration to V125; no repair. |
| Intermediate V30 `-942929098` and/or V32 `153920270` from `68c9f4d` | Back up and stop writers. Use the explicit operator recovery below only after confirming schema/history. V125 preserves already-existing resolution data. |
| Any other mismatch | Stop and investigate. Do not disable Flyway validation or blanket-repair history. |

The application never runs history recovery automatically. Do not reset the database, remove Flyway history, or edit other applied migrations.

### Explicit recovery for the known intermediate history

Use an operator connection to the intended database. Select its application schema explicitly; do not assume `public`. Do not put credentials on the command line or in this document.

```sql
BEGIN;
SET LOCAL search_path TO your_application_schema;
SELECT version, script, checksum, success FROM flyway_schema_history WHERE version IN ('30','32');
SET LOCAL smartcattle.support_history_reconciliation = '68c9f4d-v30-v32';
-- Execute tools/database/reconcile-support-migration-history.sql in this same session/transaction.
SELECT version, script, checksum, success FROM flyway_schema_history WHERE version IN ('30','32');
-- COMMIT only after checking the expected original checksums; otherwise ROLLBACK.
COMMIT;
```

The recovery script accepts only the exact original/intermediate checksums and verifies the intermediate column shape. It changes only the two known checksums, not business data, failed migrations or unrelated history. Afterward, run normal Flyway validation/migration; V125 remains responsible for the forward schema change.

Rollback: do not undo V125 or reintroduce rewritten history. Its additive nullable fields allow reverting application code while preserving data. Keep the pre-change backup and migrate forward for subsequent fixes.

V125 uses a NULL-safe rating constraint: an unknown close reason does not authorize a rating. If an intermediate database contains inconsistent ratings, migration must stop for explicit review; do not clear them or fabricate member acceptance automatically.

## Preserved behavior and authorization boundaries

- Barn overview, slots and cattle twin exclude voided health/treatment/vaccination records from current readouts. Original records and audit history are not deleted; pending vaccination plans remain visible.
- Diagnosis location changes lock farm before scan and check current membership, account, role and token version in the final SQL update after contention.
- Attachment downloads recheck current authority and immutable content identity after storage open/initial read, before binary headers or bytes. This is not a promise to recall bytes already streamed.
- Ticket auto-close acquires ordered farm locks before ticket locks and skips busy farms for a later scan.
- Backup context initialization failures retain sanitized ownership/cleanup evidence, preserve the original error and never overwrite an existing evidence file. No real provider or retention policy was changed.

## Regression verification

Use a clean checkout/snapshot without `.env`, dedicated loopback `smartcattle_test` on 55432 or 15432, and test Redis 16379. Never point tests at dev/production data. Provider-free commands do not exercise real email/payment/R2 services.

Focused Core selectors: `SupportTicketUpgradeRegressionTest`, `SupportAutoCloseLockOrderIntegrationTest`, `BarnOverviewIntegrationTest`, `CattleTwinIntegrationTest`, `DiagnosisMediaRevocationIntegrationTest`, `AttachmentDownloadRevocationIntegrationTest`. Run the full Core suite and architecture gates after these pass.

Backup/restore native-double regressions are in `tools/database/tests/test_postgres_backup.py` and `test_backup_automation.py`; test fixtures use synthetic credentials and never contact real providers.

### Verified evidence — 2026-10-27

Environment: HEAD `68c9f4d` plus the scoped working-tree fixes, source snapshot without `.env`, JDK 23 compiling with Java release 21, dedicated PostgreSQL 16.14 fixture on 55432 and existing test Redis on 16379. Developer databases/configuration and production were not modified.

| Check | Observed result |
| --- | --- |
| Original regression reproduction | Real PostgreSQL reproduced stale authority, voided readouts, farm/ticket lock inversion and historical migration checksum failures. Native executable doubles reproduced missing backup failure evidence. |
| Full Core execution | 3,745 tests: 3 failures, 0 errors, 38 opt-in skips in the first full run. Two BYOK cases passed unchanged in an isolated fresh JVM; the other failure was the snapshot inheriting the parent repository's `tmp/` ignore rule. |
| Final focused regressions | 101 tests, 0 failures/errors/skips: upgrade/reconciliation, NULL-safe rating, lock order, support lifecycle/quota, BYOK, source visibility, routing, model registry, body limits and all four provider adapters. |
| Combined latest class reports | 3,745 tests across 585 reports: 0 failures/errors, 38 skips. This combines the full run with the focused reruns; it is not a second full-suite execution after the last SQL/test-only adjustments. |
| Backup suite | 74 tests: 73 passed, 1 opt-in real Docker/age drill skipped. Public-entry initialization failures, cleanup pending/clean outcomes and evidence collisions were covered using native executable doubles. |
| Architecture and Compose | 12 architecture checks and 6 Compose contract tests passed. Scoped `git diff --check` passed. |
| Packaging | Executable application and standalone attachment-validator JARs built successfully. Verified the executable contains the final V125 predicate and the helper contains its validation entry point. |

The BYOK authority tests now allow a 10-second fixture route / 30-second overall budget for cold SDK initialization and SQL callbacks under load. Production timeouts and assertions about authority, physical calls, replay, fallback and quota are unchanged; dedicated adapter/deadline tests remain strict. The isolated snapshot has its own empty Git metadata so ignore-rule tests do not inherit the parent `tmp/` exclusion; no project ignore rule was changed.

The NULL-rating assertion was separately observed failing against the old constraint before passing with V125's final predicate. Upgrade tests cover original history without repair, preserved intermediate data, explicit recovery acknowledgement and rejection of unknown/mismatched history.

Limits: no real email/payment/AI/R2 calls, frontend/mobile acceptance, production deployment or production backup activation were exercised here. Maven Shade reports overlapping dependency metadata/resources; packaging completed successfully and dependencies were not changed. Verification and fixture cleanup preceded the separate Git delivery step.

Cleanup completed: removed only the uniquely owned PostgreSQL fixture and its anonymous volume, plus the source snapshot/log/build tree (480,011,510 bytes → 0). These contain regenerable synthetic test data. Existing developer/test containers, Docker images, local configuration, unrelated changes and project Git history were preserved; no owned Java/Python test process remained.
