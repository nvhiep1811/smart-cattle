package com.smartcattle.core_service.integration.notifications;

import com.smartcattle.core_service.testsupport.database.FreshPgActivity;
import com.smartcattle.core_service.domain.auth.api.AuthenticationOrigin;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.notifications.api.WorkNotifications;
import com.smartcattle.core_service.domain.notifications.delivery.NotificationPushDeliveryService;
import com.smartcattle.core_service.domain.notifications.installation.NotificationInstallationDtos.Platform;
import com.smartcattle.core_service.domain.notifications.installation.NotificationInstallationDtos.Register;
import com.smartcattle.core_service.domain.notifications.installation.NotificationInstallationService;
import com.smartcattle.core_service.integration.push.PushSender;
import com.smartcattle.core_service.integration.push.PushSender.Outcome;
import com.smartcattle.core_service.integration.push.PushSender.Failure;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.CountDownLatch;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import io.micrometer.core.instrument.MeterRegistry;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(properties = {"app.notifications.push.registration-enabled=true",
        "app.notifications.push.project-id=10000000-0000-0000-0000-000000000001",
        "app.notifications.push.encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "app.notifications.push.delivery.enabled=true", "app.notifications.push.delivery.scheduling-enabled=false",
        "app.notifications.push.delivery.access-token=synthetic-test-only"})
@Import(NotificationPushDeliveryIntegrationTest.Provider.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class NotificationPushDeliveryIntegrationTest {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry r) { SCHEMA.bind(r); }
    @AfterAll static void drop(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;
    @Autowired NotificationInstallationService installations;
    @Autowired NotificationPushDeliveryService delivery;
    @Autowired WorkNotifications work;
    @Autowired FakePush sender;
    @Autowired TestClock clock;
    @Autowired MeterRegistry meters;
    private UUID user, farm, member, task, installation, event;
    private String token;
    private String installationSecret;

    @BeforeEach void fixture() {
        sender.messages.clear(); sender.receiptCalls = 0; sender.receiptOutcome = Outcome.ACCEPTED;
        sender.receiptFailure = Failure.NONE; sender.beforeReceipt = () -> { }; sender.beforeSend = () -> { };
        sender.sendOutcome = Outcome.ACCEPTED; sender.sendFailure = Failure.NONE; sender.missingReceipts = false; clock.instant = Instant.now();
        user = UUID.randomUUID(); farm = UUID.randomUUID(); member = UUID.randomUUID(); task = UUID.randomUUID(); installation = UUID.randomUUID();
        token = "ExpoPushToken[delivery-" + installation + "]";
        jdbc.update("INSERT INTO users(id,username,password,authentication_generation,email,email_verified) VALUES (?,?,'fixture-only',5,null,false)", user, "delivery_" + user);
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Delivery fixture')", farm);
        jdbc.update("INSERT INTO farm_memberships(id,user_id,farm_id,farm_role) VALUES (?,?,?,'FIELD_WORKER')", member, user, farm);
        jdbc.update("INSERT INTO notification_preferences(id,farm_membership_id,enabled_types,channels,quiet_hours_enabled,time_zone) VALUES (?,?,'{WORK}','{PUSH}',false,'Asia/Ho_Chi_Minh')", UUID.randomUUID(), member);
        jdbc.update("""
                INSERT INTO work_tasks(id,farm_id,scheduled_at,due_at,assigned_membership_id,status,created_by,title,priority)
                VALUES (?,?,'2090-01-01 08:00','2090-01-01 09:00',?,'PLANNED',?,'Private fixture task','NORMAL')
                """, task, farm, member, user);
        var authentication = UsernamePasswordAuthenticationToken.authenticated(User.builder().id(user).tokenVersion(0).build(), null, List.of());
        authentication.setDetails(new AuthenticationOrigin(user, 0, 5));
        SecurityContextHolder.getContext().setAuthentication(authentication);
        try { installationSecret = installations.register(installation, new Register(UUID.fromString("10000000-0000-0000-0000-000000000001"),
                "development", Platform.ANDROID, "vi", token, 0L, null)).installationSecret(); }
        finally { SecurityContextHolder.clearContext(); }
        new TransactionTemplate(transactions).executeWithoutResult(tx -> work.assigned(farm, task));
        event = jdbc.queryForObject("SELECT id FROM notification_events WHERE farm_id=?", UUID.class, farm);
        // Align after publication; the canonical creation instant is not in the future of our test clock.
        clock.instant = Instant.now();
    }

    @AfterEach void stopOwnedFixtureQueues() {
        jdbc.update("UPDATE notification_push_tickets SET state='CANCELLED',lease_token=null,lease_until=null WHERE state IN ('PENDING','LEASED')");
        jdbc.update("UPDATE notification_push_deliveries SET state='CANCELLED',lease_token=null,lease_until=null WHERE state IN ('PENDING','LEASED')");
        jdbc.update("UPDATE notification_deliveries SET state='CANCELLED' WHERE state='PENDING'");
    }

    @Test void optedInCodeWorkerReceivesGenericPushOutsideBusinessTransaction() {
        assertThat(sender.messages).isEmpty();
        assertThat(delivery.dispatchBatch()).isEqualTo(1);
        assertThat(sender.messages).hasSize(1);
        var message = sender.messages.getFirst();
        assertThat(message.eventId()).isEqualTo(event);
        assertThat(message.token()).isEqualTo(token);
        assertThat(message.locale().getLanguage()).isEqualTo("vi");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notifications WHERE farm_id=?", Integer.class, farm)).isZero();
        assertThat(meters.find("smartcattle.notification.push").meters()).allSatisfy(meter ->
                assertThat(meter.getId().getTags()).allSatisfy(tag -> assertThat(tag.getKey()).isIn("phase", "outcome")));
    }

    @Test void repeatedPollingDoesNotResendAnAlreadyAcceptedTicket() {
        assertThat(delivery.dispatchBatch()).isEqualTo(1);
        assertThat(delivery.dispatchBatch()).isZero();
        assertThat(sender.messages).hasSize(1);
    }

    @Test void receiptsArePolledAfterDelayAndProviderAcceptanceIsNotADeviceRead() {
        // PostgreSQL rounds timestamps to microseconds; force the up-rounding edge.
        clock.instant = Instant.now().truncatedTo(ChronoUnit.MICROS).plusNanos(750);
        delivery.dispatchBatch();
        assertThat(delivery.pollReceipts()).isZero(); assertThat(sender.receiptCalls).isZero();
        clock.advance(Duration.ofMinutes(15));
        assertThat(delivery.pollReceipts()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT t.state FROM notification_push_tickets t JOIN notification_push_deliveries p ON p.id=t.push_delivery_id JOIN notification_deliveries d ON d.id=p.delivery_id WHERE d.farm_id=?", String.class, farm)).isEqualTo("OK");
        assertThat(jdbc.queryForObject("SELECT p.state FROM notification_push_deliveries p JOIN notification_deliveries d ON d.id=p.delivery_id WHERE d.farm_id=?", String.class, farm)).isEqualTo("RECEIPT_OK");
        assertThat(delivery.pollReceipts()).isZero();
        assertThat(sender.messages).hasSize(1);
    }

    @Test void oldDeviceNotRegisteredReceiptCannotDisableAReboundInstallation() {
        delivery.dispatchBatch(); clock.advance(Duration.ofMinutes(15));
        sender.receiptOutcome = Outcome.REJECTED; sender.receiptFailure = Failure.DEVICE_NOT_REGISTERED;
        sender.beforeReceipt = () -> {
            UUID next = UUID.randomUUID();
            jdbc.update("INSERT INTO users(id,username,password,authentication_generation) VALUES (?,?,'fixture-only',5)", next, "next_" + next);
            var authentication = UsernamePasswordAuthenticationToken.authenticated(User.builder().id(next).tokenVersion(0).build(), null, List.of());
            authentication.setDetails(new AuthenticationOrigin(next, 0, 5)); SecurityContextHolder.getContext().setAuthentication(authentication);
            try { installations.register(installation, new Register(UUID.fromString("10000000-0000-0000-0000-000000000001"),
                    "development", Platform.ANDROID, "en", token, 1L, installationSecret)); }
            finally { SecurityContextHolder.clearContext(); }
        };
        assertThat(delivery.pollReceipts()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT state FROM notification_installations WHERE id=?", String.class, installation)).isEqualTo("ACTIVE");
        assertThat(jdbc.queryForObject("SELECT binding_generation FROM notification_installations WHERE id=?", Long.class, installation)).isEqualTo(2);
    }

    @Test void optOutCommittedWhileWaitingForPreferenceLockPreventsHandoff() throws Exception {
        AtomicReference<Future<Integer>> pending = new AtomicReference<>();
        try (var executor = Executors.newSingleThreadExecutor()) {
            new TransactionTemplate(transactions).executeWithoutResult(tx -> {
                int blocker = jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
                jdbc.queryForObject("SELECT id FROM notification_preferences WHERE farm_membership_id=? FOR UPDATE", UUID.class, member);
                jdbc.update("UPDATE notification_preferences SET channels='{IN_APP}' WHERE farm_membership_id=?", member);
                pending.set(executor.submit(delivery::dispatchBatch));
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10); boolean blocked = false;
                while (System.nanoTime() < deadline && !pending.get().isDone()) {
                    blocked = Boolean.TRUE.equals(FreshPgActivity.queryForObject(jdbc, "SELECT EXISTS(SELECT 1 FROM pg_stat_activity WHERE ?=ANY(pg_blocking_pids(pid)))", Boolean.class, blocker));
                    if (blocked) break;
                    try { Thread.sleep(20); } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); throw new IllegalStateException(interrupted); }
                }
                assertThat(blocked).as("handoff must wait for the real preference mutation").isTrue();
            });
            assertThat(pending.get().get(15, TimeUnit.SECONDS)).isZero();
        }
        assertThat(sender.messages).isEmpty();
    }

    @Test void transientSendFailureBacksOffAndStopsAfterFiveAttempts() {
        sender.sendOutcome = Outcome.RETRY; sender.sendFailure = Failure.TEMPORARY;
        assertThat(delivery.dispatchBatch()).isEqualTo(1);
        assertThat(delivery.dispatchBatch()).isZero();
        for (int attempt = 1; attempt < 5; attempt++) { clock.advance(Duration.ofHours(1)); assertThat(delivery.dispatchBatch()).isEqualTo(1); }
        clock.advance(Duration.ofHours(1)); assertThat(delivery.dispatchBatch()).isZero();
        assertThat(sender.messages).hasSize(5); assertThat(attemptState()).isEqualTo("FAILED");
    }

    @Test void missingReceiptNeverResendsPayloadAndEndsAsUnknown() {
        delivery.dispatchBatch(); sender.missingReceipts = true; clock.advance(Duration.ofMinutes(15));
        for (int poll = 0; poll < 5; poll++) {
            assertThat(delivery.pollReceipts()).isEqualTo(1); assertThat(delivery.dispatchBatch()).isZero();
            clock.advance(Duration.ofHours(1));
        }
        assertThat(delivery.pollReceipts()).isZero(); assertThat(sender.messages).hasSize(1);
        assertThat(attemptState()).isEqualTo("RECEIPT_UNKNOWN");
    }

    @Test void explicitRateExceededReceiptCanRetryMessageAndRetainsBothTicketIdentities() {
        delivery.dispatchBatch(); clock.advance(Duration.ofMinutes(15));
        sender.receiptOutcome = Outcome.RETRY; sender.receiptFailure = Failure.MESSAGE_RATE_EXCEEDED;
        assertThat(delivery.pollReceipts()).isEqualTo(1); assertThat(delivery.dispatchBatch()).isZero();
        clock.advance(Duration.ofMinutes(1)); assertThat(delivery.dispatchBatch()).isEqualTo(1);
        assertThat(sender.messages).hasSize(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notification_push_tickets t JOIN notification_push_deliveries p ON p.id=t.push_delivery_id JOIN notification_deliveries d ON d.id=p.delivery_id WHERE d.farm_id=?", Integer.class, farm)).isEqualTo(2);
    }

    @Test void deviceNotRegisteredReceiptDisablesOnlyTheSameBindingAndErasesTokenMaterial() {
        delivery.dispatchBatch(); clock.advance(Duration.ofMinutes(15)); sender.receiptOutcome = Outcome.REJECTED; sender.receiptFailure = Failure.DEVICE_NOT_REGISTERED;
        assertThat(delivery.pollReceipts()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT state FROM notification_installations WHERE id=?", String.class, installation)).isEqualTo("DISABLED");
        assertThat(jdbc.queryForObject("SELECT token_ciphertext FROM notification_installations WHERE id=?", byte[].class, installation)).isNull();
        assertThat(attemptState()).isEqualTo("FAILED");
    }

    @Test void staleSendLeaseCannotOverwriteNewTicketOrDisableDevice() {
        sender.sendOutcome = Outcome.REJECTED; sender.sendFailure = Failure.DEVICE_NOT_REGISTERED;
        sender.beforeSend = () -> {
            sender.beforeSend = () -> { }; sender.sendOutcome = Outcome.ACCEPTED; sender.sendFailure = Failure.NONE;
            clock.advance(Duration.ofSeconds(61)); assertThat(delivery.dispatchBatch()).isEqualTo(1);
        };
        assertThat(delivery.dispatchBatch()).isEqualTo(1);
        assertThat(sender.messages).hasSize(2); assertThat(attemptState()).isEqualTo("HANDED_OFF");
        assertThat(jdbc.queryForObject("SELECT state FROM notification_installations WHERE id=?", String.class, installation)).isEqualTo("ACTIVE");
    }

    @Test void staleReceiptLeaseCannotOverwriteNewReceiptOrDisableDevice() {
        delivery.dispatchBatch(); clock.advance(Duration.ofMinutes(15)); sender.receiptOutcome = Outcome.REJECTED; sender.receiptFailure = Failure.DEVICE_NOT_REGISTERED;
        sender.beforeReceipt = () -> {
            sender.beforeReceipt = () -> { }; sender.receiptOutcome = Outcome.ACCEPTED; sender.receiptFailure = Failure.NONE;
            clock.advance(Duration.ofSeconds(61)); assertThat(delivery.pollReceipts()).isEqualTo(1);
        };
        assertThat(delivery.pollReceipts()).isEqualTo(1); assertThat(attemptState()).isEqualTo("RECEIPT_OK");
        assertThat(jdbc.queryForObject("SELECT state FROM notification_installations WHERE id=?", String.class, installation)).isEqualTo("ACTIVE");
    }

    @Test void quietHoursDelayPushWithoutDelayingNewInboxOccurrence() {
        LocalTime time = LocalTime.ofInstant(clock.instant(), ZoneOffset.UTC);
        jdbc.update("UPDATE notification_preferences SET channels='{IN_APP,PUSH}',quiet_hours_enabled=true,quiet_hours_start=?,quiet_hours_end=?,time_zone='UTC' WHERE farm_membership_id=?", time.minusMinutes(1), time.plusMinutes(10), member);
        jdbc.update("UPDATE work_tasks SET version=version+1 WHERE id=?", task);
        new TransactionTemplate(transactions).executeWithoutResult(tx -> work.assigned(farm, task));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notifications WHERE farm_id=?", Integer.class, farm)).isEqualTo(1);
        clock.instant = Instant.now();
        assertThat(delivery.dispatchBatch()).isZero(); assertThat(sender.messages).isEmpty();
        clock.advance(Duration.ofMinutes(11)); assertThat(delivery.dispatchBatch()).isEqualTo(1);
    }

    @Test void farmLocalRevocationDoesNotSilenceAnotherFarmOnTheSameDevice() {
        jdbc.update("UPDATE farm_memberships SET required_after_authentication_generation=5 WHERE id=?", member);
        UUID otherFarm = UUID.randomUUID(), otherMember = UUID.randomUUID(), otherTask = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Other delivery fixture')", otherFarm);
        jdbc.update("INSERT INTO farm_memberships(id,user_id,farm_id,farm_role) VALUES (?,?,?,'FIELD_WORKER')", otherMember, user, otherFarm);
        jdbc.update("INSERT INTO notification_preferences(id,farm_membership_id,enabled_types,channels,quiet_hours_enabled,time_zone) VALUES (?,?,'{WORK}','{PUSH}',false,'Asia/Ho_Chi_Minh')", UUID.randomUUID(), otherMember);
        jdbc.update("INSERT INTO work_tasks(id,farm_id,scheduled_at,due_at,assigned_membership_id,status,created_by,title,priority) VALUES (?,?,'2090-01-01 08:00','2090-01-01 09:00',?,'PLANNED',?,'Other fixture','NORMAL')", otherTask, otherFarm, otherMember, user);
        new TransactionTemplate(transactions).executeWithoutResult(tx -> work.assigned(otherFarm, otherTask));
        UUID otherEvent = jdbc.queryForObject("SELECT id FROM notification_events WHERE farm_id=?", UUID.class, otherFarm);
        clock.instant = Instant.now(); assertThat(delivery.dispatchBatch()).isEqualTo(1);
        assertThat(sender.messages).hasSize(1); assertThat(sender.messages.getFirst().eventId()).isEqualTo(otherEvent);
    }

    @Test void globalRevocationAndExpiredOccurrencesAreNeverHandedOff() {
        jdbc.update("UPDATE users SET token_version=token_version+1 WHERE id=?", user);
        assertThat(delivery.dispatchBatch()).isZero(); assertThat(sender.messages).isEmpty();
        jdbc.update("UPDATE users SET token_version=token_version-1 WHERE id=?", user);
        jdbc.update("UPDATE work_tasks SET version=version+1 WHERE id=?", task);
        new TransactionTemplate(transactions).executeWithoutResult(tx -> work.assigned(farm, task));
        clock.advance(Duration.ofHours(25));
        assertThat(delivery.dispatchBatch()).isZero(); assertThat(sender.messages).isEmpty();
    }

    @Test void concurrentPollersCannotSendTheSameUnexpiredLeaseTwice() throws Exception {
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var start = new CountDownLatch(1);
            var first = executor.submit(() -> { start.await(); return delivery.dispatchBatch(); });
            var second = executor.submit(() -> { start.await(); return delivery.dispatchBatch(); }); start.countDown();
            assertThat(first.get(15, TimeUnit.SECONDS) + second.get(15, TimeUnit.SECONDS)).isEqualTo(1);
        }
        assertThat(sender.messages).hasSize(1);
    }

    @Test void dispatcherRejectsAnEnclosingBusinessTransaction() {
        assertThatThrownBy(() -> new TransactionTemplate(transactions).executeWithoutResult(tx -> delivery.dispatchBatch()))
                .isInstanceOf(IllegalStateException.class);
        assertThat(sender.messages).isEmpty();
    }

    @Test void quietHoursAreRecheckedAfterBlockedResourceAuthority() throws Exception {
        queueRetry();
        LocalTime time = LocalTime.ofInstant(clock.instant(), ZoneOffset.UTC);
        jdbc.update("UPDATE notification_preferences SET quiet_hours_enabled=true,quiet_hours_start=?,quiet_hours_end=?,time_zone='UTC' WHERE farm_membership_id=?",
                time.plusMinutes(1), time.plusMinutes(30), member);
        assertThat(dispatchAfterAuthorityWait(Duration.ofMinutes(2))).isZero();
        assertThat(sender.messages).hasSize(1); // Only the initial failed send, never a quiet-hours handoff.
    }

    @Test void expiryIsRecheckedAfterBlockedResourceAuthority() throws Exception {
        queueRetry();
        assertThat(dispatchAfterAuthorityWait(Duration.ofHours(25))).isZero();
        assertThat(sender.messages).hasSize(1); assertThat(attemptState()).isEqualTo("EXPIRED");
    }

    @Test void receiptWindowCannotBeExtendedByDelayedProviderReplyOrFinalization() {
        sender.beforeSend = () -> clock.advance(Duration.ofSeconds(5));
        assertThat(delivery.dispatchBatch()).isEqualTo(1);
        clock.advance(Duration.ofHours(24).minusSeconds(1));
        assertThat(delivery.pollReceipts()).isZero(); assertThat(sender.receiptCalls).isZero();
        assertThat(attemptState()).isEqualTo("RECEIPT_UNKNOWN");
    }

    private void queueRetry() {
        sender.sendOutcome = Outcome.RETRY; sender.sendFailure = Failure.TEMPORARY;
        assertThat(delivery.dispatchBatch()).isEqualTo(1);
        sender.sendOutcome = Outcome.ACCEPTED; sender.sendFailure = Failure.NONE; clock.advance(Duration.ofMinutes(1));
    }

    private int dispatchAfterAuthorityWait(Duration advance) throws Exception {
        AtomicReference<Future<Integer>> pending = new AtomicReference<>();
        try (var executor = Executors.newSingleThreadExecutor()) {
            new TransactionTemplate(transactions).executeWithoutResult(tx -> {
                // Only this class's isolated schema: force the final producer-authority SELECT to wait.
                jdbc.execute("LOCK TABLE work_tasks IN ACCESS EXCLUSIVE MODE");
                int blocker = jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
                pending.set(executor.submit(delivery::dispatchBatch));
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10); boolean blocked = false;
                while (System.nanoTime() < deadline && !pending.get().isDone()) {
                    blocked = Boolean.TRUE.equals(FreshPgActivity.queryForObject(jdbc, "SELECT EXISTS(SELECT 1 FROM pg_stat_activity WHERE ?=ANY(pg_blocking_pids(pid)))", Boolean.class, blocker));
                    if (blocked) break;
                    try { Thread.sleep(20); } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); throw new IllegalStateException(interrupted); }
                }
                assertThat(blocked).as("dispatch must reach the real blocked resource-authority query").isTrue();
                clock.advance(advance);
            });
            return pending.get().get(15, TimeUnit.SECONDS);
        }
    }

    private String attemptState() {
        return jdbc.queryForObject("SELECT p.state FROM notification_push_deliveries p JOIN notification_deliveries d ON d.id=p.delivery_id WHERE d.farm_id=?", String.class, farm);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Provider {
        @Bean @Primary FakePush pushSender() { return new FakePush(); }
        @Bean("notificationDeliveryClock") TestClock clock() { return new TestClock(); }
    }
    static class TestClock extends Clock {
        volatile Instant instant = Instant.now();
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return instant; }
        void advance(Duration duration) { instant = instant.plus(duration); }
    }
    static class FakePush implements PushSender {
        final List<Message> messages = new CopyOnWriteArrayList<>();
        volatile int receiptCalls;
        volatile Outcome receiptOutcome = Outcome.ACCEPTED;
        volatile Failure receiptFailure = Failure.NONE;
        volatile Runnable beforeReceipt = () -> { };
        volatile Outcome sendOutcome = Outcome.ACCEPTED;
        volatile Failure sendFailure = Failure.NONE;
        volatile Runnable beforeSend = () -> { };
        volatile boolean missingReceipts;
        @Override public List<Ticket> send(List<Message> batch) {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            messages.addAll(batch); Outcome outcome = sendOutcome; Failure failure = sendFailure; beforeSend.run();
            return batch.stream().map(m -> new Ticket(m.id(), outcome, outcome == Outcome.ACCEPTED ? UUID.randomUUID().toString() : null, failure)).toList();
        }
        @Override public Map<String, Receipt> receipts(Set<String> ids) {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            receiptCalls++; Outcome outcome = receiptOutcome; Failure failure = receiptFailure; boolean missing = missingReceipts; beforeReceipt.run();
            return missing ? Map.of() : ids.stream().collect(Collectors.toMap(id -> id, id -> new Receipt(id, outcome, failure)));
        }
        @Override public void close() { }
    }
}
