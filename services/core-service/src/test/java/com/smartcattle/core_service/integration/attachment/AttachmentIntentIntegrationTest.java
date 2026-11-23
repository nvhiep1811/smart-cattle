package com.smartcattle.core_service.integration.attachment;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.operations.shared.OperationsNotFoundException;
import com.smartcattle.core_service.config.properties.AttachmentProperties;
import com.smartcattle.core_service.domain.attachment.api.AttachmentDtos.DraftRequest;
import com.smartcattle.core_service.domain.attachment.api.AttachmentDtos.IntentRequest;
import com.smartcattle.core_service.domain.attachment.api.AttachmentDtos.Metadata;
import com.smartcattle.core_service.domain.attachment.internal.AttachmentIntentService;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.AccessChannel;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Caller;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Purpose;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.State;
import com.smartcattle.core_service.domain.auth.entity.PlatformRole;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(properties = {"app.attachments.enabled=true", "app.attachments.storage-max-bytes=4294967296",
        "app.attachments.farm-storage-max-bytes=1073741824"})
class AttachmentIntentIntegrationTest {
    private static final long MIB = 1024 * 1024;
    @Autowired AttachmentIntentService service;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    private final List<User> fixtureUsers = new ArrayList<>();
    private final List<UUID> extraFarms = new ArrayList<>();
    private UUID farm;
    private UUID conversation;
    private UUID support;
    private UUID ticket;
    private UUID ownerMembership;
    private User owner;
    private User outsider;
    private User admin;

    @BeforeEach void fixture() {
        farm = UUID.randomUUID();
        owner = user(null); outsider = user(null); admin = user(PlatformRole.SUPER_ADMIN);
        jdbc.update("INSERT INTO farms(id,name,status) VALUES (?,'attachment fixture','ACTIVE')", farm);
        ownerMembership = membership(owner, "FARM_OWNER"); membership(outsider, "FIELD_WORKER");
        conversation = UUID.randomUUID(); support = UUID.randomUUID(); ticket = UUID.randomUUID();
        jdbc.update("INSERT INTO farm_chat_conversations(id,farm_id,created_by,conversation_type,title) VALUES (?,?,?,'GROUP','fixture')",
                conversation, farm, owner.getId());
        jdbc.update("INSERT INTO farm_chat_members(id,conversation_id,membership_id) VALUES (?,?,?)", UUID.randomUUID(), conversation, ownerMembership);
        jdbc.update("INSERT INTO support_conversations(id,farm_id,opened_by) VALUES (?,?,?)", support, farm, owner.getId());
        jdbc.update("INSERT INTO support_tickets(id,farm_id,created_by,title,content,category,priority) VALUES (?,?,?,'fixture','fixture','OTHER','NORMAL')",
                ticket, farm, owner.getId());
    }

    @AfterEach void cleanup() {
        SecurityContextHolder.clearContext(); RequestContextHolder.resetRequestAttributes();
        for (UUID extra : extraFarms) {
            long held = jdbc.queryForObject("SELECT coalesce(sum(reserved_bytes),0) FROM attachments WHERE farm_id=?", Long.class, extra);
            jdbc.update("UPDATE attachment_capacity SET reserved_bytes=reserved_bytes-? WHERE scope='GLOBAL'", held);
            jdbc.update("DELETE FROM attachment_command_receipts WHERE farm_id=?", extra);
            jdbc.update("DELETE FROM attachment_upload_attempts WHERE farm_id=?", extra);
            jdbc.update("DELETE FROM attachments WHERE farm_id=?", extra);
            jdbc.update("DELETE FROM attachment_drafts WHERE farm_id=?", extra);
            jdbc.update("DELETE FROM attachment_capacity WHERE farm_id=?", extra);
            jdbc.update("DELETE FROM farm_memberships WHERE farm_id=?", extra);
            jdbc.update("DELETE FROM farms WHERE id=?", extra);
        }
        extraFarms.clear();
        long reserved = jdbc.queryForObject("SELECT coalesce(sum(reserved_bytes),0) FROM attachments WHERE farm_id=?", Long.class, farm);
        jdbc.update("UPDATE attachment_capacity SET reserved_bytes=reserved_bytes-? WHERE scope='GLOBAL'", reserved);
        jdbc.update("DELETE FROM attachment_command_receipts WHERE farm_id=?", farm);
        jdbc.update("DELETE FROM attachment_upload_attempts WHERE farm_id=?", farm);
        jdbc.update("DELETE FROM attachments WHERE farm_id=?", farm);
        jdbc.update("DELETE FROM attachment_drafts WHERE farm_id=?", farm);
        jdbc.update("DELETE FROM attachment_capacity WHERE farm_id=?", farm);
        jdbc.update("DELETE FROM farm_chat_members WHERE conversation_id=?", conversation);
        jdbc.update("DELETE FROM farm_chat_conversations WHERE id=?", conversation);
        jdbc.update("DELETE FROM support_conversations WHERE id=?", support);
        jdbc.update("DELETE FROM support_tickets WHERE id=?", ticket);
        jdbc.update("DELETE FROM farm_memberships WHERE farm_id=?", farm);
        jdbc.update("DELETE FROM farms WHERE id=?", farm);
        fixtureUsers.forEach(user -> users.deleteById(user.getId())); fixtureUsers.clear();
    }

    @Test void reservesOnceBeforeAnyStorageCall() {
        var request = image(Purpose.FARM_CHAT_MESSAGE, conversation);
        Metadata first = as(owner, () -> service.create(tenant(owner), "same", request));
        Metadata replay = as(owner, () -> service.create(tenant(owner), "same", request));
        assertThat(replay.id()).isEqualTo(first.id());
        assertThat(count("attachments")).isEqualTo(1);
        assertThat(count("attachment_upload_attempts")).isZero();
        assertThat(jdbc.queryForObject("SELECT reserved_bytes FROM attachment_capacity WHERE farm_id=?", Long.class, farm)).isEqualTo(1024);
        assertThat(first.uploadPath()).isNull(); assertThat(first.downloadPath()).isNull();
        denied(ErrorCode.CONFLICT, owner, () -> service.create(tenant(owner), "same",
                new IntentRequest(request.purpose(), conversation, null, "cow.png", "image/png", 2048)));
        denied(ErrorCode.CONFLICT, owner, () -> service.create(tenant(owner), "same", image(Purpose.SUPPORT_CONVERSATION_MESSAGE, support)));
    }

    @Test void crossConversationAndAdminChatDenied() {
        denied(ErrorCode.RESOURCE_NOT_FOUND, outsider, () -> service.create(tenant(outsider), "other", image(Purpose.FARM_CHAT_MESSAGE, conversation)));
        denied(ErrorCode.FORBIDDEN, admin, () -> service.create(adminCaller(), "admin-chat", image(Purpose.FARM_CHAT_MESSAGE, conversation)));
        denied(ErrorCode.RESOURCE_NOT_FOUND, outsider, () -> service.create(tenant(outsider), "support", image(Purpose.SUPPORT_CONVERSATION_MESSAGE, support)));
        jdbc.update("DELETE FROM farm_chat_members WHERE conversation_id=?", conversation);
        denied(ErrorCode.RESOURCE_NOT_FOUND, owner, () -> service.create(tenant(owner), "owner-not-participant", image(Purpose.FARM_CHAT_MESSAGE, conversation)));
        assertThat(count("attachments")).isZero();
    }

    @Test void parentFarmIsNotTrustedFromCaller() {
        Caller wrongFarm = new Caller(owner.getId(), UUID.randomUUID(), AccessChannel.TENANT);
        denied(ErrorCode.FORBIDDEN, owner, () -> service.create(wrongFarm, "farm", image(Purpose.FARM_CHAT_MESSAGE, conversation)));
        Caller forged = new Caller(owner.getId(), farm, AccessChannel.TENANT);
        denied(ErrorCode.FORBIDDEN, outsider, () -> service.create(forged, "actor", image(Purpose.FARM_CHAT_MESSAGE, conversation)));
    }

    @Test void resourceAndMembershipAreRecheckedBeforeReplay() {
        var request = image(Purpose.FARM_CHAT_MESSAGE, conversation);
        var created = as(owner, () -> service.create(tenant(owner), "revoked", request));
        jdbc.update("DELETE FROM farm_chat_members WHERE conversation_id=?", conversation);
        denied(ErrorCode.RESOURCE_NOT_FOUND, owner, () -> service.create(tenant(owner), "revoked", request));
        denied(ErrorCode.RESOURCE_NOT_FOUND, owner, () -> service.get(tenant(owner), created.id()));
        jdbc.update("INSERT INTO farm_chat_members(id,conversation_id,membership_id) VALUES (?,?,?)", UUID.randomUUID(), conversation, ownerMembership);
        jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE id=?", ownerMembership);
        denied(ErrorCode.FORBIDDEN, owner, () -> service.get(tenant(owner), created.id()));
    }

    @Test void liveDisabledAndUnverifiedUsersCannotReplay() {
        var request = image(Purpose.SUPPORT_CONVERSATION_MESSAGE, support);
        as(owner, () -> service.create(tenant(owner), "live", request));
        jdbc.update("UPDATE users SET enabled=false WHERE id=?", owner.getId());
        denied(ErrorCode.FORBIDDEN, owner, () -> service.create(tenant(owner), "live", request));
        jdbc.update("UPDATE users SET enabled=true,email_verified=false WHERE id=?", owner.getId());
        denied(ErrorCode.FORBIDDEN, owner, () -> service.create(tenant(owner), "live", request));
    }

    @Test void adminOnlyOwnUnboundSupportAttachmentAndLiveRole() {
        var created = as(admin, () -> service.create(adminCaller(), "admin-support", image(Purpose.SUPPORT_CONVERSATION_MESSAGE, support)));
        denied(ErrorCode.FORBIDDEN, owner, () -> service.get(tenant(owner), created.id()));
        denied(ErrorCode.FORBIDDEN, admin, () -> service.createDraft(adminCaller(), "draft", new DraftRequest(Purpose.SUPPORT_TICKET_CREATE)));
        jdbc.update("UPDATE users SET platform_role=NULL WHERE id=?", admin.getId());
        denied(ErrorCode.FORBIDDEN, admin, () -> service.get(adminCaller(), created.id()));
    }

    @Test void exclusiveParentOrDraft() {
        var draft = as(owner, () -> service.createDraft(tenant(owner), "draft", new DraftRequest(Purpose.SUPPORT_TICKET_CREATE)));
        var replay = as(owner, () -> service.createDraft(tenant(owner), "draft", new DraftRequest(Purpose.SUPPORT_TICKET_CREATE)));
        assertThat(replay.id()).isEqualTo(draft.id());
        var valid = new IntentRequest(Purpose.SUPPORT_TICKET_CREATE, null, draft.id(), "report.pdf", "application/pdf", 1024);
        as(owner, () -> service.create(tenant(owner), "draft-file", valid));
        denied(ErrorCode.INVALID_INPUT, owner, () -> service.create(tenant(owner), "xor", new IntentRequest(valid.purpose(), ticket, draft.id(), "report.pdf", "application/pdf", 1024)));
        denied(ErrorCode.INVALID_INPUT, owner, () -> service.create(tenant(owner), "missing", new IntentRequest(valid.purpose(), null, null, "report.pdf", "application/pdf", 1024)));
        denied(ErrorCode.RESOURCE_NOT_FOUND, outsider, () -> service.create(tenant(outsider), "other-draft", valid));
        denied(ErrorCode.INVALID_INPUT, owner, () -> service.create(tenant(owner), "purpose", new IntentRequest(Purpose.SUPPORT_CONVERSATION_CREATE, null, draft.id(), "report.pdf", "application/pdf", 1024)));
        jdbc.update("UPDATE attachment_drafts SET expires_at=? WHERE id=?", Timestamp.from(Instant.now().minusSeconds(1)), draft.id());
        denied(ErrorCode.CONFLICT, owner, () -> service.create(tenant(owner), "expired", valid));
    }

    @Test void closedOrResolvedTicketCannotReserveMemberReply() {
        jdbc.update("UPDATE support_tickets SET status='RESOLVED' WHERE id=?", ticket);
        denied(ErrorCode.CONFLICT, owner, () -> service.create(tenant(owner), "resolved", image(Purpose.SUPPORT_TICKET_MESSAGE, ticket)));
        as(admin, () -> service.create(adminCaller(), "admin-resolved", image(Purpose.SUPPORT_TICKET_MESSAGE, ticket)));
        jdbc.update("UPDATE support_tickets SET status='CLOSED' WHERE id=?", ticket);
        denied(ErrorCode.CONFLICT, admin, () -> service.create(adminCaller(), "closed", image(Purpose.SUPPORT_TICKET_MESSAGE, ticket)));
    }

    @Test void metadataValidationFailsBeforeReservation() {
        for (long bytes : new long[]{0, -1, 5 * MIB + 1}) {
            denied(ErrorCode.INVALID_INPUT, owner, () -> service.create(tenant(owner), UUID.randomUUID().toString(),
                    new IntentRequest(Purpose.FARM_CHAT_MESSAGE, conversation, null, "cow.png", "image/png", bytes)));
        }
        for (String name : List.of("../cow.png", "cow.pdf", "cow\r\n.png", "cow.png.exe")) {
            denied(ErrorCode.INVALID_INPUT, owner, () -> service.create(tenant(owner), UUID.randomUUID().toString(),
                    new IntentRequest(Purpose.FARM_CHAT_MESSAGE, conversation, null, name, "image/png", 1024)));
        }
        // Registered evidence is supported, but a chat parent is never a vaccination session.
        assertThatThrownBy(() -> as(owner, () -> service.create(tenant(owner), "vaccine", image(Purpose.VACCINATION_EVIDENCE, conversation))))
                .isInstanceOf(OperationsNotFoundException.class);
        denied(ErrorCode.INVALID_INPUT, owner, () -> service.create(tenant(owner), " ", image(Purpose.FARM_CHAT_MESSAGE, conversation)));
        assertThat(count("attachments")).isZero();
    }

    @Test void capacityLastActorSlotHasOneWinner() throws Exception {
        for (int i = 0; i < 19; i++) as(owner, () -> service.create(tenant(owner), UUID.randomUUID().toString(), image(Purpose.FARM_CHAT_MESSAGE, conversation)));
        assertThat(race(owner, image(Purpose.FARM_CHAT_MESSAGE, conversation))).containsExactlyInAnyOrder("CREATED", "CONFLICT");
        assertThat(count("attachments")).isEqualTo(20);
    }

    @Test void capacityLastActorByteSlotHasOneWinner() throws Exception {
        var pdf = new IntentRequest(Purpose.FARM_CHAT_MESSAGE, conversation, null, "report.pdf", "application/pdf", 10 * MIB);
        for (int i = 0; i < 9; i++) as(owner, () -> service.create(tenant(owner), UUID.randomUUID().toString(), pdf));
        assertThat(race(owner, pdf)).containsExactlyInAnyOrder("CREATED", "CONFLICT");
        assertThat(count("attachments")).isEqualTo(10);
    }

    @Test void capacityLastFarmIntentSlotHasOneWinnerForFreshActor() throws Exception {
        for (int group = 0; group < 5; group++) {
            User actor = group == 0 ? owner : participant();
            int intents = group == 4 ? 19 : 20;
            for (int i = 0; i < intents; i++) {
                as(actor, () -> service.create(tenant(actor), UUID.randomUUID().toString(), image(Purpose.FARM_CHAT_MESSAGE, conversation)));
            }
        }
        assertThat(race(participant(), image(Purpose.FARM_CHAT_MESSAGE, conversation))).containsExactlyInAnyOrder("CREATED", "CONFLICT");
        assertThat(count("attachments")).isEqualTo(100);
    }

    @Test void capacityLastFarmByteSlotHasOneWinnerForFreshActor() throws Exception {
        var pdf = new IntentRequest(Purpose.FARM_CHAT_MESSAGE, conversation, null, "report.pdf", "application/pdf", 10 * MIB);
        for (int group = 0; group < 5; group++) {
            User actor = group == 0 ? owner : participant();
            int intents = group == 4 ? 9 : 10;
            for (int i = 0; i < intents; i++) as(actor, () -> service.create(tenant(actor), UUID.randomUUID().toString(), pdf));
        }
        assertThat(race(participant(), pdf)).containsExactlyInAnyOrder("CREATED", "CONFLICT");
        assertThat(jdbc.queryForObject("SELECT reserved_bytes FROM attachment_capacity WHERE farm_id=?", Long.class, farm)).isEqualTo(500 * MIB);
    }

    @Test void storageBudgetsRejectAndRollBackBothCounters() {
        // Seed only counters in our dedicated test schema; restore them even if assertions fail.
        UUID zero = new UUID(0, 0);
        var request = image(Purpose.FARM_CHAT_MESSAGE, conversation);
        var first = as(owner, () -> service.create(tenant(owner), "budget-first", request));
        long original = jdbc.queryForObject("SELECT reserved_bytes FROM attachment_capacity WHERE scope='GLOBAL'", Long.class);
        try {
            jdbc.update("UPDATE attachment_capacity SET reserved_bytes=? WHERE scope='GLOBAL'", 4294967296L - 512);
            denied(ErrorCode.CONFLICT, owner, () -> service.create(tenant(owner), "budget-global", request));
            assertThat(count("attachments")).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT reserved_bytes FROM attachment_capacity WHERE scope='GLOBAL'", Long.class)).isEqualTo(4294967296L - 512);
            jdbc.update("UPDATE attachment_capacity SET reserved_bytes=? WHERE scope='GLOBAL'", original);
            jdbc.update("UPDATE attachment_capacity SET reserved_bytes=? WHERE scope='FARM' AND scope_id=?", 1073741824L - 512, farm);
            denied(ErrorCode.CONFLICT, owner, () -> service.create(tenant(owner), "budget-farm", request));
            assertThat(jdbc.queryForObject("SELECT reserved_bytes FROM attachment_capacity WHERE scope='GLOBAL'", Long.class)).isEqualTo(original);
        } finally {
            jdbc.update("UPDATE attachment_capacity SET reserved_bytes=? WHERE scope='GLOBAL' AND scope_id=?", original, zero);
            jdbc.update("UPDATE attachment_capacity SET reserved_bytes=? WHERE scope='FARM' AND scope_id=?", 1024, farm);
        }
        assertThat(as(owner, () -> service.get(tenant(owner), first.id())).id()).isEqualTo(first.id());
    }

    @Test void replayAtCapacityDoesNotReserveAgainAndDraftsAreBounded() {
        var request = image(Purpose.FARM_CHAT_MESSAGE, conversation);
        Metadata first = as(owner, () -> service.create(tenant(owner), "capacity-0", request));
        for (int i = 1; i < 20; i++) {
            String key = "capacity-" + i;
            as(owner, () -> service.create(tenant(owner), key, request));
        }
        assertThat(as(owner, () -> service.create(tenant(owner), "capacity-0", request)).id()).isEqualTo(first.id());
        assertThat(jdbc.queryForObject("SELECT reserved_bytes FROM attachment_capacity WHERE farm_id=?", Long.class, farm)).isEqualTo(20 * 1024);
        for (int i = 0; i < 20; i++) as(owner, () -> service.createDraft(tenant(owner), UUID.randomUUID().toString(), new DraftRequest(Purpose.SUPPORT_TICKET_CREATE)));
        denied(ErrorCode.CONFLICT, owner, () -> service.createDraft(tenant(owner), "draft-overflow", new DraftRequest(Purpose.SUPPORT_TICKET_CREATE)));
    }

    @Test void disabledFarmAndBoundOrForeignAttachmentsFailClosed() {
        var request = image(Purpose.SUPPORT_CONVERSATION_MESSAGE, support);
        var created = as(owner, () -> service.create(tenant(owner), "scope", request));
        denied(ErrorCode.FORBIDDEN, outsider, () -> service.get(tenant(outsider), created.id()));
        jdbc.update("UPDATE farms SET status='SUSPENDED' WHERE id=?", farm);
        denied(ErrorCode.FORBIDDEN, owner, () -> service.create(tenant(owner), "scope", request));
        denied(ErrorCode.FORBIDDEN, admin, () -> service.create(adminCaller(), "suspended-admin", request));
        jdbc.update("UPDATE farms SET status='ACTIVE' WHERE id=?", farm);
        jdbc.update("UPDATE attachments SET state='BOUND' WHERE id=?", created.id());
        denied(ErrorCode.FORBIDDEN, owner, () -> service.cancel(tenant(owner), created.id()));
    }

    @Test void concurrentSameKeyCreatesOneManifest() throws Exception {
        var executor = Executors.newFixedThreadPool(2);
        var start = new CountDownLatch(1);
        try {
            Supplier<UUID> create = () -> as(owner, () -> {
                try { if (!start.await(10, TimeUnit.SECONDS)) throw new AssertionError("No start"); }
                catch (InterruptedException exception) { Thread.currentThread().interrupt(); throw new AssertionError(exception); }
                return service.create(tenant(owner), "concurrent-replay", image(Purpose.FARM_CHAT_MESSAGE, conversation)).id();
            });
            var first = executor.submit(create::get); var second = executor.submit(create::get); start.countDown();
            assertThat(first.get(30, TimeUnit.SECONDS)).isEqualTo(second.get(30, TimeUnit.SECONDS));
            assertThat(count("attachments")).isEqualTo(1);
        } finally { start.countDown(); executor.shutdownNow(); assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue(); }
    }

    @Test void actorIntentLimitCannotBeMultipliedAcrossFarms() {
        for (int i = 0; i < 20; i++) as(owner, () -> service.create(tenant(owner), UUID.randomUUID().toString(), image(Purpose.FARM_CHAT_MESSAGE, conversation)));
        UUID other = anotherFarm();
        Caller caller = new Caller(owner.getId(), other, AccessChannel.TENANT);
        var draft = as(owner, () -> service.createDraft(caller, "other-farm", new DraftRequest(Purpose.SUPPORT_TICKET_CREATE)));
        var request = new IntentRequest(Purpose.SUPPORT_TICKET_CREATE, null, draft.id(), "cow.png", "image/png", 1024);
        denied(ErrorCode.CONFLICT, owner, () -> service.create(caller, "actor-overflow", request));
    }

    @Test void actorByteLimitCannotBeMultipliedAcrossFarms() {
        var pdf = new IntentRequest(Purpose.FARM_CHAT_MESSAGE, conversation, null, "report.pdf", "application/pdf", 10 * MIB);
        for (int i = 0; i < 10; i++) as(owner, () -> service.create(tenant(owner), UUID.randomUUID().toString(), pdf));
        UUID other = anotherFarm();
        Caller caller = new Caller(owner.getId(), other, AccessChannel.TENANT);
        var draft = as(owner, () -> service.createDraft(caller, "other-farm", new DraftRequest(Purpose.SUPPORT_TICKET_CREATE)));
        denied(ErrorCode.CONFLICT, owner, () -> service.create(caller, "actor-byte-overflow",
                new IntentRequest(Purpose.SUPPORT_TICKET_CREATE, null, draft.id(), "cow.png", "image/png", 1024)));
    }

    @Test void actorDraftLimitCannotBeMultipliedAcrossFarms() {
        for (int i = 0; i < 20; i++) as(owner, () -> service.createDraft(tenant(owner), UUID.randomUUID().toString(), new DraftRequest(Purpose.SUPPORT_TICKET_CREATE)));
        UUID other = anotherFarm();
        Caller caller = new Caller(owner.getId(), other, AccessChannel.TENANT);
        denied(ErrorCode.CONFLICT, owner, () -> service.createDraft(caller, "draft-overflow", new DraftRequest(Purpose.SUPPORT_TICKET_CREATE)));
    }

    @Test void lastActorSlotAcrossTwoFarmsHasOneWinner() throws Exception {
        for (int i = 0; i < 19; i++) as(owner, () -> service.create(tenant(owner), UUID.randomUUID().toString(), image(Purpose.FARM_CHAT_MESSAGE, conversation)));
        UUID other = anotherFarm();
        Caller caller = new Caller(owner.getId(), other, AccessChannel.TENANT);
        var draft = as(owner, () -> service.createDraft(caller, "race-draft", new DraftRequest(Purpose.SUPPORT_TICKET_CREATE)));
        var request = new IntentRequest(Purpose.SUPPORT_TICKET_CREATE, null, draft.id(), "cow.png", "image/png", 1024);
        assertThat(raceAcrossFarms(() -> service.create(tenant(owner), "first-farm", image(Purpose.FARM_CHAT_MESSAGE, conversation)),
                () -> service.create(caller, "second-farm", request))).containsExactlyInAnyOrder("CREATED", "CONFLICT");
    }

    @Test void lastDraftSlotAcrossTwoFarmsHasOneWinner() throws Exception {
        for (int i = 0; i < 19; i++) as(owner, () -> service.createDraft(tenant(owner), UUID.randomUUID().toString(), new DraftRequest(Purpose.SUPPORT_TICKET_CREATE)));
        Caller caller = new Caller(owner.getId(), anotherFarm(), AccessChannel.TENANT);
        assertThat(raceAcrossFarms(() -> service.createDraft(tenant(owner), "first-farm", new DraftRequest(Purpose.SUPPORT_TICKET_CREATE)),
                () -> service.createDraft(caller, "second-farm", new DraftRequest(Purpose.SUPPORT_TICKET_CREATE))))
                .containsExactlyInAnyOrder("CREATED", "CONFLICT");
    }

    @Test void databaseRejectsReceiptsForOtherFarmOrUploaderAndForeignParent() {
        var draft = as(owner, () -> service.createDraft(tenant(owner), "receipt-scope", new DraftRequest(Purpose.SUPPORT_TICKET_CREATE)));
        UUID other = anotherFarm();
        assertThatThrownBy(() -> jdbc.update("INSERT INTO attachment_command_receipts(farm_id,actor_id,operation,command_key,request_hash,draft_id) VALUES (?,?,'DRAFT','foreign-farm',?,?)",
                other, owner.getId(), "0".repeat(64), draft.id())).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("INSERT INTO attachment_command_receipts(farm_id,actor_id,operation,command_key,request_hash,draft_id) VALUES (?,?,'DRAFT','foreign-actor',?,?)",
                farm, outsider.getId(), "0".repeat(64), draft.id())).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("INSERT INTO attachments(id,farm_id,uploader_id,purpose,chat_conversation_id,file_name,declared_media_type,expected_bytes,reserved_bytes,expires_at) VALUES (?,?,?,'FARM_CHAT_MESSAGE',?,'cow.png','image/png',1,1,CURRENT_TIMESTAMP+INTERVAL '1 day')",
                UUID.randomUUID(), other, owner.getId(), conversation)).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test void cancelNeverUploadedReleasesOnceButUnknownAttemptRetainsBytes() {
        var first = as(owner, () -> service.create(tenant(owner), "cancel-safe", image(Purpose.FARM_CHAT_MESSAGE, conversation)));
        var cancelled = as(owner, () -> service.cancel(tenant(owner), first.id()));
        assertThat(cancelled.state()).isEqualTo(State.DELETED);
        as(owner, () -> service.cancel(tenant(owner), first.id()));
        assertThat(jdbc.queryForObject("SELECT reserved_bytes FROM attachment_capacity WHERE farm_id=?", Long.class, farm)).isZero();
        var second = as(owner, () -> service.create(tenant(owner), "cancel-unknown", image(Purpose.FARM_CHAT_MESSAGE, conversation)));
        jdbc.update("INSERT INTO attachment_upload_attempts(id,attachment_id,farm_id,status) VALUES (?,?,?,'UNKNOWN')", UUID.randomUUID(), second.id(), farm);
        assertThat(as(owner, () -> service.cancel(tenant(owner), second.id())).state()).isEqualTo(State.DELETE_PENDING);
        assertThat(jdbc.queryForObject("SELECT reserved_bytes FROM attachment_capacity WHERE farm_id=?", Long.class, farm)).isEqualTo(1024);
        assertThat(as(owner, () -> service.create(tenant(owner), "cancel-safe", image(Purpose.FARM_CHAT_MESSAGE, conversation))).id()).isEqualTo(first.id());
    }

    @Test void expiryDoesNotReleaseUnknownStorageReservation() {
        var first = as(owner, () -> service.create(tenant(owner), "expiry", image(Purpose.FARM_CHAT_MESSAGE, conversation)));
        jdbc.update("UPDATE attachments SET expires_at=? WHERE id=?", Timestamp.from(Instant.now().minusSeconds(1)), first.id());
        assertThat(as(owner, () -> service.get(tenant(owner), first.id())).state()).isEqualTo(State.EXPIRED);
        assertThat(jdbc.queryForObject("SELECT reserved_bytes FROM attachment_capacity WHERE farm_id=?", Long.class, farm)).isEqualTo(1024);
    }

    @Test void enabledConfigurationRequiresBudgets() {
        assertThatThrownBy(() -> new AttachmentProperties(true, 0, 1024)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AttachmentProperties(true, 1024, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThat(new AttachmentProperties(false, 0, 0).enabled()).isFalse();
    }

    private List<String> race(User actor, IntentRequest request) throws Exception {
        var ready = new CountDownLatch(2); var start = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);
        try {
            Supplier<String> operation = () -> as(actor, () -> {
                ready.countDown();
                try { if (!start.await(10, TimeUnit.SECONDS)) throw new AssertionError("No start"); }
                catch (InterruptedException exception) { Thread.currentThread().interrupt(); throw new AssertionError(exception); }
                try { service.create(tenant(actor), UUID.randomUUID().toString(), request); return "CREATED"; }
                catch (AppException exception) { return exception.getErrorCode().name(); }
            });
            var first = executor.submit(operation::get); var second = executor.submit(operation::get);
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue(); start.countDown();
            return List.of(first.get(30, TimeUnit.SECONDS), second.get(30, TimeUnit.SECONDS));
        } finally { start.countDown(); executor.shutdownNow(); assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue(); }
    }

    private List<String> raceAcrossFarms(Supplier<?> firstOperation, Supplier<?> secondOperation) throws Exception {
        var executor = Executors.newFixedThreadPool(2); var ready = new CountDownLatch(2); var start = new CountDownLatch(1);
        try {
            var results = List.of(firstOperation, secondOperation).stream().map(operation -> executor.submit(() -> as(owner, () -> {
                ready.countDown();
                try { if (!start.await(10, TimeUnit.SECONDS)) throw new AssertionError("No start"); }
                catch (InterruptedException exception) { Thread.currentThread().interrupt(); throw new AssertionError(exception); }
                try { operation.get(); return "CREATED"; }
                catch (AppException exception) { return exception.getErrorCode().name(); }
            }))).toList();
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue(); start.countDown();
            return List.of(results.get(0).get(30, TimeUnit.SECONDS), results.get(1).get(30, TimeUnit.SECONDS));
        } finally { start.countDown(); executor.shutdownNow(); assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue(); }
    }

    private void denied(ErrorCode code, User actor, Supplier<?> operation) {
        assertThatThrownBy(() -> as(actor, operation)).isInstanceOfSatisfying(AppException.class,
                exception -> assertThat(exception.getErrorCode()).isEqualTo(code));
    }
    private <T> T as(User actor, Supplier<T> operation) {
        var attributes = new ServletRequestAttributes(new MockHttpServletRequest());
        RequestContextHolder.setRequestAttributes(attributes);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(actor, null, List.of()));
        try { return operation.get(); }
        finally { SecurityContextHolder.clearContext(); attributes.requestCompleted(); RequestContextHolder.resetRequestAttributes(); }
    }
    private User user(PlatformRole role) {
        String name = "attachment_" + UUID.randomUUID();
        User value = users.saveAndFlush(User.builder().username(name).email(name + "@example.test").password("unused").platformRole(role).build());
        fixtureUsers.add(value); return value;
    }
    private UUID membership(User actor, String role) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status) VALUES (?,?,?,?,'ACTIVE')", id, farm, actor.getId(), role);
        return id;
    }
    private User participant() {
        User actor = user(null);
        UUID id = membership(actor, "FIELD_WORKER");
        jdbc.update("INSERT INTO farm_chat_members(id,conversation_id,membership_id) VALUES (?,?,?)", UUID.randomUUID(), conversation, id);
        return actor;
    }
    private UUID anotherFarm() {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name,status) VALUES (?,'other attachment fixture','ACTIVE')", id);
        extraFarms.add(id);
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status) VALUES (?,?,?,'FIELD_WORKER','ACTIVE')", UUID.randomUUID(), id, owner.getId());
        return id;
    }
    private Caller tenant(User actor) { return new Caller(actor.getId(), farm, AccessChannel.TENANT); }
    private Caller adminCaller() { return new Caller(admin.getId(), null, AccessChannel.ADMIN); }
    private IntentRequest image(Purpose purpose, UUID parent) { return new IntentRequest(purpose, parent, null, "cow.png", "image/png", 1024); }
    private long count(String table) { return jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE farm_id=?", Long.class, farm); }
}
