package com.smartcattle.core_service.integration.operations.acceptance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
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
import java.time.format.DateTimeFormatter;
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
 * Photos of a task's steps: the assignee uploads them for their open task (in-app camera, JPEG/PNG), binds them to a
 * photo step, and a photo step counts only once a scanned photo is bound to it. The owner can read them; nobody else.
 */
@SpringBootTest(properties = {"spring.flyway.default-schema=task_photo_verify",
        "spring.jpa.properties.hibernate.default_schema=task_photo_verify", "spring.datasource.hikari.schema=task_photo_verify",
        "app.attachments.enabled=true", "app.attachments.storage-max-bytes=4294967296",
        "app.attachments.farm-storage-max-bytes=1073741824"})
@AutoConfigureMockMvc
@Import({AttachmentStorageFixture.StorageConfig.class, AttachmentProcessingFixtures.ProcessingConfig.class})
class TaskEvidencePhotoIntegrationTest {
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
    void aPhotoStepCountsOnceTheAssigneeBindsAScannedPhoto() throws Exception {
        Actor a = owner();
        Actor mai = worker(a), other = worker(a);
        // Due in a few minutes, so the worker may start it now.
        var local = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");
        String from = clock.now().plusMinutes(5).format(local), to = clock.now().plusMinutes(65).format(local);
        String task = call(write(post("/work-tasks"), a), Map.of("title", "Sửa vòi nước", "scheduledAt", from,
                "dueAt", to, "priority", "NORMAL", "assignedMembershipId", mai.member(), "busyUntil", to), 201)
                .path("id").asText();
        call(write(put("/work-tasks/" + task + "/spec"), a), Map.of("taskType", "other", "evidence", List.of(Map.of("kind", "cam", "label", "Ảnh trước, sau", "optional", false), Map.of("kind", "ok", "label", "Đã thử, chạy bình thường", "optional", false))), 200);
        long version = call(as(get("/work-tasks/" + task), mai), null, 200).path("version").asLong();
        call(write(post("/work-tasks/" + task + "/start"), mai), Map.of("expectedVersion", version), 200);
        call(write(post("/work-tasks/" + task + "/evidence"), mai), Map.of("items", List.of(Map.of("index", 1, "value", true))), 200);

        // The required photo is missing: no hand-in.
        call(write(post("/work-tasks/" + task + "/hand-in"), mai), null, 400);
        // Only the assignee uploads for the task.
        intent(other, task, 404);
        UUID photo = upload(mai, task);

        call(write(post("/work-tasks/" + task + "/evidence-files"), mai), Map.of("index", 1, "attachmentIds", List.of(photo)), 400);
        call(write(post("/work-tasks/" + task + "/evidence-files"), other), Map.of("index", 0, "attachmentIds", List.of(photo)), 404);
        JsonNode spec = call(write(post("/work-tasks/" + task + "/evidence-files"), mai), Map.of("index", 0, "attachmentIds", List.of(photo)), 200);
        assertThat(spec.path("requiredDone").asInt()).isEqualTo(2);
        assertThat(spec.at("/submitted/0/value/0").asText()).isEqualTo(photo.toString());

        // The owner sees the photo with a download path; the photo step is now in, so the work can be handed in.
        JsonNode files = call(as(get("/work-tasks/" + task + "/evidence-files"), a), null, 200);
        assertThat(files.at("/0/index").asInt()).isEqualTo(0);
        assertThat(files.at("/0/files/0/id").asText()).isEqualTo(photo.toString());
        call(as(get("/work-tasks/" + task + "/evidence-files"), other), null, 404);
        assertThat(call(write(post("/work-tasks/" + task + "/hand-in"), mai), null, 200).at("/review/state").asText()).isEqualTo("SUBMITTED");
        // Handed in: no more photos for it.
        intent(mai, task, 409);
    }

    @Test
    void aPhotoIsTakenOffItsStepWhileTheWorkIsOpen() throws Exception {
        Actor a = owner();
        Actor mai = worker(a), other = worker(a);
        var local = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");
        String from = clock.now().plusMinutes(5).format(local), to = clock.now().plusMinutes(65).format(local);
        String task = call(write(post("/work-tasks"), a), Map.of("title", "Sửa vòi nước", "scheduledAt", from,
                "dueAt", to, "priority", "NORMAL", "assignedMembershipId", mai.member(), "busyUntil", to), 201)
                .path("id").asText();
        call(write(put("/work-tasks/" + task + "/spec"), a), Map.of("taskType", "other", "evidence", List.of(Map.of("kind", "cam", "label", "Ảnh trước, sau", "optional", false), Map.of("kind", "ok", "label", "Đã thử, chạy bình thường", "optional", false))), 200);
        long version = call(as(get("/work-tasks/" + task), mai), null, 200).path("version").asLong();
        call(write(post("/work-tasks/" + task + "/start"), mai), Map.of("expectedVersion", version), 200);
        call(write(post("/work-tasks/" + task + "/evidence"), mai), Map.of("items", List.of(Map.of("index", 1, "value", true))), 200);
        UUID first = upload(mai, task), second = upload(mai, task);
        call(write(post("/work-tasks/" + task + "/evidence-files"), mai), Map.of("index", 0, "attachmentIds", List.of(first)), 200);
        call(write(post("/work-tasks/" + task + "/evidence-files"), mai), Map.of("index", 0, "attachmentIds", List.of(second)), 200);

        // Only the one doing it takes a photo off.
        call(write(delete("/work-tasks/" + task + "/evidence-files/" + first), other), null, 404);
        call(write(delete("/work-tasks/" + task + "/evidence-files/" + first), a), null, 404);
        JsonNode spec = call(write(delete("/work-tasks/" + task + "/evidence-files/" + first), mai), null, 200);
        assertThat(spec.at("/submitted/0/value")).hasSize(1);
        assertThat(spec.at("/submitted/0/value/0").asText()).isEqualTo(second.toString());
        // The file is let go: unbound, its object deleted by the attachment worker.
        assertThat(jdbc.queryForObject("SELECT state FROM attachments WHERE id=?", String.class, first)).isEqualTo("DELETE_PENDING");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM attachment_bindings WHERE attachment_id=?", Integer.class, first)).isZero();
        assertThat(call(as(get("/work-tasks/" + task + "/evidence-files"), a), null, 200).at("/0/files")).hasSize(1);
        // The last one taken off, the step is not done.
        spec = call(write(delete("/work-tasks/" + task + "/evidence-files/" + second), mai), null, 200);
        assertThat(spec.path("requiredDone").asInt()).isEqualTo(1);
        call(write(delete("/work-tasks/" + task + "/evidence-files/" + second), mai), null, 404);
        // Taken again and handed in: the photos stay with what the owner reviews.
        UUID third = upload(mai, task);
        call(write(post("/work-tasks/" + task + "/evidence-files"), mai), Map.of("index", 0, "attachmentIds", List.of(third)), 200);
        call(write(post("/work-tasks/" + task + "/hand-in"), mai), null, 200);
        call(write(delete("/work-tasks/" + task + "/evidence-files/" + third), mai), null, 409);
    }

    @Test
    void readingsTakeTheirSkinPhotosWithTheReadingsNotOnTheirPhotoStep() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        var local = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");
        String from = clock.now().plusMinutes(5).format(local), to = clock.now().plusMinutes(65).format(local);
        String task = call(write(post("/work-tasks"), a), Map.of("title", "Cập nhật thông số", "scheduledAt", from,
                "dueAt", to, "priority", "NORMAL", "assignedMembershipId", mai.member(), "busyUntil", to), 201)
                .path("id").asText();
        call(write(put("/work-tasks/" + task + "/spec"), a), Map.of("taskType", "readings"), 200);
        long version = call(as(get("/work-tasks/" + task), mai), null, 200).path("version").asLong();
        call(write(post("/work-tasks/" + task + "/start"), mai), Map.of("expectedVersion", version), 200);
        // The cow's skin set (side photos and close-ups, V200) goes with the readings; its photo step takes none.
        UUID photo = upload(mai, task);
        call(write(post("/work-tasks/" + task + "/evidence-files"), mai), Map.of("index", 0, "attachmentIds", List.of(photo)), 400);
        assertThat(call(as(get("/work-tasks/" + task + "/evidence-files"), a), null, 200)).isEmpty();
    }

    UUID upload(Actor who, String task) throws Exception {
        var out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(3, 2, BufferedImage.TYPE_INT_RGB), "png", out);
        byte[] bytes = out.toByteArray();
        UUID file = UUID.fromString(call(write(post("/attachments/uploads"), who), Map.of("purpose", "WORK_TASK_EVIDENCE",
                "parentId", task, "fileName", "buoc.png", "declaredMediaType", "image/png", "expectedBytes", bytes.length), 201)
                .path("id").asText());
        mvc.perform(as(put("/attachments/{id}/content", file), who).contentType("image/png").content(bytes)).andExpect(status().isAccepted());
        UUID attempt = jdbc.queryForObject("SELECT id FROM attachment_upload_attempts WHERE attachment_id=?", UUID.class, file);
        assertThat(processing.process(file, attempt, jdbc.queryForObject("SELECT version FROM attachments WHERE id=?", Long.class, file))).isTrue();
        return file;
    }

    void intent(Actor who, String task, int code) throws Exception {
        call(write(post("/attachments/uploads"), who), Map.of("purpose", "WORK_TASK_EVIDENCE", "parentId", task,
                "fileName", "buoc.png", "declaredMediaType", "image/png", "expectedBytes", 100), code);
    }

    @AfterEach
    void cleanup() {
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            for (Actor a : actors) {
                for (String t : List.of("work_task_evidence_file_links", "work_task_evidence_files", "attachment_bindings"))
                    if (Boolean.TRUE.equals(jdbc.queryForObject("select to_regclass(?) is not null", Boolean.class, "task_photo_verify." + t)))
                        jdbc.update("delete from " + t + " where farm_id=?", a.farm());
                long held = jdbc.queryForObject("SELECT coalesce(sum(reserved_bytes),0) FROM attachments WHERE farm_id=?", Long.class, a.farm());
                jdbc.update("UPDATE attachment_capacity SET reserved_bytes=reserved_bytes-? WHERE scope='GLOBAL'", held);
                for (String t : List.of("attachment_command_receipts", "attachment_upload_attempts", "attachments", "attachment_capacity"))
                    jdbc.update("delete from " + t + " where farm_id=?", a.farm());
                jdbc.update("update work_tasks set time_slot_id=null,execution_round_id=null,planned_starts_at=null,planned_ends_at=null,timing_state='UNSCHEDULED' where farm_id=?", a.farm());
                for (String t : List.of("work_task_review_events", "work_task_specs", "work_time_slots", "work_time_plan_history", "work_time_plans",
                        "work_execution_rounds", "sync_change_logs", "sync_farm_counters", "notifications", "notification_deliveries", "notification_events", "operations_audit_logs", "work_tasks", "farm_subscriptions",
                        "cattle_command_receipts"))
                    if (Boolean.TRUE.equals(jdbc.queryForObject("select to_regclass(?) is not null", Boolean.class, "task_photo_verify." + t)))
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
        String n = "tph_" + UUID.randomUUID().toString().replace("-", "");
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
                .with(http -> { http.setRemoteAddr("task_photo_" + a.user()); return http; });
    }

    MockHttpServletRequestBuilder write(MockHttpServletRequestBuilder r, Actor a) {
        return as(r, a).header("Idempotency-Key", UUID.randomUUID());
    }

    JsonNode call(MockHttpServletRequestBuilder r, Object body, int code) throws Exception {
        if (body != null) r.contentType("application/json").content(json.writeValueAsString(body));
        return json.readTree(mvc.perform(r).andExpect(status().is(code)).andReturn().getResponse().getContentAsString()).path("data");
    }
}
