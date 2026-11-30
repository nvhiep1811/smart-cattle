package com.smartcattle.core_service.integration.attachment;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.pdfbox.io.RandomAccessReadBuffer;
import org.apache.pdfbox.pdfparser.PDFParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ClamAvAttachmentScannerTest {
    private static final Instant NOW=Instant.parse("2026-10-02T12:00:00Z");
    @TempDir Path root;

    @Test void freshCapableScannerWithAllProbesCanReturnClean() throws Exception {
        try(var daemon=new Daemon()) {
            var scanner=scanner(daemon,Duration.ofSeconds(3));
            assertThat(scanner.scan(file(),3)).isEqualTo(AttachmentScanner.Result.CLEAN);
            assertThat(daemon.targetBytes).containsExactly(1,2,3);
            assertThat(daemon.streams.get()).isEqualTo(4); // clean, compressed-PDF detection, limits, target.
            assertThat(new String(daemon.pdfBytes,StandardCharsets.ISO_8859_1)).contains("startxref\n");
            try(var document=new PDFParser(new RandomAccessReadBuffer(daemon.pdfBytes)).parse(false)) {
                assertThat(document.getNumberOfPages()).isEqualTo(1);
                try(var contents=document.getPage(0).getContents()) {
                    assertThat(new String(contents.readAllBytes(),StandardCharsets.US_ASCII))
                            .contains("EICAR-STANDARD-ANTIVIRUS-TEST-FILE");
                }
            }
        }
    }

    @Test void signaturesInsideApproved48HourWindowCanReturnClean() throws Exception {
        for(long seconds:new long[]{25*3600,48*3600}) {
            try(var daemon=new Daemon()) {
                daemon.version=version(NOW.minusSeconds(seconds));
                assertThat(scanner(daemon,Duration.ofSeconds(3)).scan(file(),3))
                        .as("loaded signature age in seconds: %s",seconds).isEqualTo(AttachmentScanner.Result.CLEAN);
                assertThat(daemon.targetBytes).containsExactly(1,2,3);
            }
        }
    }

    @Test void aLongerConfiguredSignatureAgeAcceptsOlderSignaturesButStillRejectsBeyondIt() throws Exception {
        Duration week=Duration.ofDays(7);
        try(var daemon=new Daemon()) {
            daemon.version=version(NOW.minus(Duration.ofDays(3)));
            assertThat(new ClamAvAttachmentScanner("127.0.0.1",daemon.server.getLocalPort(),Duration.ofSeconds(3),
                    Clock.fixed(NOW,ZoneOffset.UTC),week).scan(file(),3)).isEqualTo(AttachmentScanner.Result.CLEAN);
        }
        try(var daemon=new Daemon()) {
            daemon.version=version(NOW.minus(week).minusSeconds(1));
            assertThat(new ClamAvAttachmentScanner("127.0.0.1",daemon.server.getLocalPort(),Duration.ofSeconds(3),
                    Clock.fixed(NOW,ZoneOffset.UTC),week).scan(file(),3)).isEqualTo(AttachmentScanner.Result.UNAVAILABLE);
            assertThat(daemon.streams.get()).isZero();
        }
        assertThatThrownBy(() -> new ClamAvAttachmentScanner("h",3310,Duration.ofSeconds(3),Clock.systemUTC(),Duration.ofDays(15)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test void staleOrMissingCapabilityDoesNotSendCustomerBytes() throws Exception {
        for(String bad:new String[]{version(NOW.minusSeconds(172_801)),version(NOW.plusSeconds(1)),
                version(NOW).replace(" INSTREAM",""),"COMMAND UNAVAILABLE"}) {
            try(var daemon=new Daemon()) {
                daemon.version=bad;
                assertThat(scanner(daemon,Duration.ofSeconds(3)).scan(file(),3)).isEqualTo(AttachmentScanner.Result.UNAVAILABLE);
                assertThat(daemon.streams.get()).isZero();
            }
        }
    }

    @Test void disabledPdfDetectionOrSilentLimitSkippingNeverClean() throws Exception {
        for(int failedProbe:new int[]{2,3}) {
            try(var daemon=new Daemon()) {
                daemon.failedProbe=failedProbe;
                assertThat(scanner(daemon,Duration.ofSeconds(3)).scan(file(),3)).isEqualTo(AttachmentScanner.Result.UNAVAILABLE);
                assertThat(daemon.targetBytes).isNull();
            }
        }
    }

    @Test void malwareRejectedButIncompleteMalformedAndLongReplyNotClean() throws Exception {
        String[] replies={"stream: Eicar-Signature FOUND\0","stream: Heuristics.Limits.Exceeded.MaxScanSize FOUND\0",
                "stream: skipped ERROR\0","stream: OK\0extra\0","stream: OK", "x".repeat(4097)+"\0"};
        AttachmentScanner.Result[] expected={AttachmentScanner.Result.MALWARE,AttachmentScanner.Result.INCOMPLETE,
                AttachmentScanner.Result.UNAVAILABLE,AttachmentScanner.Result.UNAVAILABLE,AttachmentScanner.Result.UNAVAILABLE,
                AttachmentScanner.Result.UNAVAILABLE};
        for(int i=0;i<replies.length;i++) {
            try(var daemon=new Daemon()) {
                daemon.targetReply=replies[i];
                assertThat(scanner(daemon,Duration.ofSeconds(3)).scan(file(),3)).isEqualTo(expected[i]);
            }
        }
    }

    @Test void stalledDaemonAndUnknownByteCountDoNotPass() throws Exception {
        try(var daemon=new Daemon()) {
            daemon.stall=true;
            long start=System.nanoTime();
            assertThat(scanner(daemon,Duration.ofMillis(150)).scan(file(),3)).isEqualTo(AttachmentScanner.Result.UNAVAILABLE);
            assertThat(Duration.ofNanos(System.nanoTime()-start)).isLessThan(Duration.ofSeconds(2));
        }
        try(var daemon=new Daemon()) {
            assertThat(scanner(daemon,Duration.ofSeconds(3)).scan(file(),4)).isEqualTo(AttachmentScanner.Result.UNAVAILABLE);
            assertThat(daemon.streams.get()).isZero();
        }
    }

    private ClamAvAttachmentScanner scanner(Daemon daemon,Duration deadline) {
        return new ClamAvAttachmentScanner("127.0.0.1",daemon.server.getLocalPort(),deadline,Clock.fixed(NOW,ZoneOffset.UTC));
    }
    private Path file() throws Exception { Path path=root.resolve("object.bin"); Files.write(path,new byte[]{1,2,3}); return path; }
    private static String version(Instant time) {
        String date=DateTimeFormatter.ofPattern("EEE MMM d HH:mm:ss yyyy",Locale.ENGLISH).withZone(ZoneOffset.UTC).format(time);
        return "ClamAV 1.4.3/27800/"+date+" | COMMANDS: PING VERSION INSTREAM";
    }
    private static final class Daemon implements AutoCloseable {
        final ServerSocket server=new ServerSocket(0,8);
        final AtomicInteger streams=new AtomicInteger();
        final Thread worker;
        volatile String version=version(NOW);
        volatile String targetReply="stream: OK\0";
        volatile byte[] targetBytes;
        volatile byte[] pdfBytes;
        volatile int failedProbe;
        volatile boolean stall;
        volatile boolean closed;
        Daemon() throws Exception {
            worker=new Thread(()->{
                while(!closed) {
                    try(var socket=server.accept()) {
                        socket.setSoTimeout(3000);
                        var input=new DataInputStream(socket.getInputStream());
                        var command=new ByteArrayOutputStream(); int b;
                        while((b=input.read())>0 && command.size()<128) command.write(b);
                        if(stall) { Thread.sleep(2000); continue; }
                        String request=command.toString(StandardCharsets.US_ASCII);
                        String response;
                        if(request.equals("zPING")) response="PONG\0";
                        else if(request.equals("zVERSIONCOMMANDS")) response=version+"\0";
                        else if(request.equals("zINSTREAM")) {
                            var contents=new ByteArrayOutputStream(); int length;
                            while((length=input.readInt())!=0) {
                                if(length<0 || length>8192 || contents.size()+length>10*1024*1024) throw new IllegalStateException("Invalid chunk");
                                contents.write(input.readNBytes(length));
                            }
                            int count=streams.incrementAndGet();
                            if(count==2) pdfBytes=contents.toByteArray();
                            response=count==2 ? "stream: Eicar-Signature FOUND\0"
                                    : count==3 ? "stream: Heuristics.Limits.Exceeded.MaxFileSize FOUND\0" : "stream: OK\0";
                            if(count==failedProbe) response="stream: OK\0";
                            if(count==4) { targetBytes=contents.toByteArray(); response=targetReply; }
                        } else response="UNKNOWN COMMAND\0";
                        socket.getOutputStream().write(response.getBytes(StandardCharsets.US_ASCII));
                    } catch(Exception failure) { if(!closed) { closed=true; } }
                }
            },"attachment-clamd-test");
            worker.start();
        }
        @Override public void close() throws Exception {
            closed=true; server.close(); worker.interrupt(); worker.join(4000); assertThat(worker.isAlive()).isFalse();
        }
    }
}
