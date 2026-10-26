package com.smartcattle.core_service.integration.attachment;

import com.smartcattle.core_service.testsupport.attachment.TicketAttachmentFixture;

import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Purpose;
import java.io.ByteArrayInputStream;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/** Browser-visible results with real security/filter ordering, not only no-Origin requests. */
class AttachmentCorsIntegrationTest extends TicketAttachmentFixture {
    private static final String ORIGIN="http://localhost:5173";

    @Test void browserCanReadDownloadFilename() throws Exception {
        UUID id=opening();
        var response=request(get("/attachments/{id}/content",id)).getResponse();
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getHeader("Access-Control-Allow-Origin")).isEqualTo(ORIGIN);
        assertThat(response.getHeader("Access-Control-Expose-Headers")).contains("Content-Disposition","Retry-After");
        assertThat(response.getContentAsByteArray()).isEqualTo(storage.objects.get(attempt(id)));
    }

    @Test void failedPrivateReadPreservesBrowserCorsAndReturnsOnlyJson() throws Exception {
        UUID id=opening();
        storage.readFactory=()->new ByteArrayInputStream(new byte[0]) {
            @Override public synchronized int read(byte[] bytes,int offset,int length) { throw new IllegalStateException("fixture unavailable"); }
        };
        var response=request(get("/attachments/{id}/content",id)).getResponse();
        assertThat(response.getStatus()).isEqualTo(503);
        assertThat(response.getHeader("Access-Control-Allow-Origin")).isEqualTo(ORIGIN);
        assertThat(response.getHeader("Access-Control-Allow-Credentials")).isEqualTo("true");
        assertThat(response.getHeader("Content-Disposition")).isNull();
        assertThat(response.getHeader("Content-Length")).isNull();
        assertThat(json.readTree(response.getContentAsString()).path("code").asString()).isEqualTo("SERVICE_UNAVAILABLE");
    }

    @Test void oversizedMetadataBeforeSecurityStillHasAllowedOriginCors() throws Exception {
        var response=request(post("/attachments/uploads").contentType(MediaType.APPLICATION_JSON).content(" ".repeat(16385))).getResponse();
        assertThat(response.getStatus()).isEqualTo(413);
        assertThat(response.getHeader("Access-Control-Allow-Origin")).isEqualTo(ORIGIN);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM attachments WHERE farm_id=?",Long.class,farm)).isZero();
    }

    @Test void oversizedBinaryBeforeSecurityStillHasAllowedOriginCors() throws Exception {
        var response=request(put("/attachments/{id}/content",UUID.randomUUID()).contentType("image/png").content(new byte[1])
                .with(r->{r.removeHeader("Content-Length");r.addHeader("Content-Length",10485761);return r;})).getResponse();
        assertThat(response.getStatus()).isEqualTo(413);
        assertThat(response.getHeader("Access-Control-Allow-Origin")).isEqualTo(ORIGIN);
        assertThat(storage.puts.get()).isZero();
    }

    @Test void untrustedOriginCannotBypassEarlyBodyFilter() throws Exception {
        var response=mvc.perform(post("/attachments/uploads").header("Origin","https://untrusted.example")
                .contentType(MediaType.APPLICATION_JSON).content(" ".repeat(16385))).andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getHeader("Access-Control-Allow-Origin")).isNull();
        assertThat(storage.puts.get()).isZero();
    }

    @Test void preflightAllowsAuthenticatedRawUploadHeadersWithoutCreatingIntent() throws Exception {
        var response=mvc.perform(options("/attachments/"+UUID.randomUUID()+"/content").header("Origin",ORIGIN)
                .header("Access-Control-Request-Method","PUT")
                .header("Access-Control-Request-Headers","authorization,x-farm-id,content-type,idempotency-key")).andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getHeader("Access-Control-Allow-Origin")).isEqualTo(ORIGIN);
        assertThat(response.getHeader("Access-Control-Allow-Methods")).contains("PUT");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM attachments WHERE farm_id=?",Long.class,farm)).isZero();
    }

    private UUID opening() throws Exception {
        UUID draft=draft(Purpose.SUPPORT_TICKET_CREATE),id=ready(Purpose.SUPPORT_TICKET_CREATE,null,draft);
        assertThat(createTicket("opening","Help",draft,List.of(id)).getResponse().getStatus()).isEqualTo(201);
        return id;
    }
    private MvcResult request(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header("Origin",ORIGIN).header("Authorization","Bearer "+tokens.generateToken(actor))
                .header("X-Farm-Id",farm).with(r->{r.setRemoteAddr(ip);return r;})).andReturn();
    }
}
