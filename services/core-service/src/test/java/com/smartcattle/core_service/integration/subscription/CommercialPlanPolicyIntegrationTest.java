package com.smartcattle.core_service.integration.subscription;

import com.smartcattle.core_service.testsupport.ai.AiUsageTestDatabase;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.Capacity;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.Capability;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.EnforcementMode;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PlanPolicyView;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementPolicyCodec;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementResolver;
import com.smartcattle.core_service.domain.subscription.repository.OwnerFreeAllocationRepository;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementUsageRepository;
import com.smartcattle.core_service.domain.subscription.entitlement.PlanPolicyRepository;
import com.smartcattle.core_service.domain.subscription.entitlement.SubscriptionFeatureGuard;
import com.smartcattle.core_service.domain.subscription.entitlement.SubscriptionPolicyProperties;
import com.smartcattle.core_service.domain.subscription.usage.AiQuotaResolver;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.Accepted;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiCompletion;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiMeter;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiOperationKind;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.Pending;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.Replay;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Applies the actual operator policy files only to an owned, dedicated test schema. */
class CommercialPlanPolicyIntegrationTest extends AiUsageTestDatabase {
    private final EntitlementPolicyCodec codec = new EntitlementPolicyCodec();

    @ParameterizedTest
    @CsvSource({"free,100,2,150,30", "standard,300,5,1000,150", "advanced,500,10,3000,400"})
    void operatorPolicyUpdatesCatalogWithAuditButNeverChangesPriceOrMarketing(
            String tier, long cattle, long seats, long agent, long vision) throws IOException {
        UUID plan = defaultPlan();
        var before = jdbc.queryForMap("SELECT price,code,features,limits,status FROM service_plans WHERE id=?", plan);
        int auditsBefore = jdbc.queryForObject("SELECT count(*) FROM service_plan_audit_logs WHERE plan_id=?", Integer.class, plan);
        PlanPolicyView updated = apply(plan, tier);
        var resolver = new EntitlementResolver(jdbc, codec, new OwnerFreeAllocationRepository(jdbc));
        var effective = resolver.resolve(farm, clock.instant());
        assertThat(effective.snapshot().policy().capabilities()).containsExactlyInAnyOrder(Capability.AI_AGENT, Capability.AI_VISION);
        assertThat(effective.snapshot().policy().limits().activeCattle()).isEqualTo(cattle);
        assertThat(effective.snapshot().policy().limits().workerSeats()).isEqualTo(seats);
        var quotas = new AiQuotaResolver(resolver);
        assertThat(quotas.resolve(farm, AiMeter.AGENT, clock.instant()).limit()).isEqualTo(agent);
        assertThat(quotas.resolve(farm, AiMeter.VISION, clock.instant()).limit()).isEqualTo(vision);
        assertThat(jdbc.queryForMap("SELECT price,code,features,limits,status FROM service_plans WHERE id=?", plan)).isEqualTo(before);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM service_plan_audit_logs WHERE plan_id=?", Integer.class, plan)).isEqualTo(auditsBefore + 1);
        var stale = codec.decodeUpdate("{\"expectedVersion\":" + (updated.planVersion() - 1) + ",\"policy\":" + policyFile(tier) + "}");
        assertThatThrownBy(() -> transaction().execute(status -> policies().update(plan, stale, owner)))
                .isInstanceOfSatisfying(AppException.class, error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.CONFLICT));
        assertThat(policies().get(plan)).isEqualTo(updated);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM service_plan_audit_logs WHERE plan_id=?", Integer.class, plan)).isEqualTo(auditsBefore + 1);
    }

    @ParameterizedTest
    @CsvSource({"free,150", "standard,1000", "advanced,3000"})
    void ownerMessagesAndWorkerDraftsShareLastUnitAndRetriesNeverReserveAgain(String tier, long limit) throws IOException {
        apply(defaultPlan(), tier);
        var original = request(owner, key());
        var handle = ((Accepted) usage.admit(original)).handle();
        // Model already-completed monthly traffic without thousands of unrelated provider calls.
        jdbc.update("UPDATE farm_ai_usage_buckets SET used=? WHERE farm_id=? AND meter='AGENT'", limit - 2, farm);
        assertThat(usage.dispatch(handle)).isTrue();
        usage.complete(handle, () -> new AiCompletion<>("safe reply", writeAssistant(handle, conversation)));
        login(worker);
        var draft = request(farm, worker, AiOperationKind.AGENT_DRAFT, conversation(farm, worker), key(), "Record observed care");
        var last = (Accepted) usage.admit(draft);
        assertThat(usage.admit(draft)).isInstanceOf(Pending.class);
        login(owner);
        assertThatThrownBy(() -> usage.admit(request(owner, key())))
                .isInstanceOfSatisfying(AppException.class, error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.AI_USAGE_LIMIT_EXCEEDED));
        assertThat(usage.admit(original)).isInstanceOf(Replay.class);
        assertThat(counter("used")).isEqualTo(limit - 1);
        assertThat(counter("reserved")).isEqualTo(1);
        assertThat(state(last.handle())).isEqualTo("RESERVED");
        assertThat(usage.admit(request(farm, owner, AiOperationKind.VISION_PREVIEW, UUID.randomUUID(), key(), "image")))
                .isInstanceOf(Accepted.class);
    }

    @ParameterizedTest
    @CsvSource({"free,30", "standard,150", "advanced,400"})
    void visionPoolIsFiniteAndIndependentOfAgent(String tier, long limit) throws IOException {
        apply(defaultPlan(), tier);
        var preview = request(farm, owner, AiOperationKind.VISION_PREVIEW, UUID.randomUUID(), key(), "image");
        usage.admit(preview);
        jdbc.update("UPDATE farm_ai_usage_buckets SET used=? WHERE farm_id=? AND meter='VISION'", limit - 1, farm);
        assertThat(usage.admit(preview)).isInstanceOf(Pending.class);
        login(worker);
        assertThatThrownBy(() -> usage.admit(request(farm, worker, AiOperationKind.VISION_PREVIEW, UUID.randomUUID(), key(), "another image")))
                .isInstanceOfSatisfying(AppException.class, error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.AI_USAGE_LIMIT_EXCEEDED));
        assertThat(usage.admit(request(farm, worker, AiOperationKind.AGENT_MESSAGE, conversation(farm, worker), key(), "Lookup cattle")))
                .isInstanceOf(Accepted.class);
        assertThat(jdbc.queryForObject("SELECT used+reserved FROM farm_ai_usage_buckets WHERE farm_id=? AND meter='VISION'", Long.class, farm))
                .isEqualTo(limit);
    }

    @ParameterizedTest
    @CsvSource({"free,100,2", "standard,300,5", "advanced,500,10"})
    void capacityAcceptsTheBoundaryRejectsOverageAndExcludesOwner(String tier, long cattle, long seats) throws IOException {
        apply(defaultPlan(), tier);
        var counts = new EntitlementUsageRepository(jdbc);
        assertThat(counts.count(farm, clock.instant()).workerSeats()).isEqualTo(1);
        var guard = new SubscriptionFeatureGuard(new SubscriptionPolicyProperties(EnforcementMode.ENFORCE),
                new EntitlementResolver(jdbc, codec, new OwnerFreeAllocationRepository(jdbc)), counts, jdbc, metrics);
        assertThatCode(() -> transaction().executeWithoutResult(status -> {
            guard.requireIncrease(farm, Capacity.ACTIVE_CATTLE, cattle);
            guard.requireIncrease(farm, Capacity.WORKER_SEATS, seats - 1);
        })).doesNotThrowAnyException();
        for (Capacity capacity : Capacity.values()) {
            long delta = capacity == Capacity.ACTIVE_CATTLE ? cattle + 1 : seats;
            assertThatThrownBy(() -> transaction().executeWithoutResult(status -> guard.requireIncrease(farm, capacity, delta)))
                    .isInstanceOfSatisfying(AppException.class, error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.SUBSCRIPTION_LIMIT_EXCEEDED));
        }
    }

    @ParameterizedTest
    @CsvSource({"standard,1000,150", "advanced,3000,400"})
    void changingCatalogDoesNotRewritePurchasedTerm(String tier, long agent, long vision) throws IOException {
        UUID plan = UUID.randomUUID();
        jdbc.update("INSERT INTO service_plans(id,code,name,price,currency,billing_period_months) VALUES (?,?,'Paid fixture',120000,'VND',1)",
                plan, "COM_" + plan);
        PlanPolicyView purchased = apply(plan, tier);
        UUID subscription = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO farm_subscriptions(id,farm_id,service_plan_id,status,started_at,expires_at)
                VALUES (?,?,?,'ACTIVE','2026-10-01Z','2026-11-01Z')
                """, subscription, farm, plan);
        jdbc.update("""
                INSERT INTO farm_entitlement_terms(id,farm_id,service_plan_id,subscription_id,
                    effective_at,expires_at,policy_snapshot,policy_revision,policy_origin)
                VALUES (?,?,?,?,'2026-10-01Z','2026-11-01Z',?::jsonb,?,'EXPLICIT')
                """, UUID.randomUUID(), farm, plan, subscription, codec.encode(purchased.policy()), purchased.policyRevision());
        var termsBefore = jdbc.queryForList("SELECT * FROM farm_entitlement_terms WHERE farm_id=?", farm);
        apply(plan, "free"); // A future catalog revision is deliberately smaller than this purchased term.
        var quotas = new AiQuotaResolver(new EntitlementResolver(jdbc, codec, new OwnerFreeAllocationRepository(jdbc)));
        assertThat(quotas.resolve(farm, AiMeter.AGENT, clock.instant()).limit()).isEqualTo(agent);
        assertThat(quotas.resolve(farm, AiMeter.VISION, clock.instant()).limit()).isEqualTo(vision);
        assertThat(jdbc.queryForList("SELECT * FROM farm_entitlement_terms WHERE farm_id=?", farm)).isEqualTo(termsBefore);
    }

    @Test void freePlanReceivesANewMonthlyPoolWithoutRollover() throws IOException {
        apply(defaultPlan(), "free");
        usage.admit(request(owner, key()));
        jdbc.update("UPDATE farm_ai_usage_buckets SET used=149 WHERE farm_id=? AND meter='AGENT'", farm);
        clock.set("2026-11-01T00:00:00Z");
        var next = ((Accepted) usage.admit(request(owner, key()))).handle();
        assertThat(jdbc.queryForObject("SELECT used FROM farm_ai_usage_buckets WHERE farm_id=? AND meter='AGENT' AND period_start=?",
                Long.class, farm, Timestamp.from(next.period().start()))).isZero();
        assertThat(jdbc.queryForObject("SELECT policy_limit FROM farm_ai_operations WHERE id=?", Long.class, next.operationId())).isEqualTo(150);
        assertThat(counter("reserved")).isEqualTo(2); // Old reservation remains in the old bucket only.
    }

    private UUID defaultPlan() {
        return jdbc.queryForObject("SELECT id FROM service_plans WHERE is_default", UUID.class);
    }

    private PlanPolicyRepository policies() {
        return new PlanPolicyRepository(jdbc, codec, JsonMapper.builder().build());
    }

    private TransactionTemplate transaction() {
        return new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()));
    }

    private PlanPolicyView apply(UUID plan, String tier) throws IOException {
        long version = policies().get(plan).planVersion();
        var update = codec.decodeUpdate("{\"expectedVersion\":" + version + ",\"policy\":" + policyFile(tier) + "}");
        return transaction().execute(status -> policies().update(plan, update, owner));
    }

    private String policyFile(String tier) throws IOException {
        Path file = Path.of("../../infrastructure/subscriptions/policies", tier + ".json").normalize();
        assertThat(file).as("Approved operator policy file").isRegularFile();
        return Files.readString(file);
    }
}
