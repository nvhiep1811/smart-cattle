package com.smartcattle.core_service.integration.subscription;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.Capability;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.EnforcementMode;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.EntitlementPolicy;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicyLimits;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementPolicyCodec;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementResolver;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementUsageRepository;
import com.smartcattle.core_service.domain.subscription.entitlement.FarmOwnerLookup;
import com.smartcattle.core_service.domain.subscription.entitlement.OwnerPlanTermRepository;
import com.smartcattle.core_service.domain.subscription.entitlement.SubscriptionFeatureGuard;
import com.smartcattle.core_service.domain.subscription.entitlement.SubscriptionPolicyProperties;
import com.smartcattle.core_service.domain.subscription.entitlement.SubscriptionWorkerCapacity;
import com.smartcattle.core_service.domain.subscription.repository.FarmSubscriptionAccessRepository;
import com.smartcattle.core_service.domain.subscription.service.FarmSubscriptionAccessService;
import com.smartcattle.core_service.domain.subscription.usage.AiQuotaResolver;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.Accepted;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiOperationKind;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiRequest;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageProperties;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageRepository;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageService;
import com.smartcattle.core_service.testsupport.ai.AiUsageTestDatabase;
import java.time.Duration;
import java.time.LocalDate;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OwnerUsageIntegrationTest extends AiUsageTestDatabase {
    @Override
    protected AiUsageService service(EnforcementMode mode) {
        return new AiUsageService(new AiUsageRepository(jdbc, new EntitlementPolicyCodec()),
                new AiQuotaResolver(resolver()), new SubscriptionPolicyProperties(mode),
                new AiUsageProperties(Duration.ofMinutes(15), Duration.ofMinutes(1), 100, 10),
                clock, metrics, new DataSourceTransactionManager(jdbc.getDataSource()), membershipSessions());
    }

    @Test
    void cowsAreSummedAcrossFarms() {
        accountTerm(2);
        addCow(farm, owner);
        addCow(addFarm(owner), owner);
        UUID other = newUser();
        addCow(addFarm(other), other);
        var count = new EntitlementUsageRepository(jdbc).countForOwner(owner, clock.instant(), null);
        assertThat(count.activeCattle()).isEqualTo(2);
        assertThat(count.farms()).isEqualTo(2);
    }

    @Test
    void aWorkerAlreadyCountedCanBeInvitedToTheSecondFarm() {
        accountTerm(2);
        UUID second = addFarm(owner);
        addMember(farm, newUser(), "FIELD_WORKER");
        addMember(farm, newUser(), "FIELD_WORKER");
        var counts = new EntitlementUsageRepository(jdbc);
        var lifecycle = new FarmSubscriptionAccessService(new FarmSubscriptionAccessRepository(jdbc),
                resolver());
        var seats = new SubscriptionWorkerCapacity(counts, guard(), lifecycle);

        transaction().executeWithoutResult(tx -> seats.requireIncrease(second, 1, worker));
        addMember(second, worker, "FIELD_WORKER");
        assertThat(counts.countForOwner(owner, clock.instant(), null).workerSeats()).isEqualTo(3);
        UUID anotherWorker = newUser();
        assertThatThrownBy(() -> transaction().executeWithoutResult(tx -> seats.requireIncrease(second, 1, anotherWorker)))
                .isInstanceOfSatisfying(AppException.class,
                        failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.SUBSCRIPTION_LIMIT_EXCEEDED));
    }

    @Test
    void aiQuotaIsOnePoolAcrossFarms() {
        accountTerm(2);
        UUID second = addFarm(owner);
        for (int request = 0; request < 20; request++) {
            assertThat(usage.admit(request(owner, key()))).isInstanceOf(Accepted.class);
        }
        assertThatThrownBy(() -> usage.admit(accountRequest(second))).isInstanceOfSatisfying(AppException.class,
                failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.AI_USAGE_LIMIT_EXCEEDED));
    }

    @Test
    void concurrentAdmissionsAcrossFarmsCannotOverspendTheOwnersLastUnit() throws Exception {
        accountTerm(2);
        UUID second = addFarm(owner);
        for (int request = 0; request < 19; request++) {
            assertThat(usage.admit(request(owner, key()))).isInstanceOf(Accepted.class);
        }
        var firstRequest = request(owner, key());
        var secondRequest = accountRequest(second);
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> admitAfterSignal(firstRequest, ready, start));
            var other = executor.submit(() -> admitAfterSignal(secondRequest, ready, start));
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            var results = List.of(first.get(20, TimeUnit.SECONDS), other.get(20, TimeUnit.SECONDS));
            assertThat(results).filteredOn(Accepted.class::isInstance).hasSize(1);
            assertThat(results).contains(ErrorCode.AI_USAGE_LIMIT_EXCEEDED);
        } finally {
            start.countDown();
        }
    }

    private Object admitAfterSignal(AiRequest request, CountDownLatch ready, CountDownLatch start) throws Exception {
        login(owner);
        ready.countDown();
        try {
            assertThat(start.await(10, TimeUnit.SECONDS)).isTrue();
            return usage.admit(request);
        } catch (AppException failure) {
            return failure.getErrorCode();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private AiRequest accountRequest(UUID farm) {
        return request(farm, owner, AiOperationKind.AGENT_MESSAGE, conversation(farm, owner), key(), "Gói Cơ bản");
    }

    private UUID addFarm(UUID owner) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Owner usage fixture')", id);
        addMember(id, owner, "FARM_OWNER");
        return id;
    }

    private void addCow(UUID farm, UUID owner) {
        UUID id = UUID.randomUUID();
        LocalDate today = LocalDate.now();
        transaction().executeWithoutResult(tx -> {
            jdbc.update("""
                    INSERT INTO cattle(id,farm_id,code,breed,sex,birth_date,status)
                    VALUES (?,?,?,'Brahman','MALE',?,'ACTIVE')
                    """, id, farm, id.toString(), today.minusYears(2));
            jdbc.update("""
                    INSERT INTO cattle_intake_records(id,farm_id,cattle_id,source,entry_date,purchase_price,
                        initial_weight_kg,initial_health_status,created_by)
                    VALUES (?,?,?,'Test intake',?,0,100,'Healthy',?)
                    """, UUID.randomUUID(), farm, id, today, owner);
        });
    }

    private void accountTerm(long farms) {
        var policy = new EntitlementPolicy(3, EnumSet.of(Capability.AI_AGENT, Capability.AI_VISION),
                new PolicyLimits(50L, 3L, 20L, 50L, farms));
        assertThat(jdbc.update("""
                UPDATE owner_plan_terms SET herd_size=50,policy_snapshot=?::jsonb
                WHERE owner_user_id=? AND price_vnd=0
                """, new EntitlementPolicyCodec().encode(policy), owner)).isEqualTo(1);
    }

    private EntitlementResolver resolver() {
        var codec = new EntitlementPolicyCodec();
        return new EntitlementResolver(jdbc,
                new FarmOwnerLookup(jdbc), new OwnerPlanTermRepository(jdbc, codec));
    }

    private SubscriptionFeatureGuard guard() {
        return new SubscriptionFeatureGuard(new SubscriptionPolicyProperties(EnforcementMode.ENFORCE),
                resolver(), new EntitlementUsageRepository(jdbc), jdbc, metrics);
    }

    private TransactionTemplate transaction() {
        return new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()));
    }
}
