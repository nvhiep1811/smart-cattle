package com.smartcattle.core_service.domain.farm.service;

import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.sync.ScopeVersionUpdater;
import com.smartcattle.core_service.domain.auth.api.AuthenticatedSessionOrigins;
import com.smartcattle.core_service.domain.auth.api.AuthenticationOrigin;
import com.smartcattle.core_service.domain.auth.api.AuthWorkerAccounts;
import com.smartcattle.core_service.domain.auth.dto.UpdateProfileRequest;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.farm.api.MembershipSessionAccess;
import com.smartcattle.core_service.domain.farm.dto.ExistingWorkerInvitationDtos.*;
import com.smartcattle.core_service.domain.farm.dto.FarmWorkerDtos.EmploymentType;
import com.smartcattle.core_service.domain.farm.dto.FarmWorkerDtos.WorkerProfile;
import com.smartcattle.core_service.domain.farm.entity.FarmMembership;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import com.smartcattle.core_service.domain.farm.repository.ExistingWorkerInvitationRepository;
import com.smartcattle.core_service.domain.farm.repository.ExistingWorkerInvitationRepository.Invitation;
import com.smartcattle.core_service.domain.farm.repository.FarmMembershipRepository;
import com.smartcattle.core_service.domain.farm.repository.FarmRepository;
import com.smartcattle.core_service.domain.farm.repository.FarmWorkerAuditRepository;
import com.smartcattle.core_service.domain.farm.repository.FarmWorkerProfileRepository;
import com.smartcattle.core_service.domain.farm.spi.FarmSubscriptionAccess;
import com.smartcattle.core_service.domain.farm.spi.WorkerCapacity;
import com.smartcattle.core_service.integration.email.EmailOutboxService;
import com.smartcattle.core_service.integration.email.EmailProperties;
import com.smartcattle.core_service.integration.email.EmailTemplate;
import com.smartcattle.core_service.integration.email.EmailTemplateRequest;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Service @RequiredArgsConstructor
public class ExistingWorkerInvitationService {
    private static final Duration TTL = Duration.ofHours(24);
    private static final Duration REPLAY = Duration.ofDays(90);
    private final FarmCommandGuard guard;
    private final AuthenticatedSessionOrigins origins;
    private final AuthWorkerAccounts accounts;
    private final MembershipSessionAccess sessions;
    private final ExistingWorkerInvitationRepository invitations;
    private final FarmMembershipRepository memberships;
    private final FarmRepository farms;
    private final FarmWorkerProfileRepository profiles;
    private final FarmWorkerAuditRepository audits;
    private final ScopeVersionUpdater scopes;
    private final WorkerCapacity capacity;
    private final FarmSubscriptionAccess lifecycle;
    private final EmailOutboxService outbox;
    private final EmailProperties email;
    private final ObjectMapper json;
    private final MembershipInvitationTargetThrottle targetThrottle;

    @Transactional
    public Issued issue(UUID farm, String key, Issue request) {
        UUID actor = guard.lock(farm, true);
        AuthenticationOrigin origin = origins.current();
        requireActor(accounts.lockParticipants(List.of(actor)).get(actor), origin);
        if (key == null || key.isBlank() || key.length() > 128 || key.codePoints().anyMatch(Character::isISOControl))
            throw new AppException(ErrorCode.INVALID_INPUT);
        Issue command = normalize(request);
        String hash = WorkerInvitationTokens.hash(json.writeValueAsString(command));
        var stored = invitations.receipt(farm, actor, key);
        if (stored.isPresent()) {
            Invitation receipt = stored.orElseThrow();
            if (!receipt.requestHash().equals(hash)) throw new AppException(ErrorCode.CONFLICT);
            if (!receipt.createdAt().plus(REPLAY).isAfter(Instant.now())) throw new AppException(ErrorCode.IDEMPOTENCY_REPLAY_EXPIRED);
            return new Issued(receipt.id(), receipt.channel(), receipt.expiresAt(), null);
        }
        lifecycle.requireWriteAdmission(farm);
        requireBarns(farm, command.barnIds());
        var issuer = invitations.issuer(farm, actor);
        var target = accounts.invitationTarget(command.email(), command.username()).orElse(null);
        UUID targetId = target == null ? null : target.userId();
        FarmMembership previous = targetId == null ? null : memberships.findByFarmIdAndUserId(farm, targetId).orElse(null);
        if (command.intent() == Intent.JOIN && previous != null) throw new AppException(ErrorCode.CONFLICT,
                "This farm already has that membership; offboarded staff require an explicit rehire invitation");
        if (command.intent() == Intent.REHIRE) requireRehire(farm, command, previous);
        // Return the same timestamp precision persisted by PostgreSQL and read by invitation discovery/replay.
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        if (targetId != null) {
            invitations.expireTarget(farm, targetId, now).forEach(outbox::cancel);
            // A duplicate/unknown/ineligible target gets the same neutral, bounded reservation, never a second grant.
            if (invitations.pendingTarget(farm, targetId, now)) targetId = null;
        }
        capacity.requireIncrease(farm, 1, targetId);
        targetThrottle.requireAllowed(command.channel(), command.email() == null ? command.username() : command.email());
        String raw = command.channel() == Channel.CODE ? WorkerInvitationTokens.code() : WorkerInvitationTokens.token();
        UUID id = UUID.randomUUID();
        String recipient = targetId != null && command.channel() == Channel.EMAIL ? command.email() : null;
        var employment = employment(command);
        var invitation = new Invitation(id, farm, actor, issuer.membershipId(), origin.tokenVersion(), origin.generation(),
                issuer.version(), targetId, recipient, command.channel(), command.intent(), command.membershipId(),
                command.expectedVersion(), command.reason(), json.writeValueAsString(employment), capabilityHash(command.channel(), raw),
                "membership-invite:" + id, now.plus(TTL), "PENDING", null, key, hash, now);
        invitations.insert(invitation);
        if (recipient != null) outbox.enqueue(invitation.emailKey(), new EmailTemplateRequest(EmailTemplate.MEMBERSHIP_INVITATION,
                recipient, Locale.forLanguageTag(email.defaultLocale()), Map.of("farmName", issuer.farmName()),
                Map.of("actionUrl", email.requirePublicWebOrigin() + "/membership-invitation#token=" + raw), invitation.expiresAt()));
        audits.recordMembershipInvitation(farm, actor, id, "MEMBERSHIP_INVITED");
        return new Issued(id, command.channel(), invitation.expiresAt(), command.channel() == Channel.CODE
                ? raw.substring(0, 4) + "-" + raw.substring(4) : null);
    }

    @Transactional
    public Accepted accept(Accept request) {
        AuthenticationOrigin origin = origins.current();
        Channel channel = acceptanceChannel(request);
        String raw = channel == Channel.CODE ? WorkerInvitationTokens.normalizeCode(request.code()) : request.token().strip();
        String hash = capabilityHash(channel, raw);
        Invitation located = invitations.locate(hash).orElseThrow(this::invalid);
        if (!origin.userId().equals(located.targetId())) throw new AppException(ErrorCode.FORBIDDEN);
        invitations.lockActiveFarm(located.farmId());
        var participants = accounts.lockParticipants(List.of(origin.userId(), located.inviterId()));
        User actor = participants.get(origin.userId());
        requireActor(actor, origin);
        Invitation current = invitations.lock(located.id()).orElseThrow(this::invalid);
        if (!current.tokenHash().equals(hash) || current.channel() != channel || !origin.userId().equals(current.targetId()))
            throw new AppException(ErrorCode.FORBIDDEN);
        Instant now = Instant.now(); // after farm, ordered participant locks and invitation lock
        if ("ACCEPTED".equals(current.status())) {
            if (!current.createdAt().plus(REPLAY).isAfter(now)) throw new AppException(ErrorCode.IDEMPOTENCY_REPLAY_EXPIRED);
            sessions.require(current.farmId(), origin);
            return new Accepted(current.farmId(), current.acceptedMembershipId());
        }
        if (!"PENDING".equals(current.status()) || !current.expiresAt().isAfter(now)) throw invalid();
        if (!invitations.validIssuer(current.id())) throw new AppException(ErrorCode.FORBIDDEN);
        if (channel == Channel.EMAIL && (actor.getEmail() == null || !actor.getEmail().equalsIgnoreCase(current.targetEmail())))
            throw new AppException(ErrorCode.FORBIDDEN);
        // A reserved seat avoids another capacity increment, not lifecycle write admission.
        lifecycle.requireWriteAdmission(current.farmId());
        Employment employment = json.readValue(current.employmentJson(), Employment.class);
        requireBarns(current.farmId(), employment.barnIds());
        capacity.requireIncrease(current.farmId(), 0); // This unexpired reservation already holds its seat.
        FarmMembership member;
        String detail = null;
        if (current.intent() == Intent.REHIRE) {
            member = memberships.findByIdAndFarmId(current.rehireMembershipId(), current.farmId()).orElseThrow(this::invalid);
            if (!member.getUser().getId().equals(actor.getId()) || member.getFarmRole() != FarmRole.FIELD_WORKER
                    || member.getStatus() != FarmMembership.Status.DISABLED || member.getVersion() != current.expectedVersion())
                throw new AppException(ErrorCode.CONFLICT);
            detail = json.writeValueAsString(new RehireAudit(current.reason(), profiles.employmentSnapshot(member.getId())));
            member.setStatus(FarmMembership.Status.ACTIVE);
            member.setFarmDisplayName(employment.farmDisplayName());
            memberships.saveAndFlush(member);
            profiles.startEmploymentPeriod(member.getId(), employment.employmentType(), employment.startDate(), employment.endDate());
        } else {
            if (memberships.findByFarmIdAndUserId(current.farmId(), actor.getId()).isPresent()) throw new AppException(ErrorCode.CONFLICT);
            member = new FarmMembership(); member.setFarm(farms.getReferenceById(current.farmId())); member.setUser(actor);
            member.setFarmRole(FarmRole.FIELD_WORKER); member.setFarmDisplayName(employment.farmDisplayName());
            memberships.saveAndFlush(member);
            profiles.insert(current.farmId(), member.getId(), profiles.nextEmployeeCode(current.farmId()),
                    new WorkerProfile(null, null, null, null, employment.employmentType(), employment.startDate(), employment.endDate(),
                            employment.barnIds(), null, null, null));
        }
        profiles.replaceBarns(current.farmId(), member.getId(), employment.barnIds());
        sessions.require(current.farmId(), origin); // Old origins must not revive when an offboarded membership becomes ACTIVE.
        invitations.accept(current.id(), member.getId(), now);
        if (channel == Channel.EMAIL) accounts.confirmInvitedMailbox(actor);
        outbox.cancel(current.emailKey());
        scopes.touch(current.farmId(), member.getId());
        audits.recordWorkerChange(UUID.randomUUID(), current.farmId(), actor.getId(), member.getId(),
                current.intent() == Intent.REHIRE ? "REHIRE_ACCEPTED" : "JOIN_ACCEPTED", detail);
        return new Accepted(current.farmId(), member.getId());
    }

    @Transactional(readOnly = true)
    public List<Inbox> inbox() {
        AuthenticationOrigin origin = origins.current();
        return invitations.inbox(origin.userId(), Instant.now()).stream().map(row -> new Inbox(row.invitation().id(),
                row.invitation().farmId(), row.farmName(), row.invitation().channel(), row.invitation().intent(),
                row.invitation().expiresAt(), json.readValue(row.invitation().employmentJson(), Employment.class))).toList();
    }

    @Transactional
    public void revoke(UUID farm, UUID invitationId) {
        UUID actor = guard.lock(farm, true);
        Invitation invitation = invitations.lock(invitationId).filter(row -> row.farmId().equals(farm))
                .orElseThrow(() -> new AppException(ErrorCode.FORBIDDEN));
        if (invitations.terminate(invitation.id(), "REVOKED", Instant.now())) {
            outbox.cancel(invitation.emailKey());
            audits.recordMembershipInvitation(farm, actor, invitation.id(), "MEMBERSHIP_INVITE_REVOKED");
        }
    }

    @Transactional
    public void decline(UUID invitationId) {
        AuthenticationOrigin origin = origins.current();
        Invitation located = invitations.find(invitationId).orElseThrow(() -> new AppException(ErrorCode.FORBIDDEN));
        if (!origin.userId().equals(located.targetId())) throw new AppException(ErrorCode.FORBIDDEN);
        // Releasing one's own invitation does not grant access to a suspended/closed farm.
        invitations.lockFarmForRelease(located.farmId());
        requireActor(accounts.lockParticipants(List.of(origin.userId())).get(origin.userId()), origin);
        Invitation current = invitations.lock(invitationId).orElseThrow(() -> new AppException(ErrorCode.FORBIDDEN));
        if (!origin.userId().equals(current.targetId())) throw new AppException(ErrorCode.FORBIDDEN);
        if (invitations.terminate(current.id(), "DECLINED", Instant.now())) {
            outbox.cancel(current.emailKey());
            audits.recordMembershipInvitation(current.farmId(), origin.userId(), current.id(), "MEMBERSHIP_INVITE_DECLINED");
        }
    }

    @Scheduled(fixedDelayString = "${app.farm.existing-invitation-cleanup-delay:PT1H}")
    @Transactional
    public void cleanupExpired() {
        Instant now = Instant.now();
        for (Invitation invitation : invitations.lockExpired(now)) {
            outbox.cancel(invitation.emailKey());
            invitations.terminate(invitation.id(), "EXPIRED", now);
        }
    }

    private Issue normalize(Issue request) {
        if (request == null || request.channel() == null || request.intent() == null) throw invalid();
        String targetEmail = text(request.email(), 150), username = text(request.username(), 50);
        if (request.channel() == Channel.EMAIL ? targetEmail == null || username != null : username == null || targetEmail != null)
            throw invalid();
        if (targetEmail != null) targetEmail = targetEmail.toLowerCase(Locale.ROOT);
        String reason = text(request.reason(), 500);
        if (request.intent() == Intent.JOIN && (request.membershipId() != null || request.expectedVersion() != null || reason != null))
            throw invalid();
        if (request.intent() == Intent.REHIRE && (request.membershipId() == null || request.expectedVersion() == null
                || request.expectedVersion() < 0 || reason == null || request.startDate() == null)) throw invalid();
        if (request.endDate() != null && request.startDate() != null && request.endDate().isBefore(request.startDate())) throw invalid();
        List<UUID> barns = request.barnIds() == null ? List.of() : List.copyOf(request.barnIds());
        if (barns.size() > 50 || barns.stream().distinct().count() != barns.size()) throw invalid();
        String alias = request.farmDisplayName() == null ? null : new UpdateProfileRequest(request.farmDisplayName()).displayName();
        return new Issue(request.channel(), request.intent(), targetEmail, username, request.membershipId(), request.expectedVersion(),
                reason, alias, request.employmentType() == null ? EmploymentType.PERMANENT : request.employmentType(),
                request.startDate(), request.endDate(), barns);
    }

    private void requireRehire(UUID farm, Issue request, FarmMembership member) {
        if (member == null || !member.getFarm().getId().equals(farm) || !member.getId().equals(request.membershipId())
                || member.getFarmRole() != FarmRole.FIELD_WORKER || member.getStatus() != FarmMembership.Status.DISABLED
                || member.getVersion() != request.expectedVersion()) throw new AppException(ErrorCode.CONFLICT);
    }
    private Employment employment(Issue request) {
        return new Employment(request.farmDisplayName(), request.employmentType(), request.startDate(), request.endDate(), request.barnIds());
    }
    private void requireBarns(UUID farm, List<UUID> barns) {
        if (barns == null || !profiles.barnsBelongToFarm(farm, barns)) throw new AppException(ErrorCode.FORBIDDEN);
    }
    private void requireActor(User user, AuthenticationOrigin origin) {
        if (user == null || !user.isEnabled() || !user.isEmailVerified() || user.getTokenVersion() != origin.tokenVersion())
            throw new AppException(ErrorCode.UNAUTHORIZED);
        if (user.getPlatformRole() != null) throw new AppException(ErrorCode.FORBIDDEN);
    }
    private Channel acceptanceChannel(Accept request) {
        if (request == null || (request.token() == null) == (request.code() == null)) throw invalid();
        if (request.token() != null && (request.token().isBlank() || request.token().length() > 256)) throw invalid();
        if (request.code() != null && request.code().length() > 20) throw invalid();
        return request.code() == null ? Channel.EMAIL : Channel.CODE;
    }
    private String capabilityHash(Channel channel, String raw) { return WorkerInvitationTokens.hash("membership-join:" + channel.name() + ":" + raw); }
    private String text(String value, int limit) {
        String normalized = value == null ? null : value.strip();
        if (normalized != null && (normalized.isEmpty() || normalized.length() > limit
                || normalized.codePoints().anyMatch(Character::isISOControl))) throw invalid();
        return normalized;
    }
    private AppException invalid() { return new AppException(ErrorCode.INVALID_INPUT, "Invalid membership invitation"); }
    private record RehireAudit(String reason, FarmWorkerProfileRepository.EmploymentSnapshot previous) { }
}
