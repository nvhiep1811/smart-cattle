package com.smartcattle.core_service.integration.subscription;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.repository.OwnerFreeAllocationRepository;
import com.smartcattle.core_service.domain.subscription.repository.DefaultSubscriptionRepository;
import com.smartcattle.core_service.domain.subscription.service.OwnerFreeEligibilityService;
import com.smartcattle.core_service.domain.subscription.entitlement.SubscriptionPolicyProperties;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.EnforcementMode;
import com.smartcattle.core_service.testsupport.ai.AiUsageTestDatabase;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.DefaultTransactionDefinition;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FreeEligibilityIntegrationTest extends AiUsageTestDatabase {
    private DataSourceTransactionManager transactions;
    private TransactionStatus transaction;
    private OwnerFreeEligibilityService free;

    @BeforeEach void isolateAllocation() {
        transactions = new DataSourceTransactionManager(jdbc.getDataSource());
        transaction = transactions.getTransaction(new DefaultTransactionDefinition());
        free = new OwnerFreeEligibilityService(new OwnerFreeAllocationRepository(jdbc));
    }

    @AfterEach void rollbackAllocation() {
        if (transaction != null) transactions.rollback(transaction);
    }

    @Test void freshOwnerReceivesOneSlotAndClaimIsIdempotentForTheSameFarm() {
        activate();
        assertThat(free.inspect(owner).eligible()).isTrue();
        free.claim(owner, farm);
        free.claim(owner, farm);
        assertThat(free.inspect(owner).eligible()).isFalse();
        assertThat(free.inspect(owner).allocatedFarmId()).isEqualTo(farm);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM owner_free_allocations WHERE owner_user_id=?", Integer.class, owner))
                .isEqualTo(1);
    }

    @Test void secondFarmDoesNotReceiveAnotherFreeSlot() {
        activate();
        free.claim(owner, farm);
        UUID second = anotherOwnedFarm(owner);
        assertThatThrownBy(() -> free.claim(owner, second)).isInstanceOfSatisfying(AppException.class,
                error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.FREE_ALLOCATION_UNAVAILABLE));
        assertThat(free.inspect(owner).allocatedFarmId()).isEqualTo(farm);
    }

    @Test void legacyOwnerDoesNotReceiveAnotherSlot() {
        jdbc.update("""
                INSERT INTO farm_free_legacy_inventory(farm_id,owner_user_id,captured_at,manifest_sha256)
                VALUES (?,?,CURRENT_TIMESTAMP,?)
                """, farm, owner, "b".repeat(64));
        activate();
        assertThat(free.inspect(owner).legacyOwner()).isTrue();
        assertThat(free.inspect(owner).eligible()).isFalse();
        assertThatThrownBy(() -> free.claim(owner, anotherOwnedFarm(owner))).isInstanceOf(AppException.class);
    }

    @Test void closureDoesNotReleaseAllocation() {
        activate();
        free.claim(owner, farm);
        jdbc.update("UPDATE farms SET status='CLOSED' WHERE id=?", farm);
        assertThat(free.inspect(owner).eligible()).isFalse();
        assertThatThrownBy(() -> free.claim(owner, anotherOwnedFarm(owner))).isInstanceOf(AppException.class);
    }

    @Test void paidUpgradeDoesNotReleaseAllocation() {
        activate();
        free.claim(owner, farm);
        UUID paidPlan = UUID.randomUUID();
        jdbc.update("INSERT INTO service_plans(id,code,name,price,status) VALUES (?,?,'Paid fixture',10000,'ACTIVE')",
                paidPlan, "PAID_" + paidPlan);
        jdbc.update("""
                INSERT INTO farm_subscriptions(id,farm_id,service_plan_id,status,started_at,expires_at)
                VALUES (?,?,?,'ACTIVE',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP+INTERVAL '1 month')
                """, UUID.randomUUID(), farm, paidPlan);
        assertThat(free.inspect(owner).eligible()).isFalse();
        assertThat(free.inspect(owner).allocatedFarmId()).isEqualTo(farm);
        assertThatThrownBy(() -> free.claim(owner, anotherOwnedFarm(owner))).isInstanceOf(AppException.class);
    }

    @Test void workerCannotClaimTheEmployersFarm() {
        activate();
        assertThatThrownBy(() -> free.claim(worker, farm)).isInstanceOf(AppException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM owner_free_allocations WHERE owner_user_id=?", Integer.class, worker))
                .isZero();
    }

    @Test void activationIsRequiredAndDisabledOwnersCannotClaim() {
        assertThat(free.inspect(owner).eligible()).isFalse();
        assertThatThrownBy(() -> free.claim(owner, farm)).isInstanceOf(AppException.class);
        activate();
        jdbc.update("UPDATE users SET enabled=false WHERE id=?", owner);
        assertThatThrownBy(() -> free.claim(owner, farm)).isInstanceOf(AppException.class);
    }

    @Test void failedEnrollmentRollsBackClaimAndRestoresTheFreeSlot() {
        activate();
        Object savepoint = transaction.createSavepoint();
        free.claim(owner, farm);
        jdbc.update("UPDATE service_plans SET status='DISABLED' WHERE is_default");
        var enrollment = new DefaultSubscriptionRepository(jdbc, new SubscriptionPolicyProperties(EnforcementMode.OBSERVE),
                new OwnerFreeAllocationRepository(jdbc));
        assertThatThrownBy(() -> enrollment.enroll(farm)).isInstanceOfSatisfying(AppException.class,
                error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE));
        transaction.rollbackToSavepoint(savepoint);
        assertThat(free.inspect(owner).eligible()).isTrue();
        free.claim(owner, farm);
        assertThat(free.inspect(owner).allocatedFarmId()).isEqualTo(farm);
    }

    private UUID anotherOwnedFarm(UUID actor) {
        UUID next = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Additional owned fixture')", next);
        addMember(next, actor, "FARM_OWNER");
        return next;
    }

    private void activate() {
        jdbc.update("""
                UPDATE onboarding_policy_cutovers SET phase='ACTIVE',cutoff_at=CURRENT_TIMESTAMP,
                    manifest_sha256=?,captured_farm_count=(SELECT count(*) FROM farm_free_legacy_inventory),
                    activated_at=CURRENT_TIMESTAMP WHERE singleton
                """, "b".repeat(64));
    }
}
