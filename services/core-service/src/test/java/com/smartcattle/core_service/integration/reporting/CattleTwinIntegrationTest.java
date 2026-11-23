package com.smartcattle.core_service.integration.reporting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisImageStorage;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** The cow's digital twin: one read with everything its page shows, field photos and where the lesions are. */
@SpringBootTest(properties = {"spring.flyway.default-schema=cattle_twin_verify",
        "spring.jpa.properties.hibernate.default_schema=cattle_twin_verify",
        "spring.datasource.hikari.schema=cattle_twin_verify"})
@AutoConfigureMockMvc
class CattleTwinIntegrationTest {
    /** Business today is 2026-09-30. */
    @TestConfiguration
    static class Fixtures {
        @Bean @Primary
        OperationsClock testOperationsClock() {
            return new OperationsClock(Clock.fixed(Instant.parse("2026-09-30T05:00:00Z"), ZoneId.of("Asia/Ho_Chi_Minh")));
        }

        /** Every permanent object reads back as a JPEG header plus its own key, so the test sees which image was served. */
        @Bean @Primary
        DiagnosisImageStorage testDiagnosisImageStorage() {
            return new DiagnosisImageStorage() {
                public StoredImage putTemporary(String key, byte[] bytes, String type) { throw new UnsupportedOperationException(); }
                public void deleteTemporary(String key) { }
                public void deletePermanent(String key) { }
                public void promoteTemporary(String from, String to) { }
                @Override public OpenedImage openPermanent(UUID farm, UUID id, String key, Duration remaining) {
                    byte[] body = jpeg(key);
                    return new OpenedImage(new ByteArrayInputStream(body), "image/jpeg", body.length);
                }
            };
        }
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;
    record Actor(String token, UUID farm, UUID user) { }
    final List<Actor> owners = new ArrayList<>();

    @AfterEach
    void cleanup() {
        assertThat(jdbc.queryForObject("select current_schema()", String.class)).isEqualTo("cattle_twin_verify");
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            for (Actor a : owners) {
                for (String t : List.of("medication_doses", "work_task_specs", "clinical_record_changes", "diagnosis_records", "diagnosis_previews", "treatment_records", "medications",
                        "vaccination_records", "vaccination_targets", "vaccination_schedules", "care_schedules",
                        "sale_plan_items", "sale_plans", "daily_feed_logs", "feed_types", "notifications", "notification_deliveries", "notification_events",
                        "cattle_batch_memberships", "expense_records", "operations_audit_logs", "work_tasks", "health_records",
                        "cattle_command_receipts", "cattle_audit_logs", "growth_records", "cattle_movement_records",
                        "cattle_intake_records", "cattle", "barns", "production_batches", "farm_subscriptions", "farm_memberships")) {
                    if (Boolean.TRUE.equals(jdbc.queryForObject("select to_regclass(?) is not null", Boolean.class, "cattle_twin_verify." + t))) {
                        jdbc.update("delete from " + t + " where farm_id=?", a.farm());
                    }
                }
                jdbc.update("delete from sync_change_logs where farm_id=?", a.farm());
                jdbc.update("delete from sync_farm_counters where farm_id=?", a.farm());
                jdbc.update("delete from farms where id=?", a.farm());
            }
            for (Actor a : owners) jdbc.update("delete from users where id=?", a.user());
        });
    }

    @Test
    void twinGathersWhatTheCowPageShows() throws Exception {
        Actor a = owner();
        String barn = pen(a, "Chuồng A");
        String cow = cattle(a, "A-01", barn);
        String mate = cattle(a, "A-02", barn);
        growth(a, cow, "2026-09-01T07:00:00", 230);
        growth(a, cow, "2026-09-29T07:00:00", 260);
        growth(a, mate, "2026-09-01T07:00:00", 200);
        growth(a, mate, "2026-09-29T07:00:00", 214);
        health(a, cow, "2026-09-20T07:30:00", "Theo dõi ăn uống", "MILD", 38.4);
        health(a, cow, "2026-09-25T07:30:00", "Theo dõi ăn uống", "MILD", 38.7);
        String cough = health(a, cow, "2026-09-29T06:40:00", "Ho khan, chảy nước mũi nhẹ", "MODERATE", 39.1);
        UUID medication = UUID.randomUUID();
        jdbc.update("""
                insert into medications(id,farm_id,name,dosage_form,unit,basic_instructions,withdrawal_period_days,reference_price,status)
                values (?,?,'Bromhexine','Dung dịch','ml','Tiêm bắp',0,18000,'ACTIVE')""", medication, a.farm());
        jdbc.update("""
                insert into treatment_records(id,farm_id,cattle_id,health_record_id,medication_id,condition_description,dosage,
                  started_at,result,quantity_used,unit_price,cost_amount,medication_name,created_by)
                values (?,?,?::uuid,?::uuid,?,'Ho khan','10 ml × 3 ngày','2026-09-29T07:00:00','Đang điều trị',10,18000,180000,'Bromhexine',?)""",
                UUID.randomUUID(), a.farm(), cow, cough, medication, a.user());
        jdbc.update("""
                insert into vaccination_records(id,farm_id,cattle_id,vaccine_name,dosage,vaccinated_at,created_by)
                values (?,?,?::uuid,'LMLM · mũi 1','2 ml','2026-06-10T08:00:00',?)""", UUID.randomUUID(), a.farm(), cow, a.user());
        UUID schedule = UUID.randomUUID();
        jdbc.update("""
                insert into vaccination_schedules(id,farm_id,target_scope,vaccine_name,prevented_disease,planned_dosage,scheduled_date,status,created_by)
                values (?,?,'CATTLE','LMLM · mũi 2','Lở mồm long móng','2 ml','2026-10-08','PLANNED',?)""", schedule, a.farm(), a.user());
        jdbc.update("insert into vaccination_targets(id,farm_id,schedule_id,cattle_id,selected,status) values (?,?,?,?::uuid,true,'PENDING')",
                UUID.randomUUID(), a.farm(), schedule, cow);
        care(a, null, cow, "2026-10-03T08:30:00", "Vệ sinh máng", "NORMAL", "PLANNED");
        care(a, barn, null, "2026-10-01T07:00:00", "Tắm chải cả chuồng", "HIGH", "PLANNED");
        care(a, null, cow, "2026-09-28T08:30:00", "Đã qua", "NORMAL", "PLANNED");
        care(a, null, cow, "2026-10-05T08:30:00", "Đã huỷ", "NORMAL", "CANCELLED");
        UUID plan = UUID.randomUUID();
        jdbc.update("insert into sale_plans(id,farm_id,name,expected_sale_date,status,created_by) values (?,?,'Đợt xuất bán T12','2026-12-15','PLANNED',?)",
                plan, a.farm(), a.user());
        jdbc.update("""
                insert into sale_plan_items(id,farm_id,sale_plan_id,cattle_id,position,expected_weight_kg,preparation_status)
                values (?,?,?,?::uuid,0,520,'PLANNED')""", UUID.randomUUID(), a.farm(), plan, cow);
        UUID feed = UUID.randomUUID();
        jdbc.update("insert into feed_types(id,farm_id,name,unit,reference_price,status) values (?,?,'Cỏ ủ','kg',2000,'ACTIVE')", feed, a.farm());
        feedLog(a, barn, feed, "2026-09-29T07:00:00", 44, false);
        feedLog(a, barn, feed, "2026-09-30T07:00:00", 33, false);
        feedLog(a, barn, feed, "2026-09-30T08:00:00", 100, true);
        UUID older = scan(a, cow, "2026-09-20T01:00:00Z", "HEALTHY", 92, null);
        UUID shoulder = scan(a, cow, "2026-09-26T10:42:00Z", "LSD", 77, "Ba cục nhỏ sau vai");
        UUID neck = scan(a, cow, "2026-09-27T00:55:00Z", "LSD", 84, "Các cục to hơn hôm qua");
        UUID neckAgain = scan(a, cow, "2026-09-28T00:55:00Z", "LSD", 80, null);
        locate(a, shoulder, "LEFT", "SHOULDER", 0.42, 0.40, 200);
        locate(a, neck, "LEFT", "NECK", 0.70, 0.30, 200);
        locate(a, neckAgain, "LEFT", "NECK", 0.72, 0.31, 200);

        JsonNode twin = read(a, "/cattle/" + cow + "/twin");
        assertThat(twin.path("code").asText()).isEqualTo("A-01");
        assertThat(twin.path("ageMonths").asInt()).isEqualTo(32);
        assertThat(twin.path("barn").path("name").asText()).isEqualTo("Chuồng A");
        assertThat(twin.path("slotNo").asInt()).isEqualTo(1);
        assertThat(twin.path("intake").path("entryDate").asText()).isEqualTo("2026-01-01");
        assertThat(twin.path("intake").path("weightKg").decimalValue()).isEqualByComparingTo("200");
        assertThat(twin.path("daysOnFarm").asInt()).isEqualTo(272);
        assertThat(twin.path("previousId").isNull()).isTrue();
        assertThat(twin.path("nextId").asText()).isEqualTo(mate);

        assertThat(twin.path("healthIndex").path("score").isInt()).isTrue();
        assertThat(decimals(twin.path("temperatures"), "celsius")).containsExactly("39.1", "38.7", "38.4");
        assertThat(texts(twin.path("weights"), "weightKg")).hasSize(3);
        assertThat(twin.path("weights").get(0).path("weightKg").decimalValue()).isEqualByComparingTo("200");
        assertThat(twin.path("weighIns").asInt()).isEqualTo(2);
        assertThat(twin.path("gain").path("kgPerDay").decimalValue()).isEqualByComparingTo("1.07");
        assertThat(twin.path("gain").path("targetKgPerDay").decimalValue()).isEqualByComparingTo("0.80");
        assertThat(twin.path("gain").path("barnAverageKgPerDay").decimalValue()).isEqualByComparingTo("0.79");

        JsonNode feedJson = twin.path("feed");
        assertThat(feedJson.path("headcount").asInt()).isEqualTo(2);
        assertThat(feedJson.path("days")).hasSize(7);
        assertThat(feedJson.path("days").get(6).path("date").asText()).isEqualTo("2026-09-30");
        assertThat(feedJson.path("days").get(6).path("kgPerHead").decimalValue()).isEqualByComparingTo("16.5");
        assertThat(feedJson.path("days").get(5).path("kgPerHead").decimalValue()).isEqualByComparingTo("22");
        assertThat(feedJson.path("averageKgPerHead").decimalValue()).isEqualByComparingTo("5.5");

        assertThat(twin.path("following").asBoolean()).isTrue();
        JsonNode cases = twin.path("cases");
        assertThat(texts(cases, "severity")).containsExactly("MODERATE", "MILD", "MILD");
        assertThat(cases.get(0).path("treatments").get(0).path("medicationName").asText()).isEqualTo("Bromhexine");
        assertThat(cases.get(0).path("treatments").get(0).path("costAmount").decimalValue()).isEqualByComparingTo("180000");
        assertThat(cases.get(0).path("recordedBy").asText()).isNotBlank();

        assertThat(texts(twin.path("vaccinations").path("given"), "vaccineName")).containsExactly("LMLM · mũi 1");
        assertThat(texts(twin.path("vaccinations").path("due"), "vaccineName")).containsExactly("LMLM · mũi 2");
        assertThat(texts(twin.path("upcoming"), "title")).containsExactly("Tắm chải cả chuồng", "Vệ sinh máng", "Đợt xuất bán T12");
        assertThat(texts(twin.path("upcoming"), "kind")).containsExactly("CARE", "CARE", "SALE");
        assertThat(twin.path("upcoming").get(2).path("expectedWeightKg").decimalValue()).isEqualByComparingTo("520");

        JsonNode scans = twin.path("scans");
        assertThat(texts(scans, "id")).containsExactly(neckAgain.toString(), neck.toString(), shoulder.toString(), older.toString());
        assertThat(scans.get(1).path("note").asText()).isEqualTo("Các cục to hơn hôm qua");
        assertThat(scans.get(1).path("location").path("region").asText()).isEqualTo("NECK");
        assertThat(scans.get(3).path("location").isNull()).isTrue();
        assertThat(scans.get(0).path("confidence").decimalValue()).isEqualByComparingTo("80");

        JsonNode lesions = twin.path("lesions");
        assertThat(texts(lesions, "region")).containsExactly("NECK", "SHOULDER");
        assertThat(texts(lesions, "number")).containsExactly("1", "2");
        assertThat(lesions.get(0).path("scanCount").asInt()).isEqualTo(2);
        assertThat(lesions.get(0).path("latestScanId").asText()).isEqualTo(neckAgain.toString());
        assertThat(lesions.get(0).path("x").decimalValue()).isEqualByComparingTo("0.72");
        assertThat(lesions.get(1).path("side").asText()).isEqualTo("LEFT");
    }

    @Test
    void barnSlotsIgnoreVoidedHealthWhenSelectingLatestTemperatureAndWorstCase() throws Exception {
        Actor a = owner();
        String barn = pen(a, "Clinical slots");
        String cow = cattle(a, "V-01", barn);
        String active = health(a, cow, "2026-09-28T07:30:00", "Valid mild observation", "MILD", 38.5);
        String voided = health(a, cow, "2026-09-29T07:30:00", "Mistaken severe fever", "SEVERE", 40.5);
        voidClinical(a, "/health-records/" + voided);

        JsonNode slot = read(a, "/barns/" + barn + "/slots").path("cattle").get(0);
        assertThat(slot.path("latestHealth").path("id").asText()).isEqualTo(active);
        assertThat(slot.path("latestHealth").path("severity").asText()).isEqualTo("MILD");
        JsonNode index = slot.path("healthIndex");
        assertThat(index.path("temperature").path("celsius").decimalValue()).isEqualByComparingTo("38.5");
        assertThat(index.path("temperature").path("observedAt").asText()).isEqualTo("2026-09-28T07:30:00");
        assertThat(index.path("cases").path("worst").asText()).isEqualTo("MILD");
        assertThat(index.path("cases").path("symptoms").asText()).isEqualTo("Valid mild observation");
        // Normal temperature: 25/25; mild case: 15/20; no other measured factors => 40/45.
        assertThat(index.path("score").asInt()).isEqualTo(89);
        assertThat(read(a, "/cattle/" + cow + "/twin").path("healthIndex")).isEqualTo(index);
    }

    @Test
    void onlyVoidedClinicalDataProducesNoCurrentReadouts() throws Exception {
        Actor a = owner();
        String barn = pen(a, "Voided-only slots");
        String cow = cattle(a, "V-02", barn);
        String health = health(a, cow, "2026-09-29T07:30:00", "Mistaken severe fever", "SEVERE", 40.5);
        String vaccine = call(as(post("/vaccination-records"), a), Map.of("cattleId", cow,
                "vaccineName", "Mistaken dose", "dosage", "2 ml", "vaccinatedAt", "2026-09-29T08:00:00"), 201)
                .path("id").asText();
        voidClinical(a, "/health-records/" + health);
        voidClinical(a, "/vaccination-records/" + vaccine);

        JsonNode slot = read(a, "/barns/" + barn + "/slots").path("cattle").get(0);
        assertThat(slot.path("latestHealth").isNull()).isTrue();
        JsonNode index = slot.path("healthIndex");
        assertThat(index.path("temperature").isNull()).isTrue();
        assertThat(index.path("cases").path("worst").isNull()).isTrue();
        assertThat(index.path("vaccination").isNull()).isTrue();
        assertThat(index.path("score").asInt()).isEqualTo(100);

        JsonNode twin = read(a, "/cattle/" + cow + "/twin");
        assertThat(twin.path("healthIndex")).isEqualTo(index);
        assertThat(twin.path("temperatures")).isEmpty();
        assertThat(twin.path("cases")).isEmpty();
        assertThat(twin.path("following").asBoolean()).isFalse();
        assertThat(twin.path("vaccinations").path("given")).isEmpty();
    }

    @Test
    void twinKeepsActiveClinicalHistoryWithoutVoidedCasesOrTemperatures() throws Exception {
        Actor a = owner();
        String barn = pen(a, "Historical observations");
        String cow = cattle(a, "V-03", barn);
        String active = health(a, cow, "2026-06-10T07:30:00", "Valid old observation", "MILD", 38.4);
        String voided = health(a, cow, "2026-09-29T07:30:00", "Mistaken recent fever", "SEVERE", 40.5);
        voidClinical(a, "/health-records/" + voided);

        JsonNode twin = read(a, "/cattle/" + cow + "/twin");
        assertThat(texts(twin.path("cases"), "id")).containsExactly(active);
        assertThat(decimals(twin.path("temperatures"), "celsius")).containsExactly("38.4");
        assertThat(twin.path("following").asBoolean()).isFalse();
        assertThat(twin.path("healthIndex").path("temperature").isNull()).isTrue();
        assertThat(twin.path("healthIndex").path("cases").path("worst").isNull()).isTrue();
        // The latest valid observation remains visible even outside the score's 14-day window.
        JsonNode slot = read(a, "/barns/" + barn + "/slots").path("cattle").get(0);
        assertThat(slot.path("latestHealth").path("id").asText()).isEqualTo(active);
    }

    @Test
    void twinKeepsOnlyActiveTreatmentsOnActiveCases() throws Exception {
        Actor a = owner();
        String cow = cattle(a, "V-04", pen(a, "Treatment observations"));
        String first = health(a, cow, "2026-09-28T07:30:00", "First observation", "MILD", 38.4);
        String second = health(a, cow, "2026-09-27T07:30:00", "Second observation", "MILD", 38.5);
        treatment(a, cow, first, "Active first treatment", "2026-09-28T08:00:00");
        String voided = treatment(a, cow, first, "Mistaken treatment", "2026-09-28T09:00:00");
        treatment(a, cow, second, "Active second treatment", "2026-09-27T08:00:00");
        voidClinical(a, "/treatment-records/" + voided);

        JsonNode cases = read(a, "/cattle/" + cow + "/twin").path("cases");
        assertThat(texts(cases, "id")).containsExactly(first, second);
        assertThat(texts(cases.get(0).path("treatments"), "medicationName")).containsExactly("Active first treatment");
        assertThat(texts(cases.get(1).path("treatments"), "medicationName")).containsExactly("Active second treatment");
    }

    @Test
    void barnSlotsAndTwinUseLastActiveVaccinationWithoutChangingPendingPlans() throws Exception {
        Actor a = owner();
        String barn = pen(a, "Vaccination observations");
        String cow = cattle(a, "V-05", barn);
        call(as(post("/vaccination-records"), a), Map.of("cattleId", cow,
                "vaccineName", "Valid historical dose", "dosage", "2 ml", "vaccinatedAt", "2026-06-10T08:00:00"), 201);
        String voided = call(as(post("/vaccination-records"), a), Map.of("cattleId", cow,
                "vaccineName", "Mistaken latest dose", "dosage", "2 ml", "vaccinatedAt", "2026-09-29T08:00:00"), 201)
                .path("id").asText();
        voidClinical(a, "/vaccination-records/" + voided);
        UUID schedule = UUID.randomUUID();
        jdbc.update("""
                insert into vaccination_schedules(id,farm_id,target_scope,vaccine_name,prevented_disease,planned_dosage,scheduled_date,status,created_by)
                values (?,?,'CATTLE','Pending next dose','LSD','2 ml','2026-10-08','PLANNED',?)""", schedule, a.farm(), a.user());
        jdbc.update("insert into vaccination_targets(id,farm_id,schedule_id,cattle_id,selected,status) values (?,?,?,?::uuid,true,'PENDING')",
                UUID.randomUUID(), a.farm(), schedule, cow);

        JsonNode slot = read(a, "/barns/" + barn + "/slots").path("cattle").get(0);
        JsonNode vaccination = slot.path("healthIndex").path("vaccination");
        assertThat(vaccination.path("lastVaccine").asText()).isEqualTo("Valid historical dose");
        assertThat(vaccination.path("lastVaccinatedAt").asText()).isEqualTo("2026-06-10T08:00:00");
        assertThat(vaccination.path("nextVaccine").asText()).isEqualTo("Pending next dose");
        assertThat(vaccination.path("nextDate").asText()).isEqualTo("2026-10-08");
        assertThat(vaccination.path("overdue").asInt()).isZero();

        JsonNode vaccines = read(a, "/cattle/" + cow + "/twin").path("vaccinations");
        assertThat(texts(vaccines.path("given"), "vaccineName")).containsExactly("Valid historical dose");
        assertThat(texts(vaccines.path("due"), "vaccineName")).containsExactly("Pending next dose");
    }

    @Test
    void anAcceptedVaccinationTaskCountsAsAShotNamedByItsVaccine() throws Exception {
        Actor a = owner();
        String barn = pen(a, "Vaccination by task");
        String cow = cattle(a, "V-06", barn);
        UUID member = jdbc.queryForObject("select id from farm_memberships where farm_id=? and user_id=?", UUID.class,
                a.farm(), a.user());
        UUID task = UUID.randomUUID();
        jdbc.update("insert into work_tasks(id,farm_id,title,status,priority,progress_percent,created_by,assigned_membership_id,"
                + "scheduled_at,due_at) values (?,?,'Tiêm phòng · V-06','COMPLETED','NORMAL',100,?,?,"
                + "'2026-10-01T08:00'::timestamp,'2026-10-01T10:00'::timestamp)", task, a.farm(), a.user(), member);
        jdbc.update("insert into work_task_specs(work_task_id,farm_id,task_type,review_level,review_state) "
                + "values (?,?,'vacc','verify','SUBMITTED')", task, a.farm());
        jdbc.update("insert into medication_doses(id,farm_id,cattle_id,work_task_id,source,medication_name,given_at,created_by) "
                + "values (?,?,?::uuid,?,'VACCINE','Vắc xin LMLM','2026-10-01T09:00'::timestamp,?)",
                UUID.randomUUID(), a.farm(), cow, task, a.user());

        // Handed in, not yet accepted: not a shot given.
        JsonNode waiting = read(a, "/barns/" + barn + "/slots").path("cattle").get(0).path("healthIndex");
        assertThat(waiting.path("vaccination").isNull()).isTrue();
        assertThat(read(a, "/cattle/" + cow + "/twin").path("vaccinations").path("given")).isEmpty();

        jdbc.update("update work_task_specs set review_state='ACCEPTED' where farm_id=? and work_task_id=?", a.farm(), task);
        JsonNode index = read(a, "/barns/" + barn + "/slots").path("cattle").get(0).path("healthIndex");
        assertThat(index.path("vaccination").path("lastVaccine").asText()).isEqualTo("Vắc xin LMLM");
        assertThat(index.path("vaccination").path("lastVaccinatedAt").asText()).isEqualTo("2026-10-01T09:00:00");
        JsonNode factor = null;
        for (JsonNode f : index.path("factors")) if ("VACCINATION".equals(f.path("kind").asText())) factor = f;
        assertThat(factor).isNotNull();
        assertThat(factor.path("points").asInt()).isEqualTo(15);
        assertThat(texts(read(a, "/cattle/" + cow + "/twin").path("vaccinations").path("given"), "vaccineName"))
                .containsExactly("Vắc xin LMLM");
    }

    @Test
    void workersReadAndMarkTheirScansWhileOtherFarmsSeeNothing() throws Exception {
        Actor a = owner();
        Actor w = worker(a);
        Actor foreign = owner();
        String barn = pen(a, "Chuồng B");
        String cow = cattle(a, "B-01", barn);
        UUID mine = scan(w, cow, "2026-09-28T00:55:00Z", "LSD", 84, null);
        UUID ownerScan = scan(a, cow, "2026-09-28T01:55:00Z", "LSD", 70, null);

        assertThat(read(w, "/cattle/" + cow + "/twin").path("code").asText()).isEqualTo("B-01");
        locate(w, mine, "RIGHT", "FLANK", 0.5, 0.5, 200);
        locate(w, ownerScan, "RIGHT", "FLANK", 0.5, 0.5, 403);   // a worker marks only their own scans
        locate(a, ownerScan, "RIGHT", "FLANK", 1.2, 0.5, 400);   // outside the picture
        locate(a, ownerScan, "TOP", "FLANK", 0.5, 0.5, 400);

        call(as(get("/cattle/" + cow + "/twin"), foreign), null, 404);
        call(as(put("/diagnoses/" + mine + "/location"), foreign),
                Map.of("side", "LEFT", "region", "NECK", "x", 0.5, "y", 0.5), 404);
        // the image download checks membership of the X-Farm-Id farm first, so an outsider is refused outright
        mvc.perform(as(get("/diagnoses/" + mine + "/image"), foreign)).andExpect(status().isForbidden());
    }

    @Test
    void scanImagesAreServedPrivatelyToTheFarm() throws Exception {
        Actor a = owner();
        Actor w = worker(a);
        String cow = cattle(a, "C-01", pen(a, "Chuồng C"));
        UUID id = scan(a, cow, "2026-09-28T00:55:00Z", "LSD", 84, null);
        var response = mvc.perform(as(get("/diagnoses/" + id + "/image"), w)).andExpect(status().isOk()).andReturn().getResponse();
        assertThat(response.getContentType()).isEqualTo("image/jpeg");
        assertThat(response.getHeader("Cache-Control")).isEqualTo("no-store");
        assertThat(response.getContentAsByteArray()).isEqualTo(jpeg(key(a, id)));
        // A thumbnail (long edge 160 or 480) goes the same private way; a photo it cannot shrink is served as it is.
        var thumb = mvc.perform(as(get("/diagnoses/" + id + "/image").param("w", "160"), w)).andExpect(status().isOk())
                .andReturn().getResponse();
        assertThat(thumb.getHeader("Cache-Control")).isEqualTo("no-store");
        assertThat(thumb.getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(thumb.getContentAsByteArray()).isEqualTo(jpeg(key(a, id)));
        mvc.perform(as(get("/diagnoses/" + id + "/image").param("w", "999"), w)).andExpect(status().isBadRequest());
        Actor foreign = owner();
        mvc.perform(as(get("/diagnoses/" + id + "/image").param("w", "160"), foreign)).andExpect(status().isForbidden());
    }

    @ParameterizedTest
    @CsvSource({"true,false", "false,true", "true,true"})
    void feedTotalsDistinguishKnownUnknownAndMixedUnits(boolean known, boolean unknown) throws Exception {
        Actor a = owner();
        String barn = pen(a, "Feed completeness");
        String cow = cattle(a, "FEED-01", barn);
        cattle(a, "FEED-02", barn);
        UUID feed = UUID.randomUUID();
        jdbc.update("insert into feed_types(id,farm_id,name,unit,reference_price,status) values (?,?,'Hay','kg',2000,'ACTIVE')",
                feed, a.farm());
        if (known) feedLog(a, barn, feed, "2026-09-30T07:00:00", 44, false);
        if (unknown) unknownFeedLog(a, barn, feed, "2026-09-30T08:00:00", false);
        // Neither voided logs, other barns/farms nor dates outside [24th, 30th] affect completeness.
        unknownFeedLog(a, barn, feed, "2026-09-29T08:00:00", true);
        unknownFeedLog(a, barn, feed, "2026-09-23T23:59:59", false);
        unknownFeedLog(a, barn, feed, "2026-10-01T00:00:00", false);
        unknownFeedLog(a, pen(a, "Other barn"), feed, "2026-09-30T08:00:00", false);
        Actor foreign = owner();
        UUID foreignFeed = UUID.randomUUID();
        jdbc.update("insert into feed_types(id,farm_id,name,unit,reference_price,status) values (?,?,'Hay','bao',2000,'ACTIVE')",
                foreignFeed, foreign.farm());
        unknownFeedLog(foreign, pen(foreign, "Foreign barn"), foreignFeed, "2026-09-30T08:00:00", false);

        JsonNode result = read(a, "/cattle/" + cow + "/twin").path("feed");
        assertThat(result.path("headcount").asInt()).isEqualTo(2);
        assertThat(result.path("days")).hasSize(7);
        assertThat(result.path("complete").isBoolean()).isTrue();
        assertThat(result.path("complete").asBoolean()).isEqualTo(!unknown);
        JsonNode today = result.path("days").get(6);
        assertThat(today.path("complete").isBoolean()).isTrue();
        assertThat(today.path("complete").asBoolean()).isEqualTo(!unknown);
        if (unknown) {
            assertThat(today.path("kgPerHead").isNull()).isTrue();
            assertThat(result.path("averageKgPerHead").isNull()).isTrue();
        } else {
            assertThat(today.path("kgPerHead").decimalValue()).isEqualByComparingTo("22");
            assertThat(result.path("averageKgPerHead").decimalValue()).isEqualByComparingTo("3.14");
        }
        JsonNode yesterday = result.path("days").get(5);
        assertThat(yesterday.path("kgPerHead").decimalValue()).isEqualByComparingTo("0");
        assertThat(yesterday.path("complete").asBoolean()).isTrue();
    }

    @ParameterizedTest
    @CsvSource({"2026-01-01,12,20", "2026-05-31,3,7"})
    void twinAgesBackdatedIntakeFromTheEstimatedBirthDate(String entry, int estimate, int expected) throws Exception {
        Actor a = owner();
        JsonNode created = call(as(post("/cattle"), a), Map.of("code", "AGE-01", "breed", "Brahman", "sex", "MALE",
                "estimatedAgeMonths", estimate, "source", "Purchased", "entryDate", entry, "purchasePrice", 1000,
                "initialWeightKg", 200, "initialHealthStatus", "HEALTHY"), 201);

        JsonNode twin = read(a, "/cattle/" + created.path("id").asText() + "/twin");

        assertThat(twin.path("ageMonths").asInt()).isEqualTo(expected);
        assertThat(twin.path("intake").path("entryDate").asText()).isEqualTo(entry);
    }

    void unknownFeedLog(Actor a, String barn, UUID feed, String at, boolean voided) {
        jdbc.update("""
                insert into daily_feed_logs(id,farm_id,barn_id,feed_type_id,fed_at,quantity,unit,unit_price,quantity_kg,cost_amount,
                  status,void_reason,voided_by,voided_at,created_by)
                values (?,?,?::uuid,?,?::timestamp,2,'bao',2000,null,4000,?,?,?,?,?)""",
                UUID.randomUUID(), a.farm(), barn, feed, at, voided ? "VOIDED" : "ACTIVE",
                voided ? "Fixture entered in error" : null, voided ? a.user() : null,
                voided ? java.sql.Timestamp.from(Instant.now()) : null, a.user());
    }

    // ---------------------------------------------------------------- helpers

    void voidClinical(Actor a, String route) throws Exception {
        call(as(post(route + "/void"), a), Map.of("expectedVersion", 0, "reason", "Fixture entered in error"), 200);
        assertThat(read(a, route).path("recordStatus").asText()).isEqualTo("VOIDED");
        assertThat(read(a, route + "/corrections").path("items")).hasSize(1);
    }

    String treatment(Actor a, String cattle, String health, String description, String startedAt) throws Exception {
        return call(as(post("/treatment-records"), a), Map.of("cattleId", cattle, "healthRecordId", health,
                "conditionDescription", description, "dosage", "Recorded dose", "startedAt", startedAt), 201).path("id").asText();
    }

    static byte[] jpeg(String key) {
        byte[] name = key.getBytes(StandardCharsets.UTF_8);
        byte[] body = new byte[name.length + 3];
        body[0] = (byte) 0xff; body[1] = (byte) 0xd8; body[2] = (byte) 0xff;
        System.arraycopy(name, 0, body, 3, name.length);
        return body;
    }

    String pen(Actor a, String name) throws Exception {
        var layout = new HashMap<String, Object>(Map.of("layoutType", "PEN", "rowCount", 2, "slotsPerRow", 3));
        return call(as(post("/barns"), a), Map.of("name", name, "layout", layout), 201).path("id").asText();
    }

    String cattle(Actor a, String code, String barn) throws Exception {
        var c = new HashMap<String, Object>(Map.of("code", code, "breed", "Brahman lai", "sex", "MALE", "birthDate", "2024-01-01",
                "source", "HTX Đức Trọng", "entryDate", "2026-01-01", "purchasePrice", 1000, "initialWeightKg", 200,
                "initialHealthStatus", "HEALTHY", "barnId", barn));
        return call(as(post("/cattle"), a), c, 201).path("id").asText();
    }

    void growth(Actor a, String cattle, String at, int kg) throws Exception {
        call(as(post("/cattle/" + cattle + "/growth-records"), a), Map.of("measuredAt", at, "weightKg", kg), 201);
    }

    String health(Actor a, String cattle, String at, String symptoms, String severity, double temperature) throws Exception {
        return call(as(post("/health-records"), a), Map.of("cattleId", cattle, "observedAt", at, "symptoms", symptoms,
                "severity", severity, "temperature", temperature), 201).path("id").asText();
    }

    void care(Actor a, String barn, String cattle, String at, String task, String priority, String status) {
        jdbc.update("""
                insert into care_schedules(id,farm_id,barn_id,cattle_id,task_content,scheduled_at,priority,status,created_by)
                values (?,?,?::uuid,?::uuid,?,?::timestamp,?,?,?)""",
                UUID.randomUUID(), a.farm(), barn, cattle, task, at, priority, status, a.user());
    }

    void feedLog(Actor a, String barn, UUID feed, String at, int kg, boolean voided) {
        jdbc.update("""
                insert into daily_feed_logs(id,farm_id,barn_id,feed_type_id,fed_at,quantity,unit,unit_price,quantity_kg,cost_amount,
                  status,void_reason,voided_by,voided_at,created_by)
                values (?,?,?::uuid,?,?::timestamp,?,'kg',2000,?,?,?,?,?,?,?)""",
                UUID.randomUUID(), a.farm(), barn, feed, at, kg, kg, kg * 2000, voided ? "VOIDED" : "ACTIVE",
                voided ? "Ghi nhầm" : null, voided ? a.user() : null, voided ? java.sql.Timestamp.from(Instant.now()) : null, a.user());
    }

    String key(Actor a, UUID id) {
        return "farms/" + a.farm() + "/diagnoses/" + id + "/" + "a".repeat(64) + ".jpg";
    }

    /** A saved AI skin scan, shaped like AgentFarmReportReadIntegrationTest's fixture. */
    UUID scan(Actor by, String cattle, String at, String label, int confidence, String note) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into diagnosis_previews(id,farm_id,cattle_id,created_by,result,image_sha256,media_type,image_object_key,
                  created_at,expires_at,next_cleanup_at,state,version,attempt_token,diagnosis_id,note)
                values (?,?,?::uuid,?,'{}'::jsonb,?,'image/jpeg',?,now(),now()+interval '1 hour',now()+interval '1 hour','SAVED',1,?,?,?)""",
                id, by.farm(), cattle, by.user(), "a".repeat(64),
                "farms/" + by.farm() + "/diagnosis-previews/" + id + "/" + "a".repeat(64) + ".jpg", UUID.randomUUID(), id, note);
        jdbc.update("""
                insert into diagnosis_records(id,farm_id,cattle_id,preview_id,created_by,image_object_key,media_type,predicted_label,confidence,
                  model_version,disease_name,description,is_healthy,processing_time_ms,disclaimer,analyzed_at)
                values (?,?,?::uuid,?,?,?,'image/jpeg',?,?,'test',?,'Mô tả',?,5,'Chỉ để tham khảo',?::timestamptz)""",
                id, by.farm(), cattle, id, by.user(), key(by, id), label, confidence,
                label.equals("LSD") ? "Viêm da nổi cục" : "Bình thường", label.equals("HEALTHY"), at);
        return id;
    }

    void locate(Actor a, UUID scan, String side, String region, double x, double y, int code) throws Exception {
        call(as(put("/diagnoses/" + scan + "/location"), a), Map.of("side", side, "region", region, "x", x, "y", y), code);
    }

    Actor owner() throws Exception {
        String n = "twin_" + UUID.randomUUID().toString().replace("-", "");
        var d = call(post("/test/farms").with(r -> { r.setRemoteAddr(n); return r; }),
                Map.of("username", n, "email", n + "@example.test", "password", "StrongPass!123", "farmName", n), 201);
        Actor a = new Actor(d.path("token").asText(), UUID.fromString(d.at("/user/memberships/0/farmId").asText()),
                UUID.fromString(d.at("/user/id").asText()));
        owners.add(a);
        return a;
    }

    Actor worker(Actor a) throws Exception {
        Actor b = owner();
        jdbc.update("insert into farm_memberships(id,farm_id,user_id,farm_role,status) values (?,?,?,'FIELD_WORKER','ACTIVE')",
                UUID.randomUUID(), a.farm(), b.user());
        return new Actor(b.token(), a.farm(), b.user());
    }

    MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder r, Actor a) {
        return r.header("Authorization", "Bearer " + a.token()).header("X-Farm-Id", a.farm()).header("Idempotency-Key", UUID.randomUUID());
    }

    JsonNode call(MockHttpServletRequestBuilder r, Object body, int code) throws Exception {
        if (body != null) r.contentType("application/json").content(json.writeValueAsString(body));
        return json.readTree(mvc.perform(r).andExpect(status().is(code)).andReturn().getResponse().getContentAsString()).path("data");
    }

    JsonNode read(Actor a, String path) throws Exception { return call(as(get(path), a), null, 200); }

    static List<String> texts(JsonNode array, String field) {
        List<String> out = new ArrayList<>();
        array.forEach(n -> out.add(n.path(field).isNull() ? "null" : n.path(field).asText()));
        return out;
    }

    static List<String> decimals(JsonNode array, String field) {
        List<String> out = new ArrayList<>();
        array.forEach(n -> out.add(n.path(field).decimalValue().stripTrailingZeros().toPlainString()));
        return out;
    }
}
