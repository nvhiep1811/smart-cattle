package com.smartcattle.core_service.integration.attachment;

import com.smartcattle.core_service.testsupport.attachment.TicketAttachmentFixture;

import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Purpose;
import com.smartcattle.core_service.domain.attachment.api.AttachmentDtos.IntentRequest;
import com.smartcattle.core_service.domain.attachment.internal.AttachmentDownloadService;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.domain.auth.entity.User;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpServletResponse;
import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.WriteListener;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/** Actual HTTP/auth/DB/Redis boundary; only R2 and antivirus are fixture providers. */
class AttachmentHttpIntegrationTest extends TicketAttachmentFixture {
    @Autowired AttachmentDownloadService downloads;
    @Test void intentReturnsOnlyAuthenticatedCorePathsAndUploadsReplay() throws Exception {
        byte[] bytes={1,2,3};
        String body=json.writeValueAsString(new IntentRequest(
                Purpose.SUPPORT_CONVERSATION_MESSAGE,parent,null,"fixture.png","image/png",bytes.length));
        var intent=http(actor,post("/attachments/uploads").header("Idempotency-Key","intent")
                .contentType(MediaType.APPLICATION_JSON).content(body));
        assertThat(intent.getResponse().getStatus()).isEqualTo(201);
        UUID id=UUID.fromString(data(intent).path("id").asString());
        assertThat(data(intent).path("uploadPath").asString()).isEqualTo("/api/v1/attachments/"+id+"/content");
        assertThat(data(intent).path("statusPath").asString()).isEqualTo("/api/v1/attachments/"+id);
        assertThat(data(intent).path("downloadPath").isNull()).isTrue();
        assertThat(http(actor,put("/attachments/{id}/content",id).contentType("image/png").content(bytes))
                .getResponse().getStatus()).isEqualTo(202);
        assertThat(http(actor,put("/attachments/{id}/content",id).contentType("image/png").content(bytes))
                .getResponse().getStatus()).isEqualTo(200);
        assertThat(storage.puts.get()).isEqualTo(1);
        assertThat(http(actor,put("/attachments/{id}/content",id).contentType("image/png").content(new byte[]{3,2,1}))
                .getResponse().getStatus()).isEqualTo(409);
    }
    @Test void anonymousAndForeignDownloadDenied() throws Exception {
        UUID id=boundOpening();
        assertThat(mvc.perform(get("/attachments/{id}/content",id)).andReturn().getResponse().getStatus()).isEqualTo(401);
        assertThat(http(other,get("/attachments/{id}/content",id)).getResponse().getStatus()).isIn(403,404);
        assertThat(http(actor,get("/attachments/{id}/content",id).header("X-Farm-Id",UUID.randomUUID()))
                .getResponse().getStatus()).isIn(403,404);
    }
    @Test void binaryHeadersAndNoSignedUrl() throws Exception {
        UUID id=boundOpening();
        byte[] expected=storage.objects.get(attempt(id));
        var response=http(actor,get("/attachments/{id}/content",id)).getResponse();
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getContentAsByteArray()).isEqualTo(expected);
        assertThat(response.getContentType()).isEqualTo("image/png");
        assertThat(response.getHeader("Cache-Control")).isEqualTo("no-store");
        assertThat(response.getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(response.getHeader("Content-Disposition")).startsWith("attachment;");
        var metadata=http(actor,get("/attachments/{id}",id));
        assertThat(metadata.getResponse().getStatus()).isEqualTo(200);
        assertThat(data(metadata).path("downloadPath").asString()).isEqualTo("/api/v1/attachments/"+id+"/content");
        assertThat(metadata.getResponse().getContentAsString()).doesNotContain("sha256","bucket","objectKey","https://");
    }
    @Test void adminReadsBoundCreateViaActualMessageButCannotPollUnboundDraft() throws Exception {
        UUID draft=draft(Purpose.SUPPORT_TICKET_CREATE), id=ready(Purpose.SUPPORT_TICKET_CREATE,null,draft);
        assertThat(http(admin,get("/admin/attachments/{id}",id)).getResponse().getStatus()).isEqualTo(403);
        assertThat(createTicket("open","Help",draft,List.of(id)).getResponse().getStatus()).isEqualTo(201);
        jdbc.update("UPDATE farms SET status='SUSPENDED' WHERE id=?",farm);
        var result=http(admin,get("/admin/attachments/{id}/content",id));
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        assertThat(http(admin,get("/attachments/{id}/content",id)).getResponse().getStatus()).isEqualTo(403);
        assertThat(http(actor,get("/attachments/{id}/content",id)).getResponse().getStatus()).isEqualTo(403);
    }
    @Test void boundNeverCancelledAndUnboundNeverDownloaded() throws Exception {
        UUID pending=intent(3);
        assertThat(http(actor,get("/attachments/{id}/content",pending)).getResponse().getStatus()).isEqualTo(409);
        assertThat(http(other,get("/attachments/{id}",pending)).getResponse().getStatus()).isIn(403,404);
        var cancelled=http(actor,delete("/attachments/{id}",pending));
        assertThat(cancelled.getResponse().getStatus()).isEqualTo(200);
        assertThat(data(cancelled).path("state").asString()).isEqualTo("DELETED");
        UUID bound=boundOpening();
        assertThat(http(actor,delete("/attachments/{id}",bound)).getResponse().getStatus()).isIn(403,409);
    }
    @Test void revokedMembershipAndUserDenyNextDownload() throws Exception {
        UUID id=boundOpening();
        assertThat(http(actor,get("/attachments/{id}/content",id)).getResponse().getStatus()).isEqualTo(200);
        jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE farm_id=? AND user_id=?",farm,actor.getId());
        assertThat(http(actor,get("/attachments/{id}/content",id)).getResponse().getStatus()).isEqualTo(403);
        jdbc.update("UPDATE farm_memberships SET status='ACTIVE' WHERE farm_id=? AND user_id=?",farm,actor.getId());
        jdbc.update("UPDATE users SET enabled=false WHERE id=?",actor.getId());
        assertThat(http(actor,get("/attachments/{id}/content",id)).getResponse().getStatus()).isIn(401,403);
    }
    @Test void metadataBodyLimitAppliesBeforeParsing() throws Exception {
        var result=http(actor,post("/attachments/uploads").contentType(MediaType.APPLICATION_JSON).content(" ".repeat(16385)));
        assertThat(result.getResponse().getStatus()).isEqualTo(413);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM attachments WHERE farm_id=?",Long.class,farm)).isZero();
    }
    @Test void declaredBinaryOverLimitNeverReachesStorage() throws Exception {
        UUID id=intent(3);
        var result=http(actor,put("/attachments/{id}/content",id).contentType("image/png").content(new byte[1])
                .with(request->{request.removeHeader("Content-Length");request.addHeader("Content-Length",10485761); return request;}));
        assertThat(result.getResponse().getStatus()).isEqualTo(413);
        assertThat(storage.puts.get()).isZero();
    }
    @Test void exactIntentByteLimitAndUnsupportedType() throws Exception {
        UUID id=intent(3);
        assertThat(http(actor,put("/attachments/{id}/content",id).contentType("image/png").content(new byte[4]))
                .getResponse().getStatus()).isEqualTo(413);
        assertThat(http(actor,put("/attachments/{id}/content",id).contentType("image/png").content(new byte[2]))
                .getResponse().getStatus()).isEqualTo(400);
        assertThat(http(actor,put("/attachments/{id}/content",id).contentType("text/html").content(new byte[3]))
                .getResponse().getStatus()).isEqualTo(415);
        assertThat(storage.puts.get()).isZero();
    }
    @Test void tenantCannotUseAdminAliasesAndAdminCannotCreateDraft() throws Exception {
        String body=json.writeValueAsString(new IntentRequest(Purpose.SUPPORT_CONVERSATION_MESSAGE,parent,null,"fixture.png","image/png",3));
        assertThat(http(actor,post("/admin/attachments/uploads").contentType(MediaType.APPLICATION_JSON).content(body))
                .getResponse().getStatus()).isEqualTo(403);
        assertThat(http(admin,post("/attachment-drafts").header("Idempotency-Key","draft")
                .contentType(MediaType.APPLICATION_JSON).content("{\"purpose\":\"SUPPORT_TICKET_CREATE\"}"))
                .getResponse().getStatus()).isEqualTo(403);
        var result=http(actor,post("/attachment-drafts").header("Idempotency-Key","draft")
                .contentType(MediaType.APPLICATION_JSON).content("{\"purpose\":\"SUPPORT_TICKET_CREATE\"}"));
        assertThat(result.getResponse().getStatus()).isEqualTo(201);
        assertThat(data(result).path("id").asString()).isNotBlank();
    }
    @Test void interruptedDownloadClosesStorageAndLeavesNoActorPermit() throws Exception {
        UUID id=boundOpening();
        var closed=new AtomicBoolean();
        storage.readFactory=()->new ByteArrayInputStream(new byte[0]) {
            @Override public synchronized int read(byte[] bytes,int offset,int length) { throw new IllegalStateException("fixture read failed"); }
            @Override public void close() { closed.set(true); }
        };
        assertThat(http(actor,get("/attachments/{id}/content",id)).getResponse().getStatus()).isEqualTo(503);
        assertThat(closed).isTrue();
        assertThat(redis.opsForZSet().size("attachment:download:"+actor.getId())).isIn(null,0L);
    }
    @Test void outputDisconnectReleasesPermitAndClosesR2() throws Exception {
        UUID id=boundOpening();var closed=new AtomicBoolean();
        byte[] bytes=storage.objects.get(attempt(id));
        storage.readFactory=()->new ByteArrayInputStream(bytes) { @Override public void close() { closed.set(true); } };
        var committed=new AtomicBoolean();
        var response=new MockHttpServletResponse() {
            @Override public boolean isCommitted() { return committed.get(); }
            @Override public ServletOutputStream getOutputStream() {
                return new ServletOutputStream() {
                    @Override public boolean isReady() { return true; }
                    @Override public void setWriteListener(WriteListener listener) { throw new UnsupportedOperationException(); }
                    @Override public void write(int value) throws IOException { committed.set(true);throw new IOException("Fixture client disconnected"); }
                };
            }
        };
        asActor(()->{
            assertThatThrownBy(()->downloads.download(caller(),id,response)).isInstanceOf(IOException.class);
            return null;
        });
        assertThat(closed).isTrue();
        assertThat(redis.opsForZSet().size("attachment:download:"+actor.getId())).isIn(null,0L);
    }
    @Test void supportConversationOpeningIsReadableViaAdminAlias() throws Exception {
        UUID draft=draft(Purpose.SUPPORT_CONVERSATION_CREATE),id=ready(Purpose.SUPPORT_CONVERSATION_CREATE,null,draft);
        assertThat(create("open-conversation","Help",draft,List.of(id)).getResponse().getStatus()).isEqualTo(201);
        assertThat(http(admin,get("/admin/attachments/{id}/content",id)).getResponse().getStatus()).isEqualTo(200);
        assertThat(http(other,get("/attachments/{id}/content",id)).getResponse().getStatus()).isEqualTo(404);
    }
    @Test void expiredDraftCannotReceiveBytesAndInFlightDuplicateCannotOverwrite() throws Exception {
        UUID draft=draft(Purpose.SUPPORT_TICKET_CREATE);
        UUID expired=asActor(()->intents.create(caller(),"expired",new IntentRequest(Purpose.SUPPORT_TICKET_CREATE,null,draft,"fixture.png","image/png",3)).id());
        jdbc.update("UPDATE attachment_drafts SET expires_at=? WHERE id=?",Timestamp.from(Instant.now().minusSeconds(10)),draft);
        assertThat(http(actor,put("/attachments/{id}/content",expired).contentType("image/png").content(new byte[3])).getResponse().getStatus()).isEqualTo(409);
        UUID pending=intent(3);
        asActor(()->{journal.claim(caller(),pending,3,"0".repeat(64),Instant.now());return null;});
        assertThat(http(actor,put("/attachments/{id}/content",pending).contentType("image/png").content(new byte[3])).getResponse().getStatus()).isEqualTo(409);
        assertThat(storage.puts.get()).isZero();
    }
    @Test void mutationRateIsSharedAcrossIntentDraftCancelAndCannotBeBypassedByNewIp() throws Exception {
        String intent=json.writeValueAsString(new IntentRequest(Purpose.SUPPORT_CONVERSATION_MESSAGE,parent,null,"fixture.png","image/png",3));
        UUID pending=null;
        for(int i=0;i<10;i++) {
            var result=http(actor,post("/attachments/uploads").header("Idempotency-Key","intent-"+i).contentType(MediaType.APPLICATION_JSON).content(intent));
            assertThat(result.getResponse().getStatus()).isEqualTo(201);pending=UUID.fromString(data(result).path("id").asString());
            assertThat(http(actor,post("/attachment-drafts").header("Idempotency-Key","draft-"+i).contentType(MediaType.APPLICATION_JSON)
                    .content("{\"purpose\":\"SUPPORT_TICKET_CREATE\"}")).getResponse().getStatus()).isEqualTo(201);
        }
        ip="changed_"+UUID.randomUUID();
        assertThat(http(actor,delete("/attachments/{id}",pending)).getResponse().getStatus()).isEqualTo(429);
        assertThat(state(pending)).isEqualTo("PENDING_UPLOAD");
    }
    @Test void intentUnsupportedTypeAndOversizeHaveStableHttpErrors() throws Exception {
        for(String type:new String[]{"text/html","image/png"}) {
            var body=new IntentRequest(Purpose.SUPPORT_CONVERSATION_MESSAGE,parent,null,"fixture.png",type,5242881);
            var result=http(actor,post("/attachments/uploads").header("Idempotency-Key",UUID.randomUUID().toString())
                    .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)));
            assertThat(result.getResponse().getStatus()).isEqualTo(type.equals("image/png")?413:415);
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM attachments WHERE farm_id=?",Long.class,farm)).isZero();
    }
    private UUID boundOpening() throws Exception {
        UUID draft=draft(Purpose.SUPPORT_TICKET_CREATE), id=ready(Purpose.SUPPORT_TICKET_CREATE,null,draft);
        assertThat(createTicket(UUID.randomUUID().toString(),"Help",draft,List.of(id)).getResponse().getStatus()).isEqualTo(201);
        return id;
    }
    private MvcResult http(User user,MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header("Authorization","Bearer "+tokens.generateToken(user))
                .header("X-Farm-Id",farm).with(r->{r.setRemoteAddr(ip);return r;})).andReturn();
    }
}
