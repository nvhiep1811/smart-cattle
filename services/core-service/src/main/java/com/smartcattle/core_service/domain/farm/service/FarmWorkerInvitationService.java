package com.smartcattle.core_service.domain.farm.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.api.AuthWorkerAccounts;
import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.domain.farm.dto.FarmWorkerDtos.Activation;
import com.smartcattle.core_service.domain.farm.dto.FarmWorkerDtos.ActivationCode;
import com.smartcattle.core_service.domain.farm.dto.FarmWorkerDtos.ActivationPreview;
import com.smartcattle.core_service.domain.farm.entity.FarmMembership;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import com.smartcattle.core_service.domain.farm.repository.FarmMembershipRepository;
import com.smartcattle.core_service.domain.farm.repository.FarmWorkerAuditRepository;
import com.smartcattle.core_service.domain.farm.repository.FarmWorkerInvitationRepository;
import com.smartcattle.core_service.domain.farm.spi.WorkerCapacity;
import com.smartcattle.core_service.integration.email.EmailOutboxService;
import com.smartcattle.core_service.integration.email.EmailProperties;
import com.smartcattle.core_service.integration.email.EmailTemplate;
import com.smartcattle.core_service.integration.email.EmailTemplateRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class FarmWorkerInvitationService {
    private static final Duration TOKEN_TTL = Duration.ofHours(24);
    private static final SecureRandom RANDOM = new SecureRandom();
    /** No 0/O, 1/I: codes are read aloud and typed by people who may not read Latin script well. */
    private static final String CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final int CODE_LENGTH = 8;

    private final FarmWorkerInvitationRepository invitations;
    private final FarmMembershipRepository memberships;
    private final AuthWorkerAccounts accounts;
    private final FarmCommandGuard guard;
    private final EmailOutboxService outbox;
    private final EmailProperties email;
    private final FarmWorkerAuditRepository audits;
    private final WorkerCapacity capacity;

    /**
     * Internal caller holds the authorized farm lock and admits a new reservation before account allocation.
     * Returns the code to hand over for {@link Activation#CODE}; an emailed link returns null.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public ActivationCode issue(FarmMembership membership, Activation channel) {
        if (channel == Activation.CODE) return issueCode(membership);
        enqueueInvitation(membership);
        return null;
    }

    private void enqueueInvitation(FarmMembership membership) {
        if (membership.getUser().getEmail() == null)
            throw new AppException(ErrorCode.INVALID_INPUT, "Worker has no email; use an activation code");
        String origin = requirePublicOrigin();
        String token = token();
        Instant now = Instant.now();
        UUID id = UUID.randomUUID();
        String emailKey = "worker-invite:" + id;
        FarmWorkerInvitationRepository.Invitation invitation = new FarmWorkerInvitationRepository.Invitation(
                id, membership.getFarm().getId(), membership.getId(), membership.getUser().getId(),
                hash(token), now.plus(TOKEN_TTL), emailKey, now, Activation.EMAIL.name());
        invitations.insert(invitation);
        outbox.enqueue(emailKey, new EmailTemplateRequest(EmailTemplate.WORKER_INVITATION,
                membership.getUser().getEmail(), Locale.forLanguageTag(email.defaultLocale()),
                Map.of("farmName", membership.getFarm().getName()),
                Map.of("actionUrl", origin + "/worker-invitation#token=" + token), invitation.tokenExpiresAt()));
    }

    private ActivationCode issueCode(FarmMembership membership) {
        String origin = requirePublicOrigin();
        String code = code();
        Instant now = Instant.now();
        UUID id = UUID.randomUUID();
        FarmWorkerInvitationRepository.Invitation invitation = new FarmWorkerInvitationRepository.Invitation(
                id, membership.getFarm().getId(), membership.getId(), membership.getUser().getId(),
                codeHash(code), now.plus(TOKEN_TTL), "worker-code:" + id, now, Activation.CODE.name());
        invitations.insert(invitation);
        return new ActivationCode(code.substring(0, 4) + "-" + code.substring(4), invitation.tokenExpiresAt(),
                origin + "/worker-invitation#code=" + code);
    }

    /** Replaces any pending invitation (link or code) with a new code. */
    @Transactional
    public ActivationCode rotateCode(UUID farmId, UUID membershipId) {
        UUID actorId = guard.lock(farmId, true);
        FarmMembership membership = pendingWorker(farmId, membershipId);
        replacePending(farmId, membership);
        ActivationCode code = issueCode(membership);
        audits.recordWorkerChange(UUID.randomUUID(), farmId, actorId, membershipId, "ACTIVATION_CODE", null);
        return code;
    }

    /** Caller holds the farm lock: used when a worker leaves, so no link or code can still activate them. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void revokePending(UUID farmId, UUID membershipId) {
        FarmWorkerInvitationRepository.Invitation previous = invitations.lockPendingByMembership(farmId, membershipId);
        if (previous == null) return;
        outbox.cancel(previous.emailKey());
        invitations.revoke(previous.id(), Instant.now());
    }

    @Transactional
    public void resend(UUID farmId, UUID membershipId) {
        UUID actorId = guard.lock(farmId, true);
        FarmMembership membership = pendingWorker(farmId, membershipId);
        if (membership.getUser().getEmail() == null)
            throw new AppException(ErrorCode.INVALID_INPUT, "Worker has no email; use an activation code");
        replacePending(farmId, membership);
        enqueueInvitation(membership);
        audits.recordInvitationResend(UUID.randomUUID(), farmId, actorId, membershipId);
    }

    private FarmMembership pendingWorker(UUID farmId, UUID membershipId) {
        FarmMembership membership = memberships.findByIdAndFarmId(membershipId, farmId)
                .filter(row -> row.getFarmRole() == FarmRole.FIELD_WORKER)
                .orElseThrow(() -> new AppException(ErrorCode.USER_NOT_FOUND));
        User worker = accounts.lock(membership.getUser().getId())
                .orElseThrow(() -> new AppException(ErrorCode.USER_NOT_FOUND));
        if (worker.isEnabled() || worker.isEmailVerified() || membership.getStatus() != FarmMembership.Status.ACTIVE)
            throw new AppException(ErrorCode.CONFLICT);
        return membership;
    }

    /** An unexpired pending invitation already holds the seat; an expired one is a positive increase. */
    private void replacePending(UUID farmId, FarmMembership membership) {
        FarmWorkerInvitationRepository.Invitation previous = invitations.lockPendingByMembership(farmId, membership.getId());
        Instant now = Instant.now(); // after all waits
        boolean reserved = previous != null && previous.userId().equals(membership.getUser().getId())
                && previous.tokenExpiresAt().isAfter(now);
        capacity.requireIncrease(farmId, reserved ? 0 : 1);
        if (previous != null) {
            outbox.cancel(previous.emailKey());
            invitations.revoke(previous.id(), now);
        }
    }

    /** What the set-password screen shows before the worker types a password. Codes only, never email links. */
    @Transactional(readOnly = true)
    public ActivationPreview preview(String rawCode) {
        String code = normalizeCode(rawCode);
        FarmWorkerInvitationRepository.Invitation invitation = invitations.findPendingByTokenHash(codeHash(code));
        if (invitation == null || !Activation.CODE.name().equals(invitation.channel())
                || !invitation.tokenExpiresAt().isAfter(Instant.now()))
            throw new AppException(ErrorCode.INVALID_INPUT, "Invalid activation code");
        FarmMembership membership = memberships.findByIdAndFarmId(invitation.membershipId(), invitation.farmId())
                .filter(row -> row.getStatus() == FarmMembership.Status.ACTIVE)
                .orElseThrow(() -> new AppException(ErrorCode.INVALID_INPUT, "Invalid activation code"));
        User worker = membership.getUser();
        String employeeCode = invitations.findEmployeeCode(membership.getId());
        return new ActivationPreview(membership.getFarm().getName(), worker.getDisplayName(), worker.getUsername(),
                employeeCode, invitation.tokenExpiresAt());
    }

    @Transactional
    public void acceptCode(String rawCode, String password) {
        accounts.validateInvitationPassword(password);
        accept(codeHash(normalizeCode(rawCode)), password, Activation.CODE);
    }

    @Transactional
    public void accept(String rawToken, String password) {
        accounts.validateInvitationPassword(password);
        if (rawToken == null || rawToken.isBlank() || rawToken.length() > 256)
            throw new AppException(ErrorCode.INVALID_INPUT, "Invalid invitation token");
        accept(hash(rawToken.trim()), password, Activation.EMAIL);
    }

    /**
     * Activation marks the account verified even without an email: email_verified is the "activated" gate used by
     * login, attachments and vaccination sessions.
     */
    private void accept(String tokenHash, String password, Activation channel) {
        FarmWorkerInvitationRepository.Invitation located = invitations.findPendingByTokenHash(tokenHash);
        if (located == null || !channel.name().equals(located.channel()))
            throw new AppException(ErrorCode.INVALID_INPUT, "Invalid invitation token");
        // Global enablement can affect legacy multi-farm accounts: all farms (ordered) -> user -> invitation -> outbox.
        // A public token is not an owner session: never call the owner-only guard here.
        var workerFarms = capacity.lockAccountFarms(located.userId(), located.farmId());
        if (!workerFarms.contains(located.farmId())) throw new AppException(ErrorCode.INVALID_INPUT, "Invalid invitation token");
        FarmMembership membership = memberships.findByIdAndFarmId(located.membershipId(), located.farmId())
                .filter(row -> row.getFarmRole() == FarmRole.FIELD_WORKER
                        && row.getStatus() == FarmMembership.Status.ACTIVE)
                .orElseThrow(() -> new AppException(ErrorCode.INVALID_INPUT, "Invalid invitation token"));
        User worker = accounts.lock(located.userId())
                .orElseThrow(() -> new AppException(ErrorCode.INVALID_INPUT, "Invalid invitation token"));
        FarmWorkerInvitationRepository.Invitation invitation = invitations.lockPendingByTokenHash(tokenHash);
        Instant now = Instant.now();
        if (invitation == null || !invitation.id().equals(located.id())
                || !invitation.farmId().equals(located.farmId())
                || !invitation.membershipId().equals(membership.getId())
                || !invitation.userId().equals(worker.getId()) || !invitation.tokenExpiresAt().isAfter(now))
            throw new AppException(ErrorCode.INVALID_INPUT, "Invalid invitation token");
        if (!worker.getId().equals(membership.getUser().getId()) || worker.isEnabled() || worker.isEmailVerified())
            throw new AppException(ErrorCode.INVALID_INPUT, "Invalid invitation token");
        for (UUID farm : workerFarms) {
            capacity.requireAccountEnable(farm, worker.getId(), now);
        }
        accounts.activateInvited(worker, password);
        invitations.markAccepted(invitation.id(), now);
        outbox.cancel(invitation.emailKey());
        audits.recordInvitationAccept(UUID.randomUUID(), invitation.farmId(), worker.getId(), invitation.membershipId());
    }

    @Scheduled(fixedDelayString = "${app.email.worker-invitation-cleanup-delay:PT1H}")
    @Transactional
    public void cleanupExpired() {
        // Release-only: invitation -> outbox, never farm/user locks, so a batch cannot invert acceptance order.
        Instant now = Instant.now();
        for (FarmWorkerInvitationRepository.Invitation invitation : invitations.lockExpired(now, 100)) {
            outbox.cancel(invitation.emailKey());
            invitations.revoke(invitation.id(), now);
        }
    }

    private String requirePublicOrigin() {
        return email.requirePublicWebOrigin();
    }

    private static String token() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String code() {
        StringBuilder code = new StringBuilder(CODE_LENGTH);
        for (int i = 0; i < CODE_LENGTH; i++) code.append(CODE_ALPHABET.charAt(RANDOM.nextInt(CODE_ALPHABET.length())));
        return code.toString();
    }

    /** Forgiving about case, spaces and the dash the owner sees; strict about everything else. */
    private static String normalizeCode(String raw) {
        String code = raw == null ? "" : raw.replaceAll("[\\s-]", "").toUpperCase(Locale.ROOT);
        if (!code.matches("[" + CODE_ALPHABET + "]{" + CODE_LENGTH + "}"))
            throw new AppException(ErrorCode.INVALID_INPUT, "Invalid activation code");
        return code;
    }

    /** Domain-separated from link tokens so a code can never be replayed as a link token or vice versa. */
    private static String codeHash(String code) {
        return hash("worker-code:" + code);
    }

    private static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is unavailable");
        }
    }
}
