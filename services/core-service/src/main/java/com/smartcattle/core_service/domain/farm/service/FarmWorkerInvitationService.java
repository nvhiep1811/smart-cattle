package com.smartcattle.core_service.domain.farm.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.PasswordService;
import com.smartcattle.core_service.domain.cattle.service.CattleCommandGuard;
import com.smartcattle.core_service.domain.farm.entity.FarmMembership;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import com.smartcattle.core_service.domain.farm.repository.FarmMembershipRepository;
import com.smartcattle.core_service.domain.farm.repository.FarmWorkerInvitationRepository;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.Capacity;
import com.smartcattle.core_service.domain.subscription.entitlement.SubscriptionFeatureGuard;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementUsageRepository;
import com.smartcattle.core_service.integration.email.EmailOutboxService;
import com.smartcattle.core_service.integration.email.EmailProperties;
import com.smartcattle.core_service.integration.email.EmailTemplate;
import com.smartcattle.core_service.integration.email.EmailTemplateRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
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

    private final FarmWorkerInvitationRepository invitations;
    private final FarmMembershipRepository memberships;
    private final UserRepository users;
    private final PasswordService passwords;
    private final CattleCommandGuard guard;
    private final EmailOutboxService outbox;
    private final EmailProperties email;
    private final JdbcTemplate jdbc;
    private final SubscriptionFeatureGuard features;
    private final EntitlementUsageRepository usage;

    /** Internal caller holds the authorized farm lock and admits a new reservation before account allocation. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void issue(FarmMembership membership) {
        enqueueInvitation(membership);
    }

    private void enqueueInvitation(FarmMembership membership) {
        String origin = requirePublicOrigin();
        String token = token();
        Instant now = Instant.now();
        UUID id = UUID.randomUUID();
        String emailKey = "worker-invite:" + id;
        FarmWorkerInvitationRepository.Invitation invitation = new FarmWorkerInvitationRepository.Invitation(
                id, membership.getFarm().getId(), membership.getId(), membership.getUser().getId(),
                hash(token), now.plus(TOKEN_TTL), emailKey, now);
        invitations.insert(invitation);
        outbox.enqueue(emailKey, new EmailTemplateRequest(EmailTemplate.WORKER_INVITATION,
                membership.getUser().getEmail(), Locale.forLanguageTag(email.defaultLocale()),
                Map.of("farmName", membership.getFarm().getName()),
                Map.of("actionUrl", origin + "/worker-invitation#token=" + token), invitation.tokenExpiresAt()));
    }

    @Transactional
    public void resend(UUID farmId, UUID membershipId) {
        UUID actorId = guard.lock(farmId, true);
        FarmMembership membership = memberships.findByIdAndFarmId(membershipId, farmId)
                .filter(row -> row.getFarmRole() == FarmRole.FIELD_WORKER)
                .orElseThrow(() -> new AppException(ErrorCode.USER_NOT_FOUND));
        User worker = users.findByIdForUpdate(membership.getUser().getId())
                .orElseThrow(() -> new AppException(ErrorCode.USER_NOT_FOUND));
        if (worker.isEnabled() || worker.isEmailVerified() || membership.getStatus() != FarmMembership.Status.ACTIVE)
            throw new AppException(ErrorCode.CONFLICT);
        FarmWorkerInvitationRepository.Invitation previous = invitations.lockPendingByMembership(farmId, membershipId);
        Instant now = Instant.now(); // after all waits; an expired reservation is a positive increase
        boolean reserved = previous != null && previous.userId().equals(worker.getId())
                && previous.tokenExpiresAt().isAfter(now);
        features.requireIncrease(farmId, Capacity.WORKER_SEATS, reserved ? 0 : 1);
        if (previous != null) {
            outbox.cancel(previous.emailKey());
            invitations.revoke(previous.id(), now);
        }
        enqueueInvitation(membership);
        jdbc.update("""
                INSERT INTO operations_audit_logs(id,farm_id,actor_id,action,source_type,source_id,detail)
                VALUES (?,?,?,'INVITATION_RESEND','FARM_MEMBERSHIP',?,NULL)
                """, UUID.randomUUID(), farmId, actorId, membershipId);
    }

    @Transactional
    public void accept(String rawToken, String password) {
        passwords.validateNewPassword(password);
        if (rawToken == null || rawToken.isBlank() || rawToken.length() > 256)
            throw new AppException(ErrorCode.INVALID_INPUT, "Invalid invitation token");
        String tokenHash = hash(rawToken.trim());
        FarmWorkerInvitationRepository.Invitation located = invitations.findPendingByTokenHash(tokenHash);
        if (located == null)
            throw new AppException(ErrorCode.INVALID_INPUT, "Invalid invitation token");
        // Global enablement can affect legacy multi-farm accounts: all farms (ordered) -> user -> invitation -> outbox.
        // A public token is not an owner session: never call the owner-only guard here.
        var workerFarms = usage.lockWorkerFarms(located.userId(), located.farmId());
        if (!workerFarms.contains(located.farmId())) throw new AppException(ErrorCode.INVALID_INPUT, "Invalid invitation token");
        FarmMembership membership = memberships.findByIdAndFarmId(located.membershipId(), located.farmId())
                .filter(row -> row.getFarmRole() == FarmRole.FIELD_WORKER
                        && row.getStatus() == FarmMembership.Status.ACTIVE)
                .orElseThrow(() -> new AppException(ErrorCode.INVALID_INPUT, "Invalid invitation token"));
        User worker = users.findByIdForUpdate(located.userId())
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
            features.requireIncrease(farm, Capacity.WORKER_SEATS, usage.workerSeatIncreaseOnAccountEnable(farm, worker.getId(), now));
        }
        worker.setPassword(passwords.encode(password));
        worker.setEnabled(true);
        worker.setEmailVerified(true);
        users.saveAndFlush(worker);
        invitations.markAccepted(invitation.id(), now);
        outbox.cancel(invitation.emailKey());
        jdbc.update("""
                INSERT INTO operations_audit_logs(id,farm_id,actor_id,action,source_type,source_id,detail)
                VALUES (?,?,?,'INVITATION_ACCEPT','FARM_MEMBERSHIP',?,NULL)
                """, UUID.randomUUID(), invitation.farmId(), worker.getId(), invitation.membershipId());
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
        String origin = email.publicWebOrigin();
        if (!origin.matches("https://[^/]+(:[0-9]+)?") && !origin.matches("http://localhost(:[0-9]+)?"))
            throw new AppException(ErrorCode.SERVICE_UNAVAILABLE, "Worker invitation origin is not configured");
        return origin;
    }

    private static String token() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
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
