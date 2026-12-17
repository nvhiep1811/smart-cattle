# UC37 — subscription cancellation and lifecycle

> **Tài liệu lịch sử.** Không dùng các bước cấu hình hoặc URL đời cũ để tích hợp mới. Xem [API hiện hành](README.md) và [OpenAPI Core](openapi-core-v1.yaml) cho gói tháng/năm, báo giá và hạn mức.

Base: `/api/v1`. JWT + active FARM_OWNER membership required. SUPER_ADMIN does not
inherit farm billing authority. Optional `X-Farm-Id` must match the path.

## Read before confirming

`GET /farms/{farmId}/subscription/lifecycle` returns an ApiResponse with:

- `active`: the existing ActiveSubscription DTO, or null if no effective term.
- `scheduledChanges`: paid changes awaiting activation, ordered by effective time.
  Fields: id, sourceOrderId, planId, planName, effectiveAt, expiresAt.
- `cancellation`: latest request or null. Fields: id, subscriptionId, effectiveAt,
  requestedAt, status, resolvedAt, resolution.

The read uses a consistent database snapshot. It does not activate changes or call
the payment provider. Existing `/subscription/active` is unchanged.

## Cancel at end of term

`POST /farms/{farmId}/subscription/cancellation`

Header: `Idempotency-Key` (nonblank, at most 128 characters).

```json
{"subscriptionId":"<active.id>","expectedExpiresAt":"<active.expiresAt>"}
```

Only these two fields are accepted. Copy the expiry returned by the backend;
do not truncate precision or submit a locally formatted date.

Success: `SUBSCRIPTION_CANCELLATION_SCHEDULED`, data = cancellation DTO.
The paid term stays active until effectiveAt. There is no refund, immediate
revocation, automatic provider charge, or deletion of cattle/farm records.
The backend queues an owner email when cancellation is scheduled, and a final
APPLIED/SUPERSEDED notice when it resolves. An applied settlement queues a
VND payment receipt with the recorded effective date; replay does not queue a
second receipt. Paid-term expiry notices are deduplicated per subscription at
the 7-day and 1-day windows and expire with the term. A committed future paid
entitlement suppresses the obsolete reminder. These are supplementary emails,
not proof of mailbox delivery or automatic payment.

- 400 INVALID_INPUT: bad body/header/selector, missing idempotency key.
- 401: missing/invalid token.
- 403: disabled user/membership, inactive farm, worker or foreign farm.
- 409 CONFLICT: stale subscription/expiry, no current finite paid term, duplicate
  pending cancellation, purchased future plan change, or unresolved checkout.

The last guard also covers checkout with unknown payment outcome. Reconcile it
before retrying cancellation; expired never-dispatched local orders do not block.
A server-validated CANCELLED/EXPIRED/FAILED provider observation with zero paid
and the full amount remaining also resolves the checkout for cancellation and
preparing a replacement order. Its provider identity stays available for late
payment recovery; later observations do not erase the historical resolution.
Partial payment, uncertain outcome or verified unapplied money still blocks it.
Do not retry 409 blindly: reload lifecycle and show the server conflict.

An identical key/body replays the original response (including its original
SCHEDULED state); reload lifecycle for the current status. Reusing a key for a
different body returns 409. Replays still require live farm authorization.

## Activation and payment precedence

The existing subscription scheduler scans every minute by default. Cancellation
becomes APPLIED/DEFAULT_ENROLLED only after its transaction expires the old term
and enrolls the active zero-price default plan. Workers serialize on the farm;
repeated scans cannot create multiple active subscriptions. Failures retain the
durable request for retry. A missing default plan must be corrected operationally.

Pending verified payments, unresolved checkout or purchased scheduled changes
prevent cancellation activation until resolved. A successfully applied payment
supersedes a scheduled cancellation (SUPERSEDED/PAYMENT_APPLIED). An independently
changed subscription basis is SUPERSEDED/BASIS_CHANGED rather than overwritten.

If a verified payment for that exact cancelled subscription arrives after its
expiry (before or after default activation), backend grants a full paid period
from recovery time. It never overwrites a different active paid subscription.
Settlement replay still applies once. An already APPLIED cancellation stays in
history; the new active paid term is returned separately in lifecycle.
This also covers a new PURCHASE prepared between term expiry and default
activation: its null basis must not create a circular wait with cancellation.

Expiry and activation are not an atomic wall-clock event: between expiry and the
next successful scan `active` can be null while cancellation stays SCHEDULED.
FE should show the pending transition, not fabricate a completed cancellation.

## Database integrity on upgrade

Flyway V66 adds a CHECK that requires both `resolved_at` and `resolution` for
terminal cancellation rows (`APPLIED`, `SUPERSEDED`). It does not change the API
or rewrite the already applied V57. Before upgrading an existing database, check:

```sql
SELECT id, farm_id, status
FROM farm_subscription_cancellations
WHERE status IN ('APPLIED', 'SUPERSEDED')
  AND (resolved_at IS NULL OR resolution IS NULL);
```

If any rows are returned, investigate their payment/subscription history before
correcting them. V66 intentionally fails rather than silently inventing a
resolution for inconsistent data.

## Scheduled activation under lock contention

Scheduled paid-plan changes and end-of-term cancellations use a one-second
PostgreSQL lock-wait limit inside each activation transaction. A lock timeout
rolls back only that candidate; it remains scheduled and is retried by the next
scan. Other candidates in the same scan can still proceed. This limit does not
change payment or owner API transactions, and it is per lock acquisition, not
a deadline for the entire scan.

## FE acceptance still required

- Show current expiry and no-refund confirmation in Vietnamese/English.
- Handle stale basis, unresolved checkout, retry-after-network-loss and replay.
- Refresh after payment: purchased rights take precedence over an older request.
- Display pending/applied/superseded states across refresh/login and timezone changes.
- Verify UI retains existing data after returning to the default plan.

Backend integration evidence is recorded in the backend-completion plan; it does
not stand in for these UI/device acceptance checks.
