package com.smartcattle.core_service.integration.subscription;

import com.smartcattle.core_service.testsupport.ai.AiUsageTestDatabase;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementPolicyCodec;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementResolver;
import com.smartcattle.core_service.domain.subscription.repository.OwnerFreeAllocationRepository;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.DefaultTransactionDefinition;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The migration must expand farm states without automatically claiming free rights for existing farms. */
class FreeLegacyCutoverIntegrationTest extends AiUsageTestDatabase {
    private DataSourceTransactionManager transactions;
    private TransactionStatus transaction;

    @BeforeEach void isolateCutover() {
        transactions = new DataSourceTransactionManager(jdbc.getDataSource());
        transaction = transactions.getTransaction(new DefaultTransactionDefinition());
    }

    @AfterEach void rollbackCutover() {
        if (transaction != null) transactions.rollback(transaction);
    }

    @Test void migrationAddsProofLedgersWithoutInventingLegacyRights() {
        assertThat(jdbc.queryForObject("SELECT to_regclass('owner_free_allocations')::text", String.class))
                .isEqualTo("owner_free_allocations");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM owner_free_allocations", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_free_legacy_inventory", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT phase FROM onboarding_policy_cutovers WHERE singleton", String.class))
                .isEqualTo("LEGACY");
    }

    @Test void schemaSupportsPendingFarmWithoutDefaultEnrollment() {
        UUID pending = UUID.randomUUID();
        assertThat(jdbc.queryForObject("SELECT to_regclass('owner_free_allocations')::text", String.class))
                .as("activation migration is installed").isNotNull();
        jdbc.update("INSERT INTO farms(id,name,status) VALUES (?,'Pending fixture','PENDING_ACTIVATION')", pending);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_subscriptions WHERE farm_id=?", Integer.class, pending))
                .isZero();
    }

    @Test void missingProofDoesNotBecomeFreeAfterPolicyCutover() {
        assertThat(jdbc.queryForObject("SELECT to_regclass('onboarding_policy_cutovers')::text", String.class))
                .isNotNull();
        jdbc.update("""
                UPDATE onboarding_policy_cutovers SET phase='ACTIVE',cutoff_at=CURRENT_TIMESTAMP,
                    manifest_sha256=?,captured_farm_count=0,activated_at=CURRENT_TIMESTAMP WHERE singleton
                """, "a".repeat(64));
        assertThatThrownBy(() -> new EntitlementResolver(jdbc, new EntitlementPolicyCodec(), new OwnerFreeAllocationRepository(jdbc))
                .resolve(farm, clock.instant()))
                .isInstanceOf(AppException.class);
    }
}
