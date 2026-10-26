package com.smartcattle.core_service.integration.attachment;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.awt.image.BufferedImage;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.io.ByteArrayOutputStream;
import java.util.Arrays;
import java.util.zip.DeflaterOutputStream;
import org.apache.pdfbox.cos.COSArray;
import javax.imageio.ImageIO;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

class AttachmentParserProcessTest {
    @TempDir Path root;

    @Test void killsParserAfterDeadlineAndDeletesOwnedSpool() throws Exception {
        Path marker=root.resolve("pid");
        Path input=fixture("hang",marker);
        var parser=parser(Duration.ofSeconds(2));
        long before=System.nanoTime();
        assertThat(parser.validate(input,"image/png",Files.size(input)).outcome()).isEqualTo(AttachmentValidation.Outcome.UNAVAILABLE);
        assertThat(Duration.ofNanos(System.nanoTime()-before)).isLessThan(Duration.ofSeconds(6));
        assertExited(marker);
        assertNoOwnedDirectory();
    }

    @Test void parserExitOomOversizedOrMalformedOutputNeverValid() throws Exception {
        for(String mode:new String[]{"exit","oom","noise","malformed"}) {
            Path marker=root.resolve("pid-"+mode); Path input=fixture(mode,marker);
            assertThat(parser(Duration.ofSeconds(5)).validate(input,"image/png",Files.size(input)).outcome())
                    .isEqualTo(AttachmentValidation.Outcome.UNAVAILABLE);
            assertExited(marker); assertNoOwnedDirectory();
        }
    }

    @Test void childReceivesNoApplicationEnvironment() throws Exception {
        Path marker=root.resolve("env-pid"); Path input=fixture("environment",marker);
        assertThat(parser(Duration.ofSeconds(5)).validate(input,"image/png",Files.size(input)).outcome())
                .isEqualTo(AttachmentValidation.Outcome.VALID);
        assertExited(marker); assertNoOwnedDirectory();
    }

    @Test void actualHelperReadsValidPngInIsolatedJvm() throws Exception {
        Path input=root.resolve("image.bin");
        ImageIO.write(new BufferedImage(3,2,BufferedImage.TYPE_INT_RGB),"png",input.toFile());
        try (var parser=new BoundedProcessAttachmentValidation(classpath(),AttachmentValidationMain.class.getName(),root,Duration.ofSeconds(5))) {
            assertThat(parser.validate(input,"image/png",Files.size(input)).outcome()).isEqualTo(AttachmentValidation.Outcome.VALID);
        }
        assertNoOwnedDirectory();
    }

    @Test void thirdParserIsDeniedAndCloseStopsBothOwnedChildren() throws Exception {
        var executor=Executors.newFixedThreadPool(2);
        var parser=parser(Duration.ofSeconds(5));
        Path firstMarker=root.resolve("first-pid"),secondMarker=root.resolve("second-pid");
        Path first=fixture("hang",firstMarker),second=fixture("hang",secondMarker);
        try {
            var firstResult=executor.submit(()->parser.validate(first,"image/png",Files.size(first)));
            var secondResult=executor.submit(()->parser.validate(second,"image/png",Files.size(second)));
            await().atMost(Duration.ofSeconds(3)).until(()->Files.exists(firstMarker) && Files.exists(secondMarker));
            Path third=fixture("environment",root.resolve("third-pid"));
            assertThat(parser.validate(third,"image/png",Files.size(third)).outcome()).isEqualTo(AttachmentValidation.Outcome.UNAVAILABLE);
            assertThat(root.resolve("third-pid")).doesNotExist();
            parser.close();
            assertThat(firstResult.get(3,TimeUnit.SECONDS).outcome()).isEqualTo(AttachmentValidation.Outcome.UNAVAILABLE);
            assertThat(secondResult.get(3,TimeUnit.SECONDS).outcome()).isEqualTo(AttachmentValidation.Outcome.UNAVAILABLE);
            assertExited(firstMarker); assertExited(secondMarker); assertNoOwnedDirectory();
        } finally {
            parser.close(); executor.shutdownNow(); assertThat(executor.awaitTermination(5,TimeUnit.SECONDS)).isTrue();
        }
    }

    @Test void pdfBombLargerThanChildHeapIsRejectedBeforeBuffering() throws Exception {
        Path input=root.resolve("bomb.pdf");
        try(var document=new PDDocument()) {
            var page=new PDPage(); document.addPage(page);
            var stream=document.getDocument().createCOSStream();
            try(var output=stream.createOutputStream(COSName.FLATE_DECODE)) {
                byte[] zeros=new byte[8192]; for(int i=0;i<40_960;i++) output.write(zeros); // 320MiB decoded, <1MiB encoded.
            }
            page.getCOSObject().setItem(COSName.CONTENTS,stream); document.save(input.toFile());
        }
        try(var parser=new BoundedProcessAttachmentValidation(classpath(),AttachmentValidationMain.class.getName(),root,Duration.ofSeconds(5))) {
            assertThat(parser.validate(input,"application/pdf",Files.size(input)).outcome()).isEqualTo(AttachmentValidation.Outcome.REJECTED);
        }
        assertNoOwnedDirectory();
    }

    @Test void pdfFilterChainIntermediateIsBudgetedEvenWithSmallFinalOutput() throws Exception {
        Path input=root.resolve("chain.pdf");
        var encoded=new ByteArrayOutputStream();
        try(var output=new DeflaterOutputStream(encoded)) {
            byte[] hex=new byte[8192]; Arrays.fill(hex,(byte)'0');
            for(int i=0;i<10_240;i++) output.write(hex); // 80MiB intermediate, 40MiB after ASCIIHexDecode.
            output.write('>');
        }
        try(var document=new PDDocument()) {
            var page=new PDPage(); document.addPage(page);
            var stream=document.getDocument().createCOSStream();
            try(var output=stream.createRawOutputStream()) { encoded.writeTo(output); }
            var filters=new COSArray(); filters.add(COSName.FLATE_DECODE); filters.add(COSName.ASCII_HEX_DECODE);
            stream.setItem(COSName.FILTER,filters); page.getCOSObject().setItem(COSName.CONTENTS,stream); document.save(input.toFile());
        }
        try(var parser=new BoundedProcessAttachmentValidation(classpath(),AttachmentValidationMain.class.getName(),root,Duration.ofSeconds(5))) {
            assertThat(parser.validate(input,"application/pdf",Files.size(input)).outcome()).isEqualTo(AttachmentValidation.Outcome.REJECTED);
        }
        assertNoOwnedDirectory();
    }

    private BoundedProcessAttachmentValidation parser(Duration timeout) {
        return new BoundedProcessAttachmentValidation(classpath(),AttachmentParserFixtureMain.class.getName(),root,timeout);
    }
    private String classpath() { return System.getProperty("surefire.test.class.path",System.getProperty("java.class.path")); }
    private Path fixture(String mode,Path marker) throws Exception {
        Path input=Files.createTempFile(root,"fixture-",".bin");
        Files.writeString(input,mode+"\n"+marker.toAbsolutePath()); return input;
    }
    private void assertExited(Path marker) throws Exception {
        assertThat(Files.exists(marker)).as("Child must reach fixture behavior, not fail bootstrap").isTrue();
        long pid=Long.parseLong(Files.readString(marker));
        assertThat(ProcessHandle.of(pid).map(handle -> handle.isAlive()).orElse(false)).isFalse();
    }
    private void assertNoOwnedDirectory() throws Exception {
        try(var files=Files.walk(root)) {
            var remaining=files.filter(path->root.relativize(path).toString().startsWith("attachment-parser-")).map(root::relativize).toList();
            assertThat(remaining).as("Owned parser fixture paths").isEmpty();
        }
    }
}
