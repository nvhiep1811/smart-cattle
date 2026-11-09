package com.smartcattle.core_service.domain.agent.dialogue;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.Origin;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.RequesterSnapshot;
import com.smartcattle.core_service.domain.business_tool.spi.ProposalOriginAuthority;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.Capability;
import com.smartcattle.core_service.domain.subscription.entitlement.SubscriptionFeatureGuard;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component @RequiredArgsConstructor
public class AgentProposalOriginAuthority implements ProposalOriginAuthority {
    private final AgentActionProposalService actions;
    private final SubscriptionFeatureGuard features;

    @Override public Origin origin() { return Origin.INTERNAL_AGENT; }
    @Override public void requireCurrent(RequesterSnapshot requester) {
        if (requester == null || requester.origin() != origin()) throw new AppException(ErrorCode.FORBIDDEN);
        actions.ensureEnabled();
        features.requireCapability(requester.farmId(), Capability.AI_AGENT);
    }
    @Override public boolean readable(UUID farmId) {
        try {
            actions.ensureEnabled(); features.requireCapability(farmId, Capability.AI_AGENT); return true;
        } catch (AppException unavailable) {
            if (unavailable.getErrorCode() != ErrorCode.SERVICE_UNAVAILABLE
                    && unavailable.getErrorCode() != ErrorCode.FEATURE_NOT_INCLUDED
                    && unavailable.getErrorCode() != ErrorCode.SUBSCRIPTION_REQUIRED
                    && unavailable.getErrorCode() != ErrorCode.SUBSCRIPTION_POLICY_UNAVAILABLE) throw unavailable;
            return false;
        }
    }
}
