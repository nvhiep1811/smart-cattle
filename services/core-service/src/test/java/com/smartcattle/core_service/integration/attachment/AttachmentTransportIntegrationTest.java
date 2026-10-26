package com.smartcattle.core_service.integration.attachment;

import com.smartcattle.core_service.testsupport.attachment.TicketAttachmentFixture;

import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Purpose;
import com.smartcattle.core_service.domain.attachment.api.AttachmentDtos.IntentRequest;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.Socket;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import static org.assertj.core.api.Assertions.assertThat;

/** Actual loopback HTTP and Redis ownership; a close-aware fixture substitutes only R2. */
@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,properties={
        "server.address=127.0.0.1","server.servlet.context-path=/api/v1",
        "server.tomcat.connection-timeout=1s","app.attachments.download-deadline=PT1S",
        "app.attachments.enabled=true","app.attachments.storage-max-bytes=4294967296",
        "app.attachments.farm-storage-max-bytes=1073741824"})
@DirtiesContext(classMode=DirtiesContext.ClassMode.AFTER_CLASS)
class AttachmentTransportIntegrationTest extends TicketAttachmentFixture {
    @Value("${local.server.port}") private int port;

    @Test void deadlineAbortsBlockedInitialReadBeforeReturningJson() throws Exception {
        UUID id=bound();
        var blocked=new BlockedRead(false);
        storage.readFactory=()->blocked;
        try(var client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build()) {
            try {
                var response=client.sendAsync(request(id),HttpResponse.BodyHandlers.ofString());
                assertThat(blocked.entered.await(3,TimeUnit.SECONDS)).isTrue();
                assertThat(blocked.closing.await(3,TimeUnit.SECONDS)).as("deadline must actually close the source").isTrue();
                var failed=response.get(3,TimeUnit.SECONDS);
                assertThat(failed.statusCode()).isEqualTo(503);
                assertThat(json.readTree(failed.body()).path("code").asString()).isEqualTo("SERVICE_UNAVAILABLE");
                assertThat(failed.headers().firstValue("Content-Disposition")).isEmpty();
                assertThat(blocked.closed.get()).isEqualTo(1);
                assertReleased();
            } finally { blocked.release(); }
        }
    }

    @Test void deadlineDoesNotReleasePermitWhileSourceAbortIsStillRunning() throws Exception {
        UUID id=bound();
        var blocked=new BlockedRead(true);
        storage.readFactory=()->blocked;
        try(var client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build()) {
            try {
                var response=client.sendAsync(request(id),HttpResponse.BodyHandlers.ofString());
                assertThat(blocked.entered.await(3,TimeUnit.SECONDS)).isTrue();
                assertThat(blocked.closing.await(3,TimeUnit.SECONDS)).isTrue();
                assertThat(redis.opsForZSet().size("attachment:download:"+actor.getId())).isEqualTo(1L);
                assertThat(response.isDone()).isFalse();
                blocked.release();
                assertThat(response.get(3,TimeUnit.SECONDS).statusCode()).isEqualTo(503);
                assertThat(blocked.closed.get()).isEqualTo(1);
                assertReleased();
            } finally { blocked.release(); }
        }
    }

    @Test void stalledClientWriteEventuallyClosesSourceAndReleasesActualPermit() throws Exception {
        verifySocketCleanup(false);
    }

    @Test void clientResetClosesSourceAndReleasesActualPermit() throws Exception {
        verifySocketCleanup(true);
    }

    private void verifySocketCleanup(boolean reset) throws Exception {
        UUID id=largeBound();
        byte[] bytes=storage.objects.get(attempt(id));
        var closed=new CountDownLatch(1);
        var consumed=new AtomicInteger();
        var closes=new AtomicInteger();
        storage.readFactory=()->new ByteArrayInputStream(bytes) {
            @Override public synchronized int read(byte[] target,int offset,int length) {
                int count=super.read(target,offset,length);
                if(count>0) consumed.addAndGet(count);
                return count;
            }
            @Override public void close() { closes.incrementAndGet();closed.countDown(); }
        };
        try(var socket=new Socket()) {
            socket.setReceiveBufferSize(1024);
            socket.setSoTimeout(5000);
            socket.connect(new InetSocketAddress("127.0.0.1",port),3000);
            String request="GET /api/v1/attachments/"+id+"/content HTTP/1.1\r\nHost: 127.0.0.1\r\n"
                    +"Authorization: Bearer "+tokens.generateToken(actor)+"\r\nX-Farm-Id: "+farm+"\r\nConnection: close\r\n\r\n";
            socket.getOutputStream().write(request.getBytes(StandardCharsets.US_ASCII));
            socket.getOutputStream().flush();
            var headers=new ByteArrayOutputStream();int tail=0;
            while(tail!=0x0d0a0d0a && headers.size()<16384) {
                int next=socket.getInputStream().read();
                assertThat(next).as("binary headers must arrive before socket is stalled/reset").isNotEqualTo(-1);
                headers.write(next);tail=(tail<<8)|next;
            }
            assertThat(headers.toString(StandardCharsets.US_ASCII)).startsWith("HTTP/1.1 200");
            if(reset) { socket.setSoLinger(true,0);socket.close(); }
            assertThat(closed.await(5,TimeUnit.SECONDS)).as("actual stream must close, not only a future").isTrue();
            // Wait for actual servlet I/O exit, which can follow the watchdog's close.
            long end=System.nanoTime()+Duration.ofSeconds(5).toNanos();
            while(Long.valueOf(1).equals(redis.opsForZSet().size("attachment:download:"+actor.getId())) && System.nanoTime()<end) {
                Thread.sleep(20);
            }
            assertReleased();
            assertThat(consumed.get()).isBetween(8192,bytes.length-1);
            assertThat(closes.get()).isEqualTo(1);
        }
    }

    private UUID largeBound() throws Exception {
        // A real, in-limit PNG goes through intent/upload/processing/binding; no manifest mutation.
        var image=new BufferedImage(1300,1300,BufferedImage.TYPE_INT_RGB);
        var random=new Random(7);
        for(int y=0;y<image.getHeight();y++) for(int x=0;x<image.getWidth();x++) image.setRGB(x,y,random.nextInt());
        var encoded=new ByteArrayOutputStream();ImageIO.write(image,"png",encoded);
        byte[] bytes=encoded.toByteArray();
        assertThat(bytes.length).isBetween(4000000,5242880);
        UUID draft=draft(Purpose.SUPPORT_TICKET_CREATE);
        UUID id=asActor(()->intents.create(caller(),UUID.randomUUID().toString(),new IntentRequest(
                Purpose.SUPPORT_TICKET_CREATE,null,draft,"transport.png","image/png",bytes.length)).id());
        asActor(()->uploads.upload(caller(),id,"image/png",new ByteArrayInputStream(bytes)));
        assertThat(processing.process(id,attempt(id),jdbc.queryForObject("SELECT version FROM attachments WHERE id=?",Long.class,id))).isTrue();
        assertThat(createTicket("large-transport","Help",draft,List.of(id)).getResponse().getStatus()).isEqualTo(201);
        return id;
    }

    private UUID bound() throws Exception {
        UUID draft=draft(Purpose.SUPPORT_TICKET_CREATE),id=ready(Purpose.SUPPORT_TICKET_CREATE,null,draft);
        assertThat(createTicket("transport","Help",draft,List.of(id)).getResponse().getStatus()).isEqualTo(201);
        return id;
    }
    private HttpRequest request(UUID id) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+"/api/v1/attachments/"+id+"/content"))
                .timeout(Duration.ofSeconds(10)).header("X-Farm-Id",farm.toString())
                .header("Authorization","Bearer "+tokens.generateToken(actor)).GET().build();
    }
    private void assertReleased() {
        assertThat(redis.opsForZSet().size("attachment:download:"+actor.getId())).isIn(null,0L);
    }
    private static final class BlockedRead extends InputStream {
        final CountDownLatch entered=new CountDownLatch(1),closing=new CountDownLatch(1);
        final CountDownLatch readExit=new CountDownLatch(1),closeExit=new CountDownLatch(1);
        final AtomicInteger closed=new AtomicInteger();
        final boolean blockClose;
        BlockedRead(boolean blockClose) { this.blockClose=blockClose; }
        @Override public int read() throws IOException { return read(new byte[1],0,1); }
        @Override public int read(byte[] bytes,int offset,int length) throws IOException {
            entered.countDown();await(readExit);throw new IOException("fixture aborted");
        }
        @Override public void close() throws IOException {
            closed.incrementAndGet();closing.countDown();
            if(blockClose) await(closeExit);
            readExit.countDown();
        }
        void release() { closeExit.countDown();readExit.countDown(); }
        private void await(CountDownLatch latch) throws IOException {
            try { if(!latch.await(10,TimeUnit.SECONDS)) throw new IOException("fixture safety timeout"); }
            catch(InterruptedException interrupted) { Thread.currentThread().interrupt();throw new IOException(interrupted); }
        }
    }
}
