# Barn overview — FE integration (2026-10-01)

Base path `/api/v1`. Source of truth: [OpenAPI core](openapi-core-v1.yaml) (`GET /barns/overview`). Tests: `BarnOverviewIntegrationTest`. Screen: farm portal `/app/barns`, design canvas https://claude.ai/artifact/JChZ4szwARiAswdmpKQmQN.

## Database

No Flyway change. Read model over `barns`, `cattle`, `cattle_intake_records`, `growth_records`, `health_records` and `care_schedules`.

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

Barns come in creation order and include INACTIVE ones.

## Dev data

`infrastructure/postgres/seed-dev-barns.sql` (after `seed-dev.sql`): 7 barns (one inactive), 56 cattle with weekly weigh-ins over 8 weeks, health cases at every severity in the last 14 days, care schedules today, 3 cattle without a barn. Idempotent; times are relative to the current day.

## Not in this handoff

Barn layout setup (type, size, rows × slots, area per head) needs migration V67 — planned separately.
