package com.smartcattle.core_service.integration.operations.healthcase;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.attachment.internal.AttachmentProcessingService;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import com.smartcattle.core_service.testsupport.attachment.AttachmentProcessingFixtures;
import com.smartcattle.core_service.testsupport.attachment.AttachmentStorageFixture;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Photos of a health report ("Báo bất thường"): whoever wrote the report uploads and binds them after sending it,
 * within a day; the owner and the writer read them, nobody else.
 */
@SpringBootTest(properties = {"spring.flyway.default-schema=health_photo_verify",
        "spring.jpa.properties.hibernate.default_schema=health_photo_verify", "spring.datasource.hikari.schema=health_photo_verify",
        "app.attachments.enabled=true", "app.attachments.storage-max-bytes=4294967296",
        "app.attachments.farm-storage-max-bytes=1073741824"})
@AutoConfigureMockMvc
@Import({AttachmentStorageFixture.StorageConfig.class, AttachmentProcessingFixtures.ProcessingConfig.class})
class HealthRecordPhotoIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;
    @Autowired AttachmentProcessingService processing;
    @Autowired OperationsClock clock;
    @Autowired AttachmentStorageFixture.FakeStorage storage;
    @Autowired AttachmentProcessingFixtures.FixtureScanner scanner;
    @Autowired AttachmentProcessingFixtures.FixtureValidation validation;
    record Actor(String token, UUID farm, UUID user, UUID member) { }
    final List<Actor> actors = new ArrayList<>();

    @BeforeEach void reset() { storage.reset(); scanner.reset(); validation.unavailable = false; }

    @Test
    void theReporterAddsScannedPhotosToTheirReportAndTheOwnerSeesThem() throws Exception {
        Actor a = owner();
        Actor mai = worker(a), other = worker(a);
        String cow = call(write(post("/cattle"), a), Map.of("code", "P" + UUID.randomUUID().toString().substring(0, 8), "breed", "Lai Sind",
                "sex", "MALE", "birthDate", "2024-01-01", "source", "Purchased", "entryDate", "2026-01-01", "purchasePrice", 1000,
                "initialWeightKg", 200, "initialHealthStatus", "HEALTHY"), 201).path("id").asText();
        String record = call(write(post("/health-records"), mai), Map.of("cattleId", cow,
                "observedAt", clock.now().minusMinutes(5).withNano(0).toString(), "symptoms", "Nốt trên da", "severity", "MILD"), 201)
                .path("id").asText();

        // Only the writer uploads for the report.
        intent(other, record, 404);
        UUID photo = upload(mai, record);
        call(write(post("/health-records/" + record + "/photos"), other), Map.of("attachmentIds", List.of(photo)), 404);
        JsonNode bound = call(write(post("/health-records/" + record + "/photos"), mai), Map.of("attachmentIds", List.of(photo)), 200);
        assertThat(bound.at("/0/id").asText()).isEqualTo(photo.toString());
        UUID second = upload(mai, record);
        assertThat(call(write(post("/health-records/" + record + "/photos"), mai), Map.of("attachmentIds", List.of(second)), 200)
                .findValuesAsText("id")).containsExactly(photo.toString(), second.toString());

        // The owner reads them with download paths; another worker does not.
        JsonNode files = call(as(get("/health-records/" + record + "/photos"), a), null, 200);
        assertThat(files).hasSize(2);
        assertThat(files.at("/0/downloadPath").asText()).endsWith("/content");
        call(as(get("/health-records/" + record + "/photos"), other), null, 404);

        // A day later the report takes no more photos.
        jdbc.update("update health_records set created_at=now() - interval '25 hours' where id=?", UUID.fromString(record));
        intent(mai, record, 409);
    }

    UUID upload(Actor who, String record) throws Exception {
        var out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(3, 2, BufferedImage.TYPE_INT_RGB), "png", out);
        byte[] bytes = out.toByteArray();
        UUID file = UUID.fromString(call(write(post("/attachments/uploads"), who), Map.of("purpose", "HEALTH_RECORD_EVIDENCE",
                "parentId", record, "fileName", "da.png", "declaredMediaType", "image/png", "expectedBytes", bytes.length), 201)
                .path("id").asText());
        mvc.perform(as(put("/attachments/{id}/content", file), who).contentType("image/png").content(bytes)).andExpect(status().isAccepted());
        UUID attempt = jdbc.queryForObject("SELECT id FROM attachment_upload_attempts WHERE attachment_id=?", UUID.class, file);
        assertThat(processing.process(file, attempt, jdbc.queryForObject("SELECT version FROM attachments WHERE id=?", Long.class, file))).isTrue();
        return file;
    }

    void intent(Actor who, String record, int code) throws Exception {
        call(write(post("/attachments/uploads"), who), Map.of("purpose", "HEALTH_RECORD_EVIDENCE", "parentId", record,
                "fileName", "da.png", "declaredMediaType", "image/png", "expectedBytes", 100), code);
    }

    @AfterEach
    void cleanup() {
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            for (Actor a : actors) {
                for (String t : List.of("health_record_photo_links", "attachment_bindings"))
                    if (Boolean.TRUE.equals(jdbc.queryForObject("select to_regclass(?) is not null", Boolean.class, "health_photo_verify." + t)))
                        jdbc.update("delete from " + t + " where farm_id=?", a.farm());
                long held = jdbc.queryForObject("SELECT coalesce(sum(reserved_bytes),0) FROM attachments WHERE farm_id=?", Long.class, a.farm());
                jdbc.update("UPDATE attachment_capacity SET reserved_bytes=reserved_bytes-? WHERE scope='GLOBAL'", held);
                for (String t : List.of("attachment_command_receipts", "attachment_upload_attempts", "attachments", "attachment_capacity"))
                    jdbc.update("delete from " + t + " where farm_id=?", a.farm());
                jdbc.update("update work_tasks set time_slot_id=null,execution_round_id=null,planned_starts_at=null,planned_ends_at=null,timing_state='UNSCHEDULED' where farm_id=?", a.farm());
                for (String t : List.of("work_task_review_events", "work_task_specs", "work_time_slots", "work_time_plan_history", "work_time_plans",
                        "work_execution_rounds", "sync_change_logs", "sync_farm_counters", "notifications", "notification_deliveries", "notification_events", "operations_audit_logs", "work_tasks", "farm_subscriptions",
                        "health_case_events", "health_cases", "health_records", "expense_records", "cattle_command_receipts", "cattle_audit_logs", "cattle_batch_memberships",
                        "cattle_intake_records", "cattle"))
                    if (Boolean.TRUE.equals(jdbc.queryForObject("select to_regclass(?) is not null", Boolean.class, "health_photo_verify." + t)))
                        jdbc.update("delete from " + t + " where farm_id=?", a.farm());
            }
            for (Actor a : actors) jdbc.update("delete from notification_preferences where farm_membership_id=?", a.member());
            for (Actor a : actors) jdbc.update("delete from farm_memberships where farm_id=?", a.farm());
            for (Actor a : actors) jdbc.update("delete from farms where id=?", a.farm());
            for (Actor a : actors) jdbc.update("delete from users where id=?", a.user());
        });
        storage.reset();
    }

    Actor owner() throws Exception {
        String n = "hph_" + UUID.randomUUID().toString().replace("-", "");
        var d = call(post("/test/farms").with(r -> { r.setRemoteAddr(n); return r; }),
                Map.of("username", n, "email", n + "@example.test", "password", "StrongPass!123", "farmName", n), 201);
        Actor a = new Actor(d.path("token").asText(), UUID.fromString(d.at("/user/memberships/0/farmId").asText()),
                UUID.fromString(d.at("/user/id").asText()), UUID.fromString(d.at("/user/memberships/0/id").asText()));
        actors.add(a);
        return a;
    }

    Actor worker(Actor a) throws Exception {
        Actor b = owner();
        UUID member = UUID.randomUUID();
        jdbc.update("insert into farm_memberships(id,farm_id,user_id,farm_role,status) values (?,?,?,'FIELD_WORKER','ACTIVE')",
                member, a.farm(), b.user());
        return new Actor(b.token(), a.farm(), b.user(), member);
    }

    MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder r, Actor a) {
        return r.header("Authorization", "Bearer " + a.token()).header("X-Farm-Id", a.farm())
                .with(http -> { http.setRemoteAddr("health_photo_" + a.user()); return http; });
    }

    MockHttpServletRequestBuilder write(MockHttpServletRequestBuilder r, Actor a) {
        return as(r, a).header("Idempotency-Key", UUID.randomUUID());
    }

    JsonNode call(MockHttpServletRequestBuilder r, Object body, int code) throws Exception {
        if (body != null) r.contentType("application/json").content(json.writeValueAsString(body));
        return json.readTree(mvc.perform(r).andExpect(status().is(code)).andReturn().getResponse().getContentAsString()).path("data");
    }
}
