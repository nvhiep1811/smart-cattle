# Bán bò · Giai đoạn 6: Web — Xuất bán ở Việc hôm nay, icon xe, khối duyệt giao bò, danh sách phiếu — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [x]`) syntax for tracking.

**Goal:** The owner sells from where the day's work is given.
- **Việc hôm nay › Giao việc › Xuất bán** opens a ticket sheet:
  - the lot;
  - its cows with their latest readings, time and a block tag;
  - buyer, giá/kg, giờ tới lấy;
  - who weighs (default: the lot's keeper).
  Saving makes the ticket and hands out its Cân & giao bò.
- The run comes back in **Duyệt kết quả** as one **SaleReview** block. Each cow shows its full readings and glows while pending, with its tạm tính and withdrawal tag. The footer has **Làm lại** and **Xác nhận đã giao n con**, plus "giữ con còn lại cho đợt sau".
- Lots carry a truck icon with the pickup day while a ticket is open.
- **Lô nuôi › Xuất bán** becomes a read-only list of tickets.

**Architecture:**
- Backend: `GET /sale-plans/delivery?workTaskId=` finds a run's ticket for the review block.
- Web:
  - `api/tenant/sales.ts` + `useSales.ts` get the delivery calls;
  - new `approvals/components/SaleReview.tsx` is used by `ReviewPanel` when `taskType === 'sell'` (its footer replaces the generic one);
  - new `tasks/components/SaleTicketSheet.tsx` is opened from `TodayTasksPage` when the type picked is `sell`;
  - a `SaleMenuItem` sits next to `IntakeMenuItem` in both type menus;
  - `LotSalePage` is rewritten as a read-only list;
  - the truck mark lives in the lot list and the Việc hôm nay lot strip.

**Spec:** `docs/superpowers/plans/2026-11-22-ban-bo.md` §8 · sơ đồ https://claude.ai/artifact/TAak3dFcWqqnBRQeEHBhsF

## Global Constraints

- User UI rules (memory):
  - visual-first and low text: icons, numbers and colour tiles, text only in tooltips;
  - lucide icons, no emoji;
  - no AI-look accents (no coloured left bars);
  - dialog = green glass header band;
  - iOS grouped panels for side sheets;
  - radius scale: sheet 16 / card 12 / controls 8–10;
  - no pill stacks;
  - filters live in the round filter-icon menu;
  - hidden scrollbars;
  - SF font.
- Cows always carry full readings (nhiệt, cân, tình trạng, quét da) on every per-cow view.
- Money is record-only: tạm tính and totals as plain numbers; no cọc / nợ / payment states.
- `pnpm exec tsc -p tsconfig.app.json --noEmit`, eslint, Lingui extract/compile + English, `pnpm run i18n:check`.

## Tasks

### Task 1: Backend — the run's ticket
- [x] `SaleWeighRepository.planOfTask(farm, task)`; `SaleDeliveryService.ofTask(farm, task)` (404 when the task is no ticket's run).
- [x] `GET /sale-plans/delivery?workTaskId=`.
- [x] Contract + gen:api (sale-plans only).
- [x] Test in `TaskAcceptanceIntegrationTest`: the run's delivery found by its task.

### Task 2: Web API and hooks
- [x] `sales.ts`:
  - types `Delivery`, `DeliveryCow`;
  - `getDelivery(planId)`, `getDeliveryOfTask(taskId)`, `deliver(planId, {expectedVersion, keepRest, note})`;
  - `createSalePlan` gains `buyer`, `pricePerKg`, `pickupAt` (item price optional);
  - `giveWeighTask` with an optional `membershipId` and `at`.
- [x] `useSales.ts`: `useDelivery`, `useDeliveryOfTask`, `useDeliver` (invalidates reviews, sale plans, lots, cattle), `useCreateTicket` (create + hand out; a failed hand-out keeps the ticket and says so).

### Task 3: SaleReview in Duyệt kết quả
- [x] Summary row: n con lên xe · Σ kg · tạm tính · khách · giá/kg.
- [x] One row per cow: tag, outcome icon (Truck / TriangleAlert / SearchX / Hand), giờ lên xe, nhiệt, cân (+/− last), tình trạng, quét da (AI word), tạm tính, block tag "Còn phân rã đến dd/mm".
- [x] A pending row glows green (on the truck) or red (held). A row opens the cow's readings (`ReadingsReview`) in place.
- [x] Footer (only while SUBMITTED):
  - **Làm lại** (note, existing RETURN);
  - **Xác nhận đã giao n con** (disabled with a tooltip while any boarded cow is blocked);
  - a switch "Giữ con còn lại cho đợt sau" when some cows are not delivered.
- [x] `ReviewPanel`: the `sell` branch renders SaleReview and its own footer, not the generic evidence list or Đạt.

### Task 4: Xuất bán in Việc hôm nay
- [x] `SaleMenuItem` (Truck): open when a lot has cows and no open ticket, else closed with a tooltip.
- [x] `SaleTicketSheet` (Dialog, green band, PlanTaskSheet rows):
  - Lô (lots with cows, no open ticket);
  - Bò (all ticked; each row shows tag, nhiệt, cân, tình trạng, quét da of its last check + time, and a block tag);
  - Khách;
  - Giá/kg;
  - Giờ tới lấy (date + time);
  - Người cân (default: the lot's keeper);
  - footer **Giao cân & giao n con**.
- [x] `TodayTasksPage`: `giving.type === 'sell'` opens SaleTicketSheet.

### Task 5: Truck on lots
- [x] Lot list row and Việc hôm nay lot strip: a truck mark + pickup day while a ticket is open; colour by run state (chờ giao, Khách chưa tới, đang giao). Clicking opens Lô nuôi › Xuất bán on that ticket.

### Task 6: Lô nuôi › Xuất bán (read-only)
- [x] `LotSalePage` rewritten: tickets of the lot (or all), each row:
  - status;
  - khách;
  - giá/kg;
  - n/m con;
  - giờ tới lấy;
  - run state;
  - Σ tạm tính or sold total.
  A ticket opens its delivery view (read-only cows with full readings). Actions on an open ticket: Dời giờ, Đóng phiếu (partly delivered), Huỷ phiếu (nothing delivered), Giao cân lại (no live run).

### Task 7: Checks and dev
- [x] tsc, eslint, i18n (+ English), Playwright smoke at 1728×996 on dev (Việc hôm nay, Duyệt kết quả, Lô nuôi › Xuất bán).
