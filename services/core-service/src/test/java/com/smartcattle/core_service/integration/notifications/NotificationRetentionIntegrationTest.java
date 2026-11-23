package com.smartcattle.core_service.integration.notifications;

import com.smartcattle.core_service.domain.notifications.delivery.NotificationRetentionService;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Synthetic, schema-isolated retention tests. No delivery/provider or user inbox deletion. */
@SpringBootTest(properties = {"app.notifications.retention.scheduling-enabled=false"})
@Import(NotificationRetentionIntegrationTest.Time.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class NotificationRetentionIntegrationTest {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    private static final Instant NOW = Instant.now().truncatedTo(ChronoUnit.MICROS);
    @DynamicPropertySource static void schema(DynamicPropertyRegistry r) { SCHEMA.bind(r); }
    @AfterAll static void drop(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Autowired JdbcTemplate jdbc;
    @Autowired NotificationRetentionService retention;
    @Autowired RetentionClock clock;
    @Autowired PlatformTransactionManager transactions;
    private UUID farm, user, membership;

    @BeforeEach void fixture() {
        clock.value = NOW;
        farm = UUID.randomUUID(); user = UUID.randomUUID(); membership = UUID.randomUUID();
        jdbc.update("INSERT INTO users(id,username,password,authentication_generation) VALUES (?,?,'fixture-only',5)", user, "retention_" + user);
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Retention fixture')", farm);
        jdbc.update("INSERT INTO farm_memberships(id,user_id,farm_id,farm_role) VALUES (?,?,?,'FIELD_WORKER')", membership, user, farm);
    }

    @AfterEach void removeOwnedFixture() {
        jdbc.update("DELETE FROM notifications WHERE farm_id=?", farm);
        jdbc.update("DELETE FROM notification_push_tickets WHERE push_delivery_id IN (SELECT p.id FROM notification_push_deliveries p JOIN notification_deliveries d ON d.id=p.delivery_id WHERE d.farm_id=?)", farm);
        jdbc.update("DELETE FROM notification_push_deliveries WHERE delivery_id IN (SELECT id FROM notification_deliveries WHERE farm_id=?)", farm);
        jdbc.update("DELETE FROM notification_deliveries WHERE farm_id=?", farm);
        jdbc.update("DELETE FROM notification_events WHERE farm_id=?", farm);
        jdbc.update("DELETE FROM notification_installation_audit WHERE installation_id IN (SELECT id FROM notification_installations WHERE user_id=?)", user);
        jdbc.update("DELETE FROM notification_installations WHERE user_id=?", user);
        jdbc.update("DELETE FROM farm_memberships WHERE farm_id=?", farm);
        jdbc.update("DELETE FROM farms WHERE id=?", farm);
        jdbc.update("DELETE FROM users WHERE id=?", user);
    }

    @Test void redactsOnlyRedundantPayloadAndPreservesInboxIdentityAndDeduplication() {
        UUID event = event(NOW.minus(Duration.ofDays(32)), NOW.minus(Duration.ofDays(31)));
        delivery(event, "PUSH", "RECEIPT_OK", NOW.minus(Duration.ofDays(31)));
        UUID inbox = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO notifications(id,recipient_user_id,farm_id,type,title,content,priority,sent_at,
                    related_resource_type,related_resource_id,event_code,event_params,source_event_id)
                SELECT ?,recipient_user_id,farm_id,type,'Original title','Original content','NORMAL',created_at,
                    related_resource_type,related_resource_id,event_code,event_params,id FROM notification_events WHERE id=?
                """, inbox, event);
        var before = jdbc.queryForMap("SELECT * FROM notification_events WHERE id=?", event);
        var inboxBefore = jdbc.queryForMap("SELECT * FROM notifications WHERE id=?", inbox);
        assertThat(retention.purgeExpired().events()).isEqualTo(1);
        var after = jdbc.queryForMap("SELECT * FROM notification_events WHERE id=?", event);
        assertThat(after.get("payload_redacted_at")).isNotNull();
        assertThat(jdbc.queryForObject("SELECT event_params='{}'::jsonb FROM notification_events WHERE id=?", Boolean.class, event)).isTrue();
        before.remove("event_params"); before.remove("payload_redacted_at");
        after.remove("event_params"); after.remove("payload_redacted_at");
        assertThat(after).isEqualTo(before);
        assertThat(jdbc.queryForMap("SELECT * FROM notifications WHERE id=?", inbox)).isEqualTo(inboxBefore);
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO notification_events SELECT ?::uuid,farm_id,recipient_user_id,recipient_membership_id,
                    recipient_membership_version,recipient_token_version,recipient_authentication_cutoff,type,event_code,
                    related_resource_type,related_resource_id,occurrence_revision,actor_user_id,event_params,created_at,expires_at,
                    recipient_had_authentication_cutoff,payload_redacted_at FROM notification_events WHERE id=?
                """, UUID.randomUUID(), event)).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(retention.purgeExpired().events()).isZero();
    }

    @Test void thirtyDaysStartsAfterTheLastChannelFinishedNotAfterPublication() {
        UUID event = event(NOW.minus(Duration.ofDays(40)), NOW.minus(Duration.ofDays(39)));
        delivery(event, "EMAIL", "FAILED", NOW.minus(Duration.ofDays(29)));
        assertThat(retention.purgeExpired().events()).isZero();
        clock.value = NOW.plus(Duration.ofDays(1));
        assertThat(retention.purgeExpired().events()).isEqualTo(1);
    }

    @Test void pendingChannelsAndUnexpiredEventsCannotBeRedacted() {
        UUID pending = event(NOW.minus(Duration.ofDays(40)), NOW.minus(Duration.ofDays(39)));
        delivery(pending, "EMAIL", "PENDING", NOW.minus(Duration.ofDays(39)));
        event(NOW.minus(Duration.ofDays(40)), NOW.plusSeconds(60));
        assertThat(retention.purgeExpired().events()).isZero();
    }

    @Test void eventIdentityAndPayloadCannotBeRewrittenOrRestoredAfterRedaction() {
        UUID event = event(NOW.minus(Duration.ofDays(32)), NOW.minus(Duration.ofDays(31)));
        assertThatThrownBy(() -> jdbc.update("UPDATE notification_events SET occurrence_revision='forged' WHERE id=?", event))
                .isInstanceOf(DataAccessException.class);
        assertThat(retention.purgeExpired().events()).isEqualTo(1);
        assertThatThrownBy(() -> jdbc.update("UPDATE notification_events SET event_params='{\"note\":\"restored\"}' WHERE id=?", event))
                .isInstanceOf(DataAccessException.class);
    }

    @Test void terminalReceiptLosesItsRawIdentifierButKeepsResultAndDeduplicationHash() {
        UUID ticket = ticket("OK", NOW.plus(Duration.ofHours(23)), null);
        String receipt = jdbc.queryForObject("SELECT provider_receipt_id FROM notification_push_tickets WHERE id=?", String.class, ticket);
        assertThat(retention.purgeExpired().receipts()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT provider_receipt_id FROM notification_push_tickets WHERE id=?", String.class, ticket)).isNull();
        assertThat(jdbc.queryForObject("SELECT state FROM notification_push_tickets WHERE id=?", String.class, ticket)).isEqualTo("OK");
        assertThat(jdbc.queryForObject("SELECT provider_receipt_fingerprint=sha256(convert_to(?,'UTF8')) FROM notification_push_tickets WHERE id=?", Boolean.class, receipt, ticket)).isTrue();
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO notification_push_tickets(id,push_delivery_id,send_sequence,provider_receipt_id,provider_receipt_fingerprint,
                    state,next_poll_at,handed_off_at,receipt_deadline)
                SELECT ?::uuid,push_delivery_id,2,?,sha256(convert_to(?,'UTF8')),'PENDING',next_poll_at,handed_off_at,receipt_deadline
                FROM notification_push_tickets WHERE id=?
                """, UUID.randomUUID(), receipt, receipt, ticket)).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(retention.purgeExpired().receipts()).isZero();
    }

    @Test void receiptDeadlineMarksUnknownWithoutPretendingDeliverySucceededOrResending() {
        UUID ticket = ticket("PENDING", NOW, null);
        assertThat(retention.purgeExpired().receipts()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT state FROM notification_push_tickets WHERE id=?", String.class, ticket)).isEqualTo("UNKNOWN");
        assertThat(jdbc.queryForObject("SELECT p.state FROM notification_push_deliveries p JOIN notification_push_tickets t ON t.push_delivery_id=p.id WHERE t.id=?", String.class, ticket)).isEqualTo("RECEIPT_UNKNOWN");
        assertThat(jdbc.queryForObject("SELECT p.send_attempts FROM notification_push_deliveries p JOIN notification_push_tickets t ON t.push_delivery_id=p.id WHERE t.id=?", Integer.class, ticket)).isEqualTo(1);
    }

    @Test void pendingReceiptAndAnActiveReceiptLeaseRemainUntouched() {
        UUID pending = ticket("PENDING", NOW.plusSeconds(1), null);
        UUID leased = ticket("LEASED", NOW.minusSeconds(1), NOW.plusSeconds(10));
        assertThat(retention.purgeExpired().receipts()).isZero();
        assertThat(jdbc.queryForObject("SELECT provider_receipt_id IS NOT NULL FROM notification_push_tickets WHERE id=?", Boolean.class, pending)).isTrue();
        assertThat(jdbc.queryForObject("SELECT state FROM notification_push_tickets WHERE id=?", String.class, leased)).isEqualTo("LEASED");
        clock.value = NOW.plusSeconds(10);
        assertThat(retention.purgeExpired().receipts()).isEqualTo(2);
    }

    @Test void globallyRevokedInstallationDropsCiphertextAndKeepsItsAuditAndRecoveryIdentity() {
        UUID installation = installation();
        byte[] secretHash = jdbc.queryForObject("SELECT secret_hash FROM notification_installations WHERE id=?", byte[].class, installation);
        jdbc.update("UPDATE users SET token_version=token_version+1 WHERE id=?", user);
        assertThat(retention.purgeExpired().installations()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT state FROM notification_installations WHERE id=?", String.class, installation)).isEqualTo("REVOKED");
        assertThat(jdbc.queryForObject("SELECT token_ciphertext FROM notification_installations WHERE id=?", byte[].class, installation)).isNull();
        assertThat(jdbc.queryForObject("SELECT secret_hash FROM notification_installations WHERE id=?", byte[].class, installation)).isEqualTo(secretHash);
        assertThat(jdbc.queryForObject("SELECT binding_generation FROM notification_installations WHERE id=?", Long.class, installation)).isEqualTo(2);
        assertThat(jdbc.queryForList("SELECT action FROM notification_installation_audit WHERE installation_id=? ORDER BY binding_generation", String.class, installation)).containsExactly("REGISTER", "REVOKE");
        assertThat(retention.purgeExpired().installations()).isZero();
    }

    @Test void activeAccountInstallationIsNotErased() {
        UUID installation = installation();
        assertThat(retention.purgeExpired().installations()).isZero();
        assertThat(jdbc.queryForObject("SELECT token_ciphertext IS NOT NULL FROM notification_installations WHERE id=?", Boolean.class, installation)).isTrue();
    }

    @Test void aDisabledAccountLosesItsInstallationEvenWithoutATokenVersionChange() {
        UUID installation = installation();
        jdbc.update("UPDATE users SET enabled=false WHERE id=?", user);
        assertThat(retention.purgeExpired().installations()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT token_ciphertext FROM notification_installations WHERE id=?", byte[].class, installation)).isNull();
    }

    @Test void eachTickRedactsAtMostTheConfiguredEventBudgetWithoutDeletingOccurrences() {
        for (int n = 0; n < 101; n++) event(NOW.minus(Duration.ofDays(32)), NOW.minus(Duration.ofDays(31)));
        assertThat(retention.purgeExpired().events()).isEqualTo(100);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notification_events WHERE farm_id=?", Integer.class, farm)).isEqualTo(101);
        assertThat(retention.purgeExpired().events()).isEqualTo(1);
        assertThat(retention.purgeExpired().events()).isZero();
    }

    @Test void anOldReceiptCannotChangeTheStateOfANewerSendAttempt() {
        UUID ticket = ticket("PENDING", NOW, null);
        jdbc.update("UPDATE notification_push_deliveries SET send_attempts=2 WHERE id=(SELECT push_delivery_id FROM notification_push_tickets WHERE id=?)", ticket);
        assertThat(retention.purgeExpired().receipts()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT p.state FROM notification_push_deliveries p JOIN notification_push_tickets t ON t.push_delivery_id=p.id WHERE t.id=?", String.class, ticket)).isEqualTo("HANDED_OFF");
    }

    @Test void aRedactedReceiptCannotBeReactivatedOrRepopulated() {
        UUID ticket = ticket("OK", NOW.plusSeconds(60), null);
        assertThat(retention.purgeExpired().receipts()).isEqualTo(1);
        assertThatThrownBy(() -> jdbc.update("UPDATE notification_push_tickets SET state='PENDING' WHERE id=?", ticket))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE notification_push_tickets SET provider_receipt_id='restored',receipt_redacted_at=null WHERE id=?", ticket))
                .isInstanceOf(DataAccessException.class);
    }

    @Test void retentionSkipsABusyFarmInsteadOfBlockingAnInFlightWorker() {
        UUID ticket = ticket("PENDING", NOW, null);
        try (var executor = Executors.newSingleThreadExecutor()) {
            new TransactionTemplate(transactions).executeWithoutResult(status -> {
                jdbc.queryForList("SELECT id FROM farms WHERE id=? FOR UPDATE", UUID.class, farm);
                var waiting = executor.submit(retention::purgeExpired);
                try { assertThat(waiting.get(5, TimeUnit.SECONDS).receipts()).isZero(); }
                catch (Exception failure) { throw new AssertionError("Retention blocked on a busy farm", failure); }
            });
        }
        assertThat(jdbc.queryForObject("SELECT provider_receipt_id IS NOT NULL FROM notification_push_tickets WHERE id=?", Boolean.class, ticket)).isTrue();
        assertThat(retention.purgeExpired().receipts()).isEqualTo(1);
    }

    @Test void cleanupCannotJoinAndRollBackABusinessTransaction() {
        new TransactionTemplate(transactions).executeWithoutResult(status ->
                assertThatThrownBy(retention::purgeExpired).isInstanceOf(IllegalStateException.class));
    }

    @Test void validDevicesCannotPermanentlyStarveRevokedOriginsBeyondTheFirstBatch() {
        for (int n = 0; n < 100; n++) installation();
        UUID stale = installation();
        jdbc.update("UPDATE notification_installations SET authentication_generation=4,origin_checked_at='epoch'::timestamptz+INTERVAL '1 second' WHERE id=?", stale);
        jdbc.update("INSERT INTO revoked_authentication_origins(user_id,token_version,authentication_generation) VALUES (?,0,4)", user);
        assertThat(retention.purgeExpired().installations()).isZero();
        assertThat(retention.purgeExpired().installations()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT state FROM notification_installations WHERE id=?", String.class, stale)).isEqualTo("REVOKED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notification_installations WHERE user_id=? AND state='ACTIVE'", Integer.class, user)).isEqualTo(100);
    }

    private UUID event(Instant created, Instant expires) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO notification_events(id,farm_id,recipient_user_id,recipient_membership_id,recipient_membership_version,
                    recipient_token_version,recipient_authentication_cutoff,recipient_had_authentication_cutoff,type,event_code,
                    related_resource_type,related_resource_id,occurrence_revision,event_params,created_at,expires_at)
                VALUES (?,?,?,?,0,0,0,false,'WORK','WORK_ASSIGNED','WORK_TASK',?,'1','{"note":"Private fixture detail"}',?,?)
                """, id, farm, user, membership, UUID.randomUUID(), Timestamp.from(created), Timestamp.from(expires));
        return id;
    }

    private UUID delivery(UUID event, String channel, String state, Instant updated) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO notification_deliveries(id,event_id,farm_id,channel,state,next_attempt_at,created_at,updated_at) VALUES (?,?,?,?,?,?,?,?)",
                id, event, farm, channel, state, Timestamp.from(updated), Timestamp.from(updated), Timestamp.from(updated));
        return id;
    }

    private UUID installation() {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO notification_installations(id,user_id,project_id,environment,platform,locale,binding_generation,
                    user_token_version,authentication_generation,state,secret_hash,token_fingerprint,token_ciphertext,created_at,updated_at)
                VALUES (?,?,?,'development','ANDROID','vi',1,0,5,'ACTIVE',decode(repeat('01',32),'hex'),
                    sha256(convert_to(?,'UTF8')),decode(repeat('02',40),'hex'),?,?)
                """, id, user, UUID.randomUUID(), id.toString(), Timestamp.from(NOW), Timestamp.from(NOW));
        jdbc.update("INSERT INTO notification_installation_audit(installation_id,binding_generation,actor_user_id,action,created_at) VALUES (?,1,?,'REGISTER',?)", id, user, Timestamp.from(NOW));
        return id;
    }

    private UUID ticket(String state, Instant deadline, Instant leaseUntil) {
        Instant sent = deadline.minus(Duration.ofDays(1));
        UUID parent = delivery(event(sent.minusSeconds(1), sent.plusSeconds(60)), "PUSH", "HANDED_OFF", sent);
        UUID installation = installation(), attempt = UUID.randomUUID(), ticket = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO notification_push_deliveries(id,delivery_id,installation_id,binding_generation,token_fingerprint,
                    state,send_attempts,next_attempt_at,created_at,updated_at)
                SELECT ?,?,?,1,token_fingerprint,?,1,?,?,? FROM notification_installations WHERE id=?
                """, attempt, parent, installation, "OK".equals(state) ? "RECEIPT_OK" : "HANDED_OFF", Timestamp.from(sent), Timestamp.from(sent), Timestamp.from(sent), installation);
        jdbc.update("""
                INSERT INTO notification_push_tickets(id,push_delivery_id,send_sequence,provider_receipt_id,state,next_poll_at,
                    handed_off_at,receipt_deadline,lease_token,lease_until)
                VALUES (?,?,1,?,?, ?,?,?,?,?)
                """, ticket, attempt, "synthetic-" + ticket, state, Timestamp.from(sent), Timestamp.from(sent), Timestamp.from(deadline),
                leaseUntil == null ? null : UUID.randomUUID(), leaseUntil == null ? null : Timestamp.from(leaseUntil));
        return ticket;
    }

    static class RetentionClock extends Clock {
        Instant value = NOW;
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return value; }
    }
    @TestConfiguration static class Time {
        @Bean("notificationRetentionClock") RetentionClock notificationRetentionClock() { return new RetentionClock(); }
    }
}
