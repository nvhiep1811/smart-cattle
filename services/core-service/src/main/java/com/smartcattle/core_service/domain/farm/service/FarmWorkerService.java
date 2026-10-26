package com.smartcattle.core_service.domain.farm.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.common.tenant.TenantAccessPolicy;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.dto.UpdateProfileRequest;
import com.smartcattle.core_service.domain.auth.api.AccountSessionRevocation;
import com.smartcattle.core_service.domain.auth.api.AuthWorkerAccounts;
import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.domain.farm.dto.FarmWorkerDtos.Activation;
import com.smartcattle.core_service.domain.farm.dto.FarmWorkerDtos.ActivationCode;
import com.smartcattle.core_service.domain.farm.dto.FarmWorkerDtos.CreateRequest;
import com.smartcattle.core_service.domain.farm.dto.FarmWorkerDtos.OffboardRequest;
import com.smartcattle.core_service.domain.farm.dto.FarmWorkerDtos.ProfileRequest;
import com.smartcattle.core_service.domain.farm.dto.FarmWorkerDtos.StatusRequest;
import com.smartcattle.core_service.domain.farm.dto.FarmWorkerDtos.Summary;
import com.smartcattle.core_service.domain.farm.dto.FarmWorkerDtos.VersionRequest;
import com.smartcattle.core_service.domain.farm.dto.FarmWorkerDtos.WorkerProfile;
import com.smartcattle.core_service.domain.farm.dto.FarmWorkerDtos.WorkerView;
import com.smartcattle.core_service.domain.farm.entity.FarmMembership;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import com.smartcattle.core_service.domain.farm.repository.FarmMembershipRepository;
import com.smartcattle.core_service.domain.farm.repository.FarmWorkerAuditRepository;
import com.smartcattle.core_service.common.sync.ScopeVersionUpdater;
import com.smartcattle.core_service.common.time.BusinessClock;
import com.smartcattle.core_service.domain.farm.repository.FarmWorkerProfileRepository;
import com.smartcattle.core_service.domain.farm.spi.WorkerCapacity;
import com.smartcattle.core_service.domain.farm.spi.WorkerTaskHandover;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.Objects;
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
    private final TenantAccessPolicy access;
    private final FarmCommandGuard guard;
    private final AuthWorkerAccounts accounts;
    private final FarmMembershipRepository memberships;
    private final ScopeVersionUpdater scopes;
    private final FarmWorkerAuditRepository audits;
    private final FarmWorkerInvitationService invitations;
    private final WorkerCapacity capacity;
    private final FarmWorkerProfileRepository profiles;
    private final WorkerTaskHandover handover;
    private final AccountSessionRevocation sessions;
    private final BusinessClock clock;
    private final EntityManager entities;

    public PageResponse<WorkerView> list(UUID farmId, int page, int size) {
        access.require(farmId, true);
        PageResponse.validate(page, size);
        return PageResponse.of(profiles.page(farmId, page, size, Instant.now()), page, size, profiles.count(farmId));
    }

    public WorkerView get(UUID farmId, UUID membershipId) {
        access.require(farmId, true);
        return view(farmId, requireWorker(farmId, membershipId).getId());
    }

    public Summary summary(UUID farmId, UUID membershipId) {
        access.require(farmId, true);
        FarmMembership membership = requireWorker(farmId, membershipId);
        return profiles.summary(farmId, membershipId, membership.getUser().getId(), clock.now());
    }

    @Transactional
    public WorkerView create(UUID farmId, CreateRequest request) {
        UUID actorId = guard.lock(farmId, true);
        WorkerProfile profile = normalize(request.profile());
        String email = blank(request.email()) ? null : request.email().strip().toLowerCase(Locale.ROOT);
        String username = blank(request.username()) ? profile.phone() : request.username().strip();
        if (username == null) throw new AppException(ErrorCode.INVALID_INPUT, "Phone or username is required");
        if (username.length() < 3 || username.contains("@")
                || username.codePoints().anyMatch(Character::isWhitespace)
                || username.codePoints().anyMatch(Character::isISOControl)) {
            throw new AppException(ErrorCode.INVALID_INPUT);
        }
        Activation activation = request.activation() != null ? request.activation()
                : email != null ? Activation.EMAIL : Activation.CODE;
        if (activation == Activation.EMAIL && email == null)
            throw new AppException(ErrorCode.INVALID_INPUT, "Email activation needs an email");
        if (accounts.usernameExists(username)) throw new AppException(ErrorCode.USERNAME_ALREADY_EXISTS);
        if (email != null && accounts.emailExists(email)) throw new AppException(ErrorCode.EMAIL_ALREADY_EXISTS);
        if (profiles.phoneTaken(farmId, profile.phone(), null))
            throw new AppException(ErrorCode.CONFLICT, "Phone is already used by another worker");
        requireBarns(farmId, profile.barnIds());
        capacity.requireIncrease(farmId, 1);
        String name = new UpdateProfileRequest(profile.displayName() == null
                ? username : profile.displayName()).displayName();
        User user = accounts.createInvited(username, email, name);
        var membership = new FarmMembership();
        membership.setFarm(access.require(farmId, true).getFarm());
        membership.setUser(user);
        membership.setFarmRole(FarmRole.FIELD_WORKER);
        membership = memberships.saveAndFlush(membership);
        profiles.insert(farmId, membership.getId(), profiles.nextEmployeeCode(farmId), profile);
        profiles.replaceBarns(farmId, membership.getId(), profile.barnIds());
        ActivationCode code = invitations.issue(membership, activation);
        audit(farmId, actorId, membership.getId(), "CREATE", activation.name());
        return view(farmId, membership.getId()).withActivationCode(code);
    }

    /**
     * Sets the farm-local alias and, when the body carries the field-staff keys, replaces the whole profile. Both are
     * guarded by the membership version; an unchanged alias without a profile is a no-op (no audit, no version bump).
     */
    @Transactional
    public WorkerView updateProfile(UUID farmId, UUID membershipId, ProfileRequest request) {
        UUID actorId = guard.lock(farmId, true);
        FarmMembership membership = requireWorker(farmId, membershipId);
        if (membership.getVersion() != request.expectedVersion()) throw new AppException(ErrorCode.CONFLICT);
        String previous = membership.getFarmDisplayName();
        boolean aliasChanged = !Objects.equals(previous, request.farmDisplayName());
        if (!aliasChanged && request.profile() == null) return view(farmId, membershipId);
        if (request.profile() != null) replaceProfile(farmId, membership, normalize(request.profile()));
        membership.setFarmDisplayName(request.farmDisplayName());
        if (!aliasChanged) entities.lock(membership, LockModeType.OPTIMISTIC_FORCE_INCREMENT);
        memberships.saveAndFlush(membership);
        audit(farmId, actorId, membershipId, "UPDATE_PROFILE", aliasChanged
                ? "farmDisplayName: [" + previous + "] -> [" + request.farmDisplayName() + "]" : "profile");
        return view(farmId, membershipId);
    }

    private void replaceProfile(UUID farmId, FarmMembership membership, WorkerProfile profile) {
        UUID membershipId = membership.getId();
        if (profiles.phoneTaken(farmId, profile.phone(), membershipId))
            throw new AppException(ErrorCode.CONFLICT, "Phone is already used by another worker");
        requireBarns(farmId, profile.barnIds());
        ensureProfile(farmId, membershipId);
        if (!profile.barnIds().isEmpty() && profiles.hasLeft(membershipId))
            throw new AppException(ErrorCode.CONFLICT, "A worker who left cannot be assigned barns");
        if (profile.displayName() != null) {
            User user = accounts.lock(membership.getUser().getId())
                    .orElseThrow(() -> new AppException(ErrorCode.USER_NOT_FOUND));
            user.setDisplayName(new UpdateProfileRequest(profile.displayName()).displayName());
        }
        profiles.update(membershipId, profile);
        profiles.replaceBarns(farmId, membershipId, profile.barnIds());
    }

    @Transactional
    public ActivationCode activationCode(UUID farmId, UUID membershipId) {
        return invitations.rotateCode(farmId, membershipId);
    }

    /** Ends every session and unbinds every phone of this worker; they sign in again with their password. */
    @Transactional
    public void signOut(UUID farmId, UUID membershipId) {
        UUID actorId = guard.lock(farmId, true);
        FarmMembership membership = requireWorker(farmId, membershipId);
        profiles.revokeDevices(membershipId);
        sessions.revokeAll(membership.getUser());
        scopes.touch(farmId, membershipId);
        audit(farmId, actorId, membershipId, "SIGN_OUT", null);
    }

    /**
     * Leaving keeps the history (membership, records, audit) but closes access: membership disabled, barns released,
     * pending link/code revoked, phones unbound, open standalone tasks handed over.
     */
    @Transactional
    public WorkerView offboard(UUID farmId, UUID membershipId, OffboardRequest request) {
        UUID actorId = guard.lock(farmId, true);
        FarmMembership membership = requireWorker(farmId, membershipId);
        if (membership.getVersion() != request.expectedVersion()) throw new AppException(ErrorCode.CONFLICT);
        ensureProfile(farmId, membershipId);
        if (profiles.hasLeft(membershipId)) throw new AppException(ErrorCode.CONFLICT);
        UUID handover = request.handoverMembershipId();
        if (handover != null) {
            if (handover.equals(membershipId)) throw new AppException(ErrorCode.INVALID_INPUT);
            requireWorker(farmId, handover);
            for (var task : profiles.openStandaloneTasks(farmId, membershipId)) {
                this.handover.reassign(farmId, task.getKey(), task.getValue(), handover);
            }
        }
        String note = blank(request.note()) ? null : request.note().strip();
        profiles.markLeft(membershipId, request.leftOn(), request.reason(), note);
        profiles.replaceBarns(farmId, membershipId, List.of());
        invitations.revokePending(farmId, membershipId);
        profiles.revokeDevices(membershipId);
        if (membership.getStatus() == FarmMembership.Status.ACTIVE) {
            membership.setStatus(FarmMembership.Status.DISABLED);
            memberships.saveAndFlush(membership);
        }
        // A legacy multi-farm account keeps its other farms; their sessions are not this owner's to end.
        if (!profiles.hasOtherActiveMembership(membership.getUser().getId(), membershipId))
            sessions.revokeAll(membership.getUser());
        scopes.touch(farmId, membershipId);
        audit(farmId, actorId, membershipId, "OFFBOARD", request.reason().name());
        return view(farmId, membershipId);
    }

    @Transactional
    public WorkerView rehire(UUID farmId, UUID membershipId, VersionRequest request) {
        UUID actorId = guard.lock(farmId, true);
        FarmMembership membership = requireWorker(farmId, membershipId);
        if (membership.getVersion() != request.expectedVersion()) throw new AppException(ErrorCode.CONFLICT);
        if (membership.getStatus() != FarmMembership.Status.DISABLED || !profiles.hasLeft(membershipId))
            throw new AppException(ErrorCode.CONFLICT);
        capacity.requireReactivation(farmId, membershipId, Instant.now());
        membership.setStatus(FarmMembership.Status.ACTIVE);
        memberships.saveAndFlush(membership);
        profiles.clearLeft(membershipId);
        scopes.touch(farmId, membershipId);
        audit(farmId, actorId, membershipId, "REHIRE", null);
        return view(farmId, membershipId);
    }

    @Transactional
    public WorkerView changeStatus(UUID farmId, UUID membershipId, StatusRequest request) {
        UUID actorId = guard.lock(farmId, true);
        FarmMembership membership = requireWorker(farmId, membershipId);
        if (membership.getVersion() != request.expectedVersion()) throw new AppException(ErrorCode.CONFLICT);
        FarmMembership.Status next = request.active() ? FarmMembership.Status.ACTIVE
                : FarmMembership.Status.DISABLED;
        if (membership.getStatus() == next) throw new AppException(ErrorCode.CONFLICT);
        // Someone who left comes back through rehire, which clears the leaving record.
        if (next == FarmMembership.Status.ACTIVE && profiles.hasLeft(membershipId))
            throw new AppException(ErrorCode.CONFLICT);
        FarmMembership.Status previous = membership.getStatus();
        if (next == FarmMembership.Status.ACTIVE) {
            capacity.requireReactivation(farmId, membershipId, Instant.now());
        }
        membership.setStatus(next);
        memberships.saveAndFlush(membership);
        scopes.touch(farmId, membershipId);
        audit(farmId, actorId, membershipId, next == FarmMembership.Status.ACTIVE ? "ENABLE" : "DISABLE",
                previous + " -> " + next);
        return view(farmId, membershipId);
    }

    private WorkerView view(UUID farmId, UUID membershipId) {
        return profiles.find(farmId, membershipId, Instant.now())
                .orElseThrow(() -> new AppException(ErrorCode.USER_NOT_FOUND, "Worker not found"));
    }

    /** Workers added before profiles existed (or by platform tools) get one on first edit. */
    private void ensureProfile(UUID farmId, UUID membershipId) {
        if (!profiles.exists(membershipId))
            profiles.insert(farmId, membershipId, profiles.nextEmployeeCode(farmId), normalize(null));
    }

    private void requireBarns(UUID farmId, List<UUID> barnIds) {
        if (!profiles.barnsBelongToFarm(farmId, barnIds))
            throw new AppException(ErrorCode.INVALID_INPUT, "Unknown barn");
    }

    private static WorkerProfile normalize(WorkerProfile p) {
        if (p == null) return new WorkerProfile(null, null, null, null, null, null, null, List.of(), null, null, null);
        if (p.startDate() != null && p.endDate() != null && p.endDate().isBefore(p.startDate()))
            throw new AppException(ErrorCode.INVALID_INPUT, "endDate must not precede startDate");
        List<UUID> barns = p.barnIds() == null ? List.of() : List.copyOf(new LinkedHashSet<>(p.barnIds()));
        return new WorkerProfile(text(p.displayName()), phone(p.phone()), p.gender(), p.birthDate(),
                p.employmentType(), p.startDate(), p.endDate(), barns, text(p.emergencyName()),
                text(p.emergencyRelation()), phone(p.emergencyPhone()));
    }

    /** Accepts what people type ("0987 654 321", "0987.654.321"); stores digits with an optional leading +. */
    private static String phone(String raw) {
        if (blank(raw)) return null;
        String phone = raw.replaceAll("[\\s.()-]", "");
        if (!phone.matches("\\+?[0-9]{9,15}")) throw new AppException(ErrorCode.INVALID_INPUT, "Invalid phone number");
        return phone;
    }

    private static String text(String raw) {
        if (blank(raw)) return null;
        String value = raw.strip();
        if (value.codePoints().anyMatch(Character::isISOControl)) throw new AppException(ErrorCode.INVALID_INPUT);
        return value;
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    private FarmMembership requireWorker(UUID farmId, UUID membershipId) {
        return memberships.findByIdAndFarmId(membershipId, farmId)
                .filter(row -> row.getFarmRole() == FarmRole.FIELD_WORKER)
                .orElseThrow(() -> new AppException(ErrorCode.USER_NOT_FOUND, "Worker not found"));
    }

    private void audit(UUID farmId, UUID actorId, UUID membershipId, String action, String detail) {
        audits.recordWorkerChange(UUID.randomUUID(), farmId, actorId, membershipId, action, detail);
    }
}
