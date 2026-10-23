package com.smartcattle.core_service.integration.subscription;

import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.subscription.service.SubscriptionExpiryReminderService;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = "app.subscription.email-reminders.scan-delay=PT24H")
class SubscriptionEmailLifecycleIntegrationTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired SubscriptionExpiryReminderService reminders;
    private UUID farm;
    private UUID plan;
    private UUID subscription;
    private UUID order;
    private UUID owner;

    @AfterEach void cleanup() {
        if (subscription != null) {
            jdbc.update("DELETE FROM email_outbox WHERE idempotency_key LIKE ?", "subscription-expiry:" + subscription + ":%");
        }
        if (farm != null) {
            jdbc.update("DELETE FROM farm_subscription_cancellations WHERE farm_id=?", farm);
            jdbc.update("DELETE FROM farm_subscription_changes WHERE farm_id=?", farm);
            jdbc.update("DELETE FROM subscription_orders WHERE farm_id=?", farm);
            jdbc.update("DELETE FROM farm_subscriptions WHERE farm_id=?", farm);
            jdbc.update("DELETE FROM farm_memberships WHERE farm_id=?", farm);
            jdbc.update("DELETE FROM farms WHERE id=?", farm);
        }
        if (plan != null) jdbc.update("DELETE FROM service_plans WHERE id=?", plan);
        if (owner != null) users.deleteById(owner);
    }

    @Test void remindersAreOncePerWindowAndExpireWithPaidTerm() {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        Instant expiry = now.plus(7, ChronoUnit.DAYS);
        fixture(expiry);

        reminders.scanAt(now.minus(1, ChronoUnit.MINUTES));
        assertThat(count()).isZero();
        reminders.scanAt(now);
        reminders.scanAt(now);
        assertThat(count()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT expires_at FROM email_outbox WHERE idempotency_key=?",
                Timestamp.class, "subscription-expiry:" + subscription + ":P7D").toInstant()).isEqualTo(expiry);
        reminders.scanAt(expiry.minus(1, ChronoUnit.DAYS));
        reminders.scanAt(expiry.minus(1, ChronoUnit.DAYS));
        assertThat(count()).isEqualTo(2);
        reminders.scanAt(expiry);
        assertThat(count()).isEqualTo(2);
    }

    @Test void committedFuturePaidChangeSuppressesCurrentTermReminder() {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        Instant expiry = now.plus(7, ChronoUnit.DAYS);
        fixture(expiry);
        // A paid future entitlement, rather than a pending checkout, suppresses the obsolete reminder.
        order = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO subscription_orders(id,farm_id,actor_id,idempotency_key,plan_id,plan_version,
                  operation,offer,basis_subscription_id,basis_expires_at,status,created_at,expires_at)
                VALUES (?,?,?,?,?,0,'CHANGE','{}'::jsonb,?,?,'EXPIRED',?,?)
                """, order, farm, owner, "reminder-" + order, plan, subscription, Timestamp.from(expiry),
                Timestamp.from(now), Timestamp.from(now.plus(10, ChronoUnit.MINUTES)));
        jdbc.update("""
                INSERT INTO farm_subscription_changes(id,farm_id,source_order_id,service_plan_id,
                  effective_at,expires_at,status,created_at)
                VALUES (?,?,?,?,?,?,'SCHEDULED',?)
                """, UUID.randomUUID(), farm, order, plan, Timestamp.from(expiry),
                Timestamp.from(expiry.plus(30, ChronoUnit.DAYS)), Timestamp.from(now));
        reminders.scanAt(now);
        assertThat(count()).isZero();
    }

    @Test void scheduledCancellationStillGetsReminderWithDowngradeDate() {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        Instant expiry = now.plus(7, ChronoUnit.DAYS);
        fixture(expiry);
        jdbc.update("""
                INSERT INTO farm_subscription_cancellations
                  (id,farm_id,subscription_id,requested_by,effective_at,requested_at,status)
                VALUES (?,?,?,?,?,?,'SCHEDULED')
                """, UUID.randomUUID(), farm, subscription, owner, Timestamp.from(expiry), Timestamp.from(now));
        reminders.scanAt(now);
        assertThat(count()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT plain_variables::text FROM email_outbox WHERE idempotency_key=?",
                String.class, "subscription-expiry:" + subscription + ":P7D")).contains("downgradeAt");
    }

    private void fixture(Instant expiry) {
        User user = users.saveAndFlush(User.builder().username("email_reminder_" + UUID.randomUUID())
                .email("reminder_" + UUID.randomUUID() + "@example.test").password("unused-hash").build());
        owner = user.getId();
        farm = UUID.randomUUID();
        plan = UUID.randomUUID();
        subscription = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Reminder fixture')", farm);
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FARM_OWNER')",
                UUID.randomUUID(), farm, owner);
        jdbc.update("INSERT INTO service_plans(id,code,name,price,currency,billing_period_months,status) "
                + "VALUES (?,?,'Reminder paid plan',10000,'VND',1,'ACTIVE')", plan, "REM_" + plan);
        jdbc.update("INSERT INTO farm_subscriptions(id,farm_id,service_plan_id,status,started_at,expires_at) "
                + "VALUES (?,?,?,'ACTIVE',?,?)", subscription, farm, plan,
                Timestamp.from(expiry.minus(30, ChronoUnit.DAYS)), Timestamp.from(expiry));
    }

    private long count() {
        return jdbc.queryForObject("SELECT count(*) FROM email_outbox WHERE idempotency_key LIKE ?",
                Long.class, "subscription-expiry:" + subscription + ":%");
    }
}
