# Bán bò · Giai đoạn 1: Thuốc và thời gian phân rã — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Every drug a cow receives (case treatment, lot vaccine, lot deworming, catch-up shot, one-off vaccine/deworm task) is recorded with its withdrawal days, and the sale check blocks the cow until the latest drug has cleared; the owner sees and edits each drug's withdrawal days on the web.

**Architecture:** One new table `medication_doses` (one row per cow per handed-in Tiêm phòng / Tẩy giun task, withdrawal days snapshotted from the drug catalog) is written at hand-in by `TaskReviewService.handIn`. A one-off vaccine/deworm task carries its drug in a new `work_task_specs.medication_id`. `SaleWithdrawalRepository` reads treatments and doses together, so the existing `SaleWithdrawalPolicy` rules (max clear date, unknown days block) apply unchanged. The web gets a drug form on the existing `/medications` API.

**Tech Stack:** Spring Boot (JDK 25), PostgreSQL + Flyway, JdbcTemplate; React 19 + TanStack Query + Lingui (web-admin).

**Spec:** `docs/superpowers/plans/2026-11-22-ban-bo.md` (luật L5, L6) · sơ đồ https://claude.ai/artifact/TAak3dFcWqqnBRQeEHBhsF

## Global Constraints

- Thuốc không có số ngày phân rã thì **chặn bán** (`WITHDRAWAL_PERIOD_UNKNOWN`). Không cho bỏ qua, không cộng ngày dự phòng.
- Liều tiêm phòng / tẩy giun được ghi **lúc nhân viên Nộp việc**, không chờ chủ trại duyệt (chủ dự án chốt "cách A", 2026-11-22). Code hiện không ghi theo từng con cho việc tiêm: một việc tiêm được nộp một lần cho cả danh sách bò, nên giờ tiêm của mọi con = giờ nộp.
- Số ngày phân rã chụp lại lúc tiêm: sửa danh mục sau đó không đổi liều đã ghi.
- Số ngày phân rã trong danh mục dev giữ nguyên; chủ trại tự sửa trên form mới.
- Trước khi sửa một hàm: `node .gitnexus/run.cjs impact "<symbol>" --direction upstream --repo .` (CLAUDE.md). Báo HIGH/CRITICAL; `UNKNOWN` thì xác nhận bằng tìm chữ.
- Không commit khi chủ dự án chưa bảo. Bước "Commit" trong từng task được thay bằng "Chờ chủ dự án duyệt diff".
- Trước khi tạo migration: kiểm tra số V cao nhất trên `origin/feature/agent-stock-evolution` và nhánh hiện tại (dev DB đang ở V223); nếu V224 đã bị chiếm thì lấy số kế tiếp và đổi tên ở mọi chỗ trong plan.
- Chạy test backend: `docker start smartcattle-test-pg` rồi `./mvnw -o -q test -Dtest='<Class>' -Dsurefire.failIfNoSpecifiedTests=false` qua `withenv.py` với `APP_AI_ENABLED=false` (memory core-service-tests).
- Web: `pnpm exec tsc -p tsconfig.app.json --noEmit`, `pnpm exec eslint <files>`, `pnpm exec lingui extract && pnpm exec lingui compile --typescript`, `pnpm run i18n:check` (điền msgstr tiếng Anh trong `src/locales/en.po`).
- Giao diện: tông xanh dự án, không emoji, icon lucide, hộp thoại theo `Dialog` sẵn có (dải xanh), bán kính control 8–10, ít chữ.

## File Structure

| File | Làm gì |
|---|---|
| Modify `.../operations/acceptance/TaskTaxonomy.java:72` | Tiêm phòng: bằng chứng Ảnh thay cho Video |
| Create `services/core-service/src/main/resources/db/migration/V224__vaccine_photo_not_video.sql` | Đổi Video → Ảnh ở việc tiêm chưa nộp |
| Modify `apps/web-admin/src/modules/tenant/lots/components/PlanTaskSheet.tsx:183-191`, `CareTaskForm.tsx:29,641-642` | Bỏ ô "Video · chưa mở" khỏi bộ chọn bằng chứng |
| Create `services/core-service/src/main/resources/db/migration/V225__medication_doses.sql` | Bảng `medication_doses`, cột `work_task_specs.medication_id` |
| Create `services/core-service/src/main/java/com/smartcattle/core_service/domain/operations/health/MedicationDoseRepository.java` | Ghi liều cho các con của một việc tiêm khi nộp |
| Modify `.../operations/acceptance/TaskReviewService.java` (`handIn`) | Gọi ghi liều sau sự kiện HAND_IN |
| Modify `.../operations/acceptance/AcceptanceDtos.java` (`SpecRequest`) | Thêm `medicationId` |
| Modify `.../operations/acceptance/AcceptanceService.java` (`put`) | Kiểm và lưu thuốc của việc tiêm lẻ |
| Modify `.../operations/acceptance/AcceptanceRepository.java` (`put`, `Spec` đọc) | Ghi/đọc `medication_id` |
| Modify `.../sales/repository/SaleWithdrawalRepository.java` | Đọc thêm `medication_doses` |
| Test `services/core-service/src/test/java/com/smartcattle/core_service/integration/operations/acceptance/TaskAcceptanceIntegrationTest.java` | Ghi liều khi nộp, việc tiêm lẻ có thuốc |
| Test `services/core-service/src/test/java/com/smartcattle/core_service/integration/sales/SaleWithdrawalSafetyIntegrationTest.java` | Bán bị chặn / được phép theo liều |
| Create `apps/web-admin/src/api/tenant/medications.ts` | Gọi `/medications` |
| Create `apps/web-admin/src/hooks/queries/tenant/useMedications.ts` | Query + mutation thuốc |
| Create `apps/web-admin/src/modules/tenant/inventory/components/MedicationDialog.tsx` | Form thêm/sửa thuốc |
| Modify `apps/web-admin/src/modules/tenant/inventory/pages/InventoryPage.tsx`, `components/InventoryTable.tsx`, `components/InventoryDetail.tsx` | Nút thêm thuốc, cột/ô "Phân rã", nút sửa |
| Modify `apps/web-admin/src/modules/tenant/lots/components/PlanTaskSheet.tsx` | Tên thuốc kèm "phân rã N ngày" |
| Modify `apps/web-admin/src/modules/tenant/tasks/components/NewTaskSheet.tsx` | Hàng Thuốc + Liều cho Tiêm phòng / Tẩy giun, gửi `medicationId` |

---

### Task 0: Tiêm phòng chỉ dùng camera (bỏ Video)

Ứng dụng chỉ chụp ảnh, không quay video (chủ dự án, 2026-11-22). Video đã bị khoá ở mọi bộ chọn ("chưa mở", `TaskTaxonomy.asked("vid") == false`), nhưng loại **Tiêm phòng** mặc định vẫn đòi `e("vid", "Video")` bắt buộc, nên việc tiêm theo lịch lô không nộp được. Dev có 2 việc tiêm PLANNED đang đòi Video.

**Files:**
- Modify: `services/core-service/src/main/java/com/smartcattle/core_service/domain/operations/acceptance/TaskTaxonomy.java:72`
- Create: `services/core-service/src/main/resources/db/migration/V224__vaccine_photo_not_video.sql`
- Modify: `apps/web-admin/src/modules/tenant/lots/components/PlanTaskSheet.tsx:183-191`, `apps/web-admin/src/modules/tenant/lots/components/CareTaskForm.tsx:29,641-642`
- Test: `services/core-service/src/test/java/com/smartcattle/core_service/domain/operations/acceptance/TaskTaxonomyTest.java`

**Interfaces:**
- Produces: `vacc` evidence = `tag "Thẻ tai"`, `doc "Số lô thuốc"`, `cam "Ảnh tiêm"`. Kind `vid` stays known (old records) but is never offered or required.

- [x] **Step 0: Impact**

Run: `node .gitnexus/run.cjs impact "TaskTaxonomy" --direction upstream --repo .` (taxonomy is read by `GET /task-types`, web and mobile pickers, plan hand-out).

- [x] **Step 1: Write the failing test** (add to `TaskTaxonomyTest`)

```java
    @Test
    void aVaccinationAsksForAPhotoNeverAVideo() {
        var vacc = TaskTaxonomy.type("vacc").orElseThrow();
        assertThat(vacc.evidence()).extracting(TaskTaxonomy.Evidence::kind).containsExactly("tag", "doc", "cam");
        assertThat(TaskTaxonomy.CATALOG.types().stream().flatMap(t -> t.evidence().stream()))
                .noneMatch(e -> e.kind().equals("vid"));
        assertThat(TaskTaxonomy.catalog("en").types().stream().filter(t -> t.key().equals("vacc")).findFirst().orElseThrow()
                .evidence()).extracting(TaskTaxonomy.Evidence::label).containsExactly("Ear tag", "Drug batch no.", "Vaccination photo");
    }
```

Also change `TaskTaxonomyEnglish.java:25` `"Video"` → `"Vaccination photo"` (the English labels follow the catalog by position).

- [x] **Step 2: Run test to verify it fails**

Run: `./mvnw -o -q test -Dtest='TaskTaxonomyTest' -Dsurefire.failIfNoSpecifiedTests=false`
Expected: FAIL — vacc evidence is `[tag, doc, vid]`.

- [x] **Step 3: Taxonomy**

```java
                    t("vacc", "vet", "cow", "Tiêm phòng", "Lô / con", "verify", e("tag", "Thẻ tai"), e("doc", "Số lô thuốc"), e("cam", "Ảnh tiêm")),
```

- [x] **Step 4: Migration for work already handed out**

```sql
-- The app takes photos, not videos: vaccinations not handed in yet ask for a photo where they asked for a video.
UPDATE work_task_specs s
SET evidence = (
        SELECT jsonb_agg(CASE WHEN e->>'kind' = 'vid'
                    THEN jsonb_build_object('kind', 'cam', 'label', 'Ảnh tiêm', 'optional', COALESCE((e->>'optional')::boolean, false))
                    ELSE e END ORDER BY ord)
        FROM jsonb_array_elements(s.evidence) WITH ORDINALITY AS x(e, ord)),
    updated_at = now()
WHERE s.review_state IN ('OPEN', 'RETURNED') AND s.evidence @> '[{"kind": "vid"}]'::jsonb;
```

- [x] **Step 5: Web pickers** — drop the disabled Video choice: in `PlanTaskSheet.tsx` remove `'vid'` from `[...new Set<EvidenceKind>([...kinds, 'vid', e.kind])]` and the two `k === 'vid'` branches; in `CareTaskForm.tsx` remove `'vid'` from `KINDS`, the two `k === 'vid'` branches, and change the radio group's `grid-cols-8` to `grid-cols-7` (one kind fewer). Run `pnpm exec tsc -p tsconfig.app.json --noEmit`, eslint on both files, lingui extract/compile, `pnpm run i18n:check`.

- [x] **Step 6: Run tests**

Run: `./mvnw -o -q test -Dtest='TaskTaxonomyTest,TaskAcceptanceIntegrationTest' -Dsurefire.failIfNoSpecifiedTests=false`
Expected: PASS (done 2026-11-22: 3/3 + 58/58 on smartcattle-test-pg). Then apply on dev (backup first) and check: `select evidence from work_task_specs where task_type='vacc' and review_state='OPEN'` has no `vid`.

- [x] **Step 7: Chờ chủ dự án duyệt diff.** Đã áp dev 2026-11-22: sao lưu `reports/db-backups/dev_before_V224_2026-11-22.dump`, build lại core (`--no-deps`), Flyway V224 OK, 2 việc tiêm OPEN → Ảnh tiêm, API chính 200, web và app nhân viên mở không lỗi.

---

### Task 1: Bảng liều thuốc và ghi liều khi nộp việc tiêm

**Files:**
- Create: `services/core-service/src/main/resources/db/migration/V225__medication_doses.sql`
- Create: `services/core-service/src/main/java/com/smartcattle/core_service/domain/operations/health/MedicationDoseRepository.java`
- Modify: `services/core-service/src/main/java/com/smartcattle/core_service/domain/operations/acceptance/TaskReviewService.java` (field list ~line 37–51; `handIn` ~line 54, after `repo.event(farm, task, "HAND_IN", ...)`)
- Test: `services/core-service/src/test/java/com/smartcattle/core_service/integration/operations/acceptance/TaskAcceptanceIntegrationTest.java`

**Interfaces:**
- Produces: table `medication_doses(id, farm_id, cattle_id, work_task_id, source, medication_id, medication_name, withdrawal_period_days, given_at, created_by, created_at)`; column `work_task_specs.medication_id`; `MedicationDoseRepository.DOSED : Set<String>` = `{"vacc","deworm"}`; `int MedicationDoseRepository.recordHandIn(UUID farm, UUID task, String taskType, UUID actor, LocalDateTime at)`.

- [x] **Step 0: Impact**

Run: `node .gitnexus/run.cjs impact "handIn" --direction upstream --repo .`
Expected: callers = `AcceptanceController.handIn` (+ tests). Note the risk level in the report to the owner.

- [x] **Step 1: Write the failing test** (add to `TaskAcceptanceIntegrationTest`, next to `aSickCowMissesTheLotsVaccineAndIsVaccinatedOnceWellAgain`; add `"medication_doses"` as the FIRST entry of the cleanup table list, and `"inventory_movements"` then `"medications"` AFTER `"treatment_records"`, `"expense_records"` and `"feeding_schedules"` — those tables point at `medications`, so they must be emptied first)

A field worker may start reviewed work only from 30 minutes before its time (`WorkTaskLifecycleService.EARLY_START`). The plan items below are at 08:00 and 15:30, so each test moves the task's time to an hour ago (with `clock`, not the database's clock) right after assigning it, so the result does not depend on when the suite runs (and `due_at` an hour later: `ck_work_due` needs `due_at >= scheduled_at`).

```java
    @Test
    void aHandedInVaccineRecordsOneDosePerCowWithTheDrugsWithdrawalDays() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        String med = call(write(post("/medications"), a), Map.of("name", "Ivermectin 1%", "dosageForm", "Tiêm", "unit", "ml",
                "basicInstructions", "Tiêm dưới da", "withdrawalPeriodDays", 28, "referencePrice", 1000), 201).path("id").asText();
        var vacc = new HashMap<String, Object>(task("VACCINE", "Tẩy giun", "08:00", 30, 1, 1));
        vacc.put("type", "deworm");
        vacc.put("medicationId", med);
        vacc.put("quantity", 5);
        vacc.put("unit", "ml/con");
        vacc.put("evidence", List.of(Map.of("kind", "doc", "label", "Liều", "optional", false)));
        String template = call(write(post("/care-templates"), a), Map.of("name", "Tẩy giun 10 ngày", "lengthDays", 10,
                "phases", List.of(Map.of("name", "Cả kỳ", "fromDay", 1, "toDay", 10)), "tasks", List.of(vacc)), 201).path("id").asText();
        String lot = call(write(post("/production-batches"), a), Map.of("name", "Lô TG", "startDate", today().toString()), 201).path("id").asText();
        call(write(put("/production-batches/" + lot + "/care-plan"), a), Map.of("templateId", template, "startDate", today().toString()), 200);
        barnWithCattle(a, UUID.fromString(lot), 3);
        JsonNode item = type(read(a, "/care-plans/day?date=" + today()).path("items"), "deworm");
        String task = call(write(post("/care-plans/day/assign"), a), Map.of("productionBatchId", lot, "date", today().toString(),
                "slot", item.path("slot").asText(), "membershipId", mai.member()), 200).path("workTaskId").asText();
        // Due an hour ago, whatever the time the suite runs: a worker opens reviewed work from 30 minutes before its time.
        jdbc.update("update work_tasks set scheduled_at=?, due_at=? where id=?", clock.now().minusHours(1).withNano(0), clock.now().plusHours(1).withNano(0), UUID.fromString(task));
        start(mai, task);
        call(write(post("/work-tasks/" + task + "/evidence"), mai), Map.of("items", List.of(Map.of("index", 0, "value", "5 ml/con"))), 200);
        assertThat(jdbc.queryForObject("select count(*) from medication_doses where work_task_id=?", Integer.class, UUID.fromString(task))).isZero();

        call(write(post("/work-tasks/" + task + "/hand-in"), mai), Map.of(), 200);

        // Every cow of the lot got it when the work was handed in, before the owner looks: the sale check sees it at once.
        var doses = jdbc.queryForList("select cattle_id, source, medication_name, withdrawal_period_days, given_at from medication_doses where work_task_id=?",
                UUID.fromString(task));
        assertThat(doses).hasSize(3);
        assertThat(doses).allSatisfy(d -> {
            assertThat(d.get("source")).isEqualTo("DEWORM");
            assertThat(d.get("medication_name")).isEqualTo("Ivermectin 1%");
            assertThat(d.get("withdrawal_period_days")).isEqualTo(28);
            assertThat(d.get("given_at")).isNotNull();
        });
        // A second press changes nothing; the catalog changed later does not change what was given.
        call(write(post("/work-tasks/" + task + "/hand-in"), mai), Map.of(), 200);
        jdbc.update("update medications set withdrawal_period_days=7 where id=?", UUID.fromString(med));
        assertThat(jdbc.queryForList("select withdrawal_period_days from medication_doses where work_task_id=?", Integer.class, UUID.fromString(task)))
                .containsOnly(28);
    }

    @Test
    void aLotVaccineWithNoDrugNamedRecordsADoseOfUnknownWithdrawal() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        UUID lot = lotWithPlan(a, today());
        barnWithCattle(a, lot, 2);
        JsonNode item = type(read(a, "/care-plans/day?date=" + today()).path("items"), "vacc");
        String task = call(write(post("/care-plans/day/assign"), a), Map.of("productionBatchId", lot, "date", today().toString(),
                "slot", item.path("slot").asText(), "membershipId", mai.member()), 200).path("workTaskId").asText();
        jdbc.update("update work_task_specs set evidence='[]'::jsonb where work_task_id=?", UUID.fromString(task));
        jdbc.update("update work_tasks set scheduled_at=?, due_at=? where id=?", clock.now().minusHours(1).withNano(0), clock.now().plusHours(1).withNano(0), UUID.fromString(task));
        start(mai, task);
        call(write(post("/work-tasks/" + task + "/hand-in"), mai), Map.of(), 200);

        var doses = jdbc.queryForList("select source, medication_id, medication_name, withdrawal_period_days from medication_doses where work_task_id=?",
                UUID.fromString(task));
        assertThat(doses).hasSize(2);
        assertThat(doses).allSatisfy(d -> {
            assertThat(d.get("source")).isEqualTo("VACCINE");
            assertThat(d.get("medication_id")).isNull();
            assertThat(d.get("medication_name")).isEqualTo("Tiêm tụ huyết trùng");
            assertThat(d.get("withdrawal_period_days")).isNull();
        });
    }
```

- [x] **Step 2: Run test to verify it fails**

Run: `./mvnw -o -q test -Dtest='TaskAcceptanceIntegrationTest#aHandedInVaccine*+aLotVaccineWithNoDrug*' -Dsurefire.failIfNoSpecifiedTests=false`
Expected: FAIL — `relation "medication_doses" does not exist`.

- [x] **Step 3: Write the migration**

```sql
-- Bán bò · thời gian phân rã thuốc: every drug a cow was given by handed-in work (Tiêm phòng, Tẩy giun, Tiêm bù),
-- one row per cow per task, with the drug's withdrawal days as they were when given (NULL = unknown, blocks a sale).
-- Case treatments stay in treatment_records; the sale check reads both.
ALTER TABLE work_task_specs ADD COLUMN medication_id UUID;
ALTER TABLE work_task_specs ADD CONSTRAINT fk_work_task_specs_medication
    FOREIGN KEY (farm_id, medication_id) REFERENCES medications(farm_id, id);

CREATE TABLE medication_doses (
    id UUID PRIMARY KEY,
    farm_id UUID NOT NULL REFERENCES farms(id),
    cattle_id UUID NOT NULL,
    work_task_id UUID NOT NULL,
    source VARCHAR(10) NOT NULL CHECK (source IN ('VACCINE', 'DEWORM', 'CATCH_UP')),
    medication_id UUID,
    medication_name VARCHAR(150) NOT NULL CHECK (length(trim(medication_name)) > 0),
    withdrawal_period_days INTEGER CHECK (withdrawal_period_days >= 0),
    given_at TIMESTAMP NOT NULL,
    created_by UUID NOT NULL REFERENCES users(id),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (farm_id, work_task_id, cattle_id),
    FOREIGN KEY (farm_id, cattle_id) REFERENCES cattle(farm_id, id),
    FOREIGN KEY (farm_id, work_task_id) REFERENCES work_tasks(farm_id, id),
    FOREIGN KEY (farm_id, medication_id) REFERENCES medications(farm_id, id)
);
CREATE INDEX idx_medication_doses_cattle ON medication_doses(farm_id, cattle_id, given_at);
```

- [x] **Step 4: Write the repository**

```java
package com.smartcattle.core_service.domain.operations.health;

import java.time.LocalDateTime;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Drugs given by handed-in work, cow by cow, for the sale's withdrawal check. A vaccine or deworming is handed in once for
 * all its cows, so each cow's dose is dated at the hand-in. The cows: those listed on the work (not skipped), else the
 * lot's cows now, less the ones kept for a catch-up shot. The drug: the catch-up's own, else the one named on the work,
 * else the lot plan item's; none named leaves it unknown (the sale is blocked until a vet's record says otherwise).
 */
@Repository
@RequiredArgsConstructor
public class MedicationDoseRepository {
    /** Work whose hand-in means its cows were given a drug (a Tiêm bù is a vacc too). */
    public static final Set<String> DOSED = Set.of("vacc", "deworm");

    private final JdbcTemplate jdbc;

    /** Records the work's doses once; a second hand-in (after a return) keeps the first time given. */
    public int recordHandIn(UUID farm, UUID task, String taskType, UUID actor, LocalDateTime at) {
        String source = "deworm".equals(taskType) ? "DEWORM" : "VACCINE";
        return jdbc.update("""
                WITH listed AS (
                    SELECT t.cattle_id FROM work_task_targets t
                    WHERE t.farm_id = ? AND t.work_task_id = ? AND t.skipped IS NULL),
                lot AS (
                    SELECT c.id AS cattle_id FROM work_task_specs s
                    JOIN cattle c ON c.farm_id = s.farm_id AND c.production_batch_id = s.production_batch_id
                    WHERE s.farm_id = ? AND s.work_task_id = ? AND c.status = 'ACTIVE' AND c.deleted_at IS NULL
                      AND NOT EXISTS (SELECT 1 FROM vaccine_deferrals d
                          WHERE d.farm_id = s.farm_id AND d.cattle_id = c.id AND d.production_batch_id = s.production_batch_id
                            AND d.missed_on = s.plan_date AND d.slot = s.plan_slot)),
                cows AS (
                    SELECT cattle_id FROM listed
                    UNION SELECT cattle_id FROM lot WHERE NOT EXISTS (SELECT 1 FROM listed)),
                drug AS (
                    -- The plan item of that slot on that day of the lot's plan (two phases may share a time and title).
                    SELECT med FROM (
                        SELECT s.medication_id AS med, 1 AS rank FROM work_task_specs s
                        WHERE s.farm_id = ? AND s.work_task_id = ? AND s.medication_id IS NOT NULL
                        UNION ALL
                        SELECT NULLIF(item->>'medicationId', '')::uuid, 2 FROM work_task_specs s
                        JOIN production_batch_care_plans p ON p.farm_id = s.farm_id AND p.production_batch_id = s.production_batch_id
                        CROSS JOIN LATERAL jsonb_array_elements(p.tasks) item
                        WHERE s.farm_id = ? AND s.work_task_id = ? AND s.plan_slot = left(item->>'time', 5) || '|' || (item->>'title')
                          AND (s.plan_date - p.start_date + 1) BETWEEN (item->>'fromDay')::int AND (item->>'toDay')::int
                    ) named ORDER BY (med IS NULL), rank LIMIT 1)
                INSERT INTO medication_doses(id, farm_id, cattle_id, work_task_id, source, medication_id, medication_name,
                    withdrawal_period_days, given_at, created_by)
                SELECT gen_random_uuid(), ?, cows.cattle_id, ?, CASE WHEN cu.id IS NOT NULL THEN 'CATCH_UP' ELSE ? END,
                    m.id, COALESCE(m.name, w.title), m.withdrawal_period_days, ?, ?
                FROM cows
                JOIN work_tasks w ON w.farm_id = ? AND w.id = ?
                LEFT JOIN vaccine_deferrals cu ON cu.farm_id = ? AND cu.work_task_id = ? AND cu.cattle_id = cows.cattle_id
                LEFT JOIN drug ON true
                LEFT JOIN medications m ON m.farm_id = ? AND m.id = COALESCE(cu.medication_id, drug.med)
                ON CONFLICT (farm_id, work_task_id, cattle_id) DO NOTHING
                """,
                farm, task, farm, task, farm, task, farm, task,
                farm, task, source, at, actor,
                farm, task, farm, task, farm);
    }
}
```

- [x] **Step 5: Hook it into the hand-in**

In `TaskReviewService` add the field after `private final ReadingReviewService readings;`:

```java
    private final com.smartcattle.core_service.domain.operations.health.MedicationDoseRepository doses;
```

In `handIn`, directly after `repo.event(farm, task, "HAND_IN", actor, why, spec.submitted());` add:

```java
        // The cows were given the drug when the work was done: their withdrawal starts now, whatever the owner decides.
        if (com.smartcattle.core_service.domain.operations.health.MedicationDoseRepository.DOSED.contains(spec.taskType()))
            doses.recordHandIn(farm, task, spec.taskType(), actor, at.withNano(0));
```

- [x] **Step 6: Run the two tests and the class**

Run: `./mvnw -o -q test -Dtest='TaskAcceptanceIntegrationTest' -Dsurefire.failIfNoSpecifiedTests=false`
Expected: PASS (whole class, so the catch-up test and the cleanup list still hold).

- [x] **Step 7: Chờ chủ dự án duyệt diff** (không commit).

---

### Task 2: Việc tiêm / tẩy giun giao lẻ mang theo thuốc

**Files:**
- Modify: `.../operations/acceptance/AcceptanceDtos.java:94-95` (`SpecRequest`)
- Modify: `.../operations/acceptance/AcceptanceService.java:57-79` (`put`)
- Modify: `.../operations/acceptance/AcceptanceRepository.java:101-114` (`put`) and the `Spec` read (`spec(...)` / `specs(...)` row mapper)
- Test: `TaskAcceptanceIntegrationTest.java`

**Interfaces:**
- Consumes: column `work_task_specs.medication_id` (Task 1).
- Produces: `SpecRequest(String taskType, String reviewLevel, List<Evidence> evidence, UUID toBarnId, UUID medicationId)`; `Spec.medicationId : UUID` in `GET /work-task-specs`; `AcceptanceRepository.put(UUID farm, UUID task, String type, String level, List<Evidence> evidence, UUID toBarn, UUID medication)`; `boolean AcceptanceRepository.medicationInUse(UUID farm, UUID medication)`.

- [x] **Step 0: Impact**

Run: `node .gitnexus/run.cjs impact "SpecRequest" --direction upstream --repo .` and `... impact "put" ...` scoped to `AcceptanceRepository`; also `grep -rn "new SpecRequest(" services/core-service/src` (records are built by Jackson; Java callers must gain the new argument).

- [x] **Step 1: Write the failing test**

```java
    @Test
    void aOneOffVaccineNamesItsDrugAndTheDoseCarriesIt() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        String med = call(write(post("/medications"), a), Map.of("name", "Vắc-xin LMLM", "dosageForm", "Tiêm", "unit", "liều",
                "basicInstructions", "Tiêm bắp", "withdrawalPeriodDays", 21, "referencePrice", 1000), 201).path("id").asText();
        UUID barn = barnWithCattle(a, null, 2);
        List<String> cows = jdbc.queryForList("select id::text from cattle where barn_id=? order by code", String.class, barn);
        String task = taskFor(a, mai, "repair");
        // Only Tiêm phòng / Tẩy giun name a drug, and only one of the farm's in use.
        call(write(put("/work-tasks/" + task + "/spec"), a), Map.of("taskType", "repair", "medicationId", med), 400);
        call(write(put("/work-tasks/" + task + "/spec"), a), Map.of("taskType", "vacc", "medicationId", UUID.randomUUID()), 400);
        JsonNode spec = call(write(put("/work-tasks/" + task + "/spec"), a), Map.of("taskType", "vacc", "medicationId", med,
                "evidence", List.of(Map.of("kind", "doc", "label", "Số lô thuốc", "optional", false))), 200);
        assertThat(spec.path("medicationId").asText()).isEqualTo(med);
        call(write(put("/work-tasks/" + task + "/targets"), a), Map.of("cattleIds", cows), 200);
        start(mai, task);
        call(write(post("/work-tasks/" + task + "/evidence"), mai), Map.of("items", List.of(Map.of("index", 0, "value", "LOT-7"))), 200);
        call(write(post("/work-tasks/" + task + "/hand-in"), mai), Map.of(), 200);

        assertThat(jdbc.queryForList("select medication_name || ':' || withdrawal_period_days from medication_doses where work_task_id=?",
                String.class, UUID.fromString(task))).containsExactly("Vắc-xin LMLM:21", "Vắc-xin LMLM:21");
    }
```

- [x] **Step 2: Run test to verify it fails**

Run: `./mvnw -o -q test -Dtest='TaskAcceptanceIntegrationTest#aOneOffVaccine*' -Dsurefire.failIfNoSpecifiedTests=false`
Expected: FAIL — first `400` call returns 200 (unknown field ignored) or `medicationId` missing from the spec.

- [x] **Step 3: DTO**

```java
    public record SpecRequest(@NotBlank String taskType, String reviewLevel, @Size(max = 12) List<@Valid Evidence> evidence,
            UUID toBarnId, UUID medicationId) {}
```

Add `UUID medicationId` as the last component of the `Spec` record in `AcceptanceDtos`. Its only other construction, `Spec.withRation(bags)` (`AcceptanceDtos.java:36-39`), copies the spec and must pass `medicationId` on, not `null`. The repository row mapper reads it.

- [x] **Step 4: Service rule** (in `AcceptanceService.put`, before `List<Evidence> evidence = ...`)

```java
        // Tiêm phòng / Tẩy giun given on their own name the drug, so the cows' withdrawal is known when they are sold.
        if (r.medicationId() != null && !MedicationDoseRepository.DOSED.contains(type.key()))
            throw new AppException(ErrorCode.INVALID_INPUT, "Only Tiêm phòng and Tẩy giun name a drug");
        if (r.medicationId() != null && !repo.medicationInUse(farm, r.medicationId()))
            throw new AppException(ErrorCode.INVALID_INPUT, "Unknown or unused drug");
```

and the return line becomes:

```java
        return feedChecks.withRation(farm, repo.put(farm, task, type.key(), level, evidence, r.toBarnId(), r.medicationId()));
```

(import `com.smartcattle.core_service.domain.operations.health.MedicationDoseRepository`).

- [x] **Step 5: Repository**

```java
    public Spec put(UUID farm, UUID task, String type, String level, List<Evidence> evidence, UUID toBarn) {
        return put(farm, task, type, level, evidence, toBarn, null);
    }

    public Spec put(UUID farm, UUID task, String type, String level, List<Evidence> evidence, UUID toBarn, UUID medication) {
        jdbc.update("""
                INSERT INTO work_task_specs(work_task_id,farm_id,task_type,review_level,evidence,to_barn_id,medication_id) VALUES (?,?,?,?,?::jsonb,?,?)
                ON CONFLICT (work_task_id) DO UPDATE SET task_type=EXCLUDED.task_type, review_level=EXCLUDED.review_level,
                    evidence=EXCLUDED.evidence, to_barn_id=EXCLUDED.to_barn_id, medication_id=EXCLUDED.medication_id,
                    submitted='[]'::jsonb, submitted_by=NULL, submitted_at=NULL, review_state='OPEN', checks=NULL, suspect=false,
                    handed_in_by=NULL, handed_in_at=NULL, decision=NULL, decision_note=NULL, decided_by=NULL, decided_at=NULL,
                    redo_due_at=NULL, updated_at=now()
                """, task, farm, type, level, write(evidence), toBarn, medication);
        return spec(farm, task).orElseThrow();
    }

    /** Whether the drug is the farm's and in use. */
    public boolean medicationInUse(UUID farm, UUID medication) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM medications WHERE farm_id=? AND id=? AND status='ACTIVE')", Boolean.class, farm, medication));
    }
```

The three reads of a spec (`spec`, `specs`, the review queue) select `s.*`, so only the `RowMapper<Spec>` changes: add `r.getObject("medication_id", UUID.class)` as the new last constructor argument.

- [x] **Step 6: Regenerate the web types**

The web types are generated from the OpenAPI files in `docs/api`, not from the Java code. First add `medicationId` (`type: string, format: uuid, nullable: true`, "Tiêm phòng / Tẩy giun only: the drug given") to the inline request body of `PUT /work-tasks/{id}/spec` (`docs/api/openapi-task-acceptance-v1.yaml:99-112`) and to `components.schemas.Spec` (`:1632-1653`). Then in `apps/web-admin` run `pnpm gen:api` (`node scripts/gen-api-types.mjs`: every `docs/api/openapi-*.{yaml,json}` → `src/api/generated/<name>.ts`, formatted by prettier). There is no `SpecRequest` schema: the request body is inline.

- [x] **Step 7: Run tests**

Run: `./mvnw -o -q test -Dtest='TaskAcceptanceIntegrationTest' -Dsurefire.failIfNoSpecifiedTests=false`
Expected: PASS.

- [x] **Step 8: Chờ chủ dự án duyệt diff.**

---

### Task 3: Kiểm tra lúc bán đọc cả liều tiêm phòng / tẩy giun

**Files:**
- Modify: `services/core-service/src/main/java/com/smartcattle/core_service/domain/sales/repository/SaleWithdrawalRepository.java` (`activeTreatments`)
- Test: `services/core-service/src/test/java/com/smartcattle/core_service/integration/sales/SaleWithdrawalSafetyIntegrationTest.java`

**Interfaces:**
- Consumes: `medication_doses` (Task 1).
- Produces: `activeTreatments(farm, ids)` returns doses as `TreatmentEvidence(id, cattleId, startedAt = given_at, endedAt = given_at, hasMedication = true, withdrawalDays, medicationName)` — `SaleWithdrawalPolicy` is unchanged.

- [x] **Step 0: Impact**

Run: `node .gitnexus/run.cjs impact "activeTreatments" --direction upstream --repo .`
Expected: `SaleWithdrawalPolicy.requireClearForSale / requireReadyClearance / planReasons` (sale preview, confirm, plans).

- [x] **Step 1: Write the failing test** (add to `SaleWithdrawalSafetyIntegrationTest`; it needs a dose row, written straight to the table as the hand-in would)

```java
    private void dose(Actor a, String cattleId, String medId, Integer days, String givenAt) {
        UUID task = UUID.randomUUID();
        // work_tasks: NOT NULL id, farm_id, scheduled_at, assigned_membership_id, status, created_by (V4); a source-less
        // task needs title, due_at, priority (V59 ck_work_source); COMPLETED needs progress_percent 100 (ck_work_progress).
        jdbc.update("insert into work_tasks(id,farm_id,title,status,priority,progress_percent,created_by,assigned_membership_id,"
                + "scheduled_at,due_at) values (?,?,'Tẩy giun','COMPLETED','NORMAL',100,?,?,?::timestamp,?::timestamp)",
                task, a.farm(), a.user(), a.member(), givenAt, givenAt);
        jdbc.update("insert into medication_doses(id,farm_id,cattle_id,work_task_id,source,medication_id,medication_name,"
                + "withdrawal_period_days,given_at,created_by) values (?,?,?,?,'DEWORM',?::uuid,'Ivermectin 1%',?,?::timestamp,?)",
                UUID.randomUUID(), a.farm(), UUID.fromString(cattleId), task, medId, days, givenAt, a.user());
    }

    @Test
    void aLotDewormingBlocksTheSaleUntilItsWithdrawalEndsAndAnUnknownOneBlocksForGood() throws Exception {
        Actor a = owner();
        String med = medication(a, 28);

        // Given 2026-08-01 08:00 with 28 days: blocked until 2026-08-29 08:00, sold from then on.
        String cow = cattle(a);
        dose(a, cow, med, 28, "2026-08-01T08:00:00");
        write(a, "/sale-transactions/preview", saleDraft(cow, "2026-08-29T07:59:59", null), 409);
        var clear = write(a, "/sale-transactions/preview", saleDraft(cow, "2026-08-29T08:00:00", null), 201);
        write(a, "/sale-transactions/confirm", Map.of("previewId", clear.path("id").asString()), 201);

        // A deworming and a later treatment: the later clearing wins.
        String both = cattle(a);
        dose(a, both, med, 28, "2026-08-01T08:00:00");
        String med3 = medication(a, 3);
        treatment(a, both, med3, "2026-08-27T08:00:00", "2026-08-28T10:00:00"); // clears 2026-08-31T10:00
        write(a, "/sale-transactions/preview", saleDraft(both, "2026-08-31T09:59:59", null), 409);
        write(a, "/sale-transactions/preview", saleDraft(both, "2026-08-31T10:00:00", null), 201);

        // No drug named on the work: unknown withdrawal, never sold on a guess.
        String unknown = cattle(a);
        dose(a, unknown, null, null, "2026-06-01T08:00:00");
        write(a, "/sale-transactions/preview", saleDraft(unknown, "2026-09-01T10:00:00", null), 409);
    }
```

The test class's `Actor` is `(token, farm, user)`; add `UUID member` and read it in `owner()` from `data.at("/user/memberships/0/id")` (the same response already gives `/user/memberships/0/farmId`). Check that path once against the `/test/farms` response before relying on it.

- [x] **Step 2: Run test to verify it fails**

Run: `./mvnw -o -q test -Dtest='SaleWithdrawalSafetyIntegrationTest#aLotDeworming*' -Dsurefire.failIfNoSpecifiedTests=false`
Expected: FAIL — the first preview returns 201 (doses are not read yet).

- [x] **Step 3: Implementation** — replace the SQL in `activeTreatments`:

```java
        return jdbc.query("""
                SELECT * FROM (
                    SELECT t.id, t.cattle_id, t.started_at, t.ended_at,
                           (t.medication_id IS NOT NULL) AS has_medication,
                           t.withdrawal_period_days AS withdrawal_days,
                           COALESCE(t.medication_name, m.name, t.condition_description) AS medication_name
                    FROM treatment_records t
                    LEFT JOIN medications m ON m.farm_id = t.farm_id AND m.id = t.medication_id
                    WHERE t.farm_id = :farm AND t.cattle_id IN (:ids) AND t.record_status = 'ACTIVE'
                    UNION ALL
                    -- A drug given by a lot's vaccine or deworming (or a one-off / catch-up shot): over when given; a dose
                    -- always means a drug, so an unknown withdrawal blocks.
                    SELECT d.id, d.cattle_id, d.given_at, d.given_at, TRUE, d.withdrawal_period_days, d.medication_name
                    FROM medication_doses d
                    WHERE d.farm_id = :farm AND d.cattle_id IN (:ids)
                ) given
                ORDER BY cattle_id, started_at, id
                """,
```

Update the class Javadoc: "Batched read access to case treatments and work-given doses for medication withdrawal safety checks."

- [x] **Step 4: Run tests**

Run: `./mvnw -o -q test -Dtest='SaleWithdrawalSafetyIntegrationTest' -Dsurefire.failIfNoSpecifiedTests=false`
Expected: PASS (old 3 tests + new one).

- [x] **Step 5: Áp dev và thử thật**

Sao lưu dev DB (`docker exec smartcattle-db pg_dump ... > reports/db-backups/dev_before_V224_V225_2026-11-xx.dump`), khởi động lại core (Flyway chạy V224 và V225), giao một việc Tẩy giun Ivermectin cho lô thử, nhân viên nộp, kiểm `select * from medication_doses`, rồi thử xem trước bán con đó → bị chặn.

- [x] **Step 6: Chờ chủ dự án duyệt diff.**

---

### Task 4: Web — Kho › Thuốc, vắc-xin: thêm/sửa thuốc với số ngày phân rã

**Files:**
- Create: `apps/web-admin/src/api/tenant/medications.ts`
- Create: `apps/web-admin/src/hooks/queries/tenant/useMedications.ts`
- Create: `apps/web-admin/src/modules/tenant/inventory/components/MedicationDialog.tsx`
- Modify: `apps/web-admin/src/modules/tenant/inventory/pages/InventoryPage.tsx` (nút "Thêm thuốc" ở thanh công cụ khi lọc Thuốc, vắc-xin; mở dialog)
- Modify: `apps/web-admin/src/modules/tenant/inventory/components/InventoryTable.tsx` (cột "Phân rã" cho dòng MEDICATION)
- Modify: `apps/web-admin/src/modules/tenant/inventory/components/InventoryDetail.tsx` (dòng "Phân rã thuốc · N ngày" + nút sửa)

**Interfaces:**
- Consumes: `GET /medications?page&size` → `PageResponse<Medication>`; `POST /medications` (`MedicationRequest`); `PATCH /medications/{id}` (`MedicationPatch`) — types from `@/api/generated/health`.
- Produces: `useMedications(): UseQueryResult<Medication[]>`, `useMedicationDays(): Map<string, number>` (id → days), `useSaveMedication(): UseMutationResult<Medication, Error, { id?: string; body: MedicationRequest }>`.

- [x] **Step 0: Impact**

Run: `node .gitnexus/run.cjs impact "InventoryPage" --direction upstream --repo .` (and `InventoryTable`, `InventoryDetail`).

- [x] **Step 1: API wrapper**

```ts
import type { components } from '@/api/generated/health';
import { apiRequest, type PageResponse } from '@/api/http';

// Contract: /medications (owner). withdrawalPeriodDays: days after the last dose before the cow may be sold.
export type Medication = components['schemas']['Medication'];
export type MedicationRequest = components['schemas']['MedicationRequest'];
export type MedicationPatch = components['schemas']['MedicationPatch'];

/** Every drug: the server pages at most 50, so read page after page. */
export const listMedications = async (farmId: string): Promise<Medication[]> => {
  const all: Medication[] = [];
  for (let page = 0; ; page += 1) {
    const res = await apiRequest<PageResponse<Medication>>('/medications', {
      farmId,
      query: { page, size: 50 },
    });
    all.push(...res.items);
    if (res.items.length < 50) return all;
  }
};

export const createMedication = (farmId: string, body: MedicationRequest, idempotencyKey: string) =>
  apiRequest<Medication>('/medications', { method: 'POST', farmId, body, idempotencyKey });

export const patchMedication = (farmId: string, id: string, body: MedicationPatch, idempotencyKey: string) =>
  apiRequest<Medication>(`/medications/${id}`, { method: 'PATCH', farmId, body, idempotencyKey });
```

(`size` is 1–50, default 20: `OperationsRepository.java:59-60`, `PageResponse.java:8-10`. A page's list is `items`, `http.ts:95-98`. Compare with how `listDayWork` in `taskAcceptance.ts:83-94` pages.)

- [x] **Step 2: Hooks**

```ts
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useMemo } from 'react';
import {
  createMedication,
  listMedications,
  patchMedication,
  type MedicationRequest,
} from '@/api/tenant/medications';
import { useFarmSession } from '@/hooks/useFarmSession';
import { useCommandKey } from './useBarns';
import { inventoryKeys } from './useInventory';

export const medicationKeys = {
  all: (farmId: string) => ['tenant', 'medications', farmId] as const,
};

const useFarmId = () => useFarmSession().currentFarmId ?? '';

/** The farm's drugs and vaccines with their withdrawal days; owner only. */
export const useMedications = () => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: medicationKeys.all(farmId),
    queryFn: () => listMedications(farmId),
    enabled: !!farmId,
  });
};

/** Drug id → withdrawal days, for labels next to a drug's name. */
export const useMedicationDays = () => {
  const { data } = useMedications();
  // The generated Medication has id?: string, so drop rows without one to keep Map<string, number>.
  return useMemo(
    () =>
      new Map<string, number>(
        (data ?? []).flatMap((m) => (m.id ? [[m.id, m.withdrawalPeriodDays] as const] : [])),
      ),
    [data],
  );
};

/** Owner: add a drug, or change one (id); refreshes the drug list and the stock. */
export const useSaveMedication = () => {
  const farmId = useFarmId();
  const queryClient = useQueryClient();
  const keyFor = useCommandKey();
  return useMutation({
    mutationFn: ({ id, body }: { id?: string; body: MedicationRequest }) =>
      id
        ? patchMedication(farmId, id, body, keyFor({ id, body }))
        : createMedication(farmId, body, keyFor({ body })),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: medicationKeys.all(farmId) });
      void queryClient.invalidateQueries({ queryKey: inventoryKeys.all(farmId) });
    },
  });
};
```

(`withdrawalPeriodDays` is required in the generated `Medication`; `id` is optional, hence the filter.)

- [x] **Step 3: Dialog** — `MedicationDialog.tsx`, built on `Dialog`, `TextField`, `Button` exactly as `lots/components/CreateLotDialog.tsx` uses them. Fields and rules:

| Field | Control | Rule |
|---|---|---|
| Tên | `TextField` `id="med-name"` | bắt buộc, ≤150 |
| Dạng | `TextField` `id="med-form"` (gợi ý "Tiêm", "Uống") | bắt buộc, ≤100 |
| Đơn vị | `TextField` `id="med-unit"` (ml, liều, viên) | bắt buộc, ≤40 |
| **Phân rã thuốc** | `TextField type="number" min=0 step=1` `id="med-withdrawal"`, hậu tố "ngày" | **bắt buộc**, số nguyên ≥ 0 |
| Giá tham khảo | `TextField type="number" min=0` `id="med-price"`, hậu tố "đ" | bắt buộc ≥ 0 |
| Cách dùng | `Textarea` `id="med-use"` | bắt buộc, ≤2000 |

Props: `{ medication?: Medication; onClose: () => void }` — **no `open` prop**: the project `Dialog` calls `showModal()` once on mount (`Dialog.tsx:16-38`), so the parent mounts it only while open, as `InventoryPage` does with `MovementDialog` (`InventoryPage.tsx:228-236`), with `key={medication?.id ?? 'new'}` so Thêm and Sửa never share state. Imports: `Dialog` from `@/components/ui/Dialog`, `TextField` from `@/components/ui/TextField` (its suffix prop is `trailing`, e.g. `trailing={t\`ngày\`}`), `FieldLabel` and `Textarea` from `@/components/ui/Input`, `Button`. Title: `t\`Thêm thuốc, vắc-xin\`` / `t\`Sửa thuốc\``. Submit calls `useSaveMedication().mutateAsync({ id: medication?.id, body })` with `status: 'ACTIVE'`, closes on success, and shows the API error inline: 400 → `t\`Kiểm tra lại các ô còn thiếu.\``; 409 (a drug whose stock is tracked cannot change its unit, `HealthService.java:44-46`) → `t\`Thuốc đã có trong kho nên không đổi được đơn vị.\``. The withdrawal field has no hint line (visual-first): its label is enough.

- [x] **Step 4: Page wiring**
  - `InventoryPage`: a button `t\`Thêm thuốc\`` (icon `Plus`) in the `GlassToolbar` `actions` — outside `<QueryState>`, so it is there (not disabled) when the store is still empty and the first drug has to be added. Owner only. Opens `MedicationDialog` (state `adding: boolean` / `editing: Medication | null`).
  - `InventoryTable`: `COLS` (`InventoryTable.tsx:19-20`) grows from 5 to 6 columns; the new narrow column `t\`Phân rã\`` shows `t\`${d} ngày\`` for MEDICATION rows (from `useMedicationDays()`) and `—` for FEED rows and while loading, so no row shifts.
  - `InventoryDetail` (`InventoryDetail.tsx:88-93`, it gets a `StockItem`, shown for feed too): only when `item.kind === 'MEDICATION'`, look up the drug with `useMedications()` by `item.itemId`; show an iOS grouped row `t\`Phân rã thuốc\`` → `t\`${d} ngày\`` and a `t\`Sửa\`` button opening `MedicationDialog` with that `Medication`.

- [x] **Step 5: Checks**

Run: `pnpm exec tsc -p tsconfig.app.json --noEmit` → exit 0; `pnpm exec eslint src/api/tenant/medications.ts src/hooks/queries/tenant/useMedications.ts src/modules/tenant/inventory` → 0 errors; `pnpm exec lingui extract && pnpm exec lingui compile --typescript`; fill English msgstr; `pnpm run i18n:check` → PASS.

- [x] **Step 6: Bấm thử** trên `localhost:5174` (demo.owner): thêm "Doramectin" 35 ngày → bảng hiện "35 ngày"; sửa Vắc-xin LMLM 0 → 21 → bảng đổi. Chụp màn ở 1728×996 (memory playwright-viewport).

- [x] **Step 7: Chờ chủ dự án duyệt diff.**

---

### Task 5: Web — chọn thuốc khi giao Tiêm phòng / Tẩy giun hiện số ngày phân rã; Việc hôm nay có Thuốc + Liều

**Files:**
- Modify: `apps/web-admin/src/modules/tenant/lots/components/PlanTaskSheet.tsx:675-700` (Select thuốc)
- Modify: `apps/web-admin/src/modules/tenant/tasks/components/NewTaskSheet.tsx` (khối proof/ specifics cho `vacc`, `deworm`; gửi `medicationId` khi đặt spec)
- Modify: `apps/web-admin/src/api/tenant/taskAcceptance.ts:102-112` (`putTaskSpec`) and `apps/web-admin/src/hooks/queries/tenant/useTaskPlan.ts:129-136` (`useCreateDayTask` spec type) to pass `medicationId`
- Modify: `apps/web-admin/src/modules/tenant/lots/components/CareTaskForm.tsx:418-489` (drug label)

**Interfaces:**
- Consumes: `useMedicationDays()` (Task 4); `SpecRequest.medicationId` (Task 2).

- [x] **Step 0: Impact**

Run: `node .gitnexus/run.cjs impact "PlanTaskSheet" --direction upstream --repo .` and `... "NewTaskSheet" ...`.

- [x] **Step 1: Label with days** — in `PlanTaskSheet`, the medicine options become:

```tsx
  // `days` is taken in this component (`const days = to - from + 1`, PlanTaskSheet.tsx:403).
  const medDays = useMedicationDays();
  ...
                options={medicines.map((m) => {
                  const d = medDays.get(m.itemId);
                  return { value: m.itemId, label: d != null ? t`${m.name} · phân rã ${d} ngày` : m.name };
                })}
```

- [x] **Step 2: NewTaskSheet** — for `type === 'vacc' || type === 'deworm'`:
  - render the same two rows the calendar uses (Thuốc `Select` from `useInventory()` MEDICATION items with the label above, and Liều via the quantity row pattern in `PlanTaskSheet`);
  - Thuốc is required to save;
  - **at least one cow is required** (today `BY_COW` holds only readings/herdcheck, so `cowsReady` is true with no cow, and a one-off vaccine with no cow and no lot would record no dose at all);
  - the dose has no field of its own on the API: append it to the task's description like a lot's plan does (`"… · 5 ml/con"`, as `CarePlanDayService` builds the note);
  - send `medicationId` in the spec: the sheet saves through `useCreateDayTask()` (`useTaskPlan.ts:129-136`), whose inline `spec` type and `putTaskSpec` (`taskAcceptance.ts:102-112`) both gain `medicationId?: string | null`;
  - reset the drug and dose in `drop()`, and add them to `TaskDraft` (and `isTaskDraft`) so a saved draft keeps them.
- [x] **Step 2b: CareTaskForm** — its drug picker (`CareTaskForm.tsx:418-489`, methods and treatment plans) gets the same `· phân rã N ngày` label as Step 1.

- [x] **Step 3: Checks** — same commands as Task 4 Step 5.

- [x] **Step 4: Bấm thử** — Việc hôm nay › Giao việc › Tiêm phòng: chọn "Vắc-xin LMLM · phân rã 21 ngày", giao cho demo.worker1; nhân viên (web :8081) làm và Nộp; kiểm `medication_doses` có dòng 21 ngày; Lô nuôi › Xuất bán (bản hiện tại) chặn con đó.

- [x] **Step 5: Chờ chủ dự án duyệt diff.**

---

## Self-Review (đã làm khi viết)

- **Phủ luật:** L6 (điều trị + tiêm phòng + tẩy giun, chặn khi không rõ) → Task 1–3; form số ngày phân rã → Task 4; thuốc ở việc giao lẻ → Task 2, 5; ghi lúc Nộp (cách A) → Task 1; số ngày chụp lại lúc tiêm → Task 1 test.
- **Tên khớp nhau:** `MedicationDoseRepository.DOSED`, `recordHandIn`, `medication_doses`, `work_task_specs.medication_id`, `SpecRequest.medicationId`, `useMedicationDays` dùng thống nhất ở mọi task.
- **Soát độc lập (Gemini, 2026-11-22, chỉ đọc):** 4 điểm tra cứu đã có đáp án và đã đưa vào plan (cột NOT NULL của `work_tasks`, `PageResponse.items`, `size` ≤ 50, `pnpm gen:api` sinh từ `docs/api`). Đã sửa theo soát: thứ tự xoá bảng trong test, giờ việc trong test (mở sớm 30 phút), lọc mục lịch theo ngày, `Spec.withRation`, OpenAPI trước `gen:api`, fixture `work_tasks`, phân trang thuốc, `Dialog` không có `open`, `COLS` 6 cột, tên `medDays`, `useTaskPlan.ts`, bắt buộc chọn bò cho việc tiêm lẻ, liều ghi vào mô tả, `grid-cols-7`.

## Kết quả (2026-11-22)

Xong cả 6 task. Áp dev: sao lưu `reports/db-backups/dev_before_V225_2026-11-22.dump`, Flyway V225 OK, API chính 200, web + app nhân viên không lỗi. Hồi quy 131 test trên 9 lớp xanh. Gemini soát Task 1 (Task 2–5 chưa soát được vì Gemini 503); đã sửa: danh sách bỏ qua hết không lấy cả lô, cắt tên 150, thêm test làm lại / bỏ qua / tiêm bù.

## Đánh tick tiến độ

Xong mỗi task: đánh `[x]` ở đây, và đánh dấu trên sơ đồ activity (mục "Tiến độ" + dấu tick ở ô liên quan). Giai đoạn 1 xong thì ô **"Kiểm số ngày từ lần tiêm / dùng thuốc cuối…"** và **"Kiểm lại số ngày… giờ lên xe"** trên sơ đồ được tick.
