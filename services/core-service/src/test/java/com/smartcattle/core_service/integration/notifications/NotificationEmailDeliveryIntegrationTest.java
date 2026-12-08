package com.smartcattle.core_service.integration.notifications;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.testsupport.database.FreshPgActivity;
import com.smartcattle.core_service.domain.notifications.api.WorkNotifications;
import com.smartcattle.core_service.domain.notifications.api.NotificationEvents;
import com.smartcattle.core_service.domain.notifications.api.NotificationEvent;
import com.smartcattle.core_service.domain.notifications.api.NotificationEvent.Code;
import com.smartcattle.core_service.domain.farm.spi.FarmSubscriptionAccess;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementResolver;
import com.smartcattle.core_service.domain.support.service.SupportTicketNotificationPublisher;
import com.smartcattle.core_service.domain.support.service.SupportTicketNotificationPublisher.Event;
import com.smartcattle.core_service.domain.notifications.delivery.NotificationEmailDispatcher;
import com.smartcattle.core_service.domain.notifications.delivery.NotificationEmailScheduler;
import io.micrometer.core.instrument.MeterRegistry;
import com.smartcattle.core_service.integration.email.EmailMessage;
import com.smartcattle.core_service.integration.email.EmailOutboxClaimService;
import com.smartcattle.core_service.integration.email.EmailOutboxPayloadCipher;
import com.smartcattle.core_service.integration.email.EmailOutboxResultService;
import com.smartcattle.core_service.integration.email.EmailOutboxWorker;
import com.smartcattle.core_service.integration.email.EmailOutboxHandoffGuard;
import com.smartcattle.core_service.integration.email.EmailOutboxService;
import com.smartcattle.core_service.integration.email.EmailOutboxExpiryService;
import com.smartcattle.core_service.integration.email.EmailTemplate;
import com.smartcattle.core_service.integration.email.EmailTemplateRequest;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import com.smartcattle.core_service.integration.email.EmailProperties;
import com.smartcattle.core_service.integration.email.EmailSender;
import com.smartcattle.core_service.integration.email.EmailTemplateRenderer;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import java.time.Instant;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import java.sql.Timestamp;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;

@SpringBootTest(properties = {"app.notifications.email.enabled=true", "app.notifications.email.scheduling-enabled=false",
        "app.email.outbox.delivery-enabled=false", "app.email.public-web-origin=https://smartcattle.test"})
@Import(NotificationEmailDeliveryIntegrationTest.Provider.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class NotificationEmailDeliveryIntegrationTest {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry r) { SCHEMA.bind(r); }
    @AfterAll static void drop(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;
    @Autowired WorkNotifications work;
    @Autowired NotificationEmailDispatcher delivery;
    @Autowired EmailOutboxClaimService claims;
    @Autowired EmailOutboxResultService results;
    @Autowired EmailOutboxPayloadCipher cipher;
    @Autowired EmailTemplateRenderer renderer;
    @Autowired FakeMail sender;
    @Autowired List<EmailOutboxHandoffGuard> guards;
    @Autowired EmailOutboxService outbox;
    @Autowired EmailOutboxExpiryService expiry;
    @Autowired NotificationEvents events;
    @Autowired TestRenderer observedRenderer;
    @Autowired TestClock clock;
    @Autowired FarmSubscriptionAccess access;
    @MockitoSpyBean EntitlementResolver entitlements;
    @Autowired SupportTicketNotificationPublisher support;
    @Autowired NotificationEmailScheduler scheduler;
    @Autowired MeterRegistry meters;
    private UUID user, farm, member, task, event;

    @BeforeEach void fixture() {
        sender.messages.clear(); observedRenderer.afterRender = () -> { }; clock.instant = Instant.now();
        user = UUID.randomUUID(); farm = UUID.randomUUID(); member = UUID.randomUUID(); task = UUID.randomUUID();
        jdbc.update("INSERT INTO users(id,username,password,authentication_generation,email,email_verified) VALUES (?,?,'fixture-only',5,?,true)",
                user, "mail_" + user, user + "@example.test");
        jdbc.update("INSERT INTO account_mailbox_proofs(user_id,normalized_email,provenance) VALUES (?,?,'REGISTRATION')", user, user + "@example.test");
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Mail fixture')", farm);
        jdbc.update("INSERT INTO farm_memberships(id,user_id,farm_id,farm_role) VALUES (?,?,?,'FIELD_WORKER')", member, user, farm);
        jdbc.update("INSERT INTO notification_preferences(id,farm_membership_id,enabled_types,channels,quiet_hours_enabled,time_zone) VALUES (?,?,'{WORK}','{EMAIL}',false,'Asia/Ho_Chi_Minh')", UUID.randomUUID(), member);
        jdbc.update("""
                INSERT INTO work_tasks(id,farm_id,scheduled_at,due_at,assigned_membership_id,status,created_by,title,priority)
                VALUES (?,?,'2090-01-01 08:00','2090-01-01 09:00',?,'PLANNED',?,'Private fixture task','NORMAL')
                """, task, farm, member, user);
        new TransactionTemplate(transactions).executeWithoutResult(tx -> work.assigned(farm, task));
        event = jdbc.queryForObject("SELECT id FROM notification_events WHERE farm_id=?", UUID.class, farm);
        clock.instant = Instant.now();
    }

    @AfterEach void stopOwnedFixtureQueues() {
        jdbc.update("UPDATE email_outbox SET status='CANCELED',lease_token=null,leased_until=null WHERE status IN ('PENDING','SENDING')");
        jdbc.update("UPDATE notification_deliveries SET state='CANCELLED' WHERE state='PENDING'");
    }

    @Test void verifiedOptedInWorkerGetsOneBoundGenericMailThroughExistingOutbox() {
        assertThat(delivery.enqueueBatch()).isEqualTo(1);
        assertThat(delivery.enqueueBatch()).isZero();
        worker().dispatchOnce();
        worker().dispatchOnce();
        assertThat(sender.messages).hasSize(1);
        var message = sender.messages.getFirst();
        assertThat(message.recipient()).isEqualTo(user + "@example.test");
        assertThat(message.body()).contains(event.toString()).doesNotContain("Private fixture task", farm.toString());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notifications WHERE farm_id=?", Integer.class, farm)).isZero();
        assertThat(meters.find("smartcattle.notification.email").meters()).isNotEmpty().allSatisfy(meter ->
                assertThat(meter.getId().getTags()).allSatisfy(tag -> assertThat(tag.getKey()).isIn("phase", "outcome")));
    }

    @Test void manualOnlyConfigurationDoesNotLetScheduledEntrypointClaim() {
        scheduler.poll();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM email_outbox WHERE idempotency_key=?", Integer.class, key())).isZero();
        assertThat(delivery.enqueueBatch()).isEqualTo(1);
    }

    @Test void globalRevocationAfterEnqueuePreventsProviderHandoff() {
        assertThat(delivery.enqueueBatch()).isEqualTo(1);
        jdbc.update("UPDATE users SET token_version=token_version+1 WHERE id=?", user);
        worker().dispatchOnce();
        assertThat(sender.messages).isEmpty();
    }

    @Test void emailWorkerRejectsBusinessTransactionBeforeClaimingAnyMessage() {
        delivery.enqueueBatch();
        new TransactionTemplate(transactions).executeWithoutResult(tx -> assertThatThrownBy(() -> worker().dispatchOnce()).isInstanceOf(IllegalStateException.class));
        assertThat(sender.messages).isEmpty();
        assertThat(jdbc.queryForObject("SELECT status FROM email_outbox WHERE idempotency_key=?", String.class, key())).isEqualTo("PENDING");
    }

    @Test void supportUpdatesRemainDeliverableForAReadOnlyFarm() {
        // V262 retired the cutover that put active farms into this state.
        doThrow(new AppException(ErrorCode.SUBSCRIPTION_REQUIRED)).when(entitlements).resolve(eq(farm), any(Instant.class));
        assertThat(access.resolve(farm, clock.instant())).isEqualTo(FarmSubscriptionAccess.State.READ_ONLY);
        jdbc.update("UPDATE notification_preferences SET enabled_types='{SYSTEM}' WHERE farm_membership_id=?", member);
        UUID admin = UUID.randomUUID(), ticket = UUID.randomUUID();
        jdbc.update("INSERT INTO users(id,username,password,platform_role) VALUES (?,?,'fixture-only','SUPER_ADMIN')", admin, "admin_" + admin);
        jdbc.update("INSERT INTO support_tickets(id,farm_id,created_by,title,content,category,priority,version) VALUES (?,?,?,'Private title','Private support body','BILLING','NORMAL',1)", ticket, farm, user);
        jdbc.update("INSERT INTO support_ticket_audit_logs(id,ticket_id,farm_id,actor_id,action,from_version,to_version) VALUES (?,?,?,?,'REPLY',0,1)", UUID.randomUUID(), ticket, farm, admin);
        new TransactionTemplate(transactions).executeWithoutResult(tx -> support.changed(ticket, admin, Event.REPLY));
        clock.instant = Instant.now();
        UUID supportEvent = jdbc.queryForObject("SELECT id FROM notification_events WHERE farm_id=? AND event_code='SUPPORT_REPLY'", UUID.class, farm);
        assertThat(delivery.enqueueBatch()).isEqualTo(1);
        worker().dispatchOnce();
        assertThat(sender.messages).hasSize(1);
        assertThat(sender.messages.getFirst().body()).contains(supportEvent.toString()).doesNotContain("Private support body");
    }

    @Test void providerAcceptanceProjectsToCanonicalHandoffWithoutAnotherMessage() {
        delivery.enqueueBatch(); worker().dispatchOnce();
        delivery.enqueueBatch();
        assertThat(jdbc.queryForObject("SELECT state FROM notification_deliveries WHERE farm_id=? AND channel='EMAIL'", String.class, farm)).isEqualTo("HANDED_OFF");
        worker().dispatchOnce();
        assertThat(sender.messages).hasSize(1);
    }

    @Test void preferenceChangeDuringRenderingIsCheckedBeforeNetwork() {
        delivery.enqueueBatch();
        observedRenderer.afterRender = () -> jdbc.update("UPDATE notification_preferences SET channels='{IN_APP}' WHERE farm_membership_id=?", member);
        worker().dispatchOnce();
        assertThat(sender.messages).isEmpty();
    }

    @Test void shortLivedEventExpiringDuringRenderNeverReachesProvider() {
        jdbc.update("UPDATE work_tasks SET version=version+1 WHERE id=?", task);
        Instant deadline = Instant.now().plusSeconds(10);
        new TransactionTemplate(transactions).executeWithoutResult(tx -> events.publish(new NotificationEvent(farm, user, member,
                Code.WORK_ASSIGNED, task, "1", null, Map.of(), deadline)));
        clock.instant = Instant.now();
        assertThat(delivery.enqueueBatch()).isEqualTo(1);
        observedRenderer.afterRender = () -> clock.advance(Duration.ofSeconds(20));
        worker().dispatchOnce();
        assertThat(sender.messages).isEmpty();
    }

    @Test void missingHandoffGuardCannotSendEvenWithAValidBoundEmail() {
        delivery.enqueueBatch();
        var settings = new EmailProperties("smtp", "noreply@example.test", null, "https://smartcattle.test", "vi",
                new EmailProperties.Outbox(true, "", null, 3, null, null, 0));
        new EmailOutboxWorker(claims, results, renderer, cipher, JsonMapper.builder().build(), sender, settings, List.of()).dispatchOnce();
        assertThat(sender.messages).isEmpty();
    }

    @Test void unboundTransactionalPaymentReceiptStillUsesTheExistingWorker() {
        new TransactionTemplate(transactions).executeWithoutResult(tx -> outbox.enqueue("receipt:" + task,
                new EmailTemplateRequest(EmailTemplate.PAYMENT_RECEIPT, user + "@example.test", Locale.ENGLISH,
                        Map.of("planName", "Plus", "amount", "100000", "currency", "VND", "reference", "fixture", "appliedAt", Instant.now().toString()), Map.of(), null)));
        worker().dispatchOnce();
        assertThat(sender.messages).hasSize(1);
        assertThat(sender.messages.getFirst().body()).contains("Plus", "100,000");
    }

    @Test void terminalPayloadRetentionKeepsBindingAndDedupWithoutResending() {
        delivery.enqueueBatch(); worker().dispatchOnce();
        String fingerprint = jdbc.queryForObject("SELECT payload_fingerprint FROM email_outbox WHERE idempotency_key=?", String.class, key());
        jdbc.update("UPDATE email_outbox SET updated_at=? WHERE idempotency_key=?", Timestamp.from(Instant.now().minus(Duration.ofDays(31))), key());
        expiry.purgeExpired();
        assertThat(jdbc.queryForObject("SELECT recipient FROM email_outbox WHERE idempotency_key=?", String.class, key())).isEmpty();
        assertThat(jdbc.queryForObject("SELECT payload_fingerprint FROM email_outbox WHERE idempotency_key=?", String.class, key())).isEqualTo(fingerprint);
        assertThat(delivery.enqueueBatch()).isZero(); worker().dispatchOnce();
        assertThat(sender.messages).hasSize(1);
    }

    @Test void farmLocalCutoffDoesNotSilenceMailFromAnotherFarmForTheSameWorker() {
        delivery.enqueueBatch();
        jdbc.update("UPDATE farm_memberships SET required_after_authentication_generation=5 WHERE id=?", member);
        UUID otherFarm = UUID.randomUUID(), otherMember = UUID.randomUUID(), otherTask = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Other farm')", otherFarm);
        jdbc.update("INSERT INTO farm_memberships(id,user_id,farm_id,farm_role) VALUES (?,?,?,'FIELD_WORKER')", otherMember, user, otherFarm);
        jdbc.update("INSERT INTO notification_preferences(id,farm_membership_id,enabled_types,channels,quiet_hours_enabled,time_zone) VALUES (?,?,'{WORK}','{EMAIL}',false,'Asia/Ho_Chi_Minh')", UUID.randomUUID(), otherMember);
        jdbc.update("""
                INSERT INTO work_tasks(id,farm_id,scheduled_at,due_at,assigned_membership_id,status,created_by,title,priority)
                VALUES (?,?,'2090-01-01 08:00','2090-01-01 09:00',?,'PLANNED',?,'Other private task','NORMAL')
                """, otherTask, otherFarm, otherMember, user);
        new TransactionTemplate(transactions).executeWithoutResult(tx -> work.assigned(otherFarm, otherTask));
        clock.instant = Instant.now();
        UUID otherEvent = jdbc.queryForObject("SELECT id FROM notification_events WHERE farm_id=?", UUID.class, otherFarm);
        delivery.enqueueBatch(); worker().dispatchOnce();
        assertThat(sender.messages).hasSize(1);
        assertThat(sender.messages.getFirst().body()).contains(otherEvent.toString()).doesNotContain(event.toString(), "Other private task");
    }

    @Test void canceledCanonicalIntentCannotBeRevivedByItsPendingOutboxRow() {
        delivery.enqueueBatch();
        jdbc.update("UPDATE notification_deliveries SET state='CANCELLED' WHERE farm_id=?", farm);
        worker().dispatchOnce();
        assertThat(sender.messages).isEmpty();
    }

    @Test void removedMailboxProofAfterEnqueuePreventsHandoff() {
        delivery.enqueueBatch();
        jdbc.update("DELETE FROM account_mailbox_proofs WHERE user_id=?", user);
        worker().dispatchOnce();
        assertThat(sender.messages).isEmpty();
    }

    @Test void changedVerifiedMailboxIsNotASilentReroutingDestination() {
        delivery.enqueueBatch();
        jdbc.update("UPDATE users SET email=? WHERE id=?", "new-" + user + "@example.test", user);
        jdbc.update("INSERT INTO account_mailbox_proofs(user_id,normalized_email,provenance) VALUES (?,?,'REGISTRATION')", user, "new-" + user + "@example.test");
        worker().dispatchOnce();
        assertThat(sender.messages).isEmpty();
    }

    @Test void reassignmentAfterEnqueuePreventsOldTaskMail() {
        delivery.enqueueBatch();
        jdbc.update("UPDATE work_tasks SET version=version+1 WHERE id=?", task);
        worker().dispatchOnce();
        assertThat(sender.messages).isEmpty();
    }

    @Test void quietHoursSelectedAfterEnqueueDeferWithoutConsumingSendAttempts() {
        delivery.enqueueBatch();
        LocalTime local = LocalTime.now(ZoneId.of("Asia/Ho_Chi_Minh"));
        jdbc.update("UPDATE notification_preferences SET quiet_hours_enabled=true,quiet_hours_start=?,quiet_hours_end=? WHERE farm_membership_id=?",
                local.minusHours(1), local.plusHours(1), member);
        worker().dispatchOnce();
        assertThat(sender.messages).isEmpty();
        assertThat(jdbc.queryForObject("SELECT status FROM email_outbox WHERE idempotency_key=?", String.class, key())).isEqualTo("PENDING");
        assertThat(jdbc.queryForObject("SELECT attempts FROM email_outbox WHERE idempotency_key=?", Integer.class, key())).isZero();
    }

    @Test void currentLeaseCannotAuthorizeAnOlderClaim() {
        delivery.enqueueBatch();
        var claim = claims.claimBatch(Instant.now()).getFirst();
        jdbc.update("UPDATE email_outbox SET lease_token=? WHERE id=?", UUID.randomUUID(), claim.id());
        assertThat(delivery.allow(claim)).isFalse();
        assertThat(jdbc.queryForObject("SELECT status FROM email_outbox WHERE id=?", String.class, claim.id())).isEqualTo("SENDING");
    }

    @Test void unboundOldPersonalTemplatesCannotBypassCanonicalConsentAndProof() {
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            outbox.enqueue("legacy-update:" + task, new EmailTemplateRequest(EmailTemplate.SUPPORT_TICKET_UPDATE, user + "@example.test",
                    Locale.ENGLISH, Map.of("ticketId", "T1", "status", "ADMIN_REPLY", "ticketUrl", "https://smartcattle.test/support/T1"), Map.of(), null));
            outbox.enqueue("legacy-vax:" + task, new EmailTemplateRequest(EmailTemplate.VACCINATION_REVIEW_NOTICE, user + "@example.test",
                    Locale.ENGLISH, Map.of("sessionId", "S1"), Map.of(), null));
        });
        worker().dispatchOnce();
        assertThat(sender.messages).isEmpty();
    }

    @Test void optOutCommittedWhileGuardWaitsForActualPreferenceRowPreventsSend() throws Exception {
        delivery.enqueueBatch(); AtomicReference<Future<?>> pending = new AtomicReference<>();
        try (var executor = Executors.newSingleThreadExecutor()) {
            new TransactionTemplate(transactions).executeWithoutResult(tx -> {
                int blocker = jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
                jdbc.queryForObject("SELECT id FROM notification_preferences WHERE farm_membership_id=? FOR UPDATE", UUID.class, member);
                jdbc.update("UPDATE notification_preferences SET channels='{IN_APP}' WHERE farm_membership_id=?", member);
                pending.set(executor.submit(worker()::dispatchOnce));
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10); boolean blocked = false;
                while (System.nanoTime() < deadline && !pending.get().isDone()) {
                    blocked = Boolean.TRUE.equals(FreshPgActivity.queryForObject(jdbc, "SELECT EXISTS(SELECT 1 FROM pg_stat_activity WHERE ?=ANY(pg_blocking_pids(pid)))", Boolean.class, blocker));
                    if (blocked) break;
                    try { Thread.sleep(20); } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); throw new IllegalStateException(interrupted); }
                }
                assertThat(blocked).isTrue();
            });
            pending.get().get(15, TimeUnit.SECONDS);
        }
        assertThat(sender.messages).isEmpty();
    }

    private String key() {
        return "notification-email:" + jdbc.queryForObject("SELECT id FROM notification_deliveries WHERE farm_id=? AND channel='EMAIL'", UUID.class, farm);
    }

    private EmailOutboxWorker worker() {
        var settings = new EmailProperties("smtp", "noreply@example.test", null, "https://smartcattle.test", "vi",
                new EmailProperties.Outbox(true, "", null, 3, null, null, 0));
        return new EmailOutboxWorker(claims, results, renderer, cipher, JsonMapper.builder().build(), sender, settings, guards);
    }

    @TestConfiguration static class Provider {
        @Bean @Primary FakeMail fakeMail() { return new FakeMail(); }
        @Bean(name = "notificationDeliveryClock") TestClock clock() { return new TestClock(); }
        @Bean @Primary TestRenderer observedRenderer() { return new TestRenderer(); }
    }
    static class TestClock extends Clock {
        volatile Instant instant = Instant.now();
        void advance(Duration value) { instant = instant.plus(value); }
        @Override public Instant instant() { return instant; }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
    }
    static class TestRenderer extends EmailTemplateRenderer {
        volatile Runnable afterRender = () -> { };
        TestRenderer() { super(Locale.forLanguageTag("vi")); }
        @Override public EmailMessage render(EmailTemplateRequest request) {
            var message = super.render(request); afterRender.run(); return message;
        }
    }
    static class FakeMail implements EmailSender {
        final List<EmailMessage> messages = new CopyOnWriteArrayList<>();
        @Override public boolean available() { return true; }
        @Override public void send(EmailMessage message) {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            messages.add(message);
        }
    }
}
