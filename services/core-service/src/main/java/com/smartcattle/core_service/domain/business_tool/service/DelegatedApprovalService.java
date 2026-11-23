package com.smartcattle.core_service.domain.business_tool.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.tenant.TenantContext;
import com.smartcattle.core_service.config.properties.DelegatedProposalProperties;
import com.smartcattle.core_service.domain.business_tool.proposal.ProposalExpiredException;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.AuthorizedDecision;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.Decision;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.View;
import com.smartcattle.core_service.domain.business_tool.repository.DelegatedProposalRepository;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Source checks remain dual-actor; existing domain services run as the real approving Owner. */
@Service @RequiredArgsConstructor
public class DelegatedApprovalService {
    private final DelegatedProposalAuthorization authorization;
    private final DelegatedProposalRepository delegated;
    private final DelegatedProposalService proposals;
    private final BusinessProposalPolicy policy;
    private final SharedProposalLifecycle lifecycle;
    private final DelegatedProposalProperties properties;
    private final UserRepository users;
    private final TenantContext tenant;
    private final DelegatedProposalNotificationPublisher notifications;

    @Transactional
    public View page(Authentication authentication, UUID id) {
        var decision = authorization.lockAndRequireOwner(authentication, id);
        policy.requireRequesterScope(decision.stored());
        return proposals.view(decision.stored());
    }
    @Transactional(noRollbackFor = ProposalExpiredException.class)
    public void confirm(Authentication authentication, UUID id) {
        requireDecisions();
        var decision = authorization.lockAndRequireOwner(authentication, id);
        policy.requireRequesterScope(decision.stored());
        if (decision.stored().decision() == Decision.APPROVE) return;
        if (decision.stored().decision() != null) throw conflict();
        domain(decision, () -> {
            lifecycle.confirm(decision.stored().proposal(), decision.owner().userId(), () -> current(decision));
            delegated.decide(decision.stored(), Decision.APPROVE, decision.owner().userId(), decision.owner());
            notifications.decided(delegated.find(decision.stored().proposal().farmId(), id, false));
            fence(decision);
            return null;
        });
    }
    @Transactional(noRollbackFor = ProposalExpiredException.class)
    public void reject(Authentication authentication, UUID id) {
        requireDecisions();
        var decision = authorization.lockAndRequireOwner(authentication, id);
        policy.requireRequesterScope(decision.stored());
        if (decision.stored().decision() == Decision.REJECT && decision.owner().userId().equals(decision.stored().decisionActorId())) return;
        if (decision.stored().decision() != null) throw conflict();
        lifecycle.reject(decision.stored().proposal(), decision.owner().userId());
        delegated.decide(decision.stored(), Decision.REJECT, decision.owner().userId(), null);
        notifications.decided(delegated.find(decision.stored().proposal().farmId(), id, false));
        fence(decision);
    }
    @Transactional
    public void execute(Authentication authentication, UUID id) {
        requireDecisions();
        var decision = authorization.lockAndRequireOwner(authentication, id);
        current(decision); // Also enforced on a successful replay, without re-validating create eligibility.
        if (decision.stored().decision() != Decision.APPROVE || decision.stored().approver() == null) throw conflict();
        domain(decision, () -> {
            lifecycle.execute(decision.stored().proposal(), decision.owner().userId(), () -> current(decision), () -> current(decision));
            // Preserve the business authorization failure even if the write changed the source scope.
            current(decision);
            notifications.succeeded(delegated.find(decision.stored().proposal().farmId(), id, false));
            return null;
        });
    }
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void audit(Authentication authentication, UUID id, ErrorCode code, boolean expired) {
        var decision = authorization.lockAndRequireOwner(authentication, id);
        if (expired) lifecycle.recordExpiry(decision.stored().proposal(), decision.owner().userId());
        else lifecycle.recordFailure(decision.stored().proposal(), decision.owner().userId(), code);
    }
    private void current(AuthorizedDecision decision) {
        requireDecisions(); authorization.requireCurrent(decision); policy.requireRequesterScope(decision.stored());
    }
    private void fence(AuthorizedDecision decision) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) {
                current(decision);
                delegated.requireUnexpired(decision.stored().proposal().farmId(), decision.stored().proposal().id());
            }
        });
    }
    private <T> T domain(AuthorizedDecision decision, Supplier<T> action) {
        var previous = SecurityContextHolder.getContext();
        UUID farm = tenant.getFarmId(), membership = tenant.getMembershipId(); FarmRole role = tenant.getRole();
        try {
            var security = SecurityContextHolder.createEmptyContext();
            var owner = users.findById(decision.owner().userId()).orElseThrow(() -> new AppException(ErrorCode.UNAUTHORIZED));
            var authentication = UsernamePasswordAuthenticationToken.authenticated(owner, null, List.of());
            authentication.setDetails(decision.authenticationOrigin());
            security.setAuthentication(authentication);
            SecurityContextHolder.setContext(security);
            tenant.select(decision.stored().proposal().farmId(), decision.owner().membershipId(), FarmRole.FARM_OWNER);
            return action.get();
        } finally {
            tenant.select(farm, membership, role);
            SecurityContextHolder.setContext(previous);
        }
    }
    private void requireDecisions() {
        if (!properties.decisionsEnabled()) throw new AppException(ErrorCode.SERVICE_UNAVAILABLE, "Delegated decisions are disabled");
    }
    private AppException conflict() { return new AppException(ErrorCode.CONFLICT, "Proposal decision conflicts with current state"); }
}
