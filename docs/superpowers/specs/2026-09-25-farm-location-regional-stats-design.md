# Farm Location and Regional Farm Counts — Design

**Purpose.** Give FE a reliable Vietnamese province picker and let platform administrators see registered-farm counts by current province. This is an additive metadata feature, not access to a farm's operational or sales records.

**Authority.** The 34 province/city codes and names come from [Decision 19/2025/QD-TTg](https://datafiles.chinhphu.vn/cpp/files/vbpq/2025/7/19ttg.signed.pdf), not the obsolete pre-merger code list in `docs/superpowers/plans/2026-09-25-farm-location-regional-stats.md`. Migration number must be selected after existing V51 (currently V52), without modifying an applied migration.

## Scope and data

- Add `provinces(code, name)` containing **exactly** the 34 official entries. Validate the inserted count and several known codes (`15` Lào Cai, `52` Gia Lai, `79` Thành phố Hồ Chí Minh) in an integration test.
- Add nullable `farms.province_code` with a foreign key to `provinces.code`. Existing farms remain NULL and must appear as `UNKNOWN` in statistics. Do not infer a code from free-text `address` or backfill automatically.
- This slice is Vietnam-only. Do not add a country picker, `country_code`, `scope=world`, geocoding, Redis caches or payment/revenue aggregates. Bilingual UI does not imply international farm support.

## Member-facing contract

- `GET /api/v1/provinces` is public and returns `{code,name}` in `ApiResponse`, ordered by official code. Use a normal revalidatable HTTP cache lifetime of up to 24 hours; do not mark an unversioned URL `immutable`. The server may query the 34-row table directly.
- `POST /api/v1/onboarding/farms` accepts optional `provinceCode`. Missing/null keeps location unknown. A supplied code must exist in `provinces`; reject invalid codes with 400 before persisting the farm. Existing callers without this property continue to work.
- `GET /api/v1/farms/{farmId}` adds nullable `provinceCode` to `FarmDto`.
- Add owner-only `PATCH /api/v1/farms/{farmId}/location` with `{ "provinceCode": "15" }` or `{ "provinceCode": null }`. Preserve the existing rename PATCH and its name-only request. Apply the same selected-farm and tenant-owner checks as `FarmController.update`. Return the updated `FarmDto`.

## Platform contract

- `GET /api/v1/admin/farms` and `GET /api/v1/admin/farms/{id}` add nullable `provinceCode` and `provinceName` to `PlatformFarmView`. Join only location metadata; do not read cattle, finance, conversations, or other tenant details.
- `GET /api/v1/admin/stats/regions?from=<Instant>&to=<Instant>` is SUPER_ADMIN-only. Omit both parameters for the last 30 days in UTC; otherwise supply both. Reject `from >= to` and ranges over 366 days with 400. Each item contains `code`, `name`, `totalFarms` (all statuses, all registration dates) and `newFarms` (farm `created_at` in `[from,to)`). Group by the farm's **current** `province_code`; return only nonempty buckets, including `UNKNOWN` for NULL. Use one database aggregation query; no N+1 or farm-detail rows in the API response.
- Counts are not historical location snapshots: changing a farm's province changes its regional bucket. No paid-subscription metric is included. If finance is added later, its accounting meaning and settlement source require a separate design.

## Verification and rollout

- TDD integration tests must cover all 34 codes, public catalog access, old onboarding payloads, valid/invalid province, owner versus worker/cross-farm update, legacy UNKNOWN bucket, half-open time boundaries, admin-only access and platform metadata isolation.
- Update the OpenAPI entrypoint and farm/platform contracts with the new routes and fields. Keep existing FE request/response fields intact.
- Measure aggregation on realistic data before adding an index or Redis. No fixed latency or forced index-only-scan target is part of this feature.
