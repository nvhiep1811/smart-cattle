# Work done time: when it happened, which meal it was, when the server heard — Spec & Plan

> Do not commit or push without explicit approval. Run GitNexus `impact` (upstream) before editing an existing symbol.

## Problem (verified on dev, 2026-12-01)

One timestamp, `work_task_specs.handed_in_at` (the server's clock when **Nộp** reaches it), stands for three things:

1. **When the work happened** — feed log `fed_at`, a move's / cull's / stock receipt's / treatment's business time,
   a drug dose's withdrawal start, lateness and worker points.
2. **Which meal it was** — the plan item (`plan_date`, `plan_slot`).
3. **When the server heard** — audit.

The field app keeps a hand-in made without signal in its outbox (`createdAt` on the phone) and sends only `{note}`
when signal returns, so (1) becomes the sync time: a feeding done on time lands hours later (or the next day, outside
the FCR period), the worker is charged **Trễ** (by the hand-in, or earlier by the overdue scan), and a drug's
withdrawal starts late. Photos keep their capture time on the phone (`takenAt`) but never send it.

A feed task is also **auto-accepted** whatever the hour: dev lot "Brahman lai · 20/11" has the 30/11 16:00 meal
done and auto-accepted at 00:30 on 01/12.

## Decisions

- **Three facts per handed-in work** (bitemporal):
  - `done_at` (business local time) — when the work was done; drives every business effect listed in (1).
  - meal identity — unchanged (`plan_date` + `plan_slot`, else the task's `scheduled_at`).
  - `handed_in_at` — unchanged meaning from now on: when the server received the hand-in (audit, sync delay).
- **Device time is never trusted as is.** Every field-app request carries `X-Device-Time` (the phone's clock when it
  sends). The server corrects a device time by the skew `server now − X-Device-Time` and accepts the result only
  when it is not in the future (1 min tolerance), not before the task's start minus 12 h, and at most 72 h old;
  otherwise `done_at = server now` and the source says so (`done_at_source = SERVER`, reason in the hand-in event).
- **Photos:** the bind call may send `takenAt`; stored skew-corrected on the evidence file (`taken_at`), shown to the
  owner, and used as a cross-check: `done_at` earlier than the first photo of the task is clamped to the last photo.
- **Lateness by done time:** the hand-in charges Trễ by `done_at`; a Trễ the overdue scan wrote before an offline
  hand-in whose `done_at` was in time is reversed (a `LATE_REVERSED` ledger line, never a delete).
- **Feed meal window:** a feed task done more than 3 h from its meal time gets a `TIMING` WARN check ("Làm lúc 00:30
  01/12 · bữa chiều 30/11 16:00 · trễ 8 giờ 30") — so it waits for the owner instead of auto-accepting.
- **Show both times** when they differ by more than 15 min: "Làm 16:05 · gửi lên 20:10".
- Old rows: `done_at = handed_in_at` (backfill). No change to the FCR formula: it uses `fed_at = done_at`.

## Tasks

### Backend (core-service)
- [ ] **T1 – V247 migration.** `work_task_specs.done_at timestamp`, `done_at_source varchar(10)` (`DEVICE|SERVER`),
  `device_skew_ms bigint`; backfill `done_at = handed_in_at`, source `SERVER`. `work_task_evidence_files.taken_at
  timestamp`. `worker_points.kind` allows `LATE_REVERSED` (if constrained).
- [ ] **T2 – Device clock.** `DeviceClock` reads `X-Device-Time` (ISO instant) per request → skew; `doneAt(device,
  task)` applies the bounds above. Unit tests: skew ±1 h / ±1 day, future, too old, before start, no header.
- [ ] **T3 – Hand-in.** `HandInRequest(note, doneAt)`; `TaskReviewService.handIn` computes `done_at`, stores it with the
  hand-in, charges lateness by it, passes it to every settle effect (feed `fed_at`, trough day, move, cull, stock
  receipt, treatment, dose withdrawal) and to `completeAccepted`; owner review uses the stored `done_at`.
- [ ] **T4 – Late reversal.** On hand-in with `done_at` ≤ due and a scan-written LATE line: write `LATE_REVERSED`
  (+1/+2, "Làm đúng hạn · gửi muộn do mất sóng") and a review event.
- [ ] **T5 – TIMING check** for feed tasks (meal time = plan slot time on `plan_date`, else `scheduled_at`).
- [ ] **T6 – Reads.** `Review` gains `doneAt`, `doneAtSource`; task phase uses `COALESCE(done_at, handed_in_at,
  completed_at)`; lot feed-log rows gain `mealDate`, `lateMinutes` (done − meal time) and `receivedAt`.
- [ ] **T7 – Photo time.** Evidence bind accepts `takenAt`; stored skew-corrected; returned in evidence lists.
- [ ] **T8 – Tests.** Integration: offline hand-in 4 h later → `fed_at` = done time, in the right FCR period, no Trễ;
  scan-charged Trễ reversed; skewed device clock corrected; bad device time falls back to server; feed done 8 h
  late → SUBMITTED with TIMING; old suites (FeedCheck, TaskAcceptance, Fcr*, WorkerPoints*) green.

### Field app (apps/mobile-field)
- [ ] **M1** `X-Device-Time` on every API request (the shared request helper).
- [ ] **M2** Hand-in sends `doneAt` = the moment **Nộp** was pressed (outbox `createdAt` when queued).
- [ ] **M3** Photo bind sends `takenAt`.
- [ ] **M4** Outbox test: a queued hand-in replays with its original `doneAt` and a fresh `X-Device-Time`.

### Web (apps/web-admin)
- [ ] **W1** Feed history row: "Bữa chiều 30/11 · làm 00:30 01/12 · trễ 8 giờ 30" (meal from plan date, done time, late
  only when > 15 min); detail shows "Gửi lên 20:10" when received − done > 15 min.
- [ ] **W2** Approvals card: the TIMING check reads like the other checks; done/received times as in W1.
- [ ] **W3** i18n (vi/en), typecheck, eslint 0 warnings.

## Verification
Real commands with exit codes; dev UAT: queue a hand-in offline in the field app (airplane mode), send 10 min later,
see `done_at` = press time, no Trễ, owner sees both times; a late feed waits for review with TIMING.

## Round 3 — closing an FCR period (accounting-style)

- A period is **closed** by the owner when its FCR can be computed (no reason left): `POST
  /production-batches/{id}/fcr-closes {from, to, note?}` stores a snapshot (FCR, feed kg, gain kg, feed cost,
  who, when). Closing the same window again supersedes the earlier snapshot (kept, status SUPERSEDED) — "Chốt lại".
- Closing never blocks writes: offline hand-ins and corrections must still land. Instead `GET …/fattening` returns
  `closed` (the active snapshot of exactly this window) and `lateChanges`: feed logs of the window booked after
  the close (ADDED; REPRICED when it replaces a log) or voided after it (VOIDED), each with its feed time, kg, cost,
  when, who and why. The web shows "FCR 6,8 → 7,1" and the list, with **Chốt lại**.
- V248 `fcr_period_closes` (tenant FK to the lot, one ACTIVE close per window). Owner only, idempotent, rate-limited.

## Round 4 — punctuality and signal

- The lot feed-log response gains `punctuality` over the FCR period's task feedings: meals, on time (within
  `onTimeMinutes` = 30 of the meal), late, early, and sent later than 15 min after being done (no signal).
- The FCR panel shows one row "Đúng giờ 14/18 bữa" with "3 trễ · 1 sớm · 2 gửi muộn"; it opens the feed history.
  The history rows use the same 30-minute threshold for "trễ / sớm".

## Later (not planned)
- Sync-delay per worker / per farm for the Super Admin console.
