# Bán bò · Giai đoạn 4: Cân & giao bò, Khách chưa tới, Tạm tính, Xác nhận đã giao — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [x]`) syntax for tracking.

**Goal:** The ticket's weigh-and-load task is done cow by cow with each cow's full readings (nhiệt, cân, tình trạng, quét da). A healthy cow goes on the truck (Lên xe, its time taken then). A cow showing signs is held and goes the usual readings way. A cow can also be kept back (Giữ lại, with why) or not found (Không thấy). The owner sees the run with its tạm tính and confirms the delivery in one step: ① the withdrawal check at each cow's boarding time, ② the readings accepted into each cow's record at the time measured, ③ the sale at the accepted kg × the agreed price, each cow sold at the time it boarded, ④ the cows left out of the delivery removed from the ticket, or kept for a later run. A buyer who never came costs the worker nothing.

**Architecture:**
- The weigh task (spec type `sell`) joins `TaskTargetService.BY_COW`. Each cow is a readings ticket sent with `forTaskId`. When that ticket is not flagged, `ReadingReviewService.handIn` marks the cow's row `boarded_at = now`.
- The tickets of boarded cows are grouped: they are not notified one by one, are hidden from the review queue, and cannot be reviewed alone.
- The sell task is never auto-accepted. It waits as SUBMITTED until the delivery is confirmed. `RETURN` (Làm lại) is the only plain review allowed: it voids the boarded and skipped rows and their tickets, so the worker does them again.
- A new public acceptance API `SaleRun` (operations.acceptance) gives the sales domain the run's cows and accepts it inside the delivery transaction.
- `SaleDeliveryService` (sales) builds the delivery view (tạm tính) and confirms it. Shared sale logic is reused through a new `SaleTransactionService.deliver` (MANDATORY), where each line has its own sold time.

**Tech Stack:** Spring Boot (JDK 25), JdbcTemplate, Flyway V227; OpenAPI + gen:api (sale-plans only).

**Spec:** `docs/superpowers/plans/2026-11-22-ban-bo.md` §6 (4.1–4.4) · sơ đồ https://claude.ai/artifact/TAak3dFcWqqnBRQeEHBhsF

## Global Constraints

- Bò luôn đi kèm **đủ thông số**: mỗi con là một phiếu Cập nhật thông số đầy đủ (nhiệt, cân, tình trạng, 4 mặt + 2 ảnh AI), không chỉ kg + ảnh.
- Tiền chỉ là số lưu lại: tạm tính = kg chờ duyệt × giá/kg (giá của con, không có thì giá phiếu); không cọc, không nợ.
- Thứ tự giao: ① kiểm phân rã → ② duyệt thông số vào hồ sơ → ③ ghi bán → ④ bò SOLD, rời lô; trong **một** transaction. Có con bị chặn thì không ghi gì.
- Giờ bán từng con = `boarded_at` của con đó (server tự lấy lúc phiếu thông số con đó nộp lành), không ai nhập.
- Việc Cân & giao không bao giờ bị trừ điểm trễ; qua hết ngày hẹn mà chưa nộp → tự **Miễn tính trễ · Khách chưa tới** + chuông cho chủ trại (một lần).
- GitNexus impact trước khi sửa; test trên `smartcattle-test-pg`; sao lưu dev trước migration; không commit.

## Findings that shape it (read 2026-11-22)

- `TaskTargetService.record` for BY_COW: `ok` only for herdcheck; skip needs a reason (`NOT_FOUND|SICK|OTHER`) and a note. `requireOpenFor` / `linkReadings` already tie a cow's readings ticket to work done cow by cow.
- `ReadingReviewService.handIn` computes `flagged` (any signal). Plain readings are held until accepted. `accepted()` writes the health record and the weigh-in at `measured_at` and gives +1.
- `TaskReviewService.handIn` auto-accepts BY_COW work whose cows have their own reviews (`ownReviews`). `review()` handles ACCEPT/RETURN generically.
- `WorkTaskLifecycleService.cancel` refuses handed-in work (`awaitingReview`), so a voided ticket needs an internal cancel.
- `SaleTransactionService.confirm` uses one `soldAt` for every line (chronology, withdrawal, `closeAt`). `cattle_sale_items` has no time of its own, and reports read `sale_transactions.sold_at` (left as is: the header gets the last boarding time).
- `WorkerPointsRepository.late` charges any assigned open work past due. `late_excuse_reason` CHECK allows WEATHER/CALVING/EMERGENCY/EARLIER_WORK/OTHER.
- `LotKeeperRepository.on(farm, lot, date)` lists a lot's keepers, primary first.
- Web `PLAN_TYPES` has no `sell`: sell work only comes from a ticket.

---

### Task 1: Migration V227

- [x] `V227__sale_run.sql`:
  - `work_task_targets.boarded_at TIMESTAMP` (a cow on the truck of a sale run);
  - `cattle_sale_items.sold_at TIMESTAMP` (the cow's own time, NULL = the sale's);
  - late excuse reason CHECK adds `BUYER_LATE` (drop and re-add the column check; keep `work_task_specs_late_excuse`).
- [x] No backfill (dev has no sale run).

### Task 2: The sale run is done cow by cow

**Files:**
- `TaskTargetService` (BY_COW gains `sell`);
- `TaskTargetRepository` (`board`, `voidDone`, `list` returns `boardedAt`);
- `AcceptanceDtos.Target` (+`boardedAt` last);
- `ReadingReviewService.handIn` / `handedIn`;
- `AcceptanceService.attachSaleWeigh` (evidence: none required);
- `TaskReviewService` (`handIn`: sell never auto; MISSING check for sell; `review`: ACCEPT on sell → 409, review of a grouped ticket → 409, RETURN on sell → `SaleRun.redo`);
- `AcceptanceRepository.queue` (hide grouped tickets);
- new `SaleRun` (public API);
- `WorkTaskLifecycleService.cancelVoided` (MANDATORY, no version or key: a voided ticket).

- [x] Failing test `aSaleRunTakesEachCowsFullReadings` (`SaleDeliveryIntegrationTest`, new class):
  - ticket of 3 cows → weigh task given;
  - worker starts it;
  - cow 1 readings (healthy, full set) with forTaskId → row boarded;
  - cow 2 readings with signs → row done, not boarded;
  - cow 3 skipped NOT_FOUND;
  - hand in → SUBMITTED (not accepted);
  - the queue lists the sell task, not cow 1's ticket (cow 2's ticket stays listed);
  - reviewing cow 1's ticket alone → 409;
  - ACCEPT on the sell task → 409.
- [x] Implement:
  - `board` runs only for a `sell` task and only when not flagged;
  - a boarded ticket's `handedIn` does not notify;
  - `Target.boardedAt`.
- [x] Test `makingTheRunAgainVoidsItsTickets`: RETURN the sell task with a note → cow 1 and cow 3 rows are open again, cow 1's old ticket is CANCELLED with its readings REJECTED, cow 2 stays done; the worker records cow 1 again.

### Task 3: Hand-out defaults and Khách chưa tới

**Files:**
- `SaleWeighService.give` (membership optional → the lot's primary keeper on the pickup day, else 400);
- `SaleWeighDtos.WeighRequest`;
- `WorkerPointsRepository.late` (skip a weigh task of a sale ticket) + `buyerLate(now, limit)`;
- `WorkerPointsService.markBuyerLate`;
- `LatePointsScheduler`;
- `WorkReviewNotifications.buyerLate` + repository;
- `EXCUSES` map.

- [x] Failing test `aBuyerWhoNeverCameCostsTheWorkerNothing`:
  - weigh task due yesterday, not handed in;
  - `chargeLate(now)` writes no line for it;
  - `markBuyerLate(now)` excuses it `BUYER_LATE` once and rings the owner once (a second pass changes nothing).
- [x] Test `theWeighingGoesToTheLotsKeeperByDefault`.

### Task 4: Delivery view (tạm tính) and Xác nhận đã giao

**Files:**
- new `sales/service/SaleDeliveryService`, `sales/dto/SaleDeliveryDtos`;
- `SaleTransactionService.deliver` (MANDATORY);
- `SaleTransactionRepository.insert` (per-line `sold_at`);
- `SalePlanRepository.removeLeft`;
- `SalePlanController` (`GET /sale-plans/{id}/delivery`, `POST /sale-plans/{id}/deliveries`).

- [x] `GET …/delivery` (owner): the weigh task (id, status, review state, scheduledAt, `buyerLate`), each cow of the ticket:
  - outcome `LEFT|BOARDED|HELD|KEPT|NOT_FOUND`;
  - boardedAt, note, readings ticket id and its full `Readings`;
  - price/kg, amount = kg × price (BOARDED only);
  - withdrawal clearance at boarding (safe / code / clearAt).
  Plus totals (boarded n, kg, amount).
- [x] `POST …/deliveries {expectedVersion, keepRest}` (owner, Idempotency-Key):
  - the ticket is open, its run is handed in, at least one cow boarded, each boarded cow has a price;
  - ① `withdrawal.requireClearForSale(cow, boardedAt)` for each;
  - ② `SaleRun.accept` (each boarded ticket accepted as by the owner + the sell task accepted);
  - ③ `deliver`: lines = accepted kg × price, each line's `sold_at` = boardedAt, the header `sold_at` = the last boarding time, buyer = ticket buyer; chronology per cow at its time; `markSold`, `closeAt`, plan items SOLD, `completeIfEmpty` → `LotWorkAfterExit`;
  - ④ keepRest=false: cows not sold leave the ticket (REMOVED) and it is COMPLETED; keepRest=true: it stays PARTIALLY_SOLD for a later run;
  - audit `DELIVER`.
- [x] Tests:
  - `aDeliveryWritesReadingsThenSellsEachCowAtItsBoardingTime` (health record + weigh-in at measured time, sale line kg = readings kg, `sold_at` per cow, cattle SOLD, ticket COMPLETED, held cow REMOVED);
  - `aCowStillInWithdrawalStopsTheWholeDelivery` (nothing written, tickets still SUBMITTED);
  - `aDeliveryCanKeepTheRestForLater`;
  - `theDeliveryViewShowsTheProvisionalTotal`.

### Task 5: Contract and regression

- [x] `openapi-sale-plans-v1.yaml`: `WeighRequest.membershipId` optional, `/sale-plans/{id}/delivery`, `/sale-plans/{id}/deliveries`, schemas.
- [x] `openapi-task-acceptance-v1.yaml`: `Target.boardedAt`.
- [x] gen:api (keep `sale-plans.ts` and `task-acceptance.ts`).
- [x] Regression of sale, acceptance, readings, points and agent classes.
- [x] Dev: backup, rebuild, V227, smoke.

## Kết quả (2026-11-22)

Xong 5 task. Test mới (trong `TaskAcceptanceIntegrationTest`, vì bộ dựng thông số đủ (ảnh 4 mặt, quét AI giả lập) nằm ở đó; không tạo lớp `SaleDeliveryIntegrationTest`):
- `aSaleRunTakesEachCowsFullReadings`, `makingTheRunAgainVoidsItsTickets`;
- `aBuyerWhoNeverCameCostsTheWorkerNothing`, `theWeighingGoesToTheLotsKeeperByDefault`;
- `theDeliveryViewShowsEachCowsReadingsAndTheProvisionalTotal`, `aDeliveryWritesReadingsThenSellsEachCowAtItsBoardingTime`, `aCowStillInWithdrawalStopsTheWholeDelivery`, `aDeliveryCanKeepTheRestForALaterRun`;
- `SalePlanIntegrationTest.aWeighTaskWithoutATimeStartsWhenTheBuyerComes`.

Hồi quy rộng 755 test / 112 lớp: chỉ 1 lỗi là test cũ `LotEconomicsIntegrationTest` còn gõ cân từng con — đã sửa theo luồng mới (cân lẻ bị từ chối 400), chạy lại xanh. Áp dev: sao lưu `dev_before_V227_2026-11-22.dump`, V227 chạy.

Ghi chú khi làm:
- `cattle_sale_items` bất biến sau khi ghi (trigger), nên giờ bán từng con được ghi ngay lúc insert (`insert(..., soldAt)`), không update sau.
- Text block Java bỏ khoảng trắng cuối dòng: chỗ nối `ORDER BY` phải để trong chuỗi thường.
- Thêm cho web (giai đoạn 6): `GET /sale-plans/delivery?workTaskId=`, `GET /sale-plans/candidates?productionBatchId=&at=`, `LastCheck.healthy`.
- Còn mở: chủ trại bán bò bằng phiếu bán thường (preview/confirm) khi phiếu xuất bán đang có việc cân mở thì việc cân chưa tự huỷ — để ý ở giai đoạn sau.
