package com.smartcattle.core_service.domain.agent.dialogue;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.Capability;
import com.smartcattle.core_service.domain.subscription.entitlement.SubscriptionFeatureGuard;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

class AgentProposalOriginAuthorityTest {
    private final UUID farm = UUID.randomUUID();
    private final SubscriptionFeatureGuard features = mock(SubscriptionFeatureGuard.class);
    private final AgentProposalOriginAuthority authority = new AgentProposalOriginAuthority(mock(AgentActionProposalService.class), features);

    @ParameterizedTest
    @EnumSource(value = ErrorCode.class, names = {"SERVICE_UNAVAILABLE", "FEATURE_NOT_INCLUDED",
            "SUBSCRIPTION_POLICY_UNAVAILABLE", "SUBSCRIPTION_REQUIRED"})
    void unavailableAgentOriginDoesNotBreakListingOtherReadableProposalOrigins(ErrorCode reason) {
        doThrow(new AppException(reason)).when(features).requireCapability(farm, Capability.AI_AGENT);
        assertThat(authority.readable(farm)).isFalse();
    }

    @Test void currentAgentCapabilityKeepsOriginReadable() {
        assertThat(authority.readable(farm)).isTrue();
    }

    @Test void authorizationRejectionIsNeverConvertedIntoReadableOrIgnoredOrigin() {
        doThrow(new AppException(ErrorCode.FORBIDDEN)).when(features).requireCapability(farm, Capability.AI_AGENT);
        assertThatThrownBy(() -> authority.readable(farm)).isInstanceOfSatisfying(AppException.class,
                failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));
    }
}
