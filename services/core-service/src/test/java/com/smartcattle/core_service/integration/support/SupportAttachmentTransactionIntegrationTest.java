package com.smartcattle.core_service.integration.support;

import com.smartcattle.core_service.testsupport.attachment.SupportAttachmentFixture;

import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Purpose;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SupportAttachmentTransactionIntegrationTest extends SupportAttachmentFixture {
    @Test void openingRollbackRetainsReadyDraftAndSameKeyCanRetry() throws Exception {
        UUID draft=draft(Purpose.SUPPORT_CONVERSATION_CREATE);
        UUID file=ready(Purpose.SUPPORT_CONVERSATION_CREATE,null,draft);
        failDb("cattle_command_receipts","INSERT","NEW.command_key='rollback'");
        assertThat(create("rollback","Help",draft,List.of(file)).getResponse().getStatus()).isEqualTo(500);
        assertThat(state(file)).isEqualTo("READY");
        assertThat(jdbc.queryForObject("SELECT consumed_at IS NULL FROM attachment_drafts WHERE id=?",Boolean.class,draft)).isTrue();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM support_messages WHERE conversation_id IN (SELECT id FROM support_conversations WHERE farm_id=?)",Long.class,farm)).isZero();
        dropFailure();
        assertThat(create("rollback","Help",draft,List.of(file)).getResponse().getStatus()).isEqualTo(201);
        assertThat(state(file)).isEqualTo("BOUND");
    }
    @Test void concurrentCreatesConsumeDraftForOnlyOneParent() throws Exception {
        UUID draft=draft(Purpose.SUPPORT_CONVERSATION_CREATE);
        UUID file=ready(Purpose.SUPPORT_CONVERSATION_CREATE,null,draft);
        var pool=Executors.newFixedThreadPool(2);var start=new CountDownLatch(1);
        try {
            var a=pool.submit(()->{start.await();return create("a","Help",draft,List.of(file));});
            var b=pool.submit(()->{start.await();return create("b","Help",draft,List.of(file));});
            start.countDown();
            assertThat(List.of(a.get(15,TimeUnit.SECONDS).getResponse().getStatus(),b.get(15,TimeUnit.SECONDS).getResponse().getStatus()))
                    .containsExactlyInAnyOrder(201,409);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM support_conversation_draft_consumptions WHERE draft_id=?",Long.class,draft)).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM cattle_command_receipts WHERE farm_id=?",Long.class,farm)).isEqualTo(1);
        } finally {start.countDown();pool.shutdownNow();assertThat(pool.awaitTermination(10,TimeUnit.SECONDS)).isTrue();}
    }
    @Test void secondFileBindFailureRollsBackOpeningDraftAndFirstFile() throws Exception {
        UUID draft=draft(Purpose.SUPPORT_CONVERSATION_CREATE);
        UUID a=ready(Purpose.SUPPORT_CONVERSATION_CREATE,null,draft);
        UUID b=ready(Purpose.SUPPORT_CONVERSATION_CREATE,null,draft);
        failDb("attachments","UPDATE","NEW.id='"+b+"'::uuid AND NEW.state='BOUND'");
        assertThat(create("two","Help",draft,List.of(a,b)).getResponse().getStatus()).isEqualTo(500);
        assertThat(state(a)).isEqualTo("READY");assertThat(state(b)).isEqualTo("READY");
        assertThat(jdbc.queryForObject("SELECT consumed_at IS NULL FROM attachment_drafts WHERE id=?",Boolean.class,draft)).isTrue();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM attachment_bindings WHERE farm_id=?",Long.class,farm)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM support_conversation_draft_consumptions WHERE farm_id=?",Long.class,farm)).isZero();
        dropFailure();assertThat(create("two","Help",draft,List.of(a,b)).getResponse().getStatus()).isEqualTo(201);
    }
    @Test void databaseRejectsEmptyMessageWithoutFile() {
        assertThatThrownBy(()->transactions.executeWithoutResult(status->jdbc.update("""
                INSERT INTO support_messages(id,conversation_id,sender_user_id,command_scope,command_key,content,sequence)
                VALUES (?,?,?,'MESSAGE','empty','',1)
                """,UUID.randomUUID(),parent,actor.getId()))).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM support_messages WHERE conversation_id=?",Long.class,parent)).isZero();
    }
    @Test void databaseRejectsCrossConversationLinkEvenWithoutService() throws Exception {
        UUID file=ready(Purpose.SUPPORT_CONVERSATION_MESSAGE,parent,null);
        var other=create("other-parent","Help",null,List.of());
        UUID conversation=UUID.fromString(data(other).path("id").asString());
        var message=send(actor,conversation,"other-message","text",List.of());
        UUID resource=UUID.fromString(data(message).path("id").asString());
        assertThatThrownBy(()->transactions.executeWithoutResult(status->{
            jdbc.update("INSERT INTO attachment_bindings(attachment_id,farm_id,purpose) VALUES (?,?,'SUPPORT_CONVERSATION_MESSAGE')",file,farm);
            jdbc.update("""
                    INSERT INTO support_conversation_attachment_links(attachment_id,farm_id,uploader_id,purpose,
                        conversation_id,message_id,message_scope,source_conversation_id,position)
                    VALUES (?,?,?,'SUPPORT_CONVERSATION_MESSAGE',?,?,'MESSAGE',?,0)
                    """,file,farm,actor.getId(),parent,resource,parent);
        })).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(state(file)).isEqualTo("READY");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM attachment_bindings WHERE attachment_id=?",Long.class,file)).isZero();
    }
}
