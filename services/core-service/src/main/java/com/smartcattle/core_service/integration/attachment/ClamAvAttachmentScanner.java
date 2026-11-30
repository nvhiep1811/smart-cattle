package com.smartcattle.core_service.integration.attachment;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.SelectionKey;
import java.nio.channels.Selector;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDStream;

/** Internal clamd only. Deadline spans probes and scan; no cleartext service on public networks. */
public final class ClamAvAttachmentScanner implements AttachmentScanner {
    private final String host;
    private final int port;
    private final Duration timeout;
    private final Clock clock;
    /** How old clamd's signatures may be before its verdicts are not trusted (48 h; a dev stack may allow more). */
    private final Duration maxSignatureAge;
    public ClamAvAttachmentScanner(String host,int port,Duration timeout,Clock clock) {
        this(host,port,timeout,clock,Duration.ofHours(48));
    }
    public ClamAvAttachmentScanner(String host,int port,Duration timeout,Clock clock,Duration maxSignatureAge) {
        if(host==null || port<1 || port>65535 || timeout==null || timeout.isNegative() || timeout.isZero()
                || timeout.compareTo(Duration.ofSeconds(30))>0 || clock==null || maxSignatureAge==null
                || maxSignatureAge.isNegative() || maxSignatureAge.isZero() || maxSignatureAge.compareTo(Duration.ofDays(14))>0)
            throw new IllegalArgumentException("Invalid scanner configuration");
        this.host=host; this.port=port; this.timeout=timeout; this.clock=clock; this.maxSignatureAge=maxSignatureAge;
    }

    @Override public Result scan(Path file,long expectedBytes) {
        if(host.isBlank() || expectedBytes<=0 || expectedBytes>10*1024*1024) return Result.UNAVAILABLE;
        long deadline=System.nanoTime()+timeout.toNanos();
        try {
            if(!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS) || Files.size(file)!=expectedBytes) return Result.UNAVAILABLE;
            if(!command("PING",deadline).equals("PONG")) return Result.UNAVAILABLE;
            String version=command("VERSIONCOMMANDS",deadline);
            if(!freshAndCapable(version)) return Result.UNAVAILABLE;
            // Prove PDF decompression/detection and fail-closed limit reporting, not just an "OK" socket.
            if(probe(Probes.CLEAN,deadline)!=Result.CLEAN || probe(Probes.PDF,deadline)!=Result.MALWARE
                    || probe(Probes.LIMIT,deadline)!=Result.INCOMPLETE) return Result.UNAVAILABLE;
            Result result;
            try(var input=Files.newInputStream(file)) { result=stream(input,expectedBytes,deadline); }
            if(result==Result.CLEAN && !version.equals(command("VERSIONCOMMANDS",deadline))) return Result.UNAVAILABLE;
            return result;
        } catch(IOException | RuntimeException failure) { return Result.UNAVAILABLE; }
    }

    private boolean freshAndCapable(String version) {
        String[] parts=version.split("\\s*\\|\\s*COMMANDS:\\s*",-1);
        if(parts.length!=2 || !parts[0].startsWith("ClamAV ")) return false;
        var commands=Arrays.asList(parts[1].trim().split("\\s+"));
        if(!commands.containsAll(Arrays.asList("PING","VERSION","INSTREAM"))) return false;
        String[] information=parts[0].trim().split("/",3);
        if(information.length!=3 || !information[1].matches("[0-9]+")) return false;
        // Managed clamd deployment must run TZ=UTC; VERSION timestamps carry no timezone.
        var loaded=LocalDateTime.parse(information[2].trim().replaceAll("\\s+"," "),
                DateTimeFormatter.ofPattern("EEE MMM d HH:mm:ss yyyy",Locale.ENGLISH)).toInstant(ZoneOffset.UTC);
        Duration age=Duration.between(loaded,clock.instant());
        return !age.isNegative() && age.compareTo(maxSignatureAge)<=0;
    }
    private String command(String command,long deadline) throws IOException {
        try(var connection=new Connection(deadline)) { connection.write(("z"+command+"\0").getBytes(StandardCharsets.US_ASCII)); return connection.reply(); }
    }
    private Result probe(byte[] bytes,long deadline) throws IOException {
        try(var input=new ByteArrayInputStream(bytes)) { return stream(input,bytes.length,deadline); }
    }
    private Result stream(InputStream input,long expected,long deadline) throws IOException {
        try(var connection=new Connection(deadline)) {
            connection.write("zINSTREAM\0".getBytes(StandardCharsets.US_ASCII));
            byte[] buffer=new byte[8192]; long total=0; int count;
            while((count=input.read(buffer,0,(int)Math.min(buffer.length,expected-total+1)))!=-1) {
                total+=count; if(total>expected) return Result.UNAVAILABLE;
                connection.write(ByteBuffer.allocate(4).putInt(count).array()); connection.write(ByteBuffer.wrap(buffer,0,count));
            }
            if(total!=expected) return Result.UNAVAILABLE;
            connection.write(new byte[4]); String reply=connection.reply();
            if(reply.equals("stream: OK")) return Result.CLEAN;
            if(reply.matches("stream: Heuristics\\.Limits\\.Exceeded[.A-Za-z0-9_-]* FOUND")) return Result.INCOMPLETE;
            if(reply.matches("stream: [A-Za-z0-9._-]{1,200} FOUND")) return Result.MALWARE;
            return Result.UNAVAILABLE;
        }
    }
    private final class Connection implements AutoCloseable {
        private final long deadline;
        private final Selector selector;
        private final SocketChannel channel;
        Connection(long deadline) throws IOException {
            this.deadline=deadline; selector=Selector.open();
            try { channel=SocketChannel.open(); }
            catch(IOException | RuntimeException failure) { selector.close(); throw failure; }
            try {
                channel.configureBlocking(false); channel.register(selector,SelectionKey.OP_CONNECT);
                if(!channel.connect(new InetSocketAddress(host,port))) while(!channel.finishConnect()) waitFor(SelectionKey.OP_CONNECT);
            } catch(IOException | RuntimeException failure) { close(); throw failure; }
        }
        void write(byte[] bytes) throws IOException { write(ByteBuffer.wrap(bytes)); }
        void write(ByteBuffer bytes) throws IOException {
            while(bytes.hasRemaining()) { check(); if(channel.write(bytes)==0) waitFor(SelectionKey.OP_WRITE); }
        }
        String reply() throws IOException {
            var response=new ByteArrayOutputStream(); var buffer=ByteBuffer.allocate(1024); int count;
            while(true) {
                check(); count=channel.read(buffer);
                if(count<0) break;
                if(count==0) { waitFor(SelectionKey.OP_READ); continue; }
                if(response.size()+count>4096) throw new IOException("Scanner reply exceeds bound");
                response.write(buffer.array(),0,count); buffer.clear();
            }
            byte[] bytes=response.toByteArray();
            if(bytes.length<2 || bytes[bytes.length-1]!=0) throw new IOException("Incomplete scanner reply");
            for(int i=0;i<bytes.length-1;i++) if(bytes[i]<32 || bytes[i]>126) throw new IOException("Malformed scanner reply");
            return new String(bytes,0,bytes.length-1,StandardCharsets.US_ASCII);
        }
        private void waitFor(int operation) throws IOException {
            check(); channel.keyFor(selector).interestOps(operation);
            long remaining=deadline-System.nanoTime();
            selector.select(Math.max(1,Math.min(1000,remaining/1_000_000))); selector.selectedKeys().clear(); check();
        }
        private void check() throws IOException { if(Thread.currentThread().isInterrupted() || System.nanoTime()>=deadline) throw new IOException("Scanner deadline exceeded"); }
        @Override public void close() throws IOException { try { channel.close(); } finally { selector.close(); } }
    }
    private static final class Probes {
        static final byte[] CLEAN="SmartCattle scanner capability probe\n".getBytes(StandardCharsets.US_ASCII);
        static final byte[] PDF=pdfProbe();
        static final byte[] LIMIT=limitProbe();
        private static byte[] pdfProbe() {
            try {
                // Harmless standard antivirus test signature, compressed in a PDF page stream.
                String signature="X5O!P%@AP[4\\PZX54(P^)7CC)7}"+"$EICAR-STANDARD-ANTIVIRUS-TEST-FILE!$H+H*";
                var pdf=new ByteArrayOutputStream();
                try(var document=new PDDocument()) {
                    var page=new PDPage(); document.addPage(page);
                    try(var input=new ByteArrayInputStream(signature.getBytes(StandardCharsets.US_ASCII))) {
                        page.setContents(new PDStream(document,input,COSName.FLATE_DECODE));
                    }
                    document.save(pdf);
                }
                return pdf.toByteArray();
            } catch(IOException failure) { throw new IllegalStateException(failure); }
        }
        private static byte[] limitProbe() {
            try {
                var bytes=new ByteArrayOutputStream();
                try(var zip=new ZipOutputStream(bytes)) {
                    zip.putNextEntry(new ZipEntry("bounded-policy-probe.bin")); byte[] zero=new byte[8192];
                    for(int i=0;i<10_240;i++) zip.write(zero); // 80MiB decoded, ~80KiB wire; managed profile cap <=64MiB.
                    zip.closeEntry();
                }
                return bytes.toByteArray();
            } catch(IOException failure) { throw new IllegalStateException(failure); }
        }
    }
}
