package com.smartcattle.core_service.integration.subscription;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.catalog.dto.CatalogDtos.CreateBarnRequest;
import com.smartcattle.core_service.domain.catalog.dto.CatalogDtos.CreateBatchRequest;
import com.smartcattle.core_service.domain.catalog.dto.CatalogDtos.UpdateBarnRequest;
import com.smartcattle.core_service.domain.catalog.dto.CatalogDtos.UpdateBatchRequest;
import com.smartcattle.core_service.domain.catalog.service.CatalogService;
import com.smartcattle.core_service.domain.communication.dto.FarmChatDtos;
import com.smartcattle.core_service.domain.communication.service.FarmChatService;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.AccessChannel;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Caller;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Purpose;
import com.smartcattle.core_service.domain.attachment.api.AttachmentDtos.DraftRequest;
import com.smartcattle.core_service.domain.attachment.api.AttachmentDtos.IntentRequest;
import com.smartcattle.core_service.domain.attachment.internal.AttachmentIntentService;
import com.smartcattle.core_service.domain.farm.dto.FarmWorkerDtos.CreateRequest;
import com.smartcattle.core_service.domain.farm.service.FarmWorkerService;
import com.smartcattle.core_service.domain.farm.service.FarmWorkerInvitationService;
import com.smartcattle.core_service.domain.support.dto.SupportConversationDtos.Content;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos;
import com.smartcattle.core_service.domain.support.service.SupportConversationService;
import com.smartcattle.core_service.domain.support.service.SupportTicketService;
import com.smartcattle.core_service.domain.operations.work.WorkTaskMaterializationService;
import com.smartcattle.core_service.domain.subscription.entitlement.SubscriptionPolicyProperties;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.EnforcementMode;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase;
import com.smartcattle.core_service.testsupport.subscription.EntitlementTestFixtures;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(properties = "app.subscription.entitlements.mode=OFF")
class FarmLifecycleAdmissionIntegrationTest extends FarmLifecycleAdmissionFixture {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Override EnforcementMode expectedMode() { return EnforcementMode.OFF; }
}

@SpringBootTest(properties = "app.subscription.entitlements.mode=OBSERVE")
class FarmLifecycleObserveAdmissionIntegrationTest extends FarmLifecycleAdmissionFixture {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Override EnforcementMode expectedMode() { return EnforcementMode.OBSERVE; }
}

@SpringBootTest(properties = "app.subscription.entitlements.mode=ENFORCE")
@Import(AiMeteredAgentHttpTestDatabase.Readiness.class)
class FarmLifecycleEnforceAdmissionIntegrationTest extends FarmLifecycleAdmissionFixture {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Override EnforcementMode expectedMode() { return EnforcementMode.ENFORCE; }
}

@Transactional
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@TestPropertySource(properties = {"app.attachments.enabled=true", "app.attachments.storage-max-bytes=4294967296",
        "app.attachments.farm-storage-max-bytes=1073741824"})
abstract class FarmLifecycleAdmissionFixture {
    @Autowired FarmCommandGuard guard;
    @Autowired CatalogService catalog;
    @Autowired FarmChatService chat;
    @Autowired SupportConversationService support;
    @Autowired SupportTicketService tickets;
    @Autowired FarmWorkerService workers;
    @Autowired FarmWorkerInvitationService invitations;
    @Autowired AttachmentIntentService attachments;
    @Autowired WorkTaskMaterializationService backgroundWork;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired SubscriptionPolicyProperties policy;
    private UUID farm;
    private User owner;
    private ServletRequestAttributes request;
    private final Map<String, String> command = Map.of("name", "Updated fixture");
    abstract EnforcementMode expectedMode();

    @BeforeEach void fixture() {
        assertThat(policy.mode()).isEqualTo(expectedMode());
        String name = "gate_" + UUID.randomUUID();
        owner = users.saveAndFlush(User.builder().username(name).email(name + "@example.test").password("fixture-only").build());
        farm = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Original fixture')", farm);
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FARM_OWNER')", UUID.randomUUID(), farm, owner.getId());
        jdbc.update("""
                UPDATE onboarding_policy_cutovers SET phase='ACTIVE',cutoff_at=CURRENT_TIMESTAMP,
                    manifest_sha256=?,captured_farm_count=0,activated_at=CURRENT_TIMESTAMP WHERE singleton AND phase='LEGACY'
                """, "f".repeat(64));
        request = new ServletRequestAttributes(new MockHttpServletRequest());
        RequestContextHolder.setRequestAttributes(request);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(owner, null, List.of()));
    }

    @AfterEach void cleanupRequest() {
        SecurityContextHolder.clearContext(); RequestContextHolder.resetRequestAttributes(); request.requestCompleted();
    }

    @Test void noFreeOrPaidRightsRejectNewBusinessMutationEvenWithQuotaModeDisabledOrObserve() {
        assertThatThrownBy(() -> execute(UUID.randomUUID().toString(), new AtomicInteger()))
                .isInstanceOfSatisfying(AppException.class, failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.SUBSCRIPTION_REQUIRED));
        assertThat(jdbc.queryForObject("SELECT name FROM farms WHERE id=?", String.class, farm)).isEqualTo("Original fixture");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cattle_command_receipts WHERE farm_id=?", Integer.class, farm)).isZero();
    }

    @Test void freeAllocationAdmitsNewBusinessCommandAndExactRetryDoesNotExecuteAgain() {
        jdbc.update("INSERT INTO owner_free_allocations(owner_user_id,farm_id) VALUES (?,?)", owner.getId(), farm);
        String key = UUID.randomUUID().toString();
        AtomicInteger calls = new AtomicInteger();
        UUID first = execute(key, calls);
        assertThat(execute(key, calls)).isEqualTo(first);
        assertThat(calls.get()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT name FROM farms WHERE id=?", String.class, farm)).isEqualTo("Updated fixture");
    }

    @Test void validPaidCoverageAdmitsBusinessWithoutConsumingOwnersFreeSlot() {
        UUID plan = UUID.randomUUID(), subscription = UUID.randomUUID();
        jdbc.update("INSERT INTO service_plans(id,code,name,price,currency,billing_period_months,status) VALUES (?,?,'Paid access fixture',10000,'VND',1,'ACTIVE')",
                plan, "GATE_" + plan);
        EntitlementTestFixtures.configure(jdbc, plan);
        jdbc.update("""
                INSERT INTO farm_subscriptions(id,farm_id,service_plan_id,status,started_at,expires_at)
                VALUES (?,?,?,'ACTIVE',CURRENT_TIMESTAMP-INTERVAL '1 minute',CURRENT_TIMESTAMP+INTERVAL '1 day')
                """, subscription, farm, plan);
        jdbc.update("""
                INSERT INTO farm_entitlement_terms(id,farm_id,service_plan_id,subscription_id,effective_at,expires_at,
                    policy_snapshot,policy_revision,policy_origin)
                SELECT ?,?,p.id,?,CURRENT_TIMESTAMP-INTERVAL '1 minute',CURRENT_TIMESTAMP+INTERVAL '1 day',
                    p.entitlement_policy,p.entitlement_policy_revision,'EXPLICIT' FROM service_plans p WHERE p.id=?
                """, UUID.randomUUID(), farm, subscription, plan);
        AtomicInteger calls = new AtomicInteger();
        execute(UUID.randomUUID().toString(), calls);
        assertThat(calls.get()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM owner_free_allocations WHERE owner_user_id=?", Integer.class, owner.getId())).isZero();
    }

    @Test void readOnlyFarmStillPermitsAuthorizedHistoryReadsAndLocks() {
        assertThat(guard.authorize(farm, false)).isEqualTo(owner.getId());
        assertThat(guard.lock(farm, false)).isEqualTo(owner.getId());
    }

    @Test void acceptedStoredResponseCanReplayWithoutNewWriteAfterRightsExpire() throws Exception {
        String key = UUID.randomUUID().toString(); UUID oldResult = UUID.randomUUID();
        String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest("{\"name\":\"Updated fixture\"}".getBytes(StandardCharsets.UTF_8)));
        jdbc.update("""
                INSERT INTO cattle_command_receipts(farm_id,user_id,method,route,command_key,request_hash,response)
                VALUES (?,?,'POST','/lifecycle-fixture',?,?,?::jsonb)
                """, farm, owner.getId(), key, hash, new ObjectMapper().writeValueAsString(oldResult));
        AtomicInteger calls = new AtomicInteger();
        assertThat(execute(key, calls)).isEqualTo(oldResult);
        assertThat(calls.get()).isZero();
        assertThat(jdbc.queryForObject("SELECT name FROM farms WHERE id=?", String.class, farm)).isEqualTo("Original fixture");
    }

    @Test void pendingFarmCannotRunBusinessEvenWithOwnerMembership() {
        jdbc.update("UPDATE farms SET status='PENDING_ACTIVATION' WHERE id=?", farm);
        assertThatThrownBy(() -> execute(UUID.randomUUID().toString(), new AtomicInteger()))
                .isInstanceOfSatisfying(AppException.class, failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));
    }

    @Test void restrictedFarmCannotCreateBarnOutsideCommonReceiptGuard() {
        assertRestricted(() -> catalog.createBarn(farm, new CreateBarnRequest("New barn", 10, null, null)));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM barns WHERE farm_id=?", Integer.class, farm)).isZero();
    }

    @Test void restrictedFarmCannotUpdateBarnButCanReadIt() {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO barns(id,farm_id,name,capacity,status) VALUES (?,?,'Original barn',10,'ACTIVE')", id, farm);
        assertRestricted(() -> catalog.updateBarn(farm, id, new UpdateBarnRequest("Changed barn", null, null, null)));
        assertThat(catalog.barn(farm, id).name()).isEqualTo("Original barn");
    }

    @Test void restrictedFarmCannotCreateBatchOutsideCommonReceiptGuard() {
        assertRestricted(() -> catalog.createBatch(farm, new CreateBatchRequest("New batch", LocalDate.of(2026, 1, 1), null, null, null)));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM production_batches WHERE farm_id=?", Integer.class, farm)).isZero();
    }

    @Test void restrictedFarmCannotUpdateBatchButCanReadIt() {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO production_batches(id,farm_id,name,start_date,status) VALUES (?,?,'Original batch',DATE '2026-01-01','ACTIVE')", id, farm);
        assertRestricted(() -> catalog.updateBatch(farm, id, new UpdateBatchRequest("Changed batch", null, null, null, null)));
        assertThat(catalog.batch(farm, id).name()).isEqualTo("Original batch");
    }

    @Test void readOnlyFarmCanCreateSupportConversationReplayAndSendFollowUp() {
        String key = UUID.randomUUID().toString();
        Content request = new Content("Please help with billing");
        var first = support.create(farm, key, request);
        assertThat(support.create(farm, key, request).id()).isEqualTo(first.id());
        assertThat(support.send(farm, first.id(), UUID.randomUUID().toString(), new Content("More details")).id()).isNotNull();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM support_conversations WHERE farm_id=?", Integer.class, farm)).isEqualTo(1);
    }

    @Test void readOnlyFarmCanCreateSupportTicketWithoutUnlockingBusiness() {
        var ticket = tickets.create(farm, UUID.randomUUID().toString(), new SupportTicketDtos.CreateRequest(
                "Billing question", "Please check my payment", SupportTicketDtos.Category.BILLING, SupportTicketDtos.Priority.NORMAL));
        assertThat(tickets.get(farm, ticket.id()).id()).isEqualTo(ticket.id());
        assertRestricted(() -> catalog.createBarn(farm, new CreateBarnRequest("Still blocked", 10, null, null)));
    }

    @Test void readOnlyFarmCannotInviteNewWorkerEvenWhenQuotaEnforcementIsOff() {
        String username = "newworker_" + UUID.randomUUID().toString().replace("-", "");
        assertRestricted(() -> workers.create(farm, new CreateRequest(username, null, "New worker")));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE username=?", Integer.class, username)).isZero();
    }

    @Test void readOnlyFarmCannotReserveInternalChatAttachment() {
        UUID conversation = UUID.randomUUID();
        jdbc.update("INSERT INTO farm_chat_conversations(id,farm_id,created_by,conversation_type,title) VALUES (?,?,?,'GROUP','Fixture')",
                conversation, farm, owner.getId());
        UUID membership = jdbc.queryForObject("SELECT id FROM farm_memberships WHERE farm_id=? AND user_id=?", UUID.class, farm, owner.getId());
        jdbc.update("INSERT INTO farm_chat_members(id,conversation_id,membership_id) VALUES (?,?,?)", UUID.randomUUID(), conversation, membership);
        assertRestricted(() -> attachments.create(new Caller(owner.getId(), farm, AccessChannel.TENANT), UUID.randomUUID().toString(),
                new IntentRequest(Purpose.FARM_CHAT_MESSAGE, conversation, null, "fixture.png", "image/png", 100)));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM attachments WHERE farm_id=?", Integer.class, farm)).isZero();
    }

    @Test void readOnlyFarmCannotSendNewInternalChatMessage() {
        UUID conversation = UUID.randomUUID();
        jdbc.update("INSERT INTO farm_chat_conversations(id,farm_id,created_by,conversation_type,title) VALUES (?,?,?,'GROUP','Fixture')",
                conversation, farm, owner.getId());
        UUID membership = jdbc.queryForObject("SELECT id FROM farm_memberships WHERE farm_id=? AND user_id=?", UUID.class, farm, owner.getId());
        jdbc.update("INSERT INTO farm_chat_members(id,conversation_id,membership_id) VALUES (?,?,?)", UUID.randomUUID(), conversation, membership);
        assertRestricted(() -> chat.send(farm, conversation, UUID.randomUUID().toString(), new FarmChatDtos.MessageRequest("New message")));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_chat_messages WHERE conversation_id=?", Integer.class, conversation)).isZero();
    }

    @Test void readOnlyFarmCanReserveSupportAttachmentWithoutExternalStorageCall() {
        Caller caller = new Caller(owner.getId(), farm, AccessChannel.TENANT);
        var draft = attachments.createDraft(caller, UUID.randomUUID().toString(), new DraftRequest(Purpose.SUPPORT_TICKET_CREATE));
        var intent = attachments.create(caller, UUID.randomUUID().toString(),
                new IntentRequest(Purpose.SUPPORT_TICKET_CREATE, null, draft.id(), "support.png", "image/png", 100));
        assertThat(attachments.get(caller, intent.id()).id()).isEqualTo(intent.id());
        assertThat(attachments.cancel(caller, intent.id()).id()).isEqualTo(intent.id());
    }

    @Test void readOnlyFarmCannotRotateReservedInvitationToExtendItsLifetime() throws Exception {
        PendingWorker pending = reservedWorker(false);
        assertRestricted(() -> invitations.rotateCode(farm, pending.membership()));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_worker_invitations WHERE farm_id=?", Integer.class, farm)).isEqualTo(1);
    }

    @Test void readOnlyFarmCannotResendReservedInvitationToExtendItsLifetime() throws Exception {
        PendingWorker pending = reservedWorker(true);
        assertRestricted(() -> invitations.resend(farm, pending.membership()));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_worker_invitations WHERE farm_id=?", Integer.class, farm)).isEqualTo(1);
    }

    @Test void reservedNoEmailWorkerCanActivateWithCodeAfterPaidRightsExpire() throws Exception {
        PendingWorker pending = reservedWorker(false);
        invitations.acceptCode(pending.code(), "StrongPass!123");
        users.flush();
        assertThat(jdbc.queryForObject("SELECT enabled FROM users WHERE id=?", Boolean.class, pending.user())).isTrue();
        assertThat(jdbc.queryForObject("SELECT email FROM users WHERE id=?", String.class, pending.user())).isNull();
        assertThat(jdbc.queryForObject("SELECT status FROM farm_worker_invitations WHERE membership_id=?", String.class, pending.membership()))
                .isEqualTo("ACCEPTED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM account_mailbox_proofs WHERE user_id=?", Integer.class, pending.user())).isZero();
    }

    private record PendingWorker(UUID user, UUID membership, String code) { }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void backgroundMaterializationSkipsReadOnlyAndCommitsWithoutRollbackOnly() {
        LocalDate date = materializationSource();
        assertThat(backgroundWork.materializeFarmWindow(farm, date, date)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM work_tasks WHERE farm_id=?", Integer.class, farm)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM operations_audit_logs WHERE farm_id=?", Integer.class, farm)).isZero();
    }

    @Test void backgroundMaterializationStillWorksIdempotentlyWithFreeProof() {
        jdbc.update("INSERT INTO owner_free_allocations(owner_user_id,farm_id) VALUES (?,?)", owner.getId(), farm);
        LocalDate date = materializationSource();
        assertThat(backgroundWork.materializeFarmWindow(farm, date, date)).isEqualTo(1);
        assertThat(backgroundWork.materializeFarmWindow(farm, date, date)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM work_tasks WHERE farm_id=?", Integer.class, farm)).isEqualTo(1);
    }

    private LocalDate materializationSource() {
        UUID barn = UUID.randomUUID(), feed = UUID.randomUUID(), schedule = UUID.randomUUID();
        UUID member = jdbc.queryForObject("SELECT id FROM farm_memberships WHERE farm_id=? AND user_id=?", UUID.class, farm, owner.getId());
        LocalDate date = LocalDate.of(2090, 1, 1);
        jdbc.update("INSERT INTO barns(id,farm_id,name,capacity,status) VALUES (?,?,'Scheduler barn',10,'ACTIVE')", barn, farm);
        jdbc.update("INSERT INTO feed_types(id,farm_id,name,unit,reference_price,status) VALUES (?,?,'Scheduler hay','kg',1,'ACTIVE')", feed, farm);
        jdbc.update("""
                INSERT INTO feeding_schedules(id,farm_id,barn_id,feed_type_id,planned_quantity,scheduled_time,start_date,end_date,
                    frequency,assigned_membership_id,status,created_by)
                VALUES (?,?,?,?,1,TIME '08:00',?,?,'ONCE',?,'PLANNED',?)
                """, schedule, farm, barn, feed, date, date, member, owner.getId());
        return date;
    }

    private PendingWorker reservedWorker(boolean withEmail) throws Exception {
        String name = "reserved_" + UUID.randomUUID();
        User user = users.saveAndFlush(User.builder().username(name).email(withEmail ? name + "@example.test" : null)
                .password("fixture-only").enabled(false).emailVerified(false).build());
        UUID membership = UUID.randomUUID(), invite = UUID.randomUUID();
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FIELD_WORKER')", membership, farm, user.getId());
        String code = "ABCDE234";
        String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(("worker-code:" + code).getBytes(StandardCharsets.UTF_8)));
        jdbc.update("""
                INSERT INTO farm_worker_invitations(id,farm_id,membership_id,user_id,token_hash,token_expires_at,email_key,status,created_at,updated_at,channel)
                VALUES (?,?,?,?,?,CURRENT_TIMESTAMP+INTERVAL '1 hour',?,'PENDING',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,'CODE')
                """, invite, farm, membership, user.getId(), hash, "worker-code:" + invite);
        return new PendingWorker(user.getId(), membership, code);
    }

    private void assertRestricted(Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(AppException.class,
                failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.SUBSCRIPTION_REQUIRED));
    }

    private UUID execute(String key, AtomicInteger calls) {
        return guard.execute(farm, true, "POST", "/lifecycle-fixture", key, command, UUID.class, () -> {
            calls.incrementAndGet();
            jdbc.update("UPDATE farms SET name='Updated fixture' WHERE id=?", farm);
            return UUID.randomUUID();
        });
    }
}
