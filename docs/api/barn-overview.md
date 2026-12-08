# Barn overview, barn setup and slots — FE integration (2026-10-02)

Base path `/api/v1`. Source of truth: [OpenAPI core](openapi-core-v1.yaml) (`GET /barns/overview`). Tests: `BarnOverviewIntegrationTest`. Screen: farm portal `/app/barns`, design canvas https://claude.ai/artifact/JChZ4szwARiAswdmpKQmQN.

## Database

The overview is a read model over `barns`, `cattle`, `cattle_intake_records`, `growth_records`, `health_records` and `care_schedules`. Barn setup adds `V118__barn_layout.sql`: `purpose`, `layout_type` (default `GROUP`), `length_m`, `width_m`, `row_count`, `slots_per_row`, with checks that size comes as a pair and that tie-stall / pen barns hold exactly `row_count × slots_per_row`. Existing barns become group housing with no size.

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
| `barns[].occupiedSlots` | Slots active cattle stand in, ascending; empty for group housing. |
| `barns[].lotId` | Active lot holding the barn, or null. |
| `barns[].intakePending` | True when a pending intake reserves the barn. |
| `barns[].attention[].slotNo` | The flagged animal's slot, `null` in group housing. |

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
- `GET /barns/area-norms` → `[{purpose, areaPerHeadM2}]`, owners and workers. Configured under `app.barns.area-per-head.*`. The UI warns, but does not block, when capacity exceeds area ÷ norm, and lengthens the barn (width kept) when the owner raises capacity past it.

### Area per head (m², whole barn floor incl. feeding/loafing)

| Purpose | m²/head | Basis |
| --- | --- | --- |
| FATTENING (vỗ béo) | 5 | Red Tractor 400–499 kg total 4.9, raised to TCVN 9121 adult 5 |
| YOUNG_STOCK (bò tơ) | 3.95 | Red Tractor growing 300–399 kg total |
| WEANED_CALF (bê cai sữa) | 2.4 | Red Tractor calves 140–200 kg (TCVN young stock 2–4) |
| BREEDING (sinh sản) | 5.85 | Red Tractor suckler cow 500 kg total |
| PRE_SALE (chờ xuất) | 5.85 | Red Tractor finishing 500–599 kg total |
| ISOLATION (cách ly) | 7.5 | Fattening + 50% for sick-cattle pens (MLA) |
| OTHER (khác) | 5 | TCVN 9121 adult minimum |

Sources:
- TCVN 9121:2012 *Trại chăn nuôi gia súc lớn – Yêu cầu chung*, §2.2: adults at least 4–5 m² excluding troughs and feed alleys, young stock 2–4 m²; isolation and new-arrival (tân đáo) pens kept apart from the herd.
- Red Tractor Assurance for Farms, Beef & Lamb Standards (2020), Appendix HF.f *Housing space allowances*, loose housing, solid floor "Total (inc. bedding, feeding/loafing)".
- MLA, *Feedlot Design and Construction*, 36. Hospital and recovery pens (Tucker, 2016): about 50% more pen space for sick cattle than production pens; overcrowding is a major cause of hospital-pen failure.
- EFSA AHAW Panel (2025), *Welfare of beef cattle*, EFSA Journal 23(7):e9518 — recommends more space than current practice; welfare effects above 6 m²/animal still to be studied.
- Mobile sync projections are unchanged in this release.

Tests: `BarnLayoutIntegrationTest`.

## Slots (owner moves, everyone reads)

`V119__cattle_slots.sql` adds `cattle.slot_no` (one active animal per slot, enforced by a partial unique index) and `cattle_movement_records.to_slot_no`. Slots are numbered row by row from 1, so slot *n* sits in row `(n - 1) / slotsPerRow`. Group housing has no slots. Cattle already in tie-stall or pen barns took slots in code order.

- `GET /barns/{id}/slots` (owners and workers): the barn (`capacity`, `occupancy`, `layout`) and `cattle[]` by slot, then code: `id, code, breed, sex, slotNo, latestWeightKg` (latest weigh-in, else intake), `lastWeighedAt` (weigh-ins only), `latestHealth {id, severity, observedAt, symptoms, temperature}` or `null`.
- `POST /cattle/{id}/movements` takes an optional `slotNo`. Into a tie-stall or pen barn the animal takes it, or the lowest free slot when omitted; outside 1..capacity or into group housing is 400, a taken slot 409. Moving into group housing clears the slot. The response adds `toSlotNo`.
- `PUT /cattle/{id}/slot` `{slotNo}` (owner, `Idempotency-Key`): another free slot of the animal's own barn; 400 outside the barn, in group housing or without a barn, 409 when taken. Audited as `SLOT_CHANGE`.
- `POST /cattle` into a tie-stall or pen barn takes the lowest free slot.
- `PATCH /barns/{id}` keeps slots consistent: switching to group housing clears them; a slotted layout seats cattle without a slot in code order; shrinking below an occupied slot is 409 (move those cattle first).
- Event times (`movedAt`, `measuredAt`, `observedAt`, …) are local business time; `@PastOrPresent` now compares them with now in Asia/Ho_Chi_Minh rather than the server zone (containers run in UTC, which used to reject anything in the last 7 hours).

Each `cattle[]` entry also carries `healthIndex`: a 0–100 `score` from five `factors` (TEMPERATURE 25, DAILY_GAIN 25, HEALTH_CASES 20, VACCINATION 15, SKIN_SCAN 15) scored only over the groups the farm has data for (`points: null` otherwise), plus the facts behind them (`temperature`, `dailyGain`, `cases`, `vaccination`, `skinScan`). Rules live in `HealthIndexRules` and the OpenAPI `HealthIndex` schema; thresholds follow the design and are placeholders until a veterinarian confirms them. The screen colours each animal by the worse of its index band (healthy from 80, watch 60–79, risk below 60) and its overview attention.

Tests: `BarnSlotIntegrationTest`, `HealthIndexRulesTest`. Screen: `/app/barns/{id}` (plan with every animal in its slot, the selected animal as the design's hologram render coloured by health tone, move and change-slot dialogs).

## Dev data

`infrastructure/postgres/seed-dev-barns.sql` runs after `seed-dev.sql` and `seed-dev-account.sql` on V263 or later.
Đồng Xanh has 50 active cattle. The finishing lot has 23 in A and 2 in isolation. The young cattle lot fills B (24/24) before using C for one cow. D and F are vacant and active. G is inactive. The seed checks lot and barn membership, occupancy before overflow, and vacancies before committing. It can be run again. Health records, weigh-ins and care schedules use dates relative to the current day.

## Not in this handoff

Mobile sync projections do not carry `slotNo` yet; a live, rotatable 3D model (the screen shows still renders).
