package com.smartcattle.core_service.integration.subscription;

import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.Capability;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.EntitlementPolicy;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicyLimits;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicySnapshot;
import com.smartcattle.core_service.domain.subscription.entitlement.OwnerPlanTermRepository;
import com.smartcattle.core_service.domain.subscription.entitlement.OwnerPlanTermRepository.OwnerTerm;
import com.smartcattle.core_service.domain.subscription.entitlement.OwnerPlanTermRepository.Phase;
import com.smartcattle.core_service.domain.subscription.service.SubscriptionExpiryReminderService;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.farm.MultiFarmTestFixture;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.EnumSet;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * P4 integration tests for T13 (monthly reminds ONLY 7 & 1, never 30 even on 28-day Feb; yearly 30/7/1; dedupe)
 * and T14 (exact half-open boundaries: end-1s active, end grace, end+7d-1s grace, end+7d returned free without OVER_LIMIT).
 */
@SpringBootTest(properties = {
        "app.activity.enabled=false",
        "app.email.outbox.delivery-enabled=false",
        "app.subscription.email-reminders.scan-delay=P365D",
        "app.subscription.fixed-free-cutover.enabled=true"
})
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class FixedPeriodExpiryReminderIntegrationTest extends MultiFarmTestFixture {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();

    @Autowired OwnerPlanTermRepository terms;
    @Autowired SubscriptionExpiryReminderService reminders;

    @DynamicPropertySource
    static void schema(DynamicPropertyRegistry registry) {
        SCHEMA.bind(registry);
    }

    @AfterAll
    static void cleanup(@Autowired JdbcTemplate jdbc) {
        SCHEMA.drop(jdbc);
    }

    @Test
    void t13AndT14_monthly28DayTermRemindsOnlyAt7And1DaysAndRespectsExactGraceBoundaries() {
        Actor owner = actor("FARM_OWNER");
        additional(owner, "ACTIVE", "ACTIVE"); // 2 farms — must NOT trigger legacy Free OVER_LIMIT on v4!
        UUID stdPlan = insertFixedPlan("P4_M_" + UUID.randomUUID().toString().substring(0, 6));
        var policy = new EntitlementPolicy(4,
                EnumSet.of(Capability.AI_AGENT, Capability.AI_VISION, Capability.FCR_REPORT, Capability.LOT_PROFIT),
                PolicyLimits.windowLimits(50L, 200L, 5));

        // 28-day February monthly term: 2025-01-31T10:00Z -> 2025-02-28T10:00Z
        Instant start = Instant.parse("2025-01-31T10:00:00Z");
        Instant end = Instant.parse("2025-02-28T10:00:00Z");
        terms.insert(new OwnerTerm(UUID.randomUUID(), owner.user(), stdPlan, null, new BigDecimal("199000"),
                start, end, new PolicySnapshot(stdPlan, 1, policy), 1, 199_000L));

        // 1 day after purchase (27 days left, < 30 days) -> monthly MUST NOT send a 30-day reminder!
        reminders.scanAt(start.plus(1, ChronoUnit.DAYS));
        reminders.scanAt(end.minus(8, ChronoUnit.DAYS));
        assertThat(reminderDays(owner.user())).isEmpty();

        // 7-day milestone (idempotent across repeated scans)
        reminders.scanAt(end.minus(7, ChronoUnit.DAYS));
        reminders.scanAt(end.minus(7, ChronoUnit.DAYS));
        assertThat(reminderDays(owner.user())).containsExactly(7);

        // 1-day milestone (idempotent across repeated scans)
        reminders.scanAt(end.minus(1, ChronoUnit.DAYS));
        reminders.scanAt(end.minus(1, ChronoUnit.DAYS));
        assertThat(reminderDays(owner.user())).containsExactly(1, 7);

        // No legacy "cows" parameter on fixed reminders
        var cowsParam = jdbc.queryForList("""
                SELECT event_params->>'cows' FROM notifications
                WHERE recipient_user_id = ? AND event_code = 'SUBSCRIPTION_EXPIRY_REMINDER'
                """, String.class, owner.user());
        assertThat(cowsParam).allSatisfy(v -> assertThat(v).isNull());

        // T14 exact boundaries:
        // end - 1s -> CURRENT
        assertThat(terms.accessAt(owner.user(), end.minusSeconds(1)).orElseThrow().phase()).isEqualTo(Phase.CURRENT);
        // exact end -> GRACE
        assertThat(terms.accessAt(owner.user(), end).orElseThrow().phase()).isEqualTo(Phase.GRACE);
        reminders.scanAt(end);
        reminders.scanAt(end.plus(2, ChronoUnit.DAYS));
        assertThat(countNotices(owner.user(), "SUBSCRIPTION_GRACE_STARTED")).isEqualTo(1);
        // end + 7d - 1s -> still GRACE
        assertThat(terms.accessAt(owner.user(), end.plus(7, ChronoUnit.DAYS).minusSeconds(1)).orElseThrow().phase())
                .isEqualTo(Phase.GRACE);
        // exact end + 7d -> RETURNED_FREE (v4 Free, NO SUBSCRIPTION_OVER_LIMIT!)
        var returned = terms.accessAt(owner.user(), end.plus(7, ChronoUnit.DAYS)).orElseThrow();
        assertThat(returned.phase()).isEqualTo(Phase.RETURNED_FREE);
        assertThat(returned.term().snapshot().policy().schemaVersion()).isEqualTo(4);
        reminders.scanAt(end.plus(7, ChronoUnit.DAYS));
        reminders.scanAt(end.plus(7, ChronoUnit.DAYS));
        assertThat(countNotices(owner.user(), "SUBSCRIPTION_RETURNED_TO_FREE")).isEqualTo(1);
        assertThat(countNotices(owner.user(), "SUBSCRIPTION_OVER_LIMIT")).isZero();
    }

    @Test
    void t13_yearlyFixedTermRemindsAt30_7_1AndSkipsWhenRenewed() {
        Actor unrenewed = actor("FARM_OWNER");
        Actor renewed = actor("FARM_OWNER");
        UUID stdPlan = insertFixedPlan("P4_Y_" + UUID.randomUUID().toString().substring(0, 6));
        var policy = new EntitlementPolicy(4,
                EnumSet.of(Capability.AI_AGENT, Capability.AI_VISION, Capability.FCR_REPORT, Capability.LOT_PROFIT),
                PolicyLimits.windowLimits(50L, 200L, 5));

        Instant start = Instant.parse("2025-03-01T00:00:00Z");
        Instant end = Instant.parse("2026-03-01T00:00:00Z");
        terms.insert(new OwnerTerm(UUID.randomUUID(), unrenewed.user(), stdPlan, null, new BigDecimal("1990000"),
                start, end, new PolicySnapshot(stdPlan, 1, policy), 12, 1_990_000L));

        terms.insert(new OwnerTerm(UUID.randomUUID(), renewed.user(), stdPlan, null, new BigDecimal("1990000"),
                start, end, new PolicySnapshot(stdPlan, 1, policy), 12, 1_990_000L));
        terms.insert(new OwnerTerm(UUID.randomUUID(), renewed.user(), stdPlan, null, new BigDecimal("1990000"),
                end, Instant.parse("2027-03-01T00:00:00Z"), new PolicySnapshot(stdPlan, 1, policy), 12, 1_990_000L));

        reminders.scanAt(end.minus(30, ChronoUnit.DAYS));
        reminders.scanAt(end.minus(7, ChronoUnit.DAYS));
        reminders.scanAt(end.minus(1, ChronoUnit.DAYS));

        assertThat(reminderDays(unrenewed.user())).containsExactly(1, 7, 30);
        assertThat(reminderDays(renewed.user())).isEmpty();
    }

    private java.util.List<Integer> reminderDays(UUID userId) {
        return jdbc.queryForList("""
                SELECT (event_params->>'days')::int FROM notifications
                WHERE recipient_user_id = ? AND event_code = 'SUBSCRIPTION_EXPIRY_REMINDER'
                ORDER BY 1
                """, Integer.class, userId);
    }

    private int countNotices(UUID userId, String code) {
        return jdbc.queryForObject("""
                SELECT count(*) FROM notifications WHERE recipient_user_id = ? AND event_code = ?
                """, Integer.class, userId, code);
    }

    private UUID insertFixedPlan(String code) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO service_plans(id, code, name, price, currency, billing_period_months, status, pricing_model)
                VALUES (?, ?, 'Tiêu chuẩn', 199000, 'VND', 1, 'ACTIVE', 'FIXED_PERIOD')
                """, id, code);
        return id;
    }
}
