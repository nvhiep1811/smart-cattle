# Field requests (worker → owner): move, isolation, supply

Date: 2026-10-23 · Scope: `services/core-service` new package `domain/fieldrequest` · Migration `V120__field_requests.sql`

## Why

Workers notice things owners must decide: a cow injured or sick needs another barn, a barn is overcrowded, feed is
running out. Today this goes through free chat, so nothing has a status, the owner retypes cow codes, and the movement
log gets the owner's click time. `POST /cattle/{id}/movements` and `POST /work-tasks` are owner-only and stay that way.
A typed request lets the worker propose and the owner decide in one place; the owner's existing authority performs the
real write.

## Lifecycle

```
PENDING ──assign (owner picks person + time)──▶ ASSIGNED ──record (after the task is COMPLETED)──▶ COMPLETED
   │ ──record (owner moves now, or confirms a move the worker already did)──────────────────────▶ COMPLETED
   │ ──order (SUPPLY only, owner acknowledges and handles purchasing)───────────────────────────▶ COMPLETED
   │ ──reject + reason (owner)──────────────────────────────────────────────────────────────────▶ REJECTED
   └ ──cancel (requester, while PENDING)──────────────────────────────────────────────────────▶ CANCELLED
```

- `CATTLE_MOVE` / `ISOLATION`: 1–20 active cattle of the farm, an active target barn, a reason, an urgency, and an
  optional `alreadyMovedAt` (emergency moves done before asking; at most 7 days back, not in the future).
- `SUPPLY`: free-text item, quantity, unit (inventory/purchase integration is out of scope).
- `assign` reuses `WorkTaskLifecycleService.create` (standalone task, same conflict/timing rules, owner chooses the
  member; never auto-assigned). The task id is stored on the request.
- `record` reuses `CattleService.move` once per cow, as the owner, with idempotency keys
  `field-request:{id}:{cattleId}`. Time = request body `movedAt`, else `alreadyMovedAt`, else the linked task's
  `completedAt`, else now. An ASSIGNED request whose task is not COMPLETED → 409.
- Every decision is optimistic-locked (`expectedVersion`) and idempotent through `CattleCommandGuard` receipts.

## Endpoints (`/api/v1`, JWT + `X-Farm-Id`, `Idempotency-Key` on POST)

| Method | Path | Who |
|---|---|---|
| POST | `/field-requests` | any active member |
| GET | `/field-requests?status=&type=&mine=&page=&size=` | owner: all; worker: own only |
| GET | `/field-requests/{id}` | owner, or the requester |
| POST | `/field-requests/{id}/assign` `{expectedVersion, assignedMembershipId, scheduledAt, busyUntil, dueAt?, priority?, note?}` | owner |
| POST | `/field-requests/{id}/record` `{expectedVersion, movedAt?}` | owner |
| POST | `/field-requests/{id}/order` `{expectedVersion, note?}` | owner, SUPPLY |
| POST | `/field-requests/{id}/reject` `{expectedVersion, reason}` | owner |
| POST | `/field-requests/{id}/cancel` `{expectedVersion}` | requester, PENDING |

Responses: `ApiResponse<FieldRequestView>` / `ApiResponse<PageResponse<FieldRequestView>>`. Errors: 400 invalid,
403 role, 404 not visible (workers never see others' requests), 409 state/version.

## Notifications

In-app `WORK` notifications with `related_resource_type='FIELD_REQUEST'`, honouring `notification_preferences`:
new request → active owners; decision → requester.

## Not in this slice

Photos (attachments link), offline sync push type, inventory purchase orders, worker-barn scoping.

## Tests

`FieldRequestIntegrationTest` (own schema): create by worker; owner list vs worker list; assign creates a work task;
record after task completion writes movements with the task time; emergency confirm uses `alreadyMovedAt`; reject;
cancel; worker cannot decide; stale version 409; cross-farm 403/404; supply order.
