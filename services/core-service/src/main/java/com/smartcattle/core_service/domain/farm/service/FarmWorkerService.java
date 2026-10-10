package com.smartcattle.core_service.domain.farm.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.common.tenant.TenantAccessPolicy;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.dto.UpdateProfileRequest;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.PasswordService;
import com.smartcattle.core_service.domain.cattle.service.CattleCommandGuard;
import com.smartcattle.core_service.domain.farm.dto.FarmWorkerDtos.CreateRequest;
import com.smartcattle.core_service.domain.farm.dto.FarmWorkerDtos.ProfileRequest;
import com.smartcattle.core_service.domain.farm.dto.FarmWorkerDtos.StatusRequest;
import com.smartcattle.core_service.domain.farm.dto.FarmWorkerDtos.WorkerView;
import com.smartcattle.core_service.domain.farm.entity.FarmMembership;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import com.smartcattle.core_service.domain.farm.repository.FarmMembershipRepository;
import com.smartcattle.core_service.domain.sync.SyncScopeVersionService;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.Capacity;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementUsageRepository;
import com.smartcattle.core_service.domain.subscription.entitlement.SubscriptionFeatureGuard;
import java.time.Instant;
import java.util.Locale;
import java.util.UUID;
import java.util.Base64;
import java.util.Objects;
import java.security.SecureRandom;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class FarmWorkerService {
    private static final SecureRandom RANDOM = new SecureRandom();
    private final TenantAccessPolicy access;
    private final CattleCommandGuard guard;
    private final UserRepository users;
    private final FarmMembershipRepository memberships;
    private final PasswordService passwords;
    private final SyncScopeVersionService scopes;
    private final JdbcTemplate jdbc;
    private final FarmWorkerInvitationService invitations;
    private final SubscriptionFeatureGuard features;
    private final EntitlementUsageRepository usage;

    public PageResponse<WorkerView> list(UUID farmId, int page, int size) {
        access.require(farmId, true);
        PageResponse.validate(page, size);
        var rows = memberships.findByFarmIdAndFarmRole(farmId, FarmRole.FIELD_WORKER,
                PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdAt", "id")));
        return PageResponse.of(rows.getContent().stream().map(WorkerView::from).toList(),
                page, size, rows.getTotalElements());
    }

    public WorkerView get(UUID farmId, UUID membershipId) {
        access.require(farmId, true);
        return WorkerView.from(requireWorker(farmId, membershipId));
    }

    @Transactional
    public WorkerView create(UUID farmId, CreateRequest request) {
        UUID actorId = guard.lock(farmId, true);
        String username = request.username().strip();
        String email = request.email().strip().toLowerCase(Locale.ROOT);
        if (username.length() < 3 || username.contains("@")
                || username.codePoints().anyMatch(Character::isWhitespace)
                || username.codePoints().anyMatch(Character::isISOControl)) {
            throw new AppException(ErrorCode.INVALID_INPUT);
        }
        if (users.existsByUsername(username)) throw new AppException(ErrorCode.USERNAME_ALREADY_EXISTS);
        if (users.existsByEmail(email)) throw new AppException(ErrorCode.EMAIL_ALREADY_EXISTS);
        features.requireIncrease(farmId, Capacity.WORKER_SEATS, 1);
        String name = new UpdateProfileRequest(request.displayName() == null
                ? username : request.displayName()).displayName();
        byte[] placeholder = new byte[32];
        RANDOM.nextBytes(placeholder);
        String encodedPassword = passwords.encode(Base64.getUrlEncoder().withoutPadding().encodeToString(placeholder));
        User user = users.saveAndFlush(User.builder().username(username).email(email)
                .password(encodedPassword).displayName(name).enabled(false).emailVerified(false).build());
        var membership = new FarmMembership();
        membership.setFarm(access.require(farmId, true).getFarm());
        membership.setUser(user);
        membership.setFarmRole(FarmRole.FIELD_WORKER);
        membership = memberships.saveAndFlush(membership);
        invitations.issue(membership);
        audit(farmId, actorId, membership.getId(), "CREATE", null);
        return WorkerView.from(membership);
    }

    @Transactional
    public WorkerView changeStatus(UUID farmId, UUID membershipId, StatusRequest request) {
        UUID actorId = guard.lock(farmId, true);
        FarmMembership membership = requireWorker(farmId, membershipId);
        if (membership.getVersion() != request.expectedVersion()) throw new AppException(ErrorCode.CONFLICT);
        FarmMembership.Status next = request.active() ? FarmMembership.Status.ACTIVE
                : FarmMembership.Status.DISABLED;
        if (membership.getStatus() == next) throw new AppException(ErrorCode.CONFLICT);
        FarmMembership.Status previous = membership.getStatus();
        if (next == FarmMembership.Status.ACTIVE && usage.hasWorkerSeatPotential(farmId, membershipId, Instant.now())) {
            features.requireIncrease(farmId, Capacity.WORKER_SEATS, 1);
        }
        membership.setStatus(next);
        memberships.saveAndFlush(membership);
        scopes.touch(farmId, membershipId);
        audit(farmId, actorId, membershipId, next == FarmMembership.Status.ACTIVE ? "ENABLE" : "DISABLE",
                previous + " -> " + next);
        return WorkerView.from(membership);
    }

    @Transactional
    public WorkerView updateProfile(UUID farmId, UUID membershipId, ProfileRequest request) {
        UUID actorId = guard.lock(farmId, true);
        FarmMembership membership = requireWorker(farmId, membershipId);
        if (membership.getVersion() != request.expectedVersion()) throw new AppException(ErrorCode.CONFLICT);
        String previous = membership.getFarmDisplayName();
        if (Objects.equals(previous, request.farmDisplayName())) return WorkerView.from(membership);
        membership.setFarmDisplayName(request.farmDisplayName());
        memberships.saveAndFlush(membership);
        audit(farmId, actorId, membershipId, "UPDATE_PROFILE",
                "farmDisplayName: [" + previous + "] -> [" + request.farmDisplayName() + "]");
        return WorkerView.from(membership);
    }

    private FarmMembership requireWorker(UUID farmId, UUID membershipId) {
        return memberships.findByIdAndFarmId(membershipId, farmId)
                .filter(row -> row.getFarmRole() == FarmRole.FIELD_WORKER)
                .orElseThrow(() -> new AppException(ErrorCode.USER_NOT_FOUND, "Worker not found"));
    }

    private void audit(UUID farmId, UUID actorId, UUID membershipId, String action, String detail) {
        jdbc.update("""
                insert into operations_audit_logs(id,farm_id,actor_id,action,source_type,source_id,detail)
                values (?,?,?,?,'FARM_MEMBERSHIP',?,?)
                """, UUID.randomUUID(), farmId, actorId, action, membershipId, detail);
    }
}
