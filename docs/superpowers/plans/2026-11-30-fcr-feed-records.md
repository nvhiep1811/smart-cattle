# FCR card: readable feed records, automatic feed completeness, honest weigh window — Implementation Plan

> **For agentic workers:** Use Superpowers red/green verification. Do not commit or push without explicit approval.
> Run GitNexus `impact` (upstream) before editing any existing symbol and report the risk; never read `UNKNOWN` as safe.

**Goal:** On `/app/reports` (Tăng trọng & FCR, side sheet of a lot) the owner sees *every* feeding behind the number
(when, which meal, who fed, who approved, how much, at what price, trough photo), knows exactly what is still missing
to compute FCR and fixes it in one tap, and never has to "confirm" something the system already knows.

**Architecture:** Keep FCR server-computed (`FcrPolicy`, `FcrRepository`). Add one read endpoint for a lot's feed
records, link feed logs to the work task that produced them, derive feed completeness from the lot's feed tasks,
accept a lot-wide confirmation that covers later windows, guard feed prices against typos, and default the report
window to the last full-lot weigh round. Web: rebuild the side sheet's FCR part as a timestamped log.

**Tech stack:** Spring Boot (JdbcTemplate repositories), Flyway, OpenAPI in `docs/api`, React + React Query + Lingui
(`apps/web-admin`).

## Findings this plan fixes (verified on dev, lot "Brahman lai · 20/11", 2026-11-30)

1. **No record list.** The card shows "Lần ghi cho ăn 3" but no API returns a lot's feed logs. `GET /reports/feeding`
   is farm-wide, has no lot filter, no feed name per row, no worker/approver, no task link.
2. **Wrong person on the record.** `FeedChecks.settle` creates the log when the owner *approves*; `created_by` is the
   approver (Nguyễn Minh An), not the worker who fed (Trần Quốc Bảo). The task id is only in the note/idempotency key.
3. **"Bạn chưa xác nhận đã ghi đủ thức ăn" is a trap.** `FcrRepository` requires a confirmation with *exactly* the
   window's `period_from`/`period_to`; the default window ends today, so a confirmation is stale the next day. The
   lot's feeding is planned as work tasks (3 accepted, 13 open), and `feeding_schedules` is empty, so
   `INCOMPLETE_SCHEDULE_OCCURRENCES` checks nothing. The system already knows which feedings happened.
4. **FCR can never show.** The out-weight must be a weigh-in *on the window's end day* (today) and the lot has no
   weigh-in at all; the action "Giao cân cả lô" only opens `/app/tasks`.
5. **Price typo flows into money.** Feed type "Cám hỗn hợp tăng trọng" reference price is 3,127,888 đ/bao (25 kg ≈
   125,000 đ/kg); the first log used 312,500. Three logs carry the bad price, so "Giá trung bình 81.802 đ/kg" and
   "Tiền thức ăn 26.585.604 đ" are about 10× too high. Nothing warned when the price was saved.
6. **Duplicated / unexplained numbers.** "Thức ăn đã ghi 325 kg" and "Quy ra kg 325 kg" show the same thing; today's
   feeding (30/11 06:59) is silently left out (the window ends at today 00:00).
7. **Lot of a feed task.** Some feed tasks have `work_task_specs.production_batch_id = NULL` (barn subject); the lot is
   resolved at settle time (`FeedChecks.meal`). Any task↔lot query must resolve the lot the same way.

## Global constraints

- FCR stays exact (`FcrPolicy` unchanged): feed kg / gain kg over [from, to) with boundary weigh-ins on the boundary
  days. Do not interpolate weights or accept weigh-ins on other days.
- Money is a record (see memory: money = record only): logs keep the unit price they were saved with; correcting a
  price creates replacement logs through the existing replace path, never silent updates.
- Owner-only reads/writes; BOLA by `X-Farm-Id` on every query; `@RateLimit` on new endpoints.
- UI rules: iOS grouped panels, 52–56 px aligned rows, status = dot + coloured text (no tinted chips), no hint lines,
  no emoji, Lingui `t` with plain variables, placeholders "Nhập/Chọn/Tìm …", custom `Tooltip` on icon buttons.

## Tasks

### Backend

- [ ] **B1 – Migration V2xx `daily_feed_logs` provenance** (take the next free version at the time of work).
  Add `work_task_id UUID NULL` (FK `(farm_id, work_task_id)` → `work_tasks`) and `fed_by UUID NULL` (FK users).
  Backfill: for logs whose note starts with `Việc cho ăn đã duyệt` match the feed spec with the same farm, the same
  resolved lot and `handed_in_at = fed_at`; set `work_task_id` and `fed_by` = the user of `handed_in_by`'s membership.
  Leave unmatched rows NULL (count them in the migration log). Index `(farm_id, production_batch_id, fed_at)`.
- [ ] **B2 – Write provenance going forward.** `FeedChecks.settle` passes the task id and the worker (`handedInBy`
  → user) into `FeedService.createLog`; manual logs keep `fed_by = created_by`. Test: accepting a feed task stores
  `work_task_id`, `fed_by` = worker, `created_by` = approver.
- [ ] **B3 – `GET /production-batches/{id}/feed-logs?from&to` (owner, `@RateLimit` 60/min actor-scoped).** Rows,
  newest first, ACTIVE and VOIDED: `id, fedAt, scheduledAt` (task slot), `meal` (`MORNING|AFTERNOON|OTHER` from the
  task's plan slot / hour), `feedTypeId, feedTypeName, quantity, unit, quantityKg, unitPrice, costAmount,
  workTaskId, fedByName, approvedByName` (task `decided_by`, else `created_by`), `trough` (`EMPTY|LEFT|null` from
  `lot_feed_troughs` by task), `photoCount` (task evidence), `source` (`TASK|MANUAL`), `status, voidReason`,
  `inFcrWindow` (true when `from ≤ fedAt < to`). Plus totals per feed type. Contract in
  `docs/api/openapi-farm-reports-v1.yaml`; regenerate web types with `pnpm gen:api` but keep unrelated generated files.
- [ ] **B4 – Feed completeness from tasks.** In `FcrRepository.evidence`, list the lot's feed tasks scheduled in
  [from, to) (lot resolved as in `FeedChecks.meal`). Feed is *complete* when every such task is `ACCEPTED` or
  `CANCELLED` and has a log. Replace `FEED_NOT_CONFIRMED` with **`FEED_TASKS_OPEN`** (+ the open tasks: id,
  scheduledAt, assignee, state) whenever the lot has feed tasks in the window; keep `FEED_NOT_CONFIRMED` only for
  windows with manual logs and no tasks. Keep `INCOMPLETE_SCHEDULE_OCCURRENCES` for legacy `feeding_schedules`.
  Expose the open tasks in `FcrBasis` (`openFeedTasks`). Update `phase1d-fcr-contract.md`.
- [ ] **B5 – Lot-wide confirmation.** A confirmation `[lotStart, X)` satisfies any window `[a, b)` with
  `lotStart ≤ a < b ≤ X` (still invalidated by any log change inside it, via `batch_feed_revisions`). Endpoint body
  unchanged; the web sends `from = lot start`. Test: confirm once, read a shorter window → no `FEED_NOT_CONFIRMED`;
  add a log inside → reason returns.
- [ ] **B6 – Price guard.** `PATCH /feed-types/{id}` (and medication price, same pattern): when the new reference
  price is > 3× or < ⅓ of the previous one, refuse with `409 PRICE_JUMP_UNCONFIRMED` unless the body carries
  `confirmPriceJump: true`. Add `POST /feed-types/{id}/reprice-logs {from, to, unitPrice, reason}` that replaces every
  ACTIVE log of that type in the range with the new price through the existing replace logic (one revision bump, one
  audit entry per log). Tests for both.
- [ ] **B7 – Weigh window helper.** `GET /production-batches/{id}/weigh-rounds` → days on which ≥ 80% of the lot's
  animals present that day were weighed (intake day included), newest first, each with weighed/present counts. Same
  rule as `reportModel.weighRounds` (move it server-side; the web keeps no copy).

### Web (`apps/web-admin/src/modules/tenant/reports`)

- [ ] **W1 – Default window = last full weigh round.** The side sheet's FCR window is `[intake/previous round,
  last round + 1 day)` from B7. If the lot has no round after intake, show the single missing item "Chưa cân cả lô
  sau khi nhập" (W3). Period menu keeps "Từ đầu lô" and "30 ngày qua".
- [ ] **W2 – FCR block.** One grouped panel: FCR (big number or "—"), "Thức ăn" kg, "Tăng trọng" kg, "Tiền thức ăn /
  kg tăng". Remove the duplicate "Quy ra kg" row and the "kg thức ăn cho 1 kg tăng trọng" hint (put it in a
  `Tooltip` on the FCR label).
- [ ] **W3 – "Còn thiếu" list, one action each, exact words:**
  - `FEED_TASKS_OPEN` → one row per open task: "Cho ăn {dd/MM} {sáng|chiều} · {assignee}" + state dot
    (Chưa làm / Chờ duyệt / Trễ) → opens `/app/approvals?id=` or the task.
  - `MISSING_BOUNDARY_WEIGHT` → "Chưa cân: {codes}" → **"Giao cân cả lô"** opens the standard `PlanTaskSheet`
    prefilled (lot, Cập nhật thông số / cân, all animals, today), not `/app/tasks`.
  - `FEED_NOT_CONFIRMED` (manual-only lots) → "Bạn tự ghi thức ăn cho lô này; xác nhận đã ghi đủ tới {dd/MM}" →
    confirm dialog that confirms from lot start (B5).
  - Price outlier (W5) → "Giá {feed} lệch {n}× so với lần trước" → "Sửa giá".
- [ ] **W4 – "Các lần cho ăn" log (B3).** Grouped by day, newest first; each 56 px row: time · meal | feed name |
  "{bags} bao · {kg} kg" | cost. Second line: "{fedByName} cho ăn · {approvedByName} duyệt · Máng {hết|còn}".
  Rows not in the FCR window sit under "Chưa tính vào FCR" (e.g. today). Voided rows struck through with the reason.
  Tap a row → side sheet: photos (bag, trough), task link, price, "Sửa giá"/"Huỷ bản ghi" (existing void/replace).
  Show the per-feed totals as the section footer. No separate counts row.
- [ ] **W5 – Price outliers.** A row whose unit price is > 3× or < ⅓ of the median of that feed type's prices in the
  lot gets a warning dot + "giá lạ"; the Kho price dialog shows the jump and requires the explicit confirm (B6).
  "Sửa giá" opens a dialog: new price per bag (placeholder "Nhập giá"), range defaulting to the outlier rows, reason
  → B6 reprice.
- [ ] **W6 – i18n/a11y.** Lingui extract; English in `en.po` for every new string; rows are buttons with labels;
  `pnpm exec tsc -p tsconfig.app.json --noEmit`, eslint on touched files, `pnpm i18n`.

## Verification (must report each with the real command and exit code)

- Core: new integration tests for B1–B7 in their own schema; `PlatformActivity`/`FeedCheck`/`TaskAcceptance`/
  `Fcr*` suites green. Name any pre-existing failure and prove it fails on HEAD too.
- Dev UAT (core :8090 rebuilt, web :5180): lot "Brahman lai · 20/11" shows its 4 feedings with Bảo as feeder and
  An as approver; today's feeding under "Chưa tính vào FCR"; "Còn thiếu" lists the open feed tasks and the missing
  weigh; the price outlier is flagged; after assigning and accepting a full-lot weigh the FCR number appears.
- Do **not** change the dev price data yourself; the owner decides the right price (finding 5).

## Out of scope

- Interpolating or tolerating weigh-ins on other days (FCR must stay exact).
- Mobile field app changes.
