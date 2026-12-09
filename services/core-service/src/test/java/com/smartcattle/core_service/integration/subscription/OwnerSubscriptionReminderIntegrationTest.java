package com.smartcattle.core_service.integration.subscription;

import com.smartcattle.core_service.domain.subscription.service.SubscriptionExpiryReminderService;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.farm.MultiFarmTestFixture;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"app.activity.enabled=false", "app.email.outbox.delivery-enabled=false",
        "app.subscription.email-reminders.scan-delay=P365D"})
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class OwnerSubscriptionReminderIntegrationTest extends MultiFarmTestFixture {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    private static final String BASIC = """
            {"baseFeeVnd":0,"perCowVnd":10000,"freeCows":50,"staffBase":2,"staffPerStep":1,"farms":1,
             "scanOn":true,"scanBase":0,"scanPerCow":1,"botOn":true,"botBase":0,"botPerCow":0.4,
             "fcrReport":false,"lotProfit":false,"stepCows":50}
            """;

    @Autowired SubscriptionExpiryReminderService reminders;
    private Actor owner;
    private UUID standard;
    private UUID basic;
    private Instant end;

    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    @BeforeEach void fixture() {
        owner = actor("FARM_OWNER");
        standard = plan("Tiêu chuẩn", 490000, BASIC);
        basic = plan("Cơ bản", 0, BASIC);
        end = Instant.now().plus(31, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS);
    }

    @Test void eachMilestoneFiresOnce() {
        paidTerm(end.minus(365, ChronoUnit.DAYS), end);
        for (int days : List.of(30, 7, 1)) {
            scanBefore(days);
            scanBefore(days);
        }
        assertThat(jdbc.queryForList("""
                SELECT (event_params->>'days')::int FROM notifications
                WHERE recipient_user_id=? AND event_code='SUBSCRIPTION_EXPIRY_REMINDER' ORDER BY 1
                """, Integer.class, owner.user())).containsExactly(1, 7, 30);
    }

    @Test void paidOwnerGetsNoReminder() {
        paidTerm(end.minus(365, ChronoUnit.DAYS), end);
        paidTerm(end, end.plus(365, ChronoUnit.DAYS));
        scanBefore(30);
        scanBefore(7);
        scanBefore(1);
        assertThat(notices("SUBSCRIPTION_EXPIRY_REMINDER")).isZero();
    }

    @Test void freeOwnerGetsNone() {
        jdbc.update("""
                INSERT INTO owner_plan_terms(id,owner_user_id,service_plan_id,herd_size,price_vnd,effective_at,policy_snapshot,policy_revision)
                SELECT ?,?,plan_id,cows,0,now(),policy,revision FROM owner_free_offer
                """, UUID.randomUUID(), owner.user());
        scanBefore(7);
        assertThat(notices("SUBSCRIPTION_EXPIRY_REMINDER")).isZero();
    }

    @Test void ownerWithManyFarmsGetsOneReminder() {
        paidTerm(end.minus(365, ChronoUnit.DAYS), end);
        additional(owner, "ACTIVE", "ACTIVE");
        scanBefore(7);
        scanBefore(7);
        assertThat(notices("SUBSCRIPTION_EXPIRY_REMINDER")).isEqualTo(1);
    }

    @Test void reminderNamesScheduledDowngrade() throws Exception {
        paidTerm(end.minus(365, ChronoUnit.DAYS), end);
        schedule();
        scanBefore(7);
        assertThat(jdbc.queryForObject("""
                SELECT event_params->>'nextPlanName' FROM notifications
                WHERE recipient_user_id=? AND event_code='SUBSCRIPTION_EXPIRY_REMINDER'
                """, String.class, owner.user())).isEqualTo("Cơ bản");
        assertThat(jdbc.queryForObject("""
                SELECT (event_params->>'nextPriceVnd')::bigint FROM notifications
                WHERE recipient_user_id=? AND event_code='SUBSCRIPTION_EXPIRY_REMINDER'
                """, Long.class, owner.user())).isEqualTo(1_500_000);
    }

    @Test void planEventsReachTheBell() throws Exception {
        paidTerm(end.minus(365, ChronoUnit.DAYS), end);
        schedule();
        schedule();
        mvc.perform(delete("/account/scheduled-change").header("Authorization", owner.bearer())
                .header("X-Farm-Id", owner.farm())).andExpect(status().isOk());
        assertThat(notices("SUBSCRIPTION_DOWNGRADE_SCHEDULED")).isEqualTo(1);
        assertThat(notices("SUBSCRIPTION_DOWNGRADE_CANCELLED")).isEqualTo(1);
        additional(owner, "ACTIVE", "ACTIVE");
        reminders.scanAt(end);
        reminders.scanAt(end.plus(7, ChronoUnit.DAYS));
        reminders.scanAt(end.plus(7, ChronoUnit.DAYS));
        assertThat(notices("SUBSCRIPTION_GRACE_STARTED")).isEqualTo(1);
        assertThat(notices("SUBSCRIPTION_RETURNED_TO_FREE")).isEqualTo(1);
        assertThat(notices("SUBSCRIPTION_OVER_LIMIT")).isEqualTo(1);
    }

    @Test void emailUsesOptInAndIsLimitedToReminder() {
        paidTerm(end.minus(365, ChronoUnit.DAYS), end);
        scanBefore(30);
        assertThat(emailEvents()).isEmpty();

        jdbc.update("""
                INSERT INTO account_mailbox_proofs(user_id,normalized_email,provenance)
                SELECT id,lower(email),'REGISTRATION' FROM users WHERE id=?
                """, owner.user());
        jdbc.update("""
                INSERT INTO notification_preferences(id,farm_membership_id,enabled_types,channels,quiet_hours_enabled,time_zone)
                SELECT ?,id,'{SYSTEM}','{IN_APP,EMAIL,PUSH}',false,'Asia/Ho_Chi_Minh'
                FROM farm_memberships WHERE farm_id=? AND user_id=?
                """, UUID.randomUUID(), owner.farm(), owner.user());
        scanBefore(7);
        reminders.scanAt(end);
        assertThat(emailEvents()).containsExactly("SUBSCRIPTION_EXPIRY_REMINDER");
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM notification_deliveries d JOIN notification_events e ON e.id=d.event_id
                WHERE e.recipient_user_id=? AND d.channel='PUSH'
                """, Long.class, owner.user())).isZero();
    }

    private List<String> emailEvents() {
        return jdbc.queryForList("""
                SELECT e.event_code FROM notification_deliveries d JOIN notification_events e ON e.id=d.event_id
                WHERE e.recipient_user_id=? AND d.channel='EMAIL' AND d.state='PENDING'
                """, String.class, owner.user());
    }

    private void scanBefore(int days) {
        reminders.scanAt(end.minus(days, ChronoUnit.DAYS));
    }

    private long notices(String code) {
        return jdbc.queryForObject("SELECT count(*) FROM notifications WHERE recipient_user_id=? AND event_code=?",
                Long.class, owner.user(), code);
    }

    private void schedule() throws Exception {
        mvc.perform(put("/account/scheduled-change").header("Authorization", owner.bearer())
                .header("X-Farm-Id", owner.farm()).contentType("application/json")
                .content("{\"planId\":\"%s\",\"cows\":200}".formatted(basic))).andExpect(status().isOk());
    }

    private UUID plan(String name, long price, String formula) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO service_plans(id,code,name,price,currency,billing_period_months,status,formula,formula_revision)
                VALUES (?,?,?,?,'VND',12,'ACTIVE',?::jsonb,1)
                """, id, "NOTICE_" + id, name, price, formula);
        return id;
    }

    private void paidTerm(Instant starts, Instant expires) {
        jdbc.update("""
                INSERT INTO owner_plan_terms(id,owner_user_id,service_plan_id,herd_size,price_vnd,
                  effective_at,expires_at,policy_snapshot,policy_revision)
                SELECT ?,?,?,200,3490000,?,?,policy,revision FROM owner_free_offer
                """, UUID.randomUUID(), owner.user(), standard, Timestamp.from(starts), Timestamp.from(expires));
    }
}
