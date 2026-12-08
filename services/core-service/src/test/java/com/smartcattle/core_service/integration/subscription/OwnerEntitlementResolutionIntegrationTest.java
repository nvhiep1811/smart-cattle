package com.smartcattle.core_service.integration.subscription;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.Capability;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.EntitlementPolicy;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicyLimits;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicySnapshot;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementResolver;
import com.smartcattle.core_service.domain.subscription.entitlement.OwnerPlanTermRepository;
import com.smartcattle.core_service.domain.subscription.entitlement.OwnerPlanTermRepository.OwnerTerm;
import com.smartcattle.core_service.testsupport.database.DedicatedTestDatabase;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.EnumSet;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(properties = {
        "spring.flyway.default-schema=owner_resolution_verify",
        "spring.jpa.properties.hibernate.default_schema=owner_resolution_verify",
        "spring.datasource.hikari.schema=owner_resolution_verify"
})
@Transactional
class OwnerEntitlementResolutionIntegrationTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired EntitlementResolver resolver;
    @Autowired OwnerPlanTermRepository terms;

    private UUID owner;
    private UUID freePlan;
    private Instant now;

    @DynamicPropertySource
    static void testDatabase(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", DedicatedTestDatabase::requireConfiguredTarget);
    }

    @BeforeEach
    void prepareOwner() {
        owner = newOwner();
        freePlan = jdbc.queryForObject("SELECT id FROM service_plans WHERE is_default", UUID.class);
        now = Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    @Test
    void ownerTermAppliesToEveryFarmOfTheOwner() {
        UUID first = farmOf(owner);
        UUID second = farmOf(owner);
        var snapshot = recordStandardTerm();

        assertThat(resolver.resolve(first, now).snapshot()).isEqualTo(snapshot);
        assertThat(resolver.resolve(second, now).snapshot()).isEqualTo(snapshot);
    }

    @Test
    void anOtherOwnersFarmIsUnaffected() {
        recordStandardTerm();
        assertThat(resolver.resolve(farmOf(newOwner()), now).planId()).isEqualTo(freePlan);
    }

    @Test
    void noTermFallsBackToTheFreePlan() {
        var free = resolver.resolve(farmOf(owner), now);
        assertThat(free.planId()).isEqualTo(freePlan);
        assertThat(free.snapshot().policy().schemaVersion()).isEqualTo(3);
        assertThat(free.snapshot().policy().limits().activeCattle()).isEqualTo(50);
        assertThat(free.snapshot().policy().limits().farms()).isEqualTo(1);
    }

    @Test
    void aFarmWithTwoOwnersIsReviewedNotGuessed() {
        UUID farm = farmOf(owner);
        jdbc.execute("DROP INDEX uq_farm_owner");
        linkOwner(farm, newOwner());
        recordStandardTerm();

        assertThatThrownBy(() -> resolver.resolve(farm, now)).isInstanceOfSatisfying(AppException.class,
                error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE));
    }

    private PolicySnapshot recordStandardTerm() {
        UUID plan = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO service_plans(id,code,name,price,currency,billing_period_months)
                VALUES (?,?,'Tiêu chuẩn',490000,'VND',12)
                """, plan, "RESOLVE_" + plan);
        var policy = new EntitlementPolicy(3, EnumSet.allOf(Capability.class),
                new PolicyLimits(200L, 7L, 200L, 300L, 3L));
        var snapshot = new PolicySnapshot(plan, 1, policy);
        terms.insert(new OwnerTerm(UUID.randomUUID(), owner, plan, 200, new BigDecimal("3490000.00"),
                now.minus(1, ChronoUnit.DAYS), now.plus(353, ChronoUnit.DAYS), snapshot));
        return snapshot;
    }

    private UUID newOwner() {
        UUID user = UUID.randomUUID();
        jdbc.update("INSERT INTO users(id,username,email,password) VALUES (?,?,?,?)",
                user, "owner_" + user, user + "@example.test", UUID.randomUUID().toString());
        return user;
    }

    private UUID farmOf(UUID owner) {
        UUID farm = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Owner resolver fixture')", farm);
        linkOwner(farm, owner);
        return farm;
    }

    private void linkOwner(UUID farm, UUID owner) {
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FARM_OWNER')",
                UUID.randomUUID(), farm, owner);
    }
}
