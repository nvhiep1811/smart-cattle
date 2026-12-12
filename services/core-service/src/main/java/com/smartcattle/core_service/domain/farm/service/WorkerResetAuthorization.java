package com.smartcattle.core_service.domain.farm.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.auth.api.AuthWorkerAccounts;
import com.smartcattle.core_service.domain.auth.api.AuthWorkerPasswordResets;
import com.smartcattle.core_service.domain.auth.api.AuthenticatedSessionOrigins;
import com.smartcattle.core_service.domain.auth.api.AuthenticationOrigin;
import com.smartcattle.core_service.domain.farm.api.MembershipSessionAccess;
import com.smartcattle.core_service.domain.farm.entity.FarmMembership;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import com.smartcattle.core_service.domain.farm.repository.FarmMembershipRepository;
import com.smartcattle.core_service.domain.farm.repository.FarmWorkerProfileRepository;
import com.smartcattle.core_service.domain.farm.repository.MembershipSessionRepository;
import com.smartcattle.core_service.domain.farm.spi.FarmSubscriptionAccess;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
class WorkerResetAuthorization implements AuthWorkerPasswordResets.Authorization {
    private final MembershipSessionRepository farms;
    private final AuthWorkerAccounts accounts;
    private final AuthenticatedSessionOrigins origins;
    private final MembershipSessionAccess sessions;
    private final FarmMembershipRepository memberships;
    private final FarmWorkerProfileRepository profiles;
    private final FarmSubscriptionAccess lifecycle;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockForRedemption(AuthWorkerPasswordResets.Scope scope, AuthenticationOrigin issuer,
                                  UUID workerId, long workerTokenVersion) {
        UUID farm = scope.farmId();
        if (!farms.lockActiveFarm(farm)) throw invalid();
        // Same lock order as issuance and invitations. Logout and any membership changes serialize here.
        var participants = accounts.lockParticipants(List.of(issuer.userId(), workerId));
        var owner = participants.get(issuer.userId());
        var worker = participants.get(workerId);
        if (owner == null || !owner.isEnabled() || owner.getTokenVersion() != issuer.tokenVersion()
                || owner.getAuthenticationGeneration() < issuer.generation() || origins.isRevoked(issuer)
                || worker == null || !worker.isEnabled() || worker.getTokenVersion() != workerTokenVersion
                || worker.getPlatformRole() != null) throw invalid();
        try {
            sessions.require(farm, issuer);
            lifecycle.requireWriteAdmission(farm);
        } catch (AppException denied) {
            throw invalid();
        }
        var issuing = memberships.findByFarmIdAndUserId(farm, issuer.userId()).orElseThrow(this::invalid);
        var target = memberships.findByFarmIdAndUserId(farm, workerId).orElseThrow(this::invalid);
        if (!issuing.getId().equals(scope.ownerMembershipId()) || issuing.getVersion() != scope.ownerVersion()
                || issuing.getFarmRole() != FarmRole.FARM_OWNER || issuing.getStatus() != FarmMembership.Status.ACTIVE
                || !target.getId().equals(scope.workerMembershipId()) || target.getVersion() != scope.workerVersion()
                || target.getFarmRole() != FarmRole.FIELD_WORKER || target.getStatus() != FarmMembership.Status.ACTIVE
                || profiles.hasLeft(target.getId()) || memberships.findByUserId(workerId).stream().anyMatch(other ->
                        !other.getId().equals(target.getId()) && other.getStatus() == FarmMembership.Status.ACTIVE))
            throw invalid();
    }

    private AppException invalid() { return new AppException(ErrorCode.INVALID_RESET_TOKEN); }
}
