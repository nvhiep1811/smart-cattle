package com.smartcattle.core_service.integration.subscription;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.EnforcementMode;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.Accepted;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiOperationKind;
import com.smartcattle.core_service.testsupport.ai.AiUsageTestDatabase;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Real SQL admission boundary, before any provider dispatch; no live AI or image storage. */
class AiLifecycleAdmissionIntegrationTest extends AiUsageTestDatabase {
    @BeforeEach void activateAccountPolicyOnce() {
        jdbc.update("""
                UPDATE onboarding_policy_cutovers SET phase='ACTIVE',cutoff_at=CURRENT_TIMESTAMP,
                    manifest_sha256=?,captured_farm_count=0,activated_at=CURRENT_TIMESTAMP
                WHERE singleton AND phase='LEGACY'
                """, "e".repeat(64));
    }

    static Stream<Arguments> operationsAndModes() {
        return Stream.of(EnforcementMode.values()).flatMap(mode -> Stream.of(
                AiOperationKind.AGENT_MESSAGE, AiOperationKind.AGENT_DRAFT, AiOperationKind.VISION_PREVIEW)
                .map(kind -> Arguments.of(mode, kind)));
    }

    @ParameterizedTest @MethodSource("operationsAndModes")
    void noFreeOrPaidRightsCannotReserveAnyAiOperationEvenWithQuotaOff(EnforcementMode mode, AiOperationKind kind) {
        usage = service(mode);
        assertThatThrownBy(() -> usage.admit(request(farm, owner, kind, conversation, key(), "Fixture input")))
                .isInstanceOfSatisfying(AppException.class,
                        failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.SUBSCRIPTION_REQUIRED));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_ai_operations WHERE farm_id=?", Long.class, farm)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_ai_usage_buckets WHERE farm_id=?", Long.class, farm)).isZero();
    }

    @ParameterizedTest @EnumSource(EnforcementMode.class)
    void provedFreeStillAdmitsAndReservesWithoutCallingProvider(EnforcementMode mode) {
        jdbc.update("INSERT INTO owner_free_allocations(owner_user_id,farm_id) VALUES (?,?)", owner, farm);
        usage = service(mode);
        assertThat(usage.admit(request(owner, key()))).isInstanceOf(Accepted.class);
        assertThat(counter("reserved")).isEqualTo(1);
        assertThat(counter("used")).isZero();
    }
}
