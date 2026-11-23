package com.smartcattle.core_service.integration.operations.health;

import com.smartcattle.core_service.domain.auth.entity.PlatformRole;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import com.smartcattle.core_service.common.observability.OperationsHealthService;
import java.time.Instant;
import java.sql.Timestamp;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "app.diagnosis.cleanup.scan-delay=PT24H",
        "app.email.outbox.delivery-enabled=false"
})
@AutoConfigureMockMvc
@Transactional
class OperationsHealthIntegrationTest {
    private static final String PATH = "/admin/operations/health";
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired JwtService tokens;
    @Autowired OperationsHealthService health;

    @Test void anonymousAndRegularUsersCannotReadQueueTelemetry() throws Exception {
        mvc.perform(get(PATH)).andExpect(status().isUnauthorized());
        mvc.perform(get(PATH).header("Authorization", "Bearer " + tokens.generateToken(actor(false))))
                .andExpect(status().isForbidden());
    }

    @Test void administratorSeesDurableAgeAndCountsNotRecipientsPayloadsOrObjectKeys() throws Exception {
        String key = "health:" + UUID.randomUUID();
        jdbc.update("""
                INSERT INTO email_outbox(id,idempotency_key,recipient,template_id,locale,plain_variables,
                    next_attempt_at,created_at) VALUES (?,?,?,'SUPPORT_TICKET_RECEIPT','vi','{}',
                    CURRENT_TIMESTAMP-INTERVAL '1 hour',CURRENT_TIMESTAMP-INTERVAL '1 hour')
                """, UUID.randomUUID(), key, "must-not-leak@example.test");
        var response = mvc.perform(get(PATH).header("Authorization", "Bearer " + tokens.generateToken(actor(true))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value("SUCCESS"))
                .andExpect(jsonPath("$.data.queues.length()").value(4))
                .andExpect(jsonPath("$.data.queues[0].name").value("EMAIL"))
                .andExpect(jsonPath("$.data.queues[0].due").value(greaterThanOrEqualTo(1)))
                .andExpect(jsonPath("$.data.queues[0].oldestPendingAgeSeconds").value(greaterThanOrEqualTo(3599)))
                .andReturn().getResponse();
        assertThat(response.getHeader("Cache-Control")).contains("no-store");
        assertThat(response.getContentAsString()).doesNotContain("must-not-leak", key, "objectKey", "recipient", "farmId");
        // A failed terminal state is not a success heartbeat; a committed SENT transition is.
        jdbc.update("UPDATE email_outbox SET status='DEAD' WHERE idempotency_key=?", key);
        Long before = jdbc.queryForObject("SELECT count(*) FROM operational_job_progress WHERE job='EMAIL'", Long.class);
        jdbc.update("UPDATE email_outbox SET status='SENT',sent_at=CURRENT_TIMESTAMP WHERE idempotency_key=?", key);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM operational_job_progress WHERE job='EMAIL'", Long.class))
                .isEqualTo(Math.max(1, before));
        mvc.perform(get(PATH).header("Authorization", "Bearer " + tokens.generateToken(actor(true))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.queues[0].lastSuccessAt").isString());
    }

    @Test
    @WithMockUser(roles = "SUPER_ADMIN")
    void expiredSavingLeaseIsVisibleButThreeMinuteReconciliationGraceIsRespected() {
        User user = actor(true);
            var before = health.snapshot().queues().get(2);
            UUID farm = UUID.randomUUID(), cattle = UUID.randomUUID();
            jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Recovery monitoring fixture')", farm);
            jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FARM_OWNER')", UUID.randomUUID(), farm, user.getId());
            jdbc.update("INSERT INTO cattle(id,farm_id,code,breed,sex,birth_date) VALUES (?,?,'OPS-COW','Brahman','MALE','2024-01-01')", cattle, farm);
            for (int leaseMinutes : new int[]{4, 1}) {
                UUID preview = UUID.randomUUID();
                jdbc.update("""
                        INSERT INTO diagnosis_previews(id,farm_id,cattle_id,created_by,result,image_sha256,media_type,
                            image_object_key,created_at,expires_at,next_cleanup_at,state,version,attempt_token,lease_expires_at,storage_state)
                        VALUES (?,?,?,?,'{}',?,'image/png',?,CURRENT_TIMESTAMP-INTERVAL '1 hour',
                            CURRENT_TIMESTAMP-INTERVAL '5 minutes',CURRENT_TIMESTAMP-INTERVAL '5 minutes','SAVING',1,?,?,'READY')
                        """, preview, farm, cattle, user.getId(), "a".repeat(64),
                        "farms/" + farm + "/diagnosis-previews/" + preview + "/" + "a".repeat(64) + ".png", UUID.randomUUID(),
                        Timestamp.from(Instant.now().minusSeconds(leaseMinutes * 60L)));
            }
            var after = health.snapshot().queues().get(2);
            assertThat(after.pending()).isEqualTo(before.pending()+2);
            assertThat(after.due()).isEqualTo(before.due()+1);
    }

    @Test
    @WithMockUser(roles = "SUPER_ADMIN")
    void firstEmailSendIsNotARetryButFailedAndRetriedDeliveriesRemainVisible() {
        long before = health.snapshot().queues().get(0).retryingOrFailed();
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO email_outbox(id,idempotency_key,recipient,template_id,locale,plain_variables,
                    status,attempts,lease_token,leased_until)
                VALUES (?,?,?,'SUPPORT_TICKET_RECEIPT','vi','{}','SENDING',1,?,CURRENT_TIMESTAMP+INTERVAL '1 hour')
                """, id, "health:" + id, "fixture@example.test", UUID.randomUUID());
        assertThat(health.snapshot().queues().get(0).retryingOrFailed()).isEqualTo(before);

        jdbc.update("UPDATE email_outbox SET status='PENDING',lease_token=NULL,leased_until=NULL WHERE id=?", id);
        assertThat(health.snapshot().queues().get(0).retryingOrFailed()).isEqualTo(before + 1);
        jdbc.update("""
                UPDATE email_outbox SET status='SENDING',attempts=2,lease_token=?,
                    leased_until=CURRENT_TIMESTAMP+INTERVAL '1 hour' WHERE id=?
                """, UUID.randomUUID(), id);
        assertThat(health.snapshot().queues().get(0).retryingOrFailed()).isEqualTo(before + 1);
        jdbc.update("UPDATE email_outbox SET status='SENT',lease_token=NULL,leased_until=NULL WHERE id=?", id);
        assertThat(health.snapshot().queues().get(0).retryingOrFailed()).isEqualTo(before);
        jdbc.update("UPDATE email_outbox SET status='DEAD' WHERE id=?", id);
        assertThat(health.snapshot().queues().get(0).retryingOrFailed()).isEqualTo(before + 1);
    }

    @Test
    @WithMockUser(roles = "SUPER_ADMIN")
    void attachmentRecoveryRespectsWriterLeaseGraceAndAcknowledgement() {
        long before = health.snapshot().queues().get(3).due();
        UUID farm = UUID.randomUUID(), draft = UUID.randomUUID(), id = UUID.randomUUID();
        User user = actor(true);
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Attachment telemetry fixture')", farm);
        jdbc.update("""
                INSERT INTO attachment_drafts(id,farm_id,uploader_id,purpose,expires_at)
                VALUES (?,?,?,'SUPPORT_TICKET_CREATE',CURRENT_TIMESTAMP+INTERVAL '1 day')
                """, draft, farm, user.getId());
        jdbc.update("""
                INSERT INTO attachments(id,farm_id,uploader_id,purpose,draft_id,file_name,declared_media_type,
                    expected_bytes,reserved_bytes,state,expires_at,next_io_at)
                VALUES (?,?,?,'SUPPORT_TICKET_CREATE',?,'fixture.png','image/png',100,100,'UPLOADING',
                    CURRENT_TIMESTAMP+INTERVAL '1 day',CURRENT_TIMESTAMP-INTERVAL '1 hour')
                """, id, farm, user.getId(), draft);
        assertThat(health.snapshot().queues().get(3).due()).isEqualTo(before + 1);
        jdbc.update("""
                INSERT INTO attachment_upload_attempts(id,attachment_id,farm_id,status,lease_until)
                VALUES (?,?,?,'WRITING',CURRENT_TIMESTAMP+INTERVAL '1 minute')
                """, UUID.randomUUID(), id, farm);
        assertThat(health.snapshot().queues().get(3).due()).isEqualTo(before);

        jdbc.update("""
                UPDATE attachment_upload_attempts SET lease_until=CURRENT_TIMESTAMP-INTERVAL '4 minutes'
                WHERE attachment_id=?
                """, id);
        assertThat(health.snapshot().queues().get(3).due()).isEqualTo(before);
        jdbc.update("""
                UPDATE attachment_upload_attempts SET lease_until=CURRENT_TIMESTAMP-INTERVAL '5 minutes'
                WHERE attachment_id=?
                """, id);
        assertThat(health.snapshot().queues().get(3).due()).isEqualTo(before + 1);

        jdbc.update("""
                UPDATE attachment_upload_attempts SET status='STORED',writer_closed_at=CURRENT_TIMESTAMP,
                    lease_until=CURRENT_TIMESTAMP+INTERVAL '1 hour' WHERE attachment_id=?
                """, id);
        assertThat(health.snapshot().queues().get(3).due()).isEqualTo(before + 1);
        jdbc.update("UPDATE attachments SET io_lease_until=CURRENT_TIMESTAMP+INTERVAL '1 minute' WHERE id=?", id);
        assertThat(health.snapshot().queues().get(3).due()).isEqualTo(before);

        // An expired quarantined upload cannot bypass recovery grace through the processing branch.
        jdbc.update("""
                UPDATE attachments SET state='QUARANTINED',expires_at=CURRENT_TIMESTAMP-INTERVAL '1 minute',
                    io_lease_until=NULL WHERE id=?
                """, id);
        jdbc.update("UPDATE attachment_upload_attempts SET writer_closed_at=NULL WHERE attachment_id=?", id);
        assertThat(health.snapshot().queues().get(3).due()).isEqualTo(before);
        jdbc.update("""
                UPDATE attachment_upload_attempts SET lease_until=CURRENT_TIMESTAMP-INTERVAL '6 minutes'
                WHERE attachment_id=?
                """, id);
        assertThat(health.snapshot().queues().get(3).due()).isEqualTo(before + 1);
    }

    private User actor(boolean admin) {
        String name = "ops_" + UUID.randomUUID().toString().replace("-", "");
        return users.saveAndFlush(User.builder().username(name).email(name + "@example.test").password("unused")
                .platformRole(admin ? PlatformRole.SUPER_ADMIN : null).build());
    }
}
