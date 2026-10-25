package com.smartcattle.core_service.integration.subscription;

import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionChangeActivationRepository;
import com.smartcattle.core_service.domain.subscription.service.SubscriptionChangeActivationService;
import com.smartcattle.core_service.domain.subscription.service.SubscriptionLifecycleEmailPublisher;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

@SpringBootTest
@Transactional
class SubscriptionChangeActivationRaceIntegrationTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired PlatformTransactionManager transactions;

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void renewalMovingSelectedChangeIntoFutureMustNotActivateIt(boolean samePlan) {
        Instant now = jdbc.queryForObject("SELECT CURRENT_TIMESTAMP", Timestamp.class).toInstant();
        Instant due = now.minus(1, ChronoUnit.DAYS);
        Instant renewed = now.plus(28, ChronoUnit.DAYS);
        UUID farm = UUID.randomUUID(), activePlan = plan(), targetPlan = samePlan ? activePlan : plan();
        UUID subscription = UUID.randomUUID(), order = UUID.randomUUID(), change = UUID.randomUUID();
        User owner = users.saveAndFlush(User.builder().username("activation_" + farm)
                .email("activation_" + farm + "@example.test").password("unused-test-hash").build());
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Activation race fixture')", farm);
        jdbc.update("""
                INSERT INTO farm_subscriptions(id,farm_id,service_plan_id,status,started_at,expires_at)
                VALUES (?,?,?,'ACTIVE',?,?)
                """, subscription, farm, activePlan, Timestamp.from(due.minus(30, ChronoUnit.DAYS)), Timestamp.from(due));
        jdbc.update("""
                INSERT INTO subscription_orders(id,farm_id,actor_id,idempotency_key,plan_id,plan_version,
                    operation,offer,basis_subscription_id,basis_expires_at,status,created_at,expires_at)
                VALUES (?,?,?,?,?,0,'CHANGE','{}'::jsonb,?,?,'EXPIRED',?,?)
                """, order, farm, owner.getId(), "activation-" + order, targetPlan, subscription, Timestamp.from(due),
                Timestamp.from(due.minusSeconds(600)), Timestamp.from(due.minusSeconds(300)));
        jdbc.update("""
                INSERT INTO farm_subscription_changes(id,farm_id,source_order_id,service_plan_id,effective_at,expires_at,status,created_at)
                VALUES (?,?,?,?,?,?,'SCHEDULED',?)
                """, change, farm, order, targetPlan, Timestamp.from(due), Timestamp.from(due.plus(30, ChronoUnit.DAYS)), Timestamp.from(due.minusSeconds(600)));

        // Deterministic interleaving: selection/findChange see the old due row, but after the farm
        // lock the real SQL observes the expiry and change shifted by a serialized renewal.
        var repository = new SubscriptionChangeActivationRepository(jdbc) {
            private boolean shiftOnLock = true;

            @Override public List<DueChange> firstDue(int limit) {
                return super.firstDue(limit).stream().filter(candidate -> candidate.id().equals(change)).toList();
            }

            @Override public void lockFarm(UUID farmId) {
                super.lockFarm(farmId);
                if (shiftOnLock) {
                    jdbc.update("UPDATE farm_subscriptions SET expires_at=? WHERE farm_id=? AND id=?",
                            Timestamp.from(renewed), farm, subscription);
                    jdbc.update("UPDATE farm_subscription_changes SET effective_at=?,expires_at=? WHERE farm_id=? AND id=?",
                            Timestamp.from(renewed), Timestamp.from(renewed.plus(30, ChronoUnit.DAYS)), farm, change);
                    shiftOnLock = false;
                }
            }
        };
        var emails = mock(SubscriptionLifecycleEmailPublisher.class);
        var activation = new SubscriptionChangeActivationService(repository, transactions, emails);
        activation.activateDue();

        assertThat(jdbc.queryForObject("SELECT status FROM farm_subscription_changes WHERE farm_id=? AND id=?",
                String.class, farm, change)).isEqualTo("SCHEDULED");
        assertThat(jdbc.queryForObject("SELECT applied_at FROM farm_subscription_changes WHERE farm_id=? AND id=?",
                Timestamp.class, farm, change)).isNull();
        assertThat(jdbc.queryForObject("SELECT status FROM farm_subscriptions WHERE farm_id=? AND id=?",
                String.class, farm, subscription)).isEqualTo("ACTIVE");
        assertThat(jdbc.queryForObject("SELECT expires_at FROM farm_subscriptions WHERE farm_id=? AND id=?",
                Timestamp.class, farm, subscription).toInstant()).isEqualTo(renewed);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_subscriptions WHERE farm_id=?", Integer.class, farm)).isEqualTo(1);
        verifyNoInteractions(emails);

        // A skipped future candidate must still be eligible on a later due scan, including same-plan extension.
        jdbc.update("UPDATE farm_subscriptions SET expires_at=? WHERE farm_id=? AND id=?", Timestamp.from(due), farm, subscription);
        jdbc.update("UPDATE farm_subscription_changes SET effective_at=?,expires_at=? WHERE farm_id=? AND id=?",
                Timestamp.from(due), Timestamp.from(due.plus(30, ChronoUnit.DAYS)), farm, change);
        activation.activateDue();
        assertThat(jdbc.queryForObject("SELECT status FROM farm_subscription_changes WHERE farm_id=? AND id=?",
                String.class, farm, change)).isEqualTo("APPLIED");
        assertThat(jdbc.queryForObject("SELECT service_plan_id FROM farm_subscriptions WHERE farm_id=? AND status='ACTIVE'",
                UUID.class, farm)).isEqualTo(targetPlan);
        assertThat(jdbc.queryForObject("SELECT expires_at FROM farm_subscriptions WHERE farm_id=? AND status='ACTIVE'",
                Timestamp.class, farm).toInstant()).isEqualTo(due.plus(30, ChronoUnit.DAYS));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_subscriptions WHERE farm_id=?", Integer.class, farm))
                .isEqualTo(samePlan ? 1 : 2);
        activation.activateDue();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_subscriptions WHERE farm_id=?", Integer.class, farm))
                .isEqualTo(samePlan ? 1 : 2);
    }

    private UUID plan() {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO service_plans(id,code,name,price,currency,billing_period_months,status)
                VALUES (?,?,'Activation paid plan',10000,'VND',1,'ACTIVE')
                """, id, "ACTIVATION_" + id);
        return id;
    }
}
