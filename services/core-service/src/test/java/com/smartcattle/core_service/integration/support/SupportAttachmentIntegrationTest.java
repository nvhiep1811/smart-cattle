package com.smartcattle.core_service.integration.support;

import com.smartcattle.core_service.testsupport.attachment.SupportAttachmentFixture;

import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Purpose;
import com.smartcattle.core_service.domain.attachment.api.AttachmentDtos.IntentRequest;
import com.smartcattle.core_service.domain.attachment.api.AttachmentDtos.DraftRequest;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Caller;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.BindingTarget;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.AccessChannel;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import java.sql.Timestamp;
import java.time.Instant;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import tools.jackson.databind.node.ObjectNode;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mockingDetails;

class SupportAttachmentIntegrationTest extends SupportAttachmentFixture {
    @MockitoSpyBean JdbcTemplate observedJdbc;
    @Test void supportOpeningMessageConsumesDraftAtomically() throws Exception {
        UUID draft=draft(Purpose.SUPPORT_CONVERSATION_CREATE);
        UUID file=ready(Purpose.SUPPORT_CONVERSATION_CREATE,null,draft);
        var result=create("opening"," Help ",draft,List.of(file));
        assertThat(result.getResponse().getStatus()).isEqualTo(201);
        UUID conversation=UUID.fromString(data(result).path("id").asString());
        var rows=messages(actor,conversation);
        assertThat(rows.size()).isEqualTo(1);
        assertThat(rows.get(0).path("attachments").size()).isEqualTo(1);
        assertThat(rows.get(0).path("attachments").get(0).path("id").asString()).isEqualTo(file.toString());
        assertThat(state(file)).isEqualTo("BOUND");
        assertThat(jdbc.queryForObject("SELECT consumed_at IS NOT NULL FROM attachment_drafts WHERE id=?",Boolean.class,draft)).isTrue();
        var adminRows=rows.deepCopy();
        ((ObjectNode)adminRows.get(0).path("attachments").get(0)).put("downloadPath","/api/v1/admin/attachments/"+file+"/content");
        assertThat(messages(admin,conversation)).isEqualTo(adminRows);
    }
    @Test void createReplayAfterDraftConsumedSucceeds() throws Exception {
        UUID draft=draft(Purpose.SUPPORT_CONVERSATION_CREATE);
        UUID file=ready(Purpose.SUPPORT_CONVERSATION_CREATE,null,draft);
        var first=create("retry","Help",draft,List.of(file));
        var replay=create("retry","Help",draft,List.of(file));
        assertThat(replay.getResponse().getStatus()).isEqualTo(201);
        assertThat(data(replay)).isEqualTo(data(first));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM support_messages WHERE conversation_id=?",Long.class,
                UUID.fromString(data(first).path("id").asString()))).isEqualTo(1);
        assertThat(create("retry","Changed",draft,List.of(file)).getResponse().getStatus()).isEqualTo(409);
    }
    @Test void createStillRequiresText() throws Exception {
        UUID draft=draft(Purpose.SUPPORT_CONVERSATION_CREATE);
        UUID file=ready(Purpose.SUPPORT_CONVERSATION_CREATE,null,draft);
        assertThat(create("blank"," ",draft,List.of(file)).getResponse().getStatus()).isEqualTo(400);
        assertThat(create("missing",null,draft,List.of(file)).getResponse().getStatus()).isEqualTo(400);
        assertThat(state(file)).isEqualTo("READY");
    }
    @Test void foreignDraftCreatorOrPurposeDenied() throws Exception {
        UUID wrong=draft(Purpose.SUPPORT_TICKET_CREATE);
        UUID file=ready(Purpose.SUPPORT_TICKET_CREATE,null,wrong);
        assertThat(create("purpose","Help",wrong,List.of(file)).getResponse().getStatus()).isEqualTo(400);
        UUID draft=draft(Purpose.SUPPORT_CONVERSATION_CREATE);
        UUID owned=ready(Purpose.SUPPORT_CONVERSATION_CREATE,null,draft);
        UUID foreign=asUser(other,()->intents.createDraft(new Caller(other.getId(),farm,AccessChannel.TENANT),
                "foreign",new DraftRequest(Purpose.SUPPORT_CONVERSATION_CREATE)).id());
        assertThat(create("owner","Help",foreign,List.of(owned)).getResponse().getStatus()).isIn(403,404);
    }
    @Test void sameDraftCannotCreateTwoParents() throws Exception {
        UUID draft=draft(Purpose.SUPPORT_CONVERSATION_CREATE);
        UUID file=ready(Purpose.SUPPORT_CONVERSATION_CREATE,null,draft);
        assertThat(create("one","Help",draft,List.of(file)).getResponse().getStatus()).isEqualTo(201);
        assertThat(create("two","Help",draft,List.of(file)).getResponse().getStatus()).isEqualTo(409);
    }
    @Test void fileOnlyReplyAndOrderedReplay() throws Exception {
        UUID a=ready(Purpose.SUPPORT_CONVERSATION_MESSAGE,parent,null);
        UUID b=ready(Purpose.SUPPORT_CONVERSATION_MESSAGE,parent,null);
        var first=send(actor,parent,"files",null,List.of(b,a));
        assertThat(first.getResponse().getStatus()).isEqualTo(201);
        assertThat(data(first).path("content").asString()).isEmpty();
        assertThat(data(first).path("attachments").size()).isEqualTo(2);
        assertThat(data(first).path("attachments").get(0).path("id").asString()).isEqualTo(b.toString());
        assertThat(data(send(actor,parent,"files",null,List.of(b,a)))).isEqualTo(data(first));
        assertThat(send(actor,parent,"files",null,List.of(a,b)).getResponse().getStatus()).isEqualTo(409);
        assertThat(send(actor,parent,"empty",null,List.of()).getResponse().getStatus()).isEqualTo(400);
        assertThat(send(actor,parent,"duplicate","text",List.of(a,a)).getResponse().getStatus()).isEqualTo(400);
    }
    @Test void otherConversationCannotBindFile() throws Exception {
        UUID file=ready(Purpose.SUPPORT_CONVERSATION_MESSAGE,parent,null);
        var other=create("other","Help",null,null);
        UUID conversation=UUID.fromString(data(other).path("id").asString());
        assertThat(send(actor,conversation,"foreign","text",List.of(file)).getResponse().getStatus()).isEqualTo(404);
        assertThat(state(file)).isEqualTo("READY");
    }
    @Test void legacyCreateHashesUnchanged() throws Exception {
        String legacy="{\"content\":\"Help\"}";
        String expected=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(legacy.getBytes(StandardCharsets.UTF_8)));
        var first=create("legacy"," Help ",null,null);
        assertThat(first.getResponse().getStatus()).isEqualTo(201);
        assertThat(jdbc.queryForObject("SELECT request_hash FROM cattle_command_receipts WHERE farm_id=? AND command_key='legacy'",String.class,farm)).isEqualTo(expected);
        assertThat(data(create("legacy","Help",null,List.of()))).isEqualTo(data(first));
    }
    @Test void adminSupportCanAttachButCannotReadChat() throws Exception {
        UUID file=ready(admin,Purpose.SUPPORT_CONVERSATION_MESSAGE,parent,null);
        var sent=send(admin,parent,"admin",null,List.of(file));
        assertThat(sent.getResponse().getStatus()).isEqualTo(201);
        assertThat(data(sent).path("senderUserId").asString()).isEqualTo(admin.getId().toString());
        assertThat(messages(actor,parent).get(0).path("attachments").size()).isEqualTo(1);
        assertThatThrownBy(()->asUser(admin,()->transactions.execute(status->bindings.listForResources(
                new Caller(admin.getId(),farm,AccessChannel.ADMIN),Purpose.FARM_CHAT_MESSAGE,List.of(UUID.randomUUID())))))
                .isInstanceOf(AppException.class)
                .satisfies(error->assertThat(((AppException)error).getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));
        UUID memberFile=ready(Purpose.SUPPORT_CONVERSATION_MESSAGE,parent,null);
        assertThat(send(admin,parent,"other-uploader","text",List.of(memberFile)).getResponse().getStatus()).isEqualTo(404);
    }
    @Test void revokedMembershipCannotReplayOpeningOrReply() throws Exception {
        UUID draft=draft(Purpose.SUPPORT_CONVERSATION_CREATE);
        UUID file=ready(Purpose.SUPPORT_CONVERSATION_CREATE,null,draft);
        var created=create("created","Help",draft,List.of(file));
        UUID conversation=UUID.fromString(data(created).path("id").asString());
        UUID reply=ready(Purpose.SUPPORT_CONVERSATION_MESSAGE,conversation,null);
        assertThat(send(actor,conversation,"sent","text",List.of(reply)).getResponse().getStatus()).isEqualTo(201);
        jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE farm_id=?",farm);
        assertThat(create("created","Help",draft,List.of(file)).getResponse().getStatus()).isEqualTo(403);
        assertThat(send(actor,conversation,"sent","text",List.of(reply)).getResponse().getStatus()).isEqualTo(403);
        assertThat(messages(admin,conversation).size()).isEqualTo(2);
    }
    @Test void expiredDraftAndNotReadyFilesLeaveNoOpening() throws Exception {
        UUID draft=draft(Purpose.SUPPORT_CONVERSATION_CREATE);
        UUID file=ready(Purpose.SUPPORT_CONVERSATION_CREATE,null,draft);
        jdbc.update("UPDATE attachment_drafts SET expires_at=? WHERE id=?",Timestamp.from(Instant.now().minusSeconds(1)),draft);
        assertThat(create("expired","Help",draft,List.of(file)).getResponse().getStatus()).isEqualTo(409);
        UUID another=draft(Purpose.SUPPORT_CONVERSATION_CREATE);
        UUID pending=asActor(()->intents.create(caller(),"pending",new IntentRequest(
                Purpose.SUPPORT_CONVERSATION_CREATE,null,another,"pending.png","image/png",3)).id());
        assertThat(create("pending","Help",another,List.of(pending)).getResponse().getStatus()).isEqualTo(409);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM support_messages WHERE conversation_id IN (SELECT id FROM support_conversations WHERE farm_id=?)",Long.class,farm)).isZero();
        assertThat(state(file)).isEqualTo("READY");
    }
    @Test void pagedSupportMessagesUseOneAttachmentQuery() throws Exception {
        UUID a=ready(Purpose.SUPPORT_CONVERSATION_MESSAGE,parent,null);
        UUID b=ready(Purpose.SUPPORT_CONVERSATION_MESSAGE,parent,null);
        assertThat(send(actor,parent,"page1","one",List.of(a)).getResponse().getStatus()).isEqualTo(201);
        assertThat(send(actor,parent,"page2","two",List.of(b)).getResponse().getStatus()).isEqualTo(201);
        clearInvocations(observedJdbc);
        var rows=messages(admin,parent);
        assertThat(rows.size()).isEqualTo(2);
        assertThat(rows.get(0).path("attachments").get(0).path("id").asString()).isEqualTo(a.toString());
        assertThat(rows.get(1).path("attachments").get(0).path("id").asString()).isEqualTo(b.toString());
        long queries=mockingDetails(observedJdbc).getInvocations().stream().filter(call->
                call.getMethod().getName().equals("query") && call.getMethod().getParameterTypes().length==3
                        && call.getMethod().getParameterTypes()[1]==RowMapper.class
                        && call.getArgument(0) instanceof String sql && sql.contains("support_conversation_attachment_links")).count();
        assertThat(queries).isEqualTo(1);
    }
    @Test void directOpeningBindingRetryUsesConsumedDraftWithoutRebinding() throws Exception {
        UUID draft=draft(Purpose.SUPPORT_CONVERSATION_CREATE);
        UUID file=ready(Purpose.SUPPORT_CONVERSATION_CREATE,null,draft);
        var created=create("direct-retry","Help",draft,List.of(file));
        assertThat(created.getResponse().getStatus()).isEqualTo(201);
        UUID conversation=UUID.fromString(data(created).path("id").asString());
        UUID message=UUID.fromString(messages(actor,conversation).get(0).path("id").asString());
        var files=asActor(()->transactions.execute(status->bindings.bindDraft(caller(),
                new BindingTarget(farm,Purpose.SUPPORT_CONVERSATION_MESSAGE,conversation,message),draft,List.of(file))));
        assertThat(files).hasSize(1);
        assertThat(files.getFirst().id()).isEqualTo(file);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM support_conversation_attachment_links WHERE message_id=?",Long.class,message)).isEqualTo(1);
    }
}
