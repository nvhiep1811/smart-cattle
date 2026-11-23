package com.smartcattle.core_service.integration.notifications;

import com.smartcattle.core_service.domain.notifications.api.NotificationEvent;
import com.smartcattle.core_service.domain.notifications.api.NotificationEvent.Code;
import com.smartcattle.core_service.domain.notifications.api.NotificationEvents;
import com.smartcattle.core_service.domain.notifications.api.WorkNotifications;
import com.smartcattle.core_service.domain.notifications.api.HealthNotifications;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.dao.DataAccessException;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Only fabricated rows in a separately owned test schema; no mail/push provider calls. */
@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class NotificationChannelSelectionIntegrationTest {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void drop(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Autowired JdbcTemplate jdbc;
    @Autowired WorkNotifications work;
    @Autowired HealthNotifications health;
    @Autowired NotificationEvents events;
    @Autowired PlatformTransactionManager transactions;
    private UUID farm, user, member, task;
    private TransactionTemplate tx;

    @BeforeEach void fixture() {
        tx = new TransactionTemplate(transactions);
        farm = UUID.randomUUID(); user = UUID.randomUUID(); member = UUID.randomUUID(); task = UUID.randomUUID();
        jdbc.update("INSERT INTO users(id,username,email,password,enabled,email_verified) VALUES (?,?,?,'fixture-only',true,true)",
                user, "notify_" + user, user + "@example.test");
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Notification fixture')", farm);
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FIELD_WORKER')", member, farm, user);
        jdbc.update("""
                INSERT INTO work_tasks(id,farm_id,scheduled_at,assigned_membership_id,status,created_by,title,due_at,priority)
                VALUES (?,?,'2090-01-01 08:00',?,'PLANNED',?,'Inspect cattle','2090-01-01 09:00','NORMAL')
                """, task, farm, member, user);
        preferences("PUSH");
    }

    @Test void pushOnlyStillCreatesCanonicalOccurrenceWithoutAnInboxRow() {
        tx.executeWithoutResult(s -> work.assigned(farm, task));
        assertThat(count("notification_events")).isEqualTo(1);
        assertThat(count("notifications")).isZero();
        assertThat(jdbc.queryForList("SELECT channel FROM notification_deliveries WHERE farm_id=?", String.class, farm))
                .containsExactly("PUSH");
    }

    @Test void replayDoesNotBackfillChannelsEnabledAfterTheOccurrence() {
        tx.executeWithoutResult(s -> work.assigned(farm, task));
        preferences("IN_APP,PUSH,EMAIL");
        tx.executeWithoutResult(s -> work.assigned(farm, task));
        assertThat(count("notification_events")).isEqualTo(1);
        assertThat(count("notification_deliveries")).isEqualTo(1);
        assertThat(count("notifications")).isZero();
    }

    @Test void laterReassignmentBackToSameWorkerIsANewOccurrence() {
        tx.executeWithoutResult(s -> work.assigned(farm, task));
        UUID anotherUser = UUID.randomUUID(), anotherMember = UUID.randomUUID();
        jdbc.update("INSERT INTO users(id,username,password) VALUES (?,?,'fixture-only')", anotherUser, "notify_" + anotherUser);
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FIELD_WORKER')", anotherMember, farm, anotherUser);
        tx.executeWithoutResult(s -> {
            jdbc.update("UPDATE work_tasks SET assigned_membership_id=?,version=version+1 WHERE id=?", anotherMember, task);
            work.assigned(farm, task);
            jdbc.update("UPDATE work_tasks SET assigned_membership_id=?,version=version+1 WHERE id=?", member, task);
            work.assigned(farm, task);
            work.assigned(farm, task);
        });
        assertThat(count("notification_events")).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notification_events WHERE farm_id=? AND recipient_user_id=?",
                Integer.class, farm, user)).isEqualTo(2);
        assertThat(count("notifications")).isEqualTo(1); // The other worker's default IN_APP only.
    }

    @Test void businessRollbackAlsoRollsBackEverySelectedChannel() {
        preferences("IN_APP,PUSH,EMAIL");
        tx.executeWithoutResult(s -> { work.assigned(farm, task); s.setRollbackOnly(); });
        assertThat(count("notification_events")).isZero();
        assertThat(count("notification_deliveries")).isZero();
        assertThat(count("notifications")).isZero();
    }

    @Test void codeActivationFlagDoesNotProveCurrentMailboxOwnership() {
        preferences("EMAIL");
        jdbc.update("INSERT INTO account_provisioning_origins(user_id,source) VALUES (?,'WORKER_INVITATION')", user);
        tx.executeWithoutResult(s -> work.assigned(farm, task));
        assertThat(jdbc.queryForObject("SELECT state FROM notification_deliveries WHERE farm_id=? AND channel='EMAIL'",
                String.class, farm)).isEqualTo("SKIPPED_NO_VERIFIED_EMAIL");
    }

    @Test void matchingCurrentMailboxProofMakesOnlyTheOptedInEmailEligible() {
        preferences("EMAIL");
        jdbc.update("INSERT INTO account_mailbox_proofs(user_id,normalized_email,provenance) VALUES (?,?,'REGISTRATION')", user, user + "@example.test");
        tx.executeWithoutResult(s -> work.assigned(farm, task));
        assertThat(jdbc.queryForObject("SELECT state FROM notification_deliveries WHERE farm_id=? AND channel='EMAIL'",
                String.class, farm)).isEqualTo("PENDING");
        assertThat(count("notifications")).isZero();
    }

    @Test void staleProofForAnOldEmailDoesNotAuthorizeANewMailbox() {
        preferences("EMAIL");
        jdbc.update("INSERT INTO account_mailbox_proofs(user_id,normalized_email,provenance) VALUES (?,?,'REGISTRATION')", user, user + "@example.test");
        jdbc.update("UPDATE users SET email=? WHERE id=?", "new_" + user + "@example.test", user);
        tx.executeWithoutResult(s -> work.assigned(farm, task));
        assertThat(jdbc.queryForObject("SELECT state FROM notification_deliveries WHERE farm_id=?", String.class, farm))
                .isEqualTo("SKIPPED_NO_VERIFIED_EMAIL");
    }

    @Test void mismatchedRecipientFarmOrResourceCannotPublishAnEvent() {
        UUID foreign = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Other fixture')", foreign);
        var forged = new NotificationEvent(foreign, user, member, Code.WORK_ASSIGNED, task, "0", null, Map.of(), Instant.now().plus(1, ChronoUnit.HOURS));
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> events.publish(forged))).isInstanceOf(IllegalArgumentException.class);
        var wrongRecipient = new NotificationEvent(farm, UUID.randomUUID(), member, Code.WORK_ASSIGNED, task, "0", null, Map.of(), Instant.now().plus(1, ChronoUnit.HOURS));
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> events.publish(wrongRecipient))).isInstanceOf(IllegalArgumentException.class);
        assertThat(count("notification_events")).isZero();
    }

    @Test void anotherEventFamilyCannotBorrowAWorkResourceBinding() {
        var unsupported = new NotificationEvent(farm, user, member, Code.HEALTH_RECORDED, task, "0", null,
                Map.of("severity", "SEVERE"), Instant.now().plus(1, ChronoUnit.HOURS));
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> events.publish(unsupported))).isInstanceOf(IllegalArgumentException.class);
        assertThat(count("notification_events")).isZero();
    }

    @Test void disabledRecipientIsNotAnExternalDeliveryCandidate() {
        jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE id=?", member);
        tx.executeWithoutResult(s -> work.assigned(farm, task));
        assertThat(count("notification_events")).isZero();
        assertThat(count("notification_deliveries")).isZero();
    }

    @Test void replanKeepsItsExistingInboxOccurrenceKeyAsWellAsTheCanonicalBinding() {
        jdbc.update("UPDATE farm_memberships SET farm_role='FARM_OWNER' WHERE id=?", member);
        jdbc.update("UPDATE work_tasks SET timing_state='REPLAN_REQUIRED' WHERE id=?", task);
        preferences("IN_APP,PUSH");
        tx.executeWithoutResult(s -> { work.replanRequired(farm, task); work.replanRequired(farm, task); });
        assertThat(count("notification_events")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notifications WHERE farm_id=? AND work_time_event_key IS NOT NULL AND source_event_id IS NOT NULL",
                Integer.class, farm)).isEqualTo(1);
    }

    @Test void racingPublicationHasOneCanonicalEventAndOneIntentPerChannel() throws Exception {
        preferences("IN_APP,PUSH,EMAIL");
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> tx.executeWithoutResult(s -> work.assigned(farm, task)));
            var second = pool.submit(() -> tx.executeWithoutResult(s -> work.assigned(farm, task)));
            first.get(30, TimeUnit.SECONDS); second.get(30, TimeUnit.SECONDS);
        }
        assertThat(count("notification_events")).isEqualTo(1);
        assertThat(count("notification_deliveries")).isEqualTo(2);
        assertThat(count("notifications")).isEqualTo(1);
    }

    @Test void publicationRequiresTheCallersBusinessTransaction() {
        assertThatThrownBy(() -> work.assigned(farm, task)).isInstanceOf(IllegalTransactionStateException.class);
        assertThat(count("notification_events")).isZero();
    }

    @Test void canonicalIdentityCannotBeRewrittenAfterPublication() {
        tx.executeWithoutResult(s -> work.assigned(farm, task));
        assertThatThrownBy(() -> jdbc.update("UPDATE notification_events SET occurrence_revision='spoofed' WHERE farm_id=?", farm))
                .isInstanceOf(DataAccessException.class);
        assertThat(jdbc.queryForObject("SELECT occurrence_revision FROM notification_events WHERE farm_id=?", String.class, farm)).isEqualTo("0");
    }

    @Test void healthPushOnlyUsesRecordedSeverityWithoutAnUnwantedInboxRow() {
        UUID record = healthRecord();
        tx.executeWithoutResult(s -> { health.recorded(farm, record); health.recorded(farm, record); });
        assertThat(count("notification_events")).isEqualTo(1);
        assertThat(count("notifications")).isZero();
        assertThat(jdbc.queryForList("SELECT channel FROM notification_deliveries WHERE farm_id=?", String.class, farm)).containsExactly("PUSH");
        assertThat(jdbc.queryForObject("SELECT event_params->>'severity' FROM notification_events WHERE farm_id=?", String.class, farm)).isEqualTo("SEVERE");
    }

    @Test void severeHealthInboxKeepsPriorityAndRendersTheRecordedSeverity() {
        UUID record = healthRecord(); preferences("IN_APP");
        tx.executeWithoutResult(s -> health.recorded(farm, record));
        assertThat(jdbc.queryForObject("SELECT priority FROM notifications WHERE farm_id=?", String.class, farm)).isEqualTo("HIGH");
        assertThat(jdbc.queryForObject("SELECT content FROM notifications WHERE farm_id=?", String.class, farm)).isEqualTo("Recorded severity: Severe.");
    }

    @Test void voidedHealthRecordDoesNotCreateANewDelivery() {
        UUID record = healthRecord();
        preferences("IN_APP,PUSH");
        jdbc.update("UPDATE health_records SET record_status='VOIDED',record_version=record_version+1 WHERE id=?", record);
        tx.executeWithoutResult(s -> health.recorded(farm, record));
        assertThat(count("notification_events")).isZero();
        assertThat(count("notification_deliveries")).isZero();
        assertThat(count("notifications")).isZero();
    }

    @Test void aProducerCannotInventHealthSeverityOrResourceRevision() {
        UUID record = healthRecord();
        var tampered = new NotificationEvent(farm, user, member, Code.HEALTH_RECORDED, record, "0", null,
                Map.of("severity", "MILD"), Instant.now().plus(1, ChronoUnit.HOURS));
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> events.publish(tampered))).isInstanceOf(IllegalArgumentException.class);
        assertThat(count("notification_events")).isZero();
    }

    private UUID healthRecord() {
        jdbc.update("UPDATE farm_memberships SET farm_role='FARM_OWNER' WHERE id=?", member);
        jdbc.update("UPDATE notification_preferences SET enabled_types='{HEALTH}' WHERE farm_membership_id=?", member);
        UUID cattle = UUID.randomUUID(), record = UUID.randomUUID();
        tx.executeWithoutResult(s -> {
            jdbc.update("INSERT INTO cattle(id,farm_id,code,breed,sex,birth_date) VALUES (?,?,?,'Brahman','MALE','2024-01-01')", cattle, farm, "fixture_" + cattle);
            jdbc.update("""
                    INSERT INTO cattle_intake_records(id,farm_id,cattle_id,source,entry_date,purchase_price,
                        initial_weight_kg,initial_health_status,created_by)
                    VALUES (?,?,?,'Fixture purchase','2024-01-01',1000,200,'HEALTHY',?)
                    """, UUID.randomUUID(), farm, cattle, user);
        });
        jdbc.update("INSERT INTO health_records(id,farm_id,cattle_id,observed_at,symptoms,severity,created_by) VALUES (?,?,?,'2026-01-01 08:00','Fixture observation','SEVERE',?)",
                record, farm, cattle, user);
        return record;
    }

    private int count(String table) {
        if (!Set.of("notifications", "notification_events", "notification_deliveries").contains(table)) throw new IllegalArgumentException();
        return jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE farm_id=?", Integer.class, farm);
    }

    private void preferences(String channels) {
        jdbc.update("""
                INSERT INTO notification_preferences(id,farm_membership_id,enabled_types,channels,quiet_hours_enabled,time_zone)
                VALUES (?,?,'{WORK}',string_to_array(?,','),false,'Asia/Ho_Chi_Minh')
                ON CONFLICT(farm_membership_id) DO UPDATE SET channels=excluded.channels
                """, UUID.randomUUID(), member, channels);
    }
}
