# Country Scope and Subscription Revenue Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add country-aware farm location and SUPER_ADMIN-only regional subscription-payment totals without exposing farm sales data.

**Architecture:** Preserve the existing province and farm-location flow. Add a nullable country code and immutable country/province snapshots to the subscription settlement, then aggregate farm counts from current locations and paid-subscription amounts from applied settlements in separate grouped subqueries. Extend the existing endpoint additively and update both OpenAPI contracts.

**Tech Stack:** Java 21, Spring Boot 4.1.1, PostgreSQL, Flyway, Spring JDBC/JPA, MockMvc, JUnit 5, OpenAPI 3.1.

**Spec:** `docs/superpowers/specs/2026-09-25-country-scope-subscription-revenue-design.md`; inherited rules in `docs/superpowers/specs/2026-09-25-farm-location-regional-stats-design.md`.

## Global Constraints

- New farms default to `VN`; legacy farms with no province retain NULL country; legacy farms with a province backfill to `VN`.
- `province_code IS NOT NULL` requires `country_code='VN'`; Vietnamese province is never mandatory.
- `scope=vn` remains the default; `scope=world` uses ISO 3166-1 alpha-2 codes. Preserve `totalFarms` and `newFarms`.
- `subscriptionRevenueVnd` uses only `APPLIED` settlement `paid_amount` with `applied_at` in `[from,to)` and `currency='VND'`. Never read cattle-sale data.
- Revenue location is immutable at application time; old applied payments without a snapshot remain `UNKNOWN` at world scope and are not fabricated as Vietnamese revenue.
- Preserve owner/tenant checks, existing requests, `ApiResponse`, and 30-day/366-day time-window behavior. No new payment provider, country catalog, foreign subdivisions, cache, or dependency.
- Working tree already has unrelated modifications. Inspect `git status --short` and each target diff before edits; preserve those changes. Do not commit, stage, or push without the user's separate request, notwithstanding Superpowers' generic commit examples.
- Before editing a symbol, run GitNexus `impact(target, direction="upstream")`, report callers/processes/risk, and warn the user on HIGH/CRITICAL. Use top-level imports in manually written Java. Before any later user-authorized commit, run GitNexus `detect_changes()`.

## Review Focus

1. Legacy farm with no country/province must remain in `world/UNKNOWN`, not silently move to VN (Task 1 and Task 2 tests).
2. `PATCH` must distinguish absent province from explicit null and must reject `countryCode:null`/unknown fields (Task 1 tests).
3. A foreign country with a Vietnamese province must fail at both API and DB boundaries (Task 1 tests).
4. A payment accepted but not `APPLIED` must contribute zero; replay/apply twice must contribute once (Task 3 and Task 4 tests).
5. Changing farm location after application must not move historical revenue; pre-snapshot legacy payments stay `UNKNOWN` (Task 3 and Task 4 tests).

---

### Task 1: Country persistence and owner-facing location flow

**Files:**
- Create: `services/core-service/src/main/resources/db/migration/V53__farm_country_and_settlement_location.sql`
- Create: `services/core-service/src/main/java/com/smartcattle/core_service/domain/geo/CountryCodePolicy.java`
- Modify: `services/core-service/src/main/java/com/smartcattle/core_service/domain/farm/entity/Farm.java`
- Modify: `services/core-service/src/main/java/com/smartcattle/core_service/domain/farm/dto/OnboardingRequest.java`
- Modify: `services/core-service/src/main/java/com/smartcattle/core_service/domain/farm/dto/FarmDto.java`
- Modify: `services/core-service/src/main/java/com/smartcattle/core_service/domain/farm/service/OnboardingService.java`
- Modify: `services/core-service/src/main/java/com/smartcattle/core_service/domain/farm/service/FarmService.java`
- Modify: `services/core-service/src/main/java/com/smartcattle/core_service/domain/farm/controller/FarmController.java`
- Test: `services/core-service/src/test/java/com/smartcattle/core_service/FarmLocationIntegrationTest.java`

**Interfaces:** `CountryCodePolicy.requireKnown(String code)` returns a validated uppercase code or throws `AppException(INVALID_INPUT)`; `CountryCodePolicy.displayName(String code)` returns an English display label or the code. `FarmService.updateLocation(UUID farmId, boolean countryPresent, String countryCode, boolean provincePresent, String provinceCode)` preserves omitted fields. Task 2 consumes `Farm.getCountryCode()` and `CountryCodePolicy.displayName`; Task 3 consumes the new DB columns.

- [ ] **Step 1: Write RED integration cases.** In `FarmLocationIntegrationTest`, retain `onboard(String province)` as a wrapper over a new `onboardWithCountry(String country, String province)` helper; the new helper adds `countryCode` to its request map only when `country != null`. Assert these outcomes through MockMvc/JDBC:

```java
JsonNode vietnam = onboard(null); // old body: no countryCode
assertThat(jdbc.queryForObject("SELECT country_code FROM farms WHERE id=?", String.class, farmId(vietnam)))
        .isEqualTo("VN");
JsonNode thailand = onboardWithCountry("TH", null);
assertThat(jdbc.queryForObject("SELECT country_code FROM farms WHERE id=?", String.class, farmId(thailand)))
        .isEqualTo("TH");
// POST with countryCode=TH and provinceCode=15 -> 400; invalid countryCode=ZZ -> 400.
// PATCH {"countryCode":"TH","provinceCode":null} -> 200; {"provinceCode":"15"}
// on a legacy NULL-country farm -> VN; PATCH countryCode:null or unknown property -> 400.
// JDBC UPDATE province_code='15' on a TH farm -> database check violation.
```

Keep the test's existing owner/worker/cross-farm assertions. Add a JDBC-created legacy farm with no country/province and verify the API returns both null; do not mutate the shared seed DB outside test transactions. Update the existing test name `oldOnboardingPayloadStillCreatesUnknownLocation` to state that province is unknown but country is VN.

- [ ] **Step 2: Run RED.** From `services/core-service`, run `./mvnw.cmd -Dtest=FarmLocationIntegrationTest test` in PowerShell. Expect failure because `farms.country_code` and the new response field do not exist. If a connection error prevents reaching the assertion, fix the test environment first; do not count that as RED.

- [ ] **Step 3: Implement minimal persistence and validation.** Add V53 only after confirming V52 is the highest migration. Its essential statements are:

```sql
ALTER TABLE farms ADD COLUMN country_code VARCHAR(2);
UPDATE farms SET country_code='VN' WHERE province_code IS NOT NULL;
ALTER TABLE farms ADD CONSTRAINT ck_farms_country_format
  CHECK (country_code IS NULL OR country_code ~ '^[A-Z]{2}$');
ALTER TABLE farms ADD CONSTRAINT ck_farms_province_country
  CHECK (province_code IS NULL OR country_code='VN');
ALTER TABLE subscription_payment_settlements
  ADD COLUMN country_code_at_apply VARCHAR(2),
  ADD COLUMN province_code_at_apply VARCHAR(2);
ALTER TABLE subscription_payment_settlements ADD CONSTRAINT ck_settlement_province_country
  CHECK (province_code_at_apply IS NULL OR country_code_at_apply='VN');
```

Implement `CountryCodePolicy` with `Set.of(Locale.getISOCountries())`, rejecting null/invalid input in `requireKnown` (onboarding applies the VN default before calling it). Add `countryCode` to `Farm`/`FarmDto`/`OnboardingRequest` while preserving the existing six-argument test constructor and old JSON payload. Validate country/province before `auth.register` in onboarding, then persist the default/explicit country. In location PATCH accept only `countryCode` and/or `provinceCode`, require at least one, check each supplied JSON type, and pass presence flags to `FarmService`; null country is invalid. Existing province-only calls remain valid. Reuse `TenantAccessPolicy.require(farmId,true)` and `ProvinceService.requireKnown`.

- [ ] **Step 4: Run GREEN and regressions.** Run `./mvnw.cmd -Dtest=FarmLocationIntegrationTest,ProvinceCatalogIntegrationTest test`; expect no failures and confirm DB constraints by the JDBC negative test. Run `git diff --check` and inspect the target diff; do not commit.

### Task 2: Admin farm metadata and country-scope farm counts

**Files:**
- Modify: `services/core-service/src/main/java/com/smartcattle/core_service/domain/platform/farm/PlatformFarmRepository.java`
- Modify: `services/core-service/src/main/java/com/smartcattle/core_service/domain/platform/farm/PlatformFarmView.java`
- Modify: `services/core-service/src/main/java/com/smartcattle/core_service/domain/platform/stats/PlatformStatsController.java`
- Modify: `services/core-service/src/main/java/com/smartcattle/core_service/domain/platform/stats/PlatformStatsService.java`
- Modify: `services/core-service/src/main/java/com/smartcattle/core_service/domain/platform/stats/PlatformStatsRepository.java`
- Modify: `services/core-service/src/main/java/com/smartcattle/core_service/domain/platform/stats/RegionalStatsResponse.java`
- Test: `services/core-service/src/test/java/com/smartcattle/core_service/PlatformFarmReadIntegrationTest.java`
- Test: `services/core-service/src/test/java/com/smartcattle/core_service/PlatformRegionalStatsIntegrationTest.java`

**Interfaces:** `PlatformStatsService.get(String scope, Instant from, Instant to)` normalizes omitted scope to `vn`, accepts only `vn|world`, and calls `PlatformStatsRepository.regions(String scope, Instant from, Instant to)`. `RegionalStatsResponse.Item` gains `long subscriptionRevenueVnd`, initially zero; Task 4 supplies real revenue.

- [ ] **Step 1: Write RED API cases.** Extend `PlatformFarmReadIntegrationTest` to expect `countryCode` in list/detail and change `aMapWithSize(8)` to 9, keeping the no-tenant-finance assertions. In `PlatformRegionalStatsIntegrationTest`, make the farm helper accept country and insert both codes; add `dataWithScope(String token, String scope, String from, String to)` by copying the existing `data(...)` request and adding `.param("scope", scope)`. Keep existing province-count assertions by assigning `VN` to its fixtures; add a separate NULL-country legacy fixture. Assert default scope matches `scope=vn`, `scope=world` counts `VN`, `TH`, and `UNKNOWN` separately, `scope=vn` excludes TH/unknown countries, date upper bound remains exclusive, and `scope=invalid` returns 400. Check unauthenticated/non-admin still fail. Example assertion:

```java
JsonNode world = dataWithScope(admin, "world", from, to);
assertThat(item(world, "TH").path("totalFarms").asLong()).isEqualTo(thCountBefore + 1);
assertThat(item(world, "UNKNOWN").path("totalFarms").asLong()).isEqualTo(unknownBefore + 1);
assertThat(countIfPresent(dataWithScope(admin, "vn", from, to), "TH", "totalFarms")).isZero();
```

- [ ] **Step 2: Run RED.** `./mvnw.cmd -Dtest=PlatformFarmReadIntegrationTest,PlatformRegionalStatsIntegrationTest test`; expect the country fields/scope assertions to fail, not a DB connection failure.

- [ ] **Step 3: Implement metadata and counts.** Add `f.country_code` to `PlatformFarmRepository.COLUMNS`/mapper and to `PlatformFarmView`. Parse the optional scope at controller/service boundary without concatenating untrusted input into SQL. In repository, use static SQL variants: `world` groups by `COALESCE(f.country_code,'UNKNOWN')`; `vn` filters `f.country_code='VN'` and groups by `COALESCE(f.province_code,'UNKNOWN')`. Preserve all-status `totalFarms`, `[from,to)` `newFarms`, and nonempty bucket behavior. Resolve world names through `CountryCodePolicy.displayName`; VN names through the existing `provinces` join. Keep one aggregate query per request; return `subscriptionRevenueVnd=0` pending Task 4.

- [ ] **Step 4: Run GREEN.** Re-run the two focused classes, then `git diff --check`. Do not commit.

### Task 3: Immutable location snapshot on successful subscription application

**Files:**
- Modify: `services/core-service/src/main/java/com/smartcattle/core_service/domain/subscription/repository/PaymentSettlementRepository.java`
- Test: `services/core-service/src/test/java/com/smartcattle/core_service/PaymentSettlementIntegrationTest.java`

**Interfaces:** Keep `PaymentSettlementService.apply(UUID eventId)` and `PaymentSettlementRepository.markApplied(PendingSettlement settlement)` signatures unchanged. Task 4 reads `subscription_payment_settlements.country_code_at_apply`, `province_code_at_apply`, `paid_amount`, `applied_at`, `status`, `currency`.

- [ ] **Step 1: Write RED settlement cases.** In `PaymentSettlementIntegrationTest`, use the existing prepared PayOS order. Before `settlements.apply(eventId)`, set the test farm to `(country_code,province_code)=('VN','15')`; after apply, assert `(country_code_at_apply,province_code_at_apply)=('VN','15')`. Move the farm to `('TH',NULL)`, call apply again, and assert the snapshot and `applied_at` are unchanged. Also assert an accepted-but-unapplied event has null snapshots. Repeat with a foreign farm and ensure its province snapshot is null. Use the existing `@AfterEach` cleanup for test-created payment rows.

```java
var accepted = settlements.accept("test-channel", event(providerCode(), "bank-ref-geo", 10000, true, "00"));
assertThat(settlements.apply(accepted.eventId()).state()).isEqualTo("APPLIED");
assertThat(jdbc.queryForObject("SELECT country_code_at_apply FROM subscription_payment_settlements WHERE payment_event_id=?",
        String.class, accepted.eventId())).isEqualTo("VN");
```

- [ ] **Step 2: Run RED.** `./mvnw.cmd -Dtest=PaymentSettlementIntegrationTest test`; expect null-snapshot assertion failure.

- [ ] **Step 3: Implement minimal snapshot write.** `SubscriptionEntitlementService.apply` already locks the farm row with `SELECT id FROM farms WHERE id=? FOR UPDATE`; keep that lock and transaction. In `PaymentSettlementRepository.markApplied`, populate the location from the locked farm row in the same status update that sets `APPLIED`/`applied_at`, using parameterized SQL and a single `Instant now`:

```sql
UPDATE subscription_payment_settlements s
SET status='APPLIED', applied_at=?, attempt_count=s.attempt_count+1, last_error=NULL,
    country_code_at_apply=f.country_code, province_code_at_apply=f.province_code
FROM farms f
WHERE s.id=? AND s.farm_id=f.id AND s.status IN ('VERIFIED_PENDING_APPLY','RETRYABLE')
```

Do not add a second path that mutates already-APPLIED snapshots. Retain the existing payment-event state update only when the settlement update affects one row.

- [ ] **Step 4: Run GREEN.** Re-run `PaymentSettlementIntegrationTest` and `git diff --check`; no commit.

### Task 4: Aggregate subscription payments into regional stats and update contracts

**Files:**
- Modify: `services/core-service/src/main/java/com/smartcattle/core_service/domain/platform/stats/PlatformStatsRepository.java`
- Modify: `services/core-service/src/main/java/com/smartcattle/core_service/domain/platform/stats/RegionalStatsResponse.java` (only if Task 2 did not already add the field)
- Modify: `docs/api/openapi-core-v1.yaml`
- Modify: `docs/api/openapi-platform-admin-v1.yaml`
- Test: `services/core-service/src/test/java/com/smartcattle/core_service/PaymentSettlementIntegrationTest.java`
- Test: `services/core-service/src/test/java/com/smartcattle/core_service/PlatformRegionalStatsIntegrationTest.java`

**Interfaces:** Final `PlatformStatsRepository.regions(String scope, Instant from, Instant to)` returns items with `subscriptionRevenueVnd`. `scope=world` groups settlements on `country_code_at_apply`, `scope=vn` filters country snapshot `VN` and groups on `province_code_at_apply`.

- [ ] **Step 1: Write RED data and API cases.** Use the real `settlements.accept/apply` fixture in `PaymentSettlementIntegrationTest` and call the repository with `from=Instant.now().minusSeconds(60)` and `to=Instant.now().plusSeconds(60)`: before apply the new payment adds zero; after apply it adds exactly 10000 to the expected region; replay/apply again leaves the total unchanged; changing the farm's location afterward does not move the 10000. Add a local `amountFor(List<RegionalStatsResponse.Item> items, String code)` helper that returns the matching item's `subscriptionRevenueVnd` or zero. Compare against a baseline to tolerate preexisting test data. For the legacy case, apply a real test payment and then clear its two snapshot columns with `UPDATE subscription_payment_settlements SET country_code_at_apply=NULL,province_code_at_apply=NULL WHERE payment_event_id=?`; verify it contributes to `world/UNKNOWN` but not VN. In `PlatformRegionalStatsIntegrationTest`, assert `subscriptionRevenueVnd` serializes as integer VND and a revenue-only bucket survives after farms move. Preserve admin-only checks and never query farm sale tables in this repository.

```java
long before = amountFor(stats.regions("world", from, to), "VN");
var accepted = settlements.accept("test-channel", event(providerCode(), "bank-ref-regions", 10000, true, "00"));
assertThat(amountFor(stats.regions("world", from, to), "VN")).isEqualTo(before);
settlements.apply(accepted.eventId());
assertThat(amountFor(stats.regions("world", from, to), "VN")).isEqualTo(before + 10000);
```

- [ ] **Step 2: Run RED.** `./mvnw.cmd -Dtest=PaymentSettlementIntegrationTest,PlatformRegionalStatsIntegrationTest test`; expect revenue assertions to fail.

- [ ] **Step 3: Implement grouped aggregation.** Build separate grouped CTEs for farm counts and applied-payment totals, then `FULL OUTER JOIN` on code; use `COALESCE(...,0)` for missing metrics. Only settlements matching `s.status='APPLIED' AND s.currency='VND' AND s.applied_at>=? AND s.applied_at<?` contribute. Group on snapshot columns, not current `farms` or `subscription_orders` location. Use static world/VN query variants selected by the already validated scope; parameterize timestamps. A region exists if either grouped CTE has a row. Convert the code to a name via province catalog or `CountryCodePolicy`; keep `UNKNOWN` label `Chưa xác định`. Do not add an index/cache until query plans on realistic data justify it.

- [ ] **Step 4: Update OpenAPI.** In `openapi-core-v1.yaml`, document optional/nullable onboarding `countryCode`, nullable farm `countryCode`, and PATCH's either-field-required semantics (retain the old province-only request); in `openapi-platform-admin-v1.yaml`, document `scope`, admin farm `countryCode`, and `RegionalStatsItem.subscriptionRevenueVnd` with the gross/APPLIED/VND caveat. Change the old description claiming "No revenue". Preserve the entrypoint `$ref` from core to platform-admin.

- [ ] **Step 5: Run GREEN and full verification.** Run focused tests, then `./mvnw.cmd test` from `services/core-service` against the existing dedicated test PostgreSQL schema and Redis DB 15. Do not create or destroy containers. Inspect Surefire counts, `git diff --check`, `git status --short`, and OpenAPI field/route consistency. Report blocked integration tests precisely if Docker or credentials are unavailable; do not claim all-green from compilation alone. No commit or push.

## Self-review / acceptance checklist

- Every spec section maps to Tasks 1–4: location and backward compatibility (1), admin metadata/current counts (2), immutable billing location (3), revenue/API/docs and regression (4).
- Review-focus cases each appear in a task's RED step. The task signatures use the same `countryCode`, `provinceCode`, `subscriptionRevenueVnd`, `scope`, and snapshot columns throughout.
- Old Vietnam-only plan `2026-09-25-farm-location-regional-stats.md` is historical and contains superseded scope/Redis/latency assumptions; this plan follows the newer approved spec instead.
