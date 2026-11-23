# Bán bò · Giai đoạn 5: Mobile — màn Cân & giao bò — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** On the field app the ticket's Cân & giao bò runs on the cow-by-cow screen (CheckRunScreen), never the old one-weight-a-cow screen:
- the current cow on the card with its last numbers and skin set;
- scan or type the ear tag to take the cow in front of you;
- **Lên xe** opens the shared full readings form;
- two tiles: **Có dấu hiệu** (the same form, the usual urgent / isolation way) and **Không thấy** (Không thấy / Giữ lại / Lý do khác, with a note);
- one list with tabs Còn / Lên xe / Giữ lại;
- the last cow turns the footer into **Nộp**;
- no money anywhere.

**Architecture:**
- `CHECK_KINDS` gains `sell`, so `RunScreen` and `TaskRunScreen` route the sale run to `CheckRunScreen` (the task screen's "Cân & giao từng con" card leads there).
- `CheckRunScreen` gets a `sale` mode: title, footer label and icon (lucide `Truck`), tiles, skip reasons, tabs, row words.
- `checkRun.ts` adds the `boarded` outcome, `saleSplit` and `clock`.
- `TaskTarget.boardedAt` comes from the server (phase 4).

**Spec:** `docs/superpowers/plans/2026-11-22-ban-bo.md` §7 · sơ đồ https://claude.ai/artifact/TAak3dFcWqqnBRQeEHBhsF

## Global Constraints

- The user's rules in `apps/mobile-field/AGENTS.md` and `docs/architecture.md`: iOS type scale, lucide icons, no emoji, footer-pinned main action.
- Cows always carry full readings: Lên xe always goes through the full readings form (nhiệt, cân, tình trạng, 4 mặt + 2 ảnh AI).
- Tiền không hiện trên app nhân viên.

## Tasks

### Task 1: Run utilities
- [x] `checkRun.ts`: `CheckKind`/`CHECK_KINDS` + `sell`; `outcomeOf` → `boarded` first; `saleSplit(done)`; `clock(at)`.
- [x] `api/acceptance.api.ts`: `TaskTarget.boardedAt`.
- [x] Test `checkRun.test.ts`: boarded / held / kept / not found split, `clock`.

### Task 2: Sale mode of CheckRunScreen
- [x] Title "Cân & giao bò".
- [x] Footer "Lên xe" (Truck) → `/readings/[id]` with `forTaskId`.
- [x] Tiles Có dấu hiệu / Không thấy.
- [x] Skip reasons Không thấy con này (NOT_FOUND) / Giữ lại (OTHER) / Lý do khác (OTHER), sheet title "Không lên xe".
- [x] Tabs Còn / Lên xe / Giữ lại.
- [x] Rows: boarded → "Lên xe" + giờ; readings with signs → "Giữ lại" + "Có dấu hiệu · chờ duyệt"; skipped → Không thấy / Giữ lại + note.
- [x] `TaskRunScreen` card title "Cân & giao từng con"; `RunScreen` doc.

### Task 3: Checks
- [x] `pnpm run typecheck`, `pnpm test` (185 pass), `pnpm run lint` (0 errors; 2 old warnings in login screens), `pnpm i18n` + English for the 5 new strings, `pnpm i18n:check`.
- [x] Click through on web :8081 against dev: the run of "Lô thử bán" by demo.worker1 opens on Cân & giao bò.
