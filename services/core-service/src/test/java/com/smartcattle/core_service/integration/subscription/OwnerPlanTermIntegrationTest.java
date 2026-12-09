package com.smartcattle.core_service.integration.subscription;

import com.smartcattle.core_service.domain.subscription.dto.PrepareSubscriptionOrderRequest.Operation;
import com.smartcattle.core_service.domain.subscription.dto.ServicePlanDto;
import com.smartcattle.core_service.domain.subscription.dto.SubscriptionOrderDto;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.Capability;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.EntitlementPolicy;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicyLimits;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicySnapshot;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicyState;
import com.smartcattle.core_service.domain.subscription.entitlement.OwnerPlanTermRepository;
import com.smartcattle.core_service.domain.subscription.entitlement.OwnerPlanTermRepository.OwnerTerm;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionOrderRepository;
import com.smartcattle.core_service.testsupport.database.DedicatedTestDatabase;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(properties = {
        "spring.flyway.default-schema=owner_term_verify",
        "spring.jpa.properties.hibernate.default_schema=owner_term_verify",
        "spring.datasource.hikari.schema=owner_term_verify"
})
@Transactional
class OwnerPlanTermIntegrationTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired OwnerPlanTermRepository terms;
    @Autowired SubscriptionOrderRepository orders;

    private UUID owner;
    private UUID plan;
    private Instant start;

    @DynamicPropertySource
    static void testDatabase(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", DedicatedTestDatabase::requireConfiguredTarget);
    }

    @BeforeEach
    void prepareOwnerAndOffer() {
        owner = UUID.randomUUID();
        plan = UUID.randomUUID();
        start = Instant.now().truncatedTo(ChronoUnit.MICROS);
        jdbc.update("INSERT INTO users(id,username,email,password) VALUES (?,?,?,?)",
                owner, "owner_" + owner, owner + "@example.test", UUID.randomUUID().toString());
        jdbc.update("""
                INSERT INTO service_plans(id,code,name,price,currency,billing_period_months)
                VALUES (?,?,'Tiêu chuẩn',490000,'VND',12)
                """, plan, "TERM_" + plan);
    }

    @Test
    void onlyOneTermIsEffectiveAtATime() {
        Instant renewal = start.plus(365, ChronoUnit.DAYS);
        var original = term(start, renewal);
        var next = term(renewal, renewal.plus(365, ChronoUnit.DAYS));
        terms.insert(original);
        terms.insert(next);

        assertThat(terms.effectiveAt(owner, start.minus(1, ChronoUnit.MICROS))).isEmpty();
        assertThat(terms.effectiveAt(owner, renewal.minus(1, ChronoUnit.MICROS))).contains(original);
        assertThat(terms.effectiveAt(owner, renewal)).contains(next);
        assertThat(terms.effectiveAt(UUID.randomUUID(), renewal)).isEmpty();
        assertThatThrownBy(() -> terms.insert(term(renewal.minus(1, ChronoUnit.DAYS), renewal)))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void aTermStoresTheSnapshotNotTheFormula() {
        var purchased = term(start, null);
        terms.insert(purchased);
        jdbc.update("""
                UPDATE service_plans SET formula='{"baseFeeVnd":490000,"perCowVnd":25000}'::jsonb,
                    formula_revision=formula_revision+1 WHERE id=?
                """, plan);
        assertThat(terms.effectiveAt(owner, start.plus(365, ChronoUnit.DAYS))).contains(purchased);
    }

    @Test
    void oldOrdersKeepNullOwner() {
        UUID farm = UUID.randomUUID();
        UUID order = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Subscription order fixture')", farm);
        jdbc.update("""
                INSERT INTO subscription_orders(id,farm_id,actor_id,idempotency_key,plan_id,plan_version,
                    operation,offer,status,created_at,expires_at)
                VALUES (?,?,?,?,?,0,'PURCHASE','{}'::jsonb,'PREPARED',?,?)
                """, order, farm, owner, order.toString(), plan, Timestamp.from(start),
                Timestamp.from(start.plus(15, ChronoUnit.MINUTES)));
        assertThat(jdbc.queryForMap("SELECT owner_user_id,herd_size FROM subscription_orders WHERE id=?", order))
                .containsEntry("owner_user_id", null).containsEntry("herd_size", null);
    }

    @Test
    void newOrderPreservesTheAuthorizedOwnerAndHerdSize() {
        UUID farm = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Owner order fixture')", farm);
        var offer = new ServicePlanDto(plan, "TERM_" + plan, "Tiêu chuẩn", new BigDecimal("490000"),
                "VND", 12, false, List.of(), Map.of(), 0);
        var policy = new EntitlementPolicy(3, EnumSet.of(Capability.AI_AGENT, Capability.AI_VISION),
                new PolicyLimits(200L, 7L, 200L, 300L, 3L));
        var snapshot = new PolicySnapshot(plan, 1, policy);
        var order = new SubscriptionOrderDto(UUID.randomUUID(), farm, 0, Operation.PURCHASE, offer, null,
                "PREPARED", start, start.plus(15, ChronoUnit.MINUTES), PolicyState.EXPLICIT, snapshot,
                null, null, null, owner, 200);
        orders.insert(order, owner, "account-purchase", snapshot);

        var stored = orders.findByKey(farm, owner, "account-purchase", start).orElseThrow();
        assertThat(stored.ownerUserId()).isEqualTo(owner);
        assertThat(stored.herdSize()).isEqualTo(200);
        assertThat(stored.policySnapshot()).isEqualTo(snapshot);
        assertThat(orders.find(UUID.randomUUID(), order.id(), start)).isEmpty();
    }

    @Test
    void plansSeedIsIdempotent() throws Exception {
        jdbc.update("""
                INSERT INTO users(id,username,email,password)
                VALUES ('10000000-0000-0000-0000-000000000002','demo.owner','owner@example.test',?),
                       ('10000000-0000-0000-0000-000000000003','demo.worker1','worker1@example.test',?)
                """, UUID.randomUUID().toString(), UUID.randomUUID().toString());
        jdbc.update("""
                INSERT INTO farms(id,name)
                VALUES ('20000000-0000-0000-0000-000000000001','Trang trại Đồng Xanh')
                """);
        jdbc.update("""
                INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status)
                VALUES ('21000000-0000-0000-0000-000000000001','20000000-0000-0000-0000-000000000001',
                        '10000000-0000-0000-0000-000000000002','FARM_OWNER','ACTIVE')
                """);
        jdbc.update("""
                INSERT INTO service_plans(id,code,name,price,currency,billing_period_months,status)
                VALUES (?,'ADMIN_DRAFT_FIXTURE','Gói nháp',0,'VND',12,'DISABLED')
                """, UUID.randomUUID());
        String seed = Files.readString(Path.of("../../infrastructure/postgres/seed-dev-account.sql"))
                .replaceFirst("(?m)^BEGIN;\\R", "").replaceFirst("(?m)^COMMIT;\\s*$", "");
        jdbc.execute(seed);
        var first = jdbc.queryForList("SELECT * FROM owner_plan_terms ORDER BY owner_user_id");

        jdbc.execute(seed);
        assertThat(jdbc.queryForList("SELECT * FROM owner_plan_terms ORDER BY owner_user_id")).isEqualTo(first);
        assertThat(first).hasSize(4);
        assertThat(jdbc.queryForList("SELECT code FROM service_plans WHERE status='ACTIVE' ORDER BY code", String.class))
                .containsExactly("OWNER_BASIC", "OWNER_PROFESSIONAL", "OWNER_STANDARD");
        assertThat(jdbc.queryForObject("SELECT code FROM service_plans WHERE is_default", String.class))
                .isEqualTo("OWNER_BASIC");
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM farm_memberships m JOIN users u ON u.id=m.user_id
                WHERE u.username='demo.standard' AND m.farm_role='FARM_OWNER' AND m.status='ACTIVE'
                """, Long.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM cattle c JOIN farm_memberships m ON m.farm_id=c.farm_id
                JOIN users u ON u.id=m.user_id WHERE u.username='demo.overlimit' AND c.status='ACTIVE'
                """, Long.class)).isEqualTo(51);
        assertThat(demoAccess("demo.owner").term().herdSize()).isEqualTo(50);
        assertThat(demoAccess("demo.standard").term().priceVnd()).isEqualByComparingTo("3490000");
        assertThat(demoAccess("demo.grace").phase()).isEqualTo(OwnerPlanTermRepository.Phase.GRACE);
        var overLimit = demoAccess("demo.overlimit");
        assertThat(overLimit.phase()).isEqualTo(OwnerPlanTermRepository.Phase.RETURNED_FREE);
        assertThat(overLimit.term().herdSize()).isEqualTo(50);
    }

    private OwnerPlanTermRepository.Access demoAccess(String username) {
        UUID user = jdbc.queryForObject("SELECT id FROM users WHERE username=?", UUID.class, username);
        return terms.accessAt(user, Instant.now()).orElseThrow();
    }

    private OwnerTerm term(Instant start, Instant end) {
        var policy = new EntitlementPolicy(3, EnumSet.allOf(Capability.class),
                new PolicyLimits(200L, 7L, 200L, 300L, 3L));
        return new OwnerTerm(UUID.randomUUID(), owner, plan, 200, new BigDecimal("3490000.00"),
                start, end, new PolicySnapshot(plan, 1, policy));
    }
}
