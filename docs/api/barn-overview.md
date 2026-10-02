# Barn overview and barn setup — FE integration (2026-10-01)

Base path `/api/v1`. Source of truth: [OpenAPI core](openapi-core-v1.yaml) (`GET /barns/overview`). Tests: `BarnOverviewIntegrationTest`. Screen: farm portal `/app/barns`, design canvas https://claude.ai/artifact/JChZ4szwARiAswdmpKQmQN.

## Database

The overview is a read model over `barns`, `cattle`, `cattle_intake_records`, `growth_records`, `health_records` and `care_schedules`. Barn setup adds `V67__barn_layout.sql`: `purpose`, `layout_type` (default `GROUP`), `length_m`, `width_m`, `row_count`, `slots_per_row`, with checks that size comes as a pair and that tie-stall / pen barns hold exactly `row_count × slots_per_row`. Existing barns become group housing with no size.

## Request

`GET /barns/overview?days=14` with `X-Farm-Id`. Owners and field workers of the farm (403 otherwise). `days` is 1–90, default 14; out of range gives 400.

## Response

| Field | Meaning |
| --- | --- |
| `today`, `healthFrom` | Business day in Asia/Ho_Chi_Minh and the first day of the health window. |
| `farm.barnCount`, `capacity`, `occupancy` | Active barns only. |
| `farm.attentionSevere`, `attentionModerate` | Active cattle (with or without a barn) whose worst health record in the window is SEVERE or MODERATE. MILD never flags. |
| `farm.unassignedCount`, `unassignedCodes` | Active cattle without a barn; the first 5 codes in code order. |
| `farm.dailyGainKg`, `previousDailyGainKg` | Mean over animals weighed on at least two different days in the last 30 days (and the 30 before) of (last − first) / days. `null` without data. |
| `farm.weeklyGain` | 8 weeks ending today; each the mean per-weigh-in gain the cattle growth history shows (intake counts as the first weigh-in), `null` for a week without weigh-ins. |
| `barns[].attention` | Active cattle in the barn with a MODERATE or SEVERE record in the window, worst first, then by code. |
| `barns[].caseCount`, `severeCaseCount` | Every health record in the window (MILD too) for cattle now in the barn. |
| `barns[].averageWeightKg`, `lastWeighedAt` | Mean of each animal's latest weigh-in, else its intake weight; the latest weigh-in time (intake excluded). |
| `barns[].careDueToday` | Today's PLANNED or IN_PROGRESS care schedules for the barn or for cattle in it. |
| `barns[].layout` | The barn setup below; draw tie-stall and pen barns as `rowCount` rows of `slotsPerRow`. |

Barns come in creation order and include INACTIVE ones.

## Barn setup (owner only)

`POST /barns` and `PATCH /barns/{id}` accept `layout`:

```json
{ "name": "Chuồng D - Bò sinh sản",
  "layout": { "purpose": "BREEDING", "layoutType": "TIE_STALL", "lengthM": 20, "widthM": 10, "rowCount": 2, "slotsPerRow": 10 } }
```

- `GROUP` (nhốt chung): `capacity` is required; no `rowCount` / `slotsPerRow`.
- `TIE_STALL` (buộc cố định) and `PEN` (chia ô riêng): capacity is `rowCount × slotsPerRow`; omit it or send the same number, anything else is 400.
- `lengthM` and `widthM` go together or not at all (400).
- On `PATCH`, `layout` replaces the whole setup; an omitted `capacity` keeps the current one unless a new slotted layout derives it. Capacity below the cattle in the barn stays 409. Every barn response now carries `layout`; old clients that send only `name`/`capacity` keep working (GROUP).
- `GET /barns/area-norms` → `[{purpose, areaPerHeadM2}]`, owners and workers. Configured under `app.barns.area-per-head.*` (placeholder values: FATTENING 4.5, YOUNG_STOCK 3.5, WEANED_CALF 2.5, BREEDING 5, PRE_SALE 4, ISOLATION 6, OTHER 4.5 m²) until a livestock adviser confirms them. The UI warns, but does not block, when capacity exceeds area ÷ norm.
- Mobile sync projections are unchanged in this release.

Tests: `BarnLayoutIntegrationTest`.

## Dev data

`infrastructure/postgres/seed-dev-barns.sql` (after `seed-dev.sql`, database at V67+): 7 barns (one inactive; C, D and the isolation barn set up as pens or tie stalls), 56 cattle with weekly weigh-ins over 8 weeks, health cases at every severity in the last 14 days, care schedules today, 3 cattle without a barn. Idempotent; times are relative to the current day.

## Not in this handoff

Placing each animal in a specific slot (barn slots table, `cattle.slot_id`, the move-cattle screen and mobile).
