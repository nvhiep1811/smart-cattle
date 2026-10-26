# Support Ticket Rating, Auto-Close and Creation Quota — Design

## Purpose and boundary

Close the member-facing gaps listed under "Not in this handoff" in `docs/api/phase2c4f-ticket-resolution.md` that the farm-portal ticket UI already shows: a satisfaction rating when the member accepts a resolution, automatic closure of a `RESOLVED` ticket the member never answers, and per-member creation limits with a readable quota. Attachments, reminders before auto-close, hard reopen limits, duplicate-title blocking and account suspension stay out of scope.

**Migration rule (team agreement 2026-09-26).** Phase-2 and phase-3 branches collide on Flyway version numbers, so this change adds **no new migration**. It edits the existing ticket migrations in place: new `support_tickets` columns go into the `CREATE TABLE` of `V30__support_tickets.sql`; the audit-action change goes into `V32__support_ticket_classification_audit.sql` (the file that last redefines that constraint). Every developer database that already ran V30–V34 must be reset (`docker compose -p docker --env-file .env down -v`, then `up`); `flyway repair` alone would not apply the new DDL. The `*MigrationIntegrationTest` classes that step through V30→V33 are updated in the same change.

## Data

Additions to `support_tickets` (all nullable, so existing inserts and step-migration tests keep working):

- `resolved_at TIMESTAMPTZ` — set when the status becomes `RESOLVED`, kept when it closes (only `RESOLVED` can close) so history still shows when it was solved, cleared when it goes back to `IN_PROGRESS`.
- `closed_at TIMESTAMPTZ` and `close_reason VARCHAR(20) CHECK (close_reason IN ('MEMBER_ACCEPTED','AUTO','ADMIN'))` — set together (a check keeps them paired) by every service path that closes a ticket. The database does not tie them to `status`, because existing tests set `status` directly with SQL; the services are the only writers in production.
- `rating SMALLINT CHECK (rating BETWEEN 1 AND 5)` and `rating_comment VARCHAR(1000)` — only with `close_reason='MEMBER_ACCEPTED'`; a comment requires a rating.
- Partial index `idx_support_tickets_auto_close ON support_tickets(resolved_at) WHERE status='RESOLVED'`.

Audit: `support_ticket_audit_logs.actor_id` becomes nullable; V32's action constraint adds `AUTO_CLOSE`, and a check enforces `(action='AUTO_CLOSE') = (actor_id IS NULL)`. The existing version-pair and detail checks apply unchanged (`AUTO_CLOSE` is a `from_version → from_version+1` change).

## Member contract

- **Rating on accept.** `POST /support-tickets/{id}/accept` body gains optional `rating` (1–5) and `comment` (≤1000 chars, stripped; blank → null; comment without rating → 400). Omitting both keeps today's behaviour. The ticket closes with `close_reason='MEMBER_ACCEPTED'`. Rating cannot be added or changed later; auto-closed tickets have no rating.
- **Detail/summary fields.** `Summary` and `Detail` add nullable `resolvedAt`, `autoCloseAt` (= `resolvedAt` + window, only while `RESOLVED`), `closedAt`, `closeReason`; `Detail` also adds `rating` and `ratingComment`. Admin views return the same fields.
- **Quota.** A member may hold at most **3 active** tickets (`OPEN`, `IN_PROGRESS`, `RESOLVED`) per farm, and create at most **5** per farm per calendar day in `Asia/Ho_Chi_Minh`. `POST /support-tickets` beyond either limit returns `409` with `code=SUPPORT_TICKET_QUOTA_EXCEEDED` and a message naming the limit hit. A replay of an already-accepted `Idempotency-Key` still returns its original 201 and is not counted twice.
- `GET /support-tickets/quota` (`X-Farm-Id`, same rate-limit bucket as reads) returns `{activeCount, activeLimit, createdToday, dailyLimit, dailyResetsAt}`, where `dailyResetsAt` is the next local midnight as a UTC instant.
- Limits and window come from configuration: `app.support.active-limit: 3`, `app.support.daily-limit: 5`, `app.support.auto-close-after: PT72H`, `app.support.auto-close.scan-delay: PT5M`, `app.support.auto-close.enabled: true`.

## Admin contract

- `PATCH /admin/support-tickets/{id}/status` to `CLOSED` records `close_reason='ADMIN'`. `RESOLVED → IN_PROGRESS` (admin) and member reopen clear `resolved_at`.
- No new admin endpoint. Ratings are visible on the existing admin ticket detail; aggregates are out of scope.

## Auto-close job

`SupportTicketAutoCloseScheduler` (pattern of `SyncRetentionScheduler`, `@ConditionalOnProperty` on `app.support.auto-close.enabled`) runs every `scan-delay`. Each run closes due tickets in batches of 100 inside one transaction per batch: `SELECT … FROM support_tickets WHERE status='RESOLVED' AND resolved_at <= now() - window ORDER BY resolved_at FOR UPDATE SKIP LOCKED LIMIT 100`, then per ticket bump `version`, set `CLOSED`/`closed_at`/`close_reason='AUTO'`, write an `AUTO_CLOSE` audit row with null actor, and insert the member inbox notification (`STATUS_CHANGED`, which already skips when the recipient is the actor). `SKIP LOCKED` keeps it safe with several instances and with a member accepting/reopening at the same moment; a concurrent accept that wins leaves nothing for the job, and a job that wins makes the member's call return 409 (wrong state), which the UI already handles by refetching.

## Concurrency and validation

- Quota check and insert run inside `CattleCommandGuard.execute`, which already holds the farm row lock (`SELECT … FROM farms … FOR UPDATE`), so two parallel creates in one farm are serialized and cannot both pass the limit. The idempotent replay returns before the quota check.
- Existing guards stay: `X-Farm-Id` tenant selection, creator-only member access (other members get 404), `expectedVersion` on accept/reopen, `@RateLimit` per IP.

## Verification

Integration tests (Testcontainers, like the existing `SupportTicket*IntegrationTest`):

- accept with/without rating, comment-without-rating 400, out-of-range 400, rating stored and returned, not settable on auto/admin close;
- `resolvedAt`/`autoCloseAt` set on resolve and cleared on member reopen and admin `RESOLVED → IN_PROGRESS`;
- auto-close closes only due tickets, writes `AUTO_CLOSE` audit with null actor and one notification, is idempotent across two runs, and a late member accept gets 409;
- quota: 4th active create → 409, 6th create in a local day → 409, closing a ticket frees an active slot, day boundary resets, idempotent replay not double-counted, limits are per member, quota endpoint numbers match. Parallel-create safety relies on the existing farm row lock rather than a new concurrency test;
- migration tests updated for the edited V30/V32 constraints.

Update `docs/api/openapi-support-v1.yaml` and add a short FE handoff `docs/api/phase2c4g-ticket-rating-autoclose-quota.md`. Run the support test package and the full core-service suite before handoff.
