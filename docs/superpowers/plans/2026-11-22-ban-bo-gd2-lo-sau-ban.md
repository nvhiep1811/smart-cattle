# Bán bò · Giai đoạn 2: Lô sau bán và Quá hạn phương pháp — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A lot's care work follows its cows: an ended lot gets no more work and its handed-out work not started is called off (no late points); a lot that lost some cows gets its handed-out work redone for the cows left; a lot past its method's last day keeps its daily care ("Quá hạn phương pháp") until the last cow leaves.

**Architecture:** `CarePlanDayService.build` (the day's items of every lot's plan) skips lots that are not running and, past a plan's last day, keeps only the daily care of the last day. A sale or an exit that empties or shrinks a lot runs `PlanHandOutService.dropAll` / `redo` after its transaction commits (the hand-out is not transactional by design: each item is its own command), the way an intake hands out a new lot's plan. `LotCompletion.completeIfEmpty` says whether the lot ended.

**Tech Stack:** Spring Boot (JDK 25), JdbcTemplate, TransactionSynchronization; React + Lingui (labels).

**Spec:** `docs/superpowers/plans/2026-11-22-ban-bo.md` (L13, L14) · sơ đồ https://claude.ai/artifact/TAak3dFcWqqnBRQeEHBhsF

## Global Constraints

- Chủ trại **sửa lịch** → đổi tên phương pháp (luật cũ, không đụng). Lô **tự qua ngày cuối** mà còn bò → "Quá hạn phương pháp": lặp **việc hằng ngày** của ngày cuối (cho ăn, cho uống, dọn chuồng), không lặp tiêm phòng, tẩy giun, kiểm tra, mốc; **không đổi tên** phương pháp.
- Việc đã huỷ không bị trừ điểm trễ (`WorkerPointsRepository` chỉ tính `PLANNED`/`IN_PROGRESS`).
- Trước khi sửa một hàm: GitNexus `impact`; `UNKNOWN` thì xác nhận bằng tìm chữ.
- Test trên `smartcattle-test-pg` (withenv `--testdb`, Redis 6380, JDK 25). Không commit.

## Findings that shape it (read 2026-11-22)

- `CarePlanRepository.PLANS` lists every lot's plan, ended lots included; `CarePlanDayService.build` only checks the plan's day range. So an ended lot keeps producing day items, and the keepers' hand-out keeps giving its work.
- `CatalogService.completeIfEmpty` only flips the lot to COMPLETED.
- `PlanHandOutService` is not transactional (each item its own command, `guard.authorize(farm, true)`); `IntakeAcceptance.open` runs `handOut.run` in `afterCommit`.
- Callers of `completeIfEmpty`: `SaleTransactionService.confirm`, `CattleExitService.exit` and `exitByWork` (cull/death accepted).

---

### Task 1: An ended lot gets no day work

**Files:** Modify `operations/careplan/CarePlanDayService.java` (`build`), `operations/careplan/CarePlanDayRepository.java` (new `running`). Test: `TaskAcceptanceIntegrationTest`.

- [x] Step 0: impact `build`, `CarePlanDayRepository`.
- [x] Step 1: failing test `anEndedLotGetsNoMoreDayWork`: lot with plan + 2 cows → today's items include its feed; set the lot COMPLETED (`update production_batches set status='COMPLETED'`) → today's items have none of that lot.
- [x] Step 2: run → FAIL (items still listed).
- [x] Step 3: `CarePlanDayRepository.running(farm, batch)`: `SELECT EXISTS(SELECT 1 FROM production_batches WHERE farm_id=? AND id=? AND status='ACTIVE')`; in `build`, `if (!repo.running(farm, p.productionBatchId())) continue;` before reading the lot.
- [x] Step 4: run the class → PASS.

### Task 2: A sale or exit that ends or shrinks a lot redoes its handed-out work

**Files:** Modify `catalog/api/LotCompletion.java` + `catalog/service/CatalogService.java` (`completeIfEmpty` returns `boolean`), `sales/service/SaleTransactionService.java`, `sales/service/CattleExitService.java`. Create `operations/careplan/LotWorkAfterExit.java` (public API, `@Component`): `void afterCommit(UUID farm, UUID lot, boolean ended)` → registers a `TransactionSynchronization` whose `afterCommit` calls `handOut.dropAll(farm, lot)` when ended, else `handOut.redo(farm, lot, (d, s) -> true)`; failures are logged, never thrown (the sale is done). Test: `TaskAcceptanceIntegrationTest`.

- [x] Step 0: impact `completeIfEmpty`, `dropAll`, `redo`.
- [x] Step 1: failing test `sellingALotsCowsCallsOffOrRedoesItsHandedOutWork`: lot with plan, 2 cows, keepers (hand-out a week) → sell 1 cow (`/sale-transactions/preview` + `/confirm`) → the lot's handed-out work not started is re-issued for 1 cow (note says "1 con"), none charged; sell the other → lot COMPLETED, its handed-out work not started CANCELLED with "Lô đã bán hết".
- [x] Step 2: run → FAIL.
- [x] Step 3: implement; `PlanHandOutService.SOLD_OUT = "Lô đã bán hết"` as the call-off reason (`dropAll(farm, batch, why)` overload).
- [x] Step 4: run `TaskAcceptanceIntegrationTest,SaleTransactionIntegrationTest,CattleExitIntegrationTest,HealthCaseIntegrationTest` → PASS.

### Task 3: Quá hạn phương pháp

**Files:** Modify `CarePlanDayService.build`; web `apps/web-admin/src/modules/tenant/lots/pages/LotPlanPage.tsx` (labels at the `day > lengthDays` branches). Test: `TaskAcceptanceIntegrationTest`.

- [x] Step 1: failing test `aLotPastItsMethodKeepsItsDailyCareOnly`: plan of 10 days started 12 days ago (feed daily 1–10, vacc day 10), lot with cows → today's items: the feed (day 12), no vacc.
- [x] Step 2: run → FAIL (no items past the last day).
- [x] Step 3: in `build`, when `day > p.lengthDays()` and the lot runs: keep tasks `t` with `TaskTaxonomy.ofPlanTask(kind, title, type)` ∈ `{feed, water, clean}` and `t.on(p.lengthDays())`; draft them with the real `day`.
- [x] Step 4: web labels: "Đã hết lịch" / "· đã xong" / "Lịch này đã qua hết." → `t\`Quá hạn phương pháp\`` (and the lot list line `t\`${name} · quá hạn phương pháp\``); i18n.
- [x] Step 5: run class + web checks → PASS. Apply dev with backup.

## Kết quả (2026-11-22)

Xong 3 task. Test mới: `anEndedLotGetsNoMoreDayWork`, `sellingALotsCowsRedoesThenCallsOffItsHandedOutWork`, `aLotPastItsMethodKeepsItsDailyCareOnly` (đỏ trước, xanh sau). Hồi quy rộng 414 test / 34 lớp xanh. Áp dev (không migration), sao lưu `dev_before_phase2_2026-11-22.dump`, API + web + app không lỗi.

Ghi chú khi làm: việc bị huỷ được gỡ liên kết lịch (`plan_date` về rỗng) nên test kiểm theo mã việc; danh sách dọn của `TaskAcceptanceIntegrationTest` thêm các bảng bán bò.
