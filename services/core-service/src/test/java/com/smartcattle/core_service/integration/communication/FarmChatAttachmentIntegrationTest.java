package com.smartcattle.core_service.integration.communication;

import com.smartcattle.core_service.domain.attachment.api.AttachmentDtos.IntentRequest;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Purpose;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MvcResult;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mockingDetails;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

class FarmChatAttachmentIntegrationTest extends FarmChatAttachmentFixture {
    @MockitoSpyBean JdbcTemplate observedJdbc;
    @Test void fileOnlyReturnsEmptyStringAndFiveFilesMax() throws Exception {
        List<UUID> ids=new ArrayList<>(); for(int i=0;i<5;i++) ids.add(ready());
        MvcResult result=send("five",null,ids);
        assertThat(result.getResponse().getStatus()).isEqualTo(201);
        assertThat(data(result).path("content").asString()).isEmpty();
        assertThat(data(result).path("attachments").size()).isEqualTo(5);
        for(int i=0;i<5;i++) {
            assertThat(data(result).path("attachments").get(i).path("id").asString()).isEqualTo(ids.get(i).toString());
            assertThat(state(ids.get(i))).isEqualTo("BOUND"); assertThat(reserved(ids.get(i))).isPositive();
        }
        assertThat(send("six","hello",List.of(ids.get(0),ids.get(1),ids.get(2),ids.get(3),ids.get(4),UUID.randomUUID())).getResponse().getStatus()).isEqualTo(400);
        assertThat(send("empty",null,List.of()).getResponse().getStatus()).isEqualTo(400);
    }

    @Test void textWithFileReplaysBoundIdsInOriginalOrder() throws Exception {
        UUID first=ready(),second=ready();
        MvcResult sent=send("ordered"," hello ",List.of(first,second));
        assertThat(sent.getResponse().getStatus()).isEqualTo(201);
        assertThat(data(sent).path("attachments").size()).isEqualTo(2);
        MvcResult replay=send("ordered","hello",List.of(first,second));
        assertThat(replay.getResponse().getStatus()).isEqualTo(201); assertThat(data(replay)).isEqualTo(data(sent));
        assertThat(sequence()).isEqualTo(1); assertThat(storage.puts.get()).isEqualTo(2);
    }

    @Test void sameKeyDifferentOrderConflict() throws Exception {
        UUID first=ready(),second=ready();
        assertThat(send("order","hello",List.of(first,second)).getResponse().getStatus()).isEqualTo(201);
        assertThat(send("order","hello",List.of(second,first)).getResponse().getStatus()).isEqualTo(409);
        assertThat(send("order","hello",List.of()).getResponse().getStatus()).isEqualTo(409);
        assertThat(sequence()).isEqualTo(1);
    }

    @Test void legacyTextReceiptStillReplays() throws Exception {
        UUID membership=jdbc.queryForObject("SELECT id FROM farm_memberships WHERE farm_id=? AND user_id=?",UUID.class,farm,actor.getId());
        UUID old=UUID.randomUUID();
        jdbc.update("INSERT INTO farm_chat_messages(id,conversation_id,sender_membership_id,content,sequence,command_key) VALUES (?,?,?,'legacy',1,'old-key')",
                old,conversation,membership);
        jdbc.update("UPDATE farm_chat_conversations SET last_sequence=1 WHERE id=?",conversation);
        var result=send("old-key"," legacy ",null);
        assertThat(result.getResponse().getStatus()).isEqualTo(201);
        assertThat(data(result).path("id").asString()).isEqualTo(old.toString());
        assertThat(data(result).path("attachments").isArray()).isTrue();
        assertThat(data(result).path("attachments").size()).isZero();
        UUID file=ready();
        assertThat(send("old-key","legacy",List.of(file)).getResponse().getStatus()).isEqualTo(409);
        assertThat(state(file)).isEqualTo("READY");
    }

    @Test void twentyMiBTotalAndUniqueIds() throws Exception {
        UUID id=ready();
        assertThat(send("duplicates","hello",List.of(id,id)).getResponse().getStatus()).isEqualTo(400);
        assertThat(sequence()).isZero(); assertThat(state(id)).isEqualTo("READY");
        // Boundary fixtures below exercise binding of validated manifest metadata, not parser/large-file proof.
        List<UUID> ids=List.of(id,ready(),ready(),ready(),ready());
        for(UUID file:ids) jdbc.update("UPDATE attachments SET expected_bytes=5242880,actual_bytes=5242880 WHERE id=?",file);
        assertThat(send("too-many-bytes","hello",ids).getResponse().getStatus()).isEqualTo(400);
        assertThat(sequence()).isZero();
        assertThat(send("exact-bytes","hello",ids.subList(0,4)).getResponse().getStatus()).isEqualTo(201);
        assertThat(state(ids.get(4))).isEqualTo("READY");
    }

    @Test void rollbackKeepsReadyAndSequence() throws Exception {
        UUID id=ready(),second=ready();
        // Fail the second state transition, after the first BOUND update and both link inserts.
        failDb("attachments","UPDATE","NEW.state='BOUND' AND NEW.id='"+second+"'::uuid");
        // Generic fixture database outage (P0001) is 500, not an input/idempotency conflict.
        try { assertThat(send("rollback","hello",List.of(id,second)).getResponse().getStatus()).isEqualTo(500); }
        finally { dropFailure(); }
        assertThat(state(id)).isEqualTo("READY"); assertThat(state(second)).isEqualTo("READY"); assertThat(sequence()).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_chat_messages WHERE conversation_id=?",Long.class,conversation)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM attachment_bindings WHERE farm_id=?",Long.class,farm)).isZero();
        assertThat(send("rollback","hello",List.of(id,second)).getResponse().getStatus()).isEqualTo(201);
        assertThat(state(id)).isEqualTo("BOUND");
    }

    @Test void revokedParticipantCannotBindOrReplay() throws Exception {
        UUID bound=ready(),unbound=ready();
        assertThat(send("before-revoke","hello",List.of(bound)).getResponse().getStatus()).isEqualTo(201);
        jdbc.update("DELETE FROM farm_chat_members WHERE conversation_id=? AND membership_id=(SELECT id FROM farm_memberships WHERE farm_id=? AND user_id=?)",
                conversation,farm,actor.getId());
        assertThat(send("before-revoke","hello",List.of(bound)).getResponse().getStatus()).isEqualTo(404);
        assertThat(send("after-revoke","hello",List.of(unbound)).getResponse().getStatus()).isEqualTo(404);
        assertThat(state(unbound)).isEqualTo("READY"); assertThat(sequence()).isEqualTo(1);
    }

    @Test void foreignScopeUnreadyExpiredAndReusedFilesNeverBind() throws Exception {
        UUID id=ready(); UUID other=newConversation();
        assertThat(sendTo(other,"other","hello",List.of(id)).getResponse().getStatus()).isIn(403,404);
        jdbc.update("UPDATE attachments SET expires_at=? WHERE id=?",Timestamp.from(Instant.now().minusSeconds(1)),id);
        assertThat(send("expired","hello",List.of(id)).getResponse().getStatus()).isEqualTo(409);
        jdbc.update("UPDATE attachments SET expires_at=? WHERE id=?",Timestamp.from(Instant.now().plusSeconds(60)),id);
        assertThat(send("first","hello",List.of(id)).getResponse().getStatus()).isEqualTo(201);
        assertThat(send("reuse","hello",List.of(id)).getResponse().getStatus()).isEqualTo(409);
        assertThat(sequence()).isEqualTo(1);
    }

    @Test void pagedMessagesBatchLoadsAttachments() throws Exception {
        List<UUID> ids=List.of(ready(),ready(),ready());
        for(int i=0;i<3;i++) assertThat(send("page-"+i,"message "+i,List.of(ids.get(i))).getResponse().getStatus()).isEqualTo(201);
        clearInvocations(observedJdbc);
        var first=mvc.perform(get("/farm-chat/conversations/{id}/messages",conversation)
                .header("Authorization","Bearer "+tokens.generateToken(worker)).header("X-Farm-Id",farm)
                .param("size","3").with(request->{request.setRemoteAddr(ip);return request;})).andReturn();
        assertThat(first.getResponse().getStatus()).isEqualTo(200);
        assertThat(data(first).path("items").size()).isEqualTo(3);
        for(int i=0;i<3;i++) assertThat(data(first).path("items").get(i).path("attachments").get(0).path("id").asString()).isEqualTo(ids.get(i).toString());
        // Observe the repository's public batch row-mapper call, without replacing real query results.
        long queries=mockingDetails(observedJdbc).getInvocations().stream().filter(call->
                call.getMethod().getName().equals("query") && call.getMethod().getParameterTypes().length==3
                        && call.getMethod().getParameterTypes()[1]==RowMapper.class
                        && call.getArgument(0) instanceof String sql && sql.contains("farm_chat_attachment_links")).count();
        assertThat(queries).isEqualTo(1);
        var page=mvc.perform(get("/farm-chat/conversations/{id}/messages",conversation)
                .header("Authorization","Bearer "+tokens.generateToken(worker)).header("X-Farm-Id",farm)
                .param("size","2").param("page","1").with(request->{request.setRemoteAddr(ip);return request;})).andReturn();
        assertThat(page.getResponse().getStatus()).isEqualTo(200);
        assertThat(data(page).path("items").size()).isEqualTo(1);
        assertThat(data(page).path("items").get(0).path("attachments").size()).isEqualTo(1);
        assertThat(data(page).path("items").get(0).path("attachments").get(0).path("id").asString()).isEqualTo(ids.get(2).toString());
        assertThat(data(page).path("page").path("totalElements").asLong()).isEqualTo(3);
    }

    @Test void otherUploaderPurposeAndUnreadyFileDeniedWithoutSequence() throws Exception {
        var owner=actor;
        UUID workerFile;
        try {actor=worker;workerFile=ready();} finally {actor=owner;}
        assertThat(send("not-mine","hello",List.of(workerFile)).getResponse().getStatus()).isIn(403,404);
        UUID supportFile=intent(3);
        assertThat(send("wrong-purpose","hello",List.of(supportFile)).getResponse().getStatus()).isIn(403,404);
        UUID pending=asActor(()->intents.create(caller(),"pending",new IntentRequest(
                Purpose.FARM_CHAT_MESSAGE,conversation,null,"pending.png","image/png",3)).id());
        assertThat(send("pending","hello",List.of(pending)).getResponse().getStatus()).isEqualTo(409);
        assertThat(sequence()).isZero(); assertThat(state(workerFile)).isEqualTo("READY");
    }

    @Test void databaseRejectsEmptyMessageAndCrossParentLinkEvenWithoutService() throws Exception {
        UUID membership=jdbc.queryForObject("SELECT id FROM farm_memberships WHERE farm_id=? AND user_id=?",UUID.class,farm,actor.getId());
        assertThatThrownBy(()->transactions.executeWithoutResult(status->jdbc.update(
                "INSERT INTO farm_chat_messages(id,conversation_id,sender_membership_id,content,sequence,command_key) VALUES (?,?,?,'',1,'direct-empty')",
                UUID.randomUUID(),conversation,membership))).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_chat_messages WHERE conversation_id=?",Long.class,conversation)).isZero();
        UUID file=ready(),other=newConversation();
        var message=sendTo(other,"other-parent","text",List.of());
        UUID resource=UUID.fromString(data(message).path("id").asString());
        assertThatThrownBy(()->transactions.executeWithoutResult(status->{
            jdbc.update("INSERT INTO attachment_bindings(attachment_id,farm_id,purpose) VALUES (?,?,'FARM_CHAT_MESSAGE')",file,farm);
            jdbc.update("INSERT INTO farm_chat_attachment_links(attachment_id,farm_id,purpose,conversation_id,message_id,position) VALUES (?,?,'FARM_CHAT_MESSAGE',?,?,0)",file,farm,conversation,resource);
        })).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(state(file)).isEqualTo("READY");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM attachment_bindings WHERE attachment_id=?",Long.class,file)).isZero();
    }
}
