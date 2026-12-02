package com.smartcattle.core_service.integration.farm;

import com.smartcattle.core_service.domain.auth.service.UserAccountProvisioning;
import com.smartcattle.core_service.domain.subscription.entitlement.SubscriptionWorkerCapacity;
import jakarta.persistence.EntityManager;
import com.smartcattle.core_service.common.time.BusinessClock;
import com.smartcattle.core_service.domain.farm.api.MembershipSessionAccess;
import com.smartcattle.core_service.domain.farm.spi.WorkerTaskHandover;
import com.smartcattle.core_service.domain.farm.spi.FarmSubscriptionAccess;
import com.smartcattle.core_service.domain.farm.repository.FarmWorkerProfileRepository;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.tenant.TenantAccessPolicy;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.repository.MailboxProofRepository;
import com.smartcattle.core_service.domain.auth.service.PasswordService;
import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.domain.farm.dto.FarmWorkerDtos.ProfileRequest;
import com.smartcattle.core_service.domain.farm.dto.FarmWorkerDtos.WorkerView;
import com.smartcattle.core_service.domain.farm.dto.FarmWorkerDtos.StatusRequest;
import com.smartcattle.core_service.domain.farm.entity.Farm;
import com.smartcattle.core_service.domain.farm.entity.FarmMembership;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import com.smartcattle.core_service.domain.farm.repository.FarmMembershipRepository;
import com.smartcattle.core_service.domain.farm.repository.FarmWorkerAuditRepository;
import com.smartcattle.core_service.domain.farm.repository.FarmWorkerInvitationRepository;
import com.smartcattle.core_service.domain.farm.repository.FarmWorkerInvitationRepository.Invitation;
import com.smartcattle.core_service.domain.farm.service.FarmWorkerInvitationService;
import com.smartcattle.core_service.domain.farm.service.FarmWorkerService;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.Capacity;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementUsageRepository;
import com.smartcattle.core_service.domain.subscription.entitlement.SubscriptionFeatureGuard;
import com.smartcattle.core_service.domain.sync.scope.SyncScopeVersionService;
import com.smartcattle.core_service.integration.email.EmailOutboxService;
import com.smartcattle.core_service.integration.email.EmailProperties;
import com.smartcattle.core_service.integration.email.EmailTemplateRequest;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Real audit SQL below real service decisions; no email delivery or database connection. */
class FarmDiagnosisRemainingSqlExtractionFarmTest {
    private static final UUID FARM = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID OWNER = UUID.fromString("00000000-0000-0000-0000-000000000002");
    private static final UUID WORKER = UUID.fromString("00000000-0000-0000-0000-000000000003");
    private static final UUID MEMBER = UUID.fromString("00000000-0000-0000-0000-000000000004");
    private static final String CHANGE_SQL = """
            insert into operations_audit_logs(id,farm_id,actor_id,action,source_type,source_id,detail)
            values (?,?,?,?,'FARM_MEMBERSHIP',?,?)
            """;
    private static final String RESEND_SQL = """
            INSERT INTO operations_audit_logs(id,farm_id,actor_id,action,source_type,source_id,detail)
            VALUES (?,?,?,'INVITATION_RESEND','FARM_MEMBERSHIP',?,NULL)
            """;
    private static final String ACCEPT_SQL = """
            INSERT INTO operations_audit_logs(id,farm_id,actor_id,action,source_type,source_id,detail)
            VALUES (?,?,?,'INVITATION_ACCEPT','FARM_MEMBERSHIP',?,NULL)
            """;
    private final RecordingJdbc jdbc = spy(new RecordingJdbc());
    private final TenantAccessPolicy access = mock(TenantAccessPolicy.class);
    private final FarmCommandGuard guard = mock(FarmCommandGuard.class);
    private final UserRepository users = mock(UserRepository.class);
    private final FarmMembershipRepository memberships = mock(FarmMembershipRepository.class);
    private final PasswordService passwords = mock(PasswordService.class);
    private final SyncScopeVersionService scopes = mock(SyncScopeVersionService.class);
    private final FarmWorkerInvitationRepository invitations = mock(FarmWorkerInvitationRepository.class);
    private final SubscriptionFeatureGuard features = mock(SubscriptionFeatureGuard.class);
    private final EntitlementUsageRepository usage = mock(EntitlementUsageRepository.class);
    private final FarmWorkerProfileRepository profiles = mock(FarmWorkerProfileRepository.class);
    private final WorkerTaskHandover handover = mock(WorkerTaskHandover.class);
    private final MembershipSessionAccess sessions = mock(MembershipSessionAccess.class);
    private final BusinessClock clock = mock(BusinessClock.class);
    private final EntityManager entities = mock(EntityManager.class);
    private FarmMembership current;
    private final EmailOutboxService outbox = mock(EmailOutboxService.class);

    @Test void auditQueriesPreserveLiteralActionsNullDetailAndArgumentOrder() {
        UUID audit = UUID.randomUUID();
        FarmWorkerAuditRepository repository = new FarmWorkerAuditRepository(jdbc);
        repository.recordWorkerChange(audit, FARM, OWNER, MEMBER, "CREATE", null);
        repository.recordInvitationResend(audit, FARM, OWNER, MEMBER);
        repository.recordInvitationAccept(audit, FARM, WORKER, MEMBER);

        assertThat(jdbc.calls).containsExactly(
                new SqlCall(CHANGE_SQL, Arrays.asList(audit, FARM, OWNER, "CREATE", MEMBER, null)),
                new SqlCall(RESEND_SQL, List.of(audit, FARM, OWNER, MEMBER)),
                new SqlCall(ACCEPT_SQL, List.of(audit, FARM, WORKER, MEMBER)));
    }

    @Test void profileAuditRemainsAfterFlushWithOwnerActorAndOriginalDetail() {
        FarmMembership membership = membership(false);
        membership.setFarmDisplayName("Old alias");
        when(guard.lock(FARM, true)).thenReturn(OWNER);
        when(memberships.findByIdAndFarmId(MEMBER, FARM)).thenReturn(Optional.of(membership));

        var response = workers().updateProfile(FARM, MEMBER, new ProfileRequest("New alias", 0));

        assertThat(response.farmDisplayName()).isEqualTo("New alias");
        assertChange("UPDATE_PROFILE", "farmDisplayName: [Old alias] -> [New alias]");
        var order = inOrder(guard, memberships, jdbc);
        order.verify(guard).lock(FARM, true);
        order.verify(memberships).findByIdAndFarmId(MEMBER, FARM);
        order.verify(memberships).saveAndFlush(membership);
        order.verify(jdbc).update(eq(CHANGE_SQL), any(UUID.class), eq(FARM), eq(OWNER),
                eq("UPDATE_PROFILE"), eq(MEMBER), eq("farmDisplayName: [Old alias] -> [New alias]"));
        verifyNoInteractions(scopes);
    }

    @Test void unchangedProfileAndStaleVersionNeverEmitAudit() {
        FarmMembership membership = membership(false);
        when(guard.lock(FARM, true)).thenReturn(OWNER);
        when(memberships.findByIdAndFarmId(MEMBER, FARM)).thenReturn(Optional.of(membership));
        workers().updateProfile(FARM, MEMBER, new ProfileRequest(null, 0));
        assertThatThrownBy(() -> workers().updateProfile(FARM, MEMBER, new ProfileRequest("Alias", 1)))
                .isInstanceOf(AppException.class)
                .satisfies(error -> assertThat(((AppException) error).getErrorCode()).isEqualTo(ErrorCode.CONFLICT));
        assertThat(jdbc.calls).isEmpty();
    }

    @Test void disableFlushesAndInvalidatesScopeBeforeAudit() {
        FarmMembership membership = membership(true);
        when(guard.lock(FARM, true)).thenReturn(OWNER);
        when(memberships.findByIdAndFarmId(MEMBER, FARM)).thenReturn(Optional.of(membership));

        assertThat(workers().changeStatus(FARM, MEMBER, new StatusRequest(false, 0L)).status())
                .isEqualTo(FarmMembership.Status.DISABLED);

        assertChange("DISABLE", "ACTIVE -> DISABLED");
        var order = inOrder(memberships, scopes, jdbc);
        order.verify(memberships).findByIdAndFarmId(MEMBER, FARM);
        order.verify(memberships).saveAndFlush(membership);
        order.verify(scopes).touch(FARM, MEMBER);
        order.verify(jdbc).update(eq(CHANGE_SQL), any(UUID.class), eq(FARM), eq(OWNER),
                eq("DISABLE"), eq(MEMBER), eq("ACTIVE -> DISABLED"));
        verifyNoInteractions(features, usage);
    }

    @Test void resendCancelsAndRevokesOldTokenBeforeEnqueueAndOwnerAudit() {
        FarmMembership membership = membership(false);
        Invitation previous = invitation("old-hash");
        when(guard.lock(FARM, true)).thenReturn(OWNER);
        when(memberships.findByIdAndFarmId(MEMBER, FARM)).thenReturn(Optional.of(membership));
        when(users.findByIdForUpdate(WORKER)).thenReturn(Optional.of(membership.getUser()));
        when(invitations.lockPendingByMembership(FARM, MEMBER)).thenReturn(previous);

        invitationService().resend(FARM, MEMBER);

        var order = inOrder(guard, memberships, users, invitations, features, outbox, jdbc);
        order.verify(guard).lock(FARM, true);
        order.verify(memberships).findByIdAndFarmId(MEMBER, FARM);
        order.verify(users).findByIdForUpdate(WORKER);
        order.verify(invitations).lockPendingByMembership(FARM, MEMBER);
        order.verify(features).requireIncrease(FARM, Capacity.WORKER_SEATS, 0);
        order.verify(outbox).cancel(previous.emailKey());
        order.verify(invitations).revoke(eq(previous.id()), any(Instant.class));
        order.verify(invitations).insert(any(Invitation.class));
        order.verify(outbox).enqueue(any(String.class), any(EmailTemplateRequest.class));
        order.verify(jdbc).update(eq(RESEND_SQL), any(UUID.class), eq(FARM), eq(OWNER), eq(MEMBER));
        assertThat(jdbc.calls.getFirst().args().subList(1, 4)).containsExactly(FARM, OWNER, MEMBER);
    }

    @Test void publicAcceptanceKeepsCrossFarmLocksNoOwnerGuardAndWorkerAuditLast() throws Exception {
        FarmMembership membership = membership(false);
        String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest("token".getBytes(StandardCharsets.UTF_8)));
        Invitation invitation = invitation(hash);
        UUID otherFarm = UUID.randomUUID();
        when(invitations.findPendingByTokenHash(hash)).thenReturn(invitation);
        when(usage.lockWorkerFarms(WORKER, FARM)).thenReturn(List.of(otherFarm, FARM));
        when(memberships.findByIdAndFarmId(MEMBER, FARM)).thenReturn(Optional.of(membership));
        when(users.findByIdForUpdate(WORKER)).thenReturn(Optional.of(membership.getUser()));
        when(invitations.lockPendingByTokenHash(hash)).thenReturn(invitation);
        when(passwords.encode("new-password")).thenReturn("encoded");

        invitationService().accept(" token ", "new-password");

        assertThat(membership.getUser().isEnabled()).isTrue();
        assertThat(membership.getUser().isEmailVerified()).isTrue();
        assertThat(membership.getUser().getPassword()).isEqualTo("encoded");
        var order = inOrder(passwords, invitations, usage, memberships, users, features, outbox, jdbc);
        order.verify(passwords).validateNewPassword("new-password");
        order.verify(invitations).findPendingByTokenHash(hash);
        order.verify(usage).lockWorkerFarms(WORKER, FARM);
        order.verify(memberships).findByIdAndFarmId(MEMBER, FARM);
        order.verify(users).findByIdForUpdate(WORKER);
        order.verify(invitations).lockPendingByTokenHash(hash);
        order.verify(usage).workerSeatIncreaseOnAccountEnable(eq(otherFarm), eq(WORKER), any(Instant.class));
        order.verify(features).requireIncrease(otherFarm, Capacity.WORKER_SEATS, 0);
        order.verify(usage).workerSeatIncreaseOnAccountEnable(eq(FARM), eq(WORKER), any(Instant.class));
        order.verify(features).requireIncrease(FARM, Capacity.WORKER_SEATS, 0);
        order.verify(passwords).encode("new-password");
        order.verify(users).saveAndFlush(membership.getUser());
        order.verify(invitations).markAccepted(eq(invitation.id()), any(Instant.class));
        order.verify(outbox).cancel(invitation.emailKey());
        order.verify(jdbc).update(eq(ACCEPT_SQL), any(UUID.class), eq(FARM), eq(WORKER), eq(MEMBER));
        verifyNoInteractions(guard);
    }

    @Test void invitationTerminalWritesKeepPendingAtomicPredicateAndTimestampBindings() {
        Instant now = Instant.parse("2026-10-13T00:00:00Z");
        UUID invitation = UUID.randomUUID();
        FarmWorkerInvitationRepository repository = new FarmWorkerInvitationRepository(jdbc);
        repository.markAccepted(invitation, now);
        repository.revoke(invitation, now);
        assertThat(jdbc.calls).containsExactly(
                new SqlCall("UPDATE farm_worker_invitations SET status='ACCEPTED',updated_at=? WHERE id=? AND status='PENDING'",
                        List.of(Timestamp.from(now), invitation)),
                new SqlCall("UPDATE farm_worker_invitations SET status='REVOKED',updated_at=? WHERE id=? AND status='PENDING'",
                        List.of(Timestamp.from(now), invitation)));
    }

    private void assertChange(String action, String detail) {
        assertThat(jdbc.calls).hasSize(1);
        SqlCall call = jdbc.calls.getFirst();
        assertThat(call.sql()).isEqualTo(CHANGE_SQL);
        assertThat(call.args().getFirst()).isInstanceOf(UUID.class);
        assertThat(call.args().subList(1, 6)).containsExactly(FARM, OWNER, action, MEMBER, detail);
    }

    private FarmWorkerService workers() {
        // The returned view is read from worker profiles; project the membership the test set up.
        lenient().when(profiles.find(any(), any(), any())).thenAnswer(call -> Optional.ofNullable(current).map(m ->
                new WorkerView(m.getId(), FARM, m.getUser().getId(), m.getUser().getUsername(), m.getUser().getEmail(),
                        m.getUser().getDisplayName(), m.getFarmRole(), m.getStatus(), false, m.getVersion(), null,
                        m.getFarmDisplayName(), null, null, null, null, null, null, null, null, List.of(), null, null,
                        null, null, null, null, null)));
        return new FarmWorkerService(access, guard, new UserAccountProvisioning(users, passwords, new MailboxProofRepository(jdbc), entities), memberships, scopes,
                new FarmWorkerAuditRepository(jdbc), invitationService(), new SubscriptionWorkerCapacity(usage, features, mock(FarmSubscriptionAccess.class)),
                profiles, handover, mock(com.smartcattle.core_service.domain.farm.spi.WorkerLotHandover.class), sessions, clock, entities,
                mock(FarmSubscriptionAccess.class),
                mock(com.smartcattle.core_service.domain.auth.api.AuthWorkerPasswordResets.class),
                mock(com.smartcattle.core_service.domain.farm.api.WorkerSyncHistoryAccess.class));
    }

    private FarmWorkerInvitationService invitationService() {
        return new FarmWorkerInvitationService(invitations, memberships, new UserAccountProvisioning(users, passwords, new MailboxProofRepository(jdbc), entities), guard, outbox,
                new EmailProperties("smtp", "", "", "https://app.example.test", "vi", null),
                new FarmWorkerAuditRepository(jdbc), new SubscriptionWorkerCapacity(usage, features, mock(FarmSubscriptionAccess.class)), mock(FarmSubscriptionAccess.class));
    }

    private FarmMembership membership(boolean enabled) {
        Farm farm = new Farm(); farm.setId(FARM); farm.setName("Test farm");
        User worker = User.builder().id(WORKER).username("worker").email("worker@example.test")
                .displayName("Worker").enabled(enabled).emailVerified(enabled).build();
        FarmMembership membership = new FarmMembership();
        membership.setId(MEMBER); membership.setFarm(farm); membership.setUser(worker);
        membership.setFarmRole(FarmRole.FIELD_WORKER);
        current = membership;
        return membership;
    }

    private Invitation invitation(String hash) {
        Instant now = Instant.now();
        return new Invitation(UUID.randomUUID(), FARM, MEMBER, WORKER, hash, now.plusSeconds(3600), "invite-key", now, "EMAIL");
    }

    private record SqlCall(String sql, List<Object> args) { }

    private static class RecordingJdbc extends JdbcTemplate {
        final List<SqlCall> calls = new ArrayList<>();
        @Override public int update(String sql, Object... args) {
            calls.add(new SqlCall(sql, Arrays.asList(args)));
            return 1;
        }
    }
}
