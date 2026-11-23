# Bán bò · Giai đoạn 3: Phiếu xuất bán — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [x]`) syntax for tracking.

**Goal:** The sale ticket (phiếu xuất bán) carries what the owner agreed with the buyer (buyer, giá/kg, giờ tới lấy), belongs to one lot with at most one open ticket per lot, can be cancelled only while nothing is delivered and closed after a partial delivery, and its weigh-and-load task follows it (moved with the pickup time, called off with the ticket).

**Architecture:** Additive columns on `sale_plans` (`production_batch_id`, `buyer`, `price_per_kg`, `pickup_at`); `SalePlanService` derives the lot from the cows, enforces one open ticket per lot, guards cancel, adds close; `SaleWeighService` exposes the ticket's open weigh task so cancel/close/reschedule can cancel or move it through `WorkTaskLifecycleService`. Request records gain optional fields so today's web keeps working.

**Tech Stack:** Spring Boot, JdbcTemplate, Flyway; OpenAPI YAML + `pnpm gen:api` for web types.

**Spec:** `docs/superpowers/plans/2026-11-22-ban-bo.md` (L1, L3, L9) · sơ đồ https://claude.ai/artifact/TAak3dFcWqqnBRQeEHBhsF

## Global Constraints

- Mỗi lô chỉ **một phiếu đang mở** (PLANNED / PARTIALLY_SOLD). Một phiếu chỉ có bò của **một** lô (bò chưa thuộc lô nào thì phiếu không gắn lô, không bị giới hạn).
- Giá/kg là giá **đã deal**; tiền chỉ là số lưu lại.
- Huỷ phiếu **chỉ khi chưa giao con nào**; đã giao một phần thì **đóng phiếu** (con chưa giao → REMOVED, phiếu → COMPLETED).
- Huỷ / đóng phiếu → việc Cân & giao chưa nộp bị huỷ (không trừ điểm). Dời giờ tới lấy → việc chưa bắt đầu dời theo; đang làm thì không cho dời.
- Request mới chỉ **thêm trường tuỳ chọn**; web hiện tại không vỡ.
- GitNexus `impact` trước khi sửa; test trên `smartcattle-test-pg`; không commit.

## Tasks

### Task 1: Ticket fields and one lot per ticket
- [x] Migration `V226__sale_plan_ticket.sql`: `production_batch_id UUID NULL` (FK production_batches), `buyer VARCHAR(200)`, `price_per_kg NUMERIC CHECK(price_per_kg >= 0 AND scale(price_per_kg) <= 2)`, `pickup_at TIMESTAMP`; backfill `production_batch_id` where all a ticket's non-removed cows share one lot; `pickup_at` = `expected_sale_date + 06:00` for open tickets.
- [x] `CreateRequest` / `UpdateRequest` gain optional `buyer`, `pricePerKg`, `pickupAt`; `Header` / `Plan` return them plus `productionBatchId`. An item without its own expected price takes the ticket's `pricePerKg`.
- [x] `SalePlanService.create/replaceItems`: the cows' lots must be one (`SALE_PLAN_MIXED_LOTS` 400); another open ticket of that lot → 409 `SALE_PLAN_OPEN_EXISTS`.
- [x] Tests (`SalePlanIntegrationTest`): mixed lots refused; second open ticket for a lot refused, allowed again once the first is cancelled; fields round-trip.

### Task 2: Cancel only before delivery, close after
- [x] `cancel`: a ticket with a SOLD item → 409 ("Đã giao một phần: đóng phiếu").
- [x] `POST /sale-plans/{id}/close` `{expectedVersion, reason}`: PARTIALLY_SOLD only; non-sold items → REMOVED, status COMPLETED, audit `CLOSE`.
- [x] Tests: cancel refused after a partial sale; close completes it and frees the lot for a new ticket.

### Task 3: The weigh task follows the ticket
- [x] `SaleWeighRepository`: the ticket's open weigh task (PLANNED/IN_PROGRESS, not handed in).
- [x] Cancel / close → cancel that task with the ticket's reason (no late points).
- [x] Update with a new `pickupAt`: PLANNED task → its `scheduledAt` moves (keeping its length); IN_PROGRESS → 409 "Việc cân đang làm".
- [x] `give` (hand out the weigh task) schedules it at `pickupAt` when set.
- [x] Tests (`SaleTransactionIntegrationTest` or a new `SaleTicketIntegrationTest`): cancel calls off the task; reschedule moves it; reschedule while in progress refused.

### Task 4: Contract
- [x] `docs/api/openapi-*.yaml` for sale plans: new fields, `close`, error codes; `pnpm gen:api` (keep only the sale-plans file, restore unrelated regenerated files as in phase 1).

## Kết quả (2026-11-22)

Xong 4 task. Test mới trong `SalePlanIntegrationTest`: `aTicketCarriesTheDealAndBelongsToOneLot`, `aTicketWithADeliveryIsClosedNotCancelled`, `theWeighTaskFollowsTheTicket`, `aWeighingUnderWayKeepsItsTime`, `aWeighTaskWithoutATimeStartsWhenTheBuyerComes` (18/18 xanh). Hồi quy 243 test / 24 lớp xanh (sale, acceptance, exit, agent proposal, business tool). Áp dev: sao lưu `dev_before_V226_2026-11-22.dump`, V226 chạy, API + web + app không lỗi.

Ghi chú khi làm:
- Mã lỗi theo `ErrorCode` có sẵn: lô trộn → `INVALID_INPUT` 400 ("A sale ticket takes the cows of one lot"), lô đã có phiếu mở → `CONFLICT` 409; không thêm mã mới.
- `CreateRequest`/`UpdateRequest` giữ constructor cũ (công cụ tác tử `SalePlanActionTool` và `ActionPayloadCodec` vẫn dựng bằng số tham số cũ).
- `WeighRequest.at` thành tuỳ chọn: bỏ trống thì việc cân bắt đầu lúc `pickupAt` của phiếu.
- Web types: chỉ giữ `sale-plans.ts`; các file sinh khác (agent, core, stock…) khác YAML của đồng đội, để việc riêng.
