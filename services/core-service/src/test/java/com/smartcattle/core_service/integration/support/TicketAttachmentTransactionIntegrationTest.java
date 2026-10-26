package com.smartcattle.core_service.integration.support;

import com.smartcattle.core_service.testsupport.attachment.TicketAttachmentFixture;

import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Purpose;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Caller;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.BindingTarget;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.AccessChannel;
import com.smartcattle.core_service.domain.attachment.api.AttachmentDtos.DraftRequest;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.http.MediaType;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mockingDetails;

class TicketAttachmentTransactionIntegrationTest extends TicketAttachmentFixture {
    @MockitoSpyBean JdbcTemplate observedJdbc;
    @Test void workflowDetailResponsesKeepOpeningFilesAfterClassificationAssignmentAndDecisions() throws Exception {
        UUID draft=draft(Purpose.SUPPORT_TICKET_CREATE),file=ready(Purpose.SUPPORT_TICKET_CREATE,null,draft);
        var created=createTicket("workflow","Help",draft,List.of(file));
        UUID ticket=UUID.fromString(data(created).path("id").asString());
        var expected=data(created).path("attachments");
        var adminExpected=expected.deepCopy();
        ((ObjectNode)adminExpected.get(0)).put("downloadPath","/api/v1/admin/attachments/"+file+"/content");
        assertThat(adminPatch(ticket,"classification","{\"category\":\"BILLING\",\"priority\":\"HIGH\",\"expectedVersion\":0}").path("attachments")).isEqualTo(adminExpected);
        assertThat(adminPatch(ticket,"assignment","{\"assignedAdminId\":\""+admin.getId()+"\",\"expectedVersion\":1}").path("attachments")).isEqualTo(adminExpected);
        assertThat(adminPatch(ticket,"status","{\"status\":\"IN_PROGRESS\",\"expectedVersion\":2}").path("attachments")).isEqualTo(adminExpected);
        assertThat(adminPatch(ticket,"status","{\"status\":\"RESOLVED\",\"expectedVersion\":3}").path("attachments")).isEqualTo(adminExpected);
        var reopen=mvc.perform(post("/support-tickets/"+ticket+"/reopen")
                .header("Authorization","Bearer "+tokens.generateToken(actor)).header("X-Farm-Id",farm)
                .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"Still unresolved\",\"expectedVersion\":4}")
                .with(request->{request.setRemoteAddr(ip);return request;})).andReturn();
        assertThat(reopen.getResponse().getStatus()).isEqualTo(200);assertThat(data(reopen).path("attachments")).isEqualTo(expected);
        assertThat(adminPatch(ticket,"status","{\"status\":\"RESOLVED\",\"expectedVersion\":5}").path("attachments")).isEqualTo(adminExpected);
        var accept=mvc.perform(post("/support-tickets/"+ticket+"/accept")
                .header("Authorization","Bearer "+tokens.generateToken(actor)).header("X-Farm-Id",farm)
                .contentType(MediaType.APPLICATION_JSON).content("{\"expectedVersion\":6}")
                .with(request->{request.setRemoteAddr(ip);return request;})).andReturn();
        assertThat(accept.getResponse().getStatus()).isEqualTo(200);assertThat(data(accept).path("attachments")).isEqualTo(expected);
    }
    private JsonNode adminPatch(UUID ticket,String action,String body) throws Exception {
        var result=mvc.perform(patch("/admin/support-tickets/"+ticket+"/"+action)
                .header("Authorization","Bearer "+tokens.generateToken(admin)).contentType(MediaType.APPLICATION_JSON).content(body)
                .with(request->{request.setRemoteAddr(ip);return request;})).andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        return data(result);
    }
    @Test void createReplayRejectsReorderedFilesAndOldReceiptDefaultsToEmptyFiles() throws Exception {
        UUID draft=draft(Purpose.SUPPORT_TICKET_CREATE),a=ready(Purpose.SUPPORT_TICKET_CREATE,null,draft),b=ready(Purpose.SUPPORT_TICKET_CREATE,null,draft);
        var created=createTicket("ordered","Help",draft,List.of(b,a));
        assertThat(created.getResponse().getStatus()).isEqualTo(201);
        assertThat(createTicket("ordered","Help",draft,List.of(a,b)).getResponse().getStatus()).isEqualTo(409);
        assertThat(data(createTicket("ordered","Help",draft,List.of(b,a)))).isEqualTo(data(created));
        var legacy=createTicket("legacy-receipt","Help",null,null);
        assertThat(legacy.getResponse().getStatus()).isEqualTo(201);
        jdbc.update("UPDATE cattle_command_receipts SET response=response-'attachments' WHERE farm_id=? AND command_key='legacy-receipt'",farm);
        assertThat(data(createTicket("legacy-receipt","Help",null,List.of()))).isEqualTo(data(legacy));
    }
    @Test void crossFarmBatchReadAndForeignCreatorCannotSeeFiles() throws Exception {
        UUID ticket=ticket(),file=ready(Purpose.SUPPORT_TICKET_MESSAGE,ticket,null);
        var sent=reply(actor,ticket,"file","Text",List.of(file));
        UUID message=UUID.fromString(data(sent).path("id").asString());
        UUID secondFarm=UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name,status) VALUES (?,'Attachment isolated farm','ACTIVE')",secondFarm);
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status) VALUES (?,?,?,'FARM_OWNER','ACTIVE')",UUID.randomUUID(),secondFarm,other.getId());
        try {
            assertThatThrownBy(()->asUser(other,()->transactions.execute(status->bindings.listForResources(
                    new Caller(other.getId(),secondFarm,AccessChannel.TENANT),Purpose.SUPPORT_TICKET_MESSAGE,List.of(message)))))
                    .isInstanceOf(AppException.class).satisfies(error->assertThat(((AppException)error).getErrorCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND));
            assertThatThrownBy(()->asUser(other,()->transactions.execute(status->bindings.listForResources(
                    new Caller(other.getId(),farm,AccessChannel.TENANT),Purpose.SUPPORT_TICKET_MESSAGE,List.of(message)))))
                    .isInstanceOf(AppException.class).satisfies(error->assertThat(((AppException)error).getErrorCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND));
        } finally {
            jdbc.update("DELETE FROM farm_memberships WHERE farm_id=?",secondFarm);
            jdbc.update("DELETE FROM farms WHERE id=?",secondFarm);
        }
    }
    @Test void concurrentCreatesConsumeOnlyOneDraft() throws Exception {
        UUID draft=draft(Purpose.SUPPORT_TICKET_CREATE),file=ready(Purpose.SUPPORT_TICKET_CREATE,null,draft);
        var pool=Executors.newFixedThreadPool(2);var start=new CountDownLatch(1);
        try {
            var a=pool.submit(()->{start.await();return createTicket("a","Help",draft,List.of(file));});
            var b=pool.submit(()->{start.await();return createTicket("b","Help",draft,List.of(file));});
            start.countDown();
            assertThat(List.of(a.get(20,TimeUnit.SECONDS).getResponse().getStatus(),b.get(20,TimeUnit.SECONDS).getResponse().getStatus()))
                    .containsExactlyInAnyOrder(201,409);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM support_ticket_draft_consumptions WHERE draft_id=?",Long.class,draft)).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM support_tickets WHERE farm_id=?",Long.class,farm)).isEqualTo(1);
        } finally {start.countDown();pool.shutdownNow();assertThat(pool.awaitTermination(10,TimeUnit.SECONDS)).isTrue();}
    }
    @Test void concurrentReplyReplayDoesNotAdvanceSequenceTwice() throws Exception {
        UUID ticket=ticket(),file=ready(Purpose.SUPPORT_TICKET_MESSAGE,ticket,null);
        var pool=Executors.newFixedThreadPool(2);var start=new CountDownLatch(1);
        try {
            var a=pool.submit(()->{start.await();return reply(actor,ticket,"same",null,List.of(file));});
            var b=pool.submit(()->{start.await();return reply(actor,ticket,"same",null,List.of(file));});
            start.countDown();var first=a.get(20,TimeUnit.SECONDS);var second=b.get(20,TimeUnit.SECONDS);
            assertThat(first.getResponse().getStatus()).isEqualTo(201);assertThat(second.getResponse().getStatus()).isEqualTo(201);
            assertThat(data(first)).isEqualTo(data(second));
            assertThat(jdbc.queryForObject("SELECT version FROM support_tickets WHERE id=?",Long.class,ticket)).isEqualTo(1);
            assertThat(ticketRead(actor,ticket,true).size()).isEqualTo(1);
        } finally {start.countDown();pool.shutdownNow();assertThat(pool.awaitTermination(10,TimeUnit.SECONDS)).isTrue();}
    }
    @Test void secondFileFailureRollsBackOpeningAndEmail() throws Exception {
        UUID draft=draft(Purpose.SUPPORT_TICKET_CREATE),a=ready(Purpose.SUPPORT_TICKET_CREATE,null,draft),b=ready(Purpose.SUPPORT_TICKET_CREATE,null,draft);
        long before=jdbc.queryForObject("SELECT count(*) FROM email_outbox",Long.class);
        failDb("attachments","UPDATE","NEW.id='"+b+"'::uuid AND NEW.state='BOUND'");
        assertThat(createTicket("rollback","Help",draft,List.of(a,b)).getResponse().getStatus()).isEqualTo(500);
        assertThat(state(a)).isEqualTo("READY");assertThat(state(b)).isEqualTo("READY");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM attachment_bindings WHERE farm_id=?",Long.class,farm)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM support_ticket_draft_consumptions WHERE farm_id=?",Long.class,farm)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM email_outbox",Long.class)).isEqualTo(before);
        dropFailure();assertThat(createTicket("rollback","Help",draft,List.of(a,b)).getResponse().getStatus()).isEqualTo(201);
    }
    @Test void directBindingRetryWorksAfterConsumptionAndClosure() throws Exception {
        UUID draft=draft(Purpose.SUPPORT_TICKET_CREATE),file=ready(Purpose.SUPPORT_TICKET_CREATE,null,draft);
        var created=createTicket("opening","Help",draft,List.of(file));
        UUID ticket=UUID.fromString(data(created).path("id").asString());
        UUID message=UUID.fromString(ticketRead(actor,ticket,true).get(0).path("id").asString());
        jdbc.update("UPDATE support_tickets SET status='CLOSED' WHERE id=?",ticket);
        var files=asActor(()->transactions.execute(status->bindings.bindDraft(new Caller(actor.getId(),farm,AccessChannel.TENANT),
                new BindingTarget(farm,Purpose.SUPPORT_TICKET_MESSAGE,ticket,message),draft,List.of(file))));
        assertThat(files).hasSize(1);assertThat(files.getFirst().id()).isEqualTo(file);
    }
    @Test void databaseRejectsEmptyMessageWithoutFile() throws Exception {
        UUID ticket=ticket();
        assertThatThrownBy(()->transactions.executeWithoutResult(status->jdbc.update("""
                INSERT INTO support_ticket_messages(id,ticket_id,sender_user_id,command_key,content,sequence)
                VALUES (?,?,?,'empty','',1)
                """,UUID.randomUUID(),ticket,actor.getId()))).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(ticketRead(actor,ticket,true).size()).isZero();
    }
    @Test void databaseRejectsCrossTicketLinkWithoutService() throws Exception {
        UUID a=ticket(),b=ticket(),file=ready(Purpose.SUPPORT_TICKET_MESSAGE,a,null);
        var reply=reply(actor,b,"text","Help",null);
        UUID message=UUID.fromString(data(reply).path("id").asString());
        assertThatThrownBy(()->transactions.executeWithoutResult(status->{
            jdbc.update("INSERT INTO attachment_bindings(attachment_id,farm_id,purpose) VALUES (?,?,'SUPPORT_TICKET_MESSAGE')",file,farm);
            jdbc.update("""
                    INSERT INTO support_ticket_attachment_links(attachment_id,farm_id,uploader_id,purpose,ticket_id,message_id,
                        message_scope,source_ticket_id,position) VALUES (?,?,?,'SUPPORT_TICKET_MESSAGE',?,?,'MESSAGE',?,0)
                    """,file,farm,actor.getId(),a,message,a);
        })).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(state(file)).isEqualTo("READY");
    }
    @Test void foreignCreatorAndUploaderAreDenied() throws Exception {
        UUID draft=asUser(other,()->intents.createDraft(new Caller(other.getId(),farm,AccessChannel.TENANT),"foreign",new DraftRequest(Purpose.SUPPORT_TICKET_CREATE)).id());
        UUID file=ready(other,Purpose.SUPPORT_TICKET_CREATE,null,draft);
        assertThat(createTicket("foreign","Help",draft,List.of(file)).getResponse().getStatus()).isEqualTo(404);
        UUID ticket=ticket(),adminFile=ready(admin,Purpose.SUPPORT_TICKET_MESSAGE,ticket,null);
        assertThat(reply(actor,ticket,"uploader","Text",List.of(adminFile)).getResponse().getStatus()).isEqualTo(404);
        assertThat(reply(other,ticket,"creator","Text",List.of(adminFile)).getResponse().getStatus()).isEqualTo(404);
        assertThat(state(adminFile)).isEqualTo("READY");
    }
    @Test void pageHydratesAttachmentsInOneQuery() throws Exception {
        UUID ticket=ticket();
        for(int i=0;i<3;i++) {
            UUID file=ready(Purpose.SUPPORT_TICKET_MESSAGE,ticket,null);
            assertThat(reply(actor,ticket,"page"+i,null,List.of(file)).getResponse().getStatus()).isEqualTo(201);
        }
        clearInvocations(observedJdbc);
        assertThat(ticketRead(actor,ticket,true).size()).isEqualTo(3);
        long count=mockingDetails(observedJdbc).getInvocations().stream().filter(call->call.getMethod().getName().equals("query")
                && call.getMethod().getParameterCount()==3 && call.getMethod().getParameterTypes()[1]==RowMapper.class
                && call.getArguments().length>0 && call.getArguments()[0] instanceof String sql
                && sql.contains("LEFT JOIN support_ticket_attachment_links")).count();
        assertThat(count).isEqualTo(1);
    }
}
