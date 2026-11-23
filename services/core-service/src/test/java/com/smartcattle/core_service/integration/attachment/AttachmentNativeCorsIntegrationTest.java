package com.smartcattle.core_service.integration.attachment;

import com.smartcattle.core_service.testsupport.attachment.TicketAttachmentFixture;

import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Purpose;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import static org.assertj.core.api.Assertions.assertThat;

/** Real embedded servlet registration and loopback HTTP; no public listener/provider. */
@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,properties={
        "server.address=127.0.0.1","server.servlet.context-path=/api/v1",
        "app.attachments.enabled=true","app.attachments.storage-max-bytes=4294967296",
        "app.attachments.farm-storage-max-bytes=1073741824"})
@DirtiesContext(classMode=DirtiesContext.ClassMode.AFTER_CLASS)
class AttachmentNativeCorsIntegrationTest extends TicketAttachmentFixture {
    @Value("${local.server.port}") private int port;
    private static final String ORIGIN="http://localhost:5173";

    @Test void nativeEarlyRejectionUsesSharedCorsAllowlist() throws Exception {
        try(var client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()) {
            for(String origin:List.of(ORIGIN,"https://untrusted.example")) {
                var request=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+"/api/v1/attachments/uploads"))
                        .timeout(Duration.ofSeconds(10)).header("Origin",origin).header("Content-Type","application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(" ".repeat(16385))).build();
                var response=client.send(request,HttpResponse.BodyHandlers.ofByteArray());
                assertThat(response.statusCode()).isEqualTo(origin.equals(ORIGIN)?413:403);
                assertThat(response.headers().firstValue("Access-Control-Allow-Origin").orElse(null)).isEqualTo(origin.equals(ORIGIN)?ORIGIN:null);
            }
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM attachments WHERE farm_id=?",Long.class,farm)).isZero();
    }

    @Test void nativeDownloadAndPrecommitFailurePreserveCorsWithoutBinaryJsonMixing() throws Exception {
        UUID draft=draft(Purpose.SUPPORT_TICKET_CREATE),id=ready(Purpose.SUPPORT_TICKET_CREATE,null,draft);
        assertThat(createTicket("native","Help",draft,List.of(id)).getResponse().getStatus()).isEqualTo(201);
        var request=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+"/api/v1/attachments/"+id+"/content"))
                .timeout(Duration.ofSeconds(10)).header("Origin",ORIGIN).header("X-Farm-Id",farm.toString())
                .header("Authorization","Bearer "+tokens.generateToken(actor)).GET().build();
        try(var client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()) {
            var binary=client.send(request,HttpResponse.BodyHandlers.ofByteArray());
            assertThat(binary.statusCode()).isEqualTo(200);
            assertThat(binary.body()).isEqualTo(storage.objects.get(attempt(id)));
            assertThat(binary.headers().firstValue("Access-Control-Expose-Headers").orElse("")).contains("Content-Disposition");
            storage.readFactory=()->new ByteArrayInputStream(new byte[0]) {
                @Override public synchronized int read(byte[] bytes,int offset,int length) { throw new IllegalStateException("fixture unavailable"); }
            };
            var failed=client.send(request,HttpResponse.BodyHandlers.ofString());
            assertThat(failed.statusCode()).isEqualTo(503);
            assertThat(failed.headers().firstValue("Access-Control-Allow-Origin").orElse(null)).isEqualTo(ORIGIN);
            assertThat(failed.headers().firstValue("Content-Disposition")).isEmpty();
            assertThat(json.readTree(failed.body()).path("code").asString()).isEqualTo("SERVICE_UNAVAILABLE");
        }
        assertThat(redis.opsForZSet().size("attachment:download:"+actor.getId())).isIn(null,0L);
    }
}
