package com.smartcattle.core_service.domain.farm.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.common.tenant.TenantAccessPolicy;
import com.smartcattle.core_service.domain.auth.api.AuthWorkerPasswordResets;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.dto.UpdateProfileRequest;
import com.smartcattle.core_service.domain.farm.api.MembershipSessionAccess;
import com.smartcattle.core_service.domain.auth.api.AuthWorkerAccounts;
import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.domain.farm.api.WorkerSyncHistoryAccess;
import com.smartcattle.core_service.domain.farm.dto.FarmWorkerDtos.Activation;
import com.smartcattle.core_service.domain.farm.dto.FarmWorkerDtos.ActivationCode;
import com.smartcattle.core_service.domain.farm.dto.FarmWorkerDtos.PasswordResetCode;
import com.smartcattle.core_service.domain.farm.dto.FarmWorkerDtos.CreateRequest;
import com.smartcattle.core_service.domain.farm.dto.FarmWorkerDtos.Device;
import com.smartcattle.core_service.domain.farm.dto.FarmWorkerDtos.OffboardRequest;
import com.smartcattle.core_service.domain.farm.dto.FarmWorkerDtos.ProfileRequest;
import com.smartcattle.core_service.domain.farm.dto.FarmWorkerDtos.StatusRequest;
import com.smartcattle.core_service.domain.farm.dto.FarmWorkerDtos.Summary;
import com.smartcattle.core_service.domain.farm.dto.FarmWorkerDtos.SyncEventView;
import com.smartcattle.core_service.domain.farm.dto.FarmWorkerDtos.SyncHistory;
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
import com.smartcattle.core_service.domain.farm.spi.WorkerLotHandover;
import com.smartcattle.core_service.domain.farm.spi.WorkerTaskHandover;
import com.smartcattle.core_service.domain.farm.spi.FarmSubscriptionAccess;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import com.smartcattle.core_service.common.phone.PhoneNumbers;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class FarmWorkerService {
    private static final java.time.Duration RESET_CODE_TTL = java.time.Duration.ofHours(24);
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
    private final WorkerLotHandover lots;
    private final MembershipSessionAccess sessions;
    private final BusinessClock clock;
    private final EntityManager entities;
    private final FarmSubscriptionAccess lifecycle;
    private final AuthWorkerPasswordResets resets;
    private final WorkerSyncHistoryAccess syncHistory;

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

    public SyncHistory syncHistory(UUID farmId, UUID membershipId, int limit) {
        access.require(farmId, true);
        requireWorker(farmId, membershipId);
        var devices = profiles.devices(membershipId);
        var lastSyncAt = devices.stream()
                .map(Device::lastSyncAt)
                .filter(Objects::nonNull)
                .max(Instant::compareTo)
                .orElse(null);
        var events = syncHistory.recentEvents(farmId, membershipId, Math.clamp(limit, 1, 50)).stream()
                .map(e -> new SyncEventView(e.id(), e.deviceId(), e.eventKind(), e.platform(),
                        e.appVersion(), e.itemsSent(), e.occurredAt()))
                .toList();
        return new SyncHistory(lastSyncAt, devices, events);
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
        lifecycle.requireWriteAdmission(farmId);
        if (request.profile() != null) replaceProfile(farmId, membership, normalize(request.profile()));
        membership.setFarmDisplayName(request.farmDisplayName());
        // Profile rows use JDBC: materialize their membership version before reading the response projection.
        if (!aliasChanged) entities.lock(membership, LockModeType.PESSIMISTIC_FORCE_INCREMENT);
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
        if (profile.displayName() != null) throw new AppException(ErrorCode.INVALID_INPUT,
                "Use farmDisplayName for farm-local names; account profile is self-managed");
        profiles.update(membershipId, profile);
        profiles.replaceBarns(farmId, membershipId, profile.barnIds());
    }

    @Transactional
    public ActivationCode activationCode(UUID farmId, UUID membershipId) {
        return invitations.rotateCode(farmId, membershipId);
    }

    /**
     * Owner hands an activated worker a one-time code to set a new password in the field app (24 hours, the newest
     * code only). Refused (409) while the worker is not activated (they use an activation code), has left, or when the
     * account is shared: a platform role or any other ACTIVE membership means another farm relies on the same
     * identity, so this owner must not be able to take it over; that worker resets by email instead.
     */
    @Transactional
    public PasswordResetCode passwordResetCode(UUID farmId, UUID membershipId) {
        UUID actorId = guard.lock(farmId, true);
        lifecycle.requireWriteAdmission(farmId);
        FarmMembership membership = requireWorker(farmId, membershipId);
        if (membership.getStatus() != FarmMembership.Status.ACTIVE || profiles.hasLeft(membershipId))
            throw new AppException(ErrorCode.CONFLICT, "Worker is not active at this farm");
        UUID workerId = membership.getUser().getId();
        var participants = accounts.lockParticipants(List.of(actorId, workerId));
        User worker = participants.get(workerId);
        if (worker == null) throw new AppException(ErrorCode.USER_NOT_FOUND, "Worker not found");
        if (!worker.isEnabled())
            throw new AppException(ErrorCode.CONFLICT, "Worker is not activated; issue an activation code");
        boolean shared = worker.getPlatformRole() != null || memberships.findByUserId(worker.getId()).stream()
                .anyMatch(other -> !other.getId().equals(membershipId)
                        && other.getStatus() == FarmMembership.Status.ACTIVE);
        if (shared) throw new AppException(ErrorCode.CONFLICT, "Worker account is shared with another farm");
        String code = WorkerInvitationTokens.resetCode();
        var owner = access.requireCurrent(farmId, true);
        resets.issue(worker, code, RESET_CODE_TTL, new AuthWorkerPasswordResets.Scope(
                farmId, owner.getId(), owner.getVersion(), membershipId, membership.getVersion()));
        audit(farmId, actorId, membershipId, "PASSWORD_RESET_CODE", null);
        return new PasswordResetCode(code.substring(0, 4) + "-" + code.substring(4, 8) + "-" + code.substring(8),
                Instant.now().plus(RESET_CODE_TTL));
    }

    /** Ends this membership's old authentication origins; the account remains usable at other farms. */
    @Transactional
    public void signOut(UUID farmId, UUID membershipId) {
        UUID actorId = guard.lock(farmId, true);
        FarmMembership membership = requireWorker(farmId, membershipId);
        sessions.revoke(farmId, membershipId, membership.getUser().getId());
        profiles.revokeDevices(membershipId);
        invitations.revokePending(farmId, membershipId);
        entities.lock(membership, LockModeType.OPTIMISTIC_FORCE_INCREMENT);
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
        // Bàn giao lô #39: a worker keeping a lot leaves only with someone to take it (checked before anything is revoked).
        boolean keeper = lots.keepsLot(farmId, membershipId);
        if (keeper && handover == null)
            throw new AppException(ErrorCode.KEEPER_HAS_LOT, "The worker keeps a running lot; name who takes their work");
        sessions.revoke(farmId, membershipId, membership.getUser().getId());
        if (handover != null) {
            if (handover.equals(membershipId)) throw new AppException(ErrorCode.INVALID_INPUT);
            requireWorker(farmId, handover);
            for (var task : profiles.openStandaloneTasks(farmId, membershipId)) {
                this.handover.reassign(farmId, task.getKey(), task.getValue(), membershipId, handover);
            }
            if (keeper) lots.handOver(farmId, membershipId, handover);
        }
        String note = blank(request.note()) ? null : request.note().strip();
        profiles.markLeft(membershipId, request.leftOn(), request.reason(), note);
        profiles.replaceBarns(farmId, membershipId, List.of());
        invitations.revokePending(farmId, membershipId);
        profiles.revokeDevices(membershipId);
        if (membership.getStatus() == FarmMembership.Status.ACTIVE) {
            membership.setStatus(FarmMembership.Status.DISABLED);
            memberships.saveAndFlush(membership);
        } else entities.lock(membership, LockModeType.PESSIMISTIC_FORCE_INCREMENT);
        scopes.touch(farmId, membershipId);
        audit(farmId, actorId, membershipId, "OFFBOARD", request.reason().name());
        return view(farmId, membershipId);
    }

    @Transactional
    public WorkerView rehire(UUID farmId, UUID membershipId, VersionRequest request) {
        guard.lock(farmId, true);
        FarmMembership membership = requireWorker(farmId, membershipId);
        if (membership.getVersion() != request.expectedVersion()) throw new AppException(ErrorCode.CONFLICT);
        throw new AppException(ErrorCode.CONFLICT, "Rehire requires an explicit membership invitation and the worker's consent");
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
        } else {
            sessions.revoke(farmId, membershipId, membership.getUser().getId());
            profiles.revokeDevices(membershipId);
            invitations.revokePending(farmId, membershipId);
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
        requireWorkingAge(p.birthDate(), p.startDate());
        List<UUID> barns = p.barnIds() == null ? List.of() : List.copyOf(new LinkedHashSet<>(p.barnIds()));
        String emergencyName = text(p.emergencyName());
        String emergencyPhone = contactPhone(p.emergencyPhone());
        // A relative is someone to call: a name without a phone, or a phone without a name, is half a contact.
        if (emergencyPhone != null && emergencyName == null)
            throw new AppException(ErrorCode.INVALID_INPUT, "emergencyName is required with emergencyPhone");
        if (emergencyName != null && emergencyPhone == null)
            throw new AppException(ErrorCode.INVALID_INPUT, "emergencyPhone is required with emergencyName");
        return new WorkerProfile(text(p.displayName()), workerPhone(p.phone()), p.gender(), p.birthDate(),
                p.employmentType(), p.startDate(), p.endDate(), barns, emergencyName,
                text(p.emergencyRelation()), emergencyPhone);
    }

    /** Youngest a field worker may be (Bộ luật Lao động 2019: from 15, younger only for light work). */
    static final int MIN_WORKING_AGE = 15;
    private static final LocalDate EARLIEST_BIRTH = LocalDate.of(1900, 1, 1);
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    /** A birth date, when given, is after 1900 and makes the worker at least 15 when they start (else today). */
    private static void requireWorkingAge(LocalDate birthDate, LocalDate startDate) {
        if (birthDate == null) return;
        LocalDate on = startDate != null ? startDate : LocalDate.now(BUSINESS_ZONE);
        if (birthDate.isBefore(EARLIEST_BIRTH) || birthDate.plusYears(MIN_WORKING_AGE).isAfter(on))
            throw new AppException(ErrorCode.INVALID_INPUT, "birthDate must make the worker at least 15 when they start");
    }

    /** The worker's own phone, also their login: a Vietnamese mobile, stored as 0xxxxxxxxx (PhoneNumbers). */
    private static String workerPhone(String raw) {
        if (blank(raw)) return null;
        return PhoneNumbers.vnMobile(raw)
                .orElseThrow(() -> new AppException(ErrorCode.INVALID_INPUT, "Invalid phone number"));
    }

    /** A relative's phone: a Vietnamese mobile or landline, stored in national form. */
    private static String contactPhone(String raw) {
        if (blank(raw)) return null;
        return PhoneNumbers.vnPhone(raw)
                .orElseThrow(() -> new AppException(ErrorCode.INVALID_INPUT, "Invalid emergencyPhone number"));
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
