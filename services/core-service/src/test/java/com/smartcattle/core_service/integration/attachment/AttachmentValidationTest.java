package com.smartcattle.core_service.integration.attachment;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.zip.CRC32;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;
import java.io.ByteArrayInputStream;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.IIOImage;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSString;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.assertj.core.api.Assertions.assertThat;

class AttachmentValidationTest {
    @TempDir Path root;

    @Test void acceptsStaticImagesAndPassivePdf() throws Exception {
        for (String format : new String[]{"png","jpeg"}) {
            Path file=image(format);
            assertThat(check(file,"image/"+format)).isEqualTo("VALID\timage/"+format);
        }
        Path pdf=pdf(2,false,false);
        assertThat(check(pdf,"application/pdf")).isEqualTo("VALID\tapplication/pdf");
    }

    @Test void acceptsStaticPngColorDepthsAndAdam7() throws Exception {
        for(int imageType:new int[]{BufferedImage.TYPE_INT_RGB,BufferedImage.TYPE_4BYTE_ABGR,
                BufferedImage.TYPE_BYTE_BINARY,BufferedImage.TYPE_BYTE_GRAY,BufferedImage.TYPE_USHORT_GRAY}) {
            for(boolean progressive:new boolean[]{false,true}) {
                Path file=Files.createTempFile(root,"png-mode-",".png");
                var writer=ImageIO.getImageWritersByFormatName("png").next();
                try(var output=ImageIO.createImageOutputStream(file.toFile())) {
                    writer.setOutput(output); var options=writer.getDefaultWriteParam();
                    options.setProgressiveMode(progressive ? ImageWriteParam.MODE_DEFAULT : ImageWriteParam.MODE_DISABLED);
                    writer.write(null,new IIOImage(new BufferedImage(9,7,imageType),null,null),options);
                } finally { writer.dispose(); }
                assertThat(check(file,"image/png")).isEqualTo("VALID\timage/png");
            }
        }
    }

    @Test void rejectsTruncatedTrailingAndWrongMimeImages() throws Exception {
        for (String format : new String[]{"png","jpeg"}) {
            byte[] bytes=Files.readAllBytes(image(format));
            assertRejected(Arrays.copyOf(bytes,bytes.length-4),"image/"+format);
            byte[] polyglot=Arrays.copyOf(bytes,bytes.length+8);
            System.arraycopy("<script>".getBytes(StandardCharsets.US_ASCII),0,polyglot,bytes.length,8);
            assertRejected(polyglot,"image/"+format);
        }
        assertThat(check(image("png"),"image/jpeg")).isEqualTo("REJECTED");
    }

    @Test void rejectsAnimatedAndPixelBombPngBeforeDecode() throws Exception {
        byte[] png=Files.readAllBytes(image("png"));
        byte[] actl=chunk("acTL",ByteBuffer.allocate(8).putInt(2).putInt(0).array());
        var animated=new ByteArrayOutputStream();
        animated.write(png,0,33); animated.write(actl); animated.write(png,33,png.length-33);
        assertRejected(animated.toByteArray(),"image/png");
        ByteBuffer.wrap(png,16,8).putInt(100_000).putInt(100_000);
        var crc=new CRC32(); crc.update(png,12,17);
        ByteBuffer.wrap(png,29,4).putInt((int)crc.getValue());
        assertRejected(png,"image/png");
    }

    @Test void rejectsIdatCompressedDecodedAndNonConsecutiveTails() throws Exception {
        byte[] png=Files.readAllBytes(image("png"));
        var compressed=new ByteArrayOutputStream();
        for(int offset=8;offset<png.length;) {
            int length=ByteBuffer.wrap(png,offset,4).getInt();
            if(new String(png,offset+4,4,StandardCharsets.US_ASCII).equals("IDAT")) compressed.write(png,offset+8,length);
            offset+=length+12;
        }
        byte[] idat=compressed.toByteArray();
        var extraChunk=new ByteArrayOutputStream(); extraChunk.write(png,0,png.length-12);
        extraChunk.write(chunk("IDAT",new byte[]{1,2,3})); extraChunk.write(png,png.length-12,12);
        assertRejected(extraChunk.toByteArray(),"image/png");
        var decoded=new ByteArrayOutputStream();
        try(var input=new InflaterInputStream(new ByteArrayInputStream(idat))) { input.transferTo(decoded); }
        decoded.write(1);
        var encoded=new ByteArrayOutputStream();
        try(var output=new DeflaterOutputStream(encoded)) { decoded.writeTo(output); }
        var extraRow=new ByteArrayOutputStream(); extraRow.write(png,0,33);
        extraRow.write(chunk("IDAT",encoded.toByteArray())); extraRow.write(png,png.length-12,12);
        assertRejected(extraRow.toByteArray(),"image/png");
        var split=new ByteArrayOutputStream(); split.write(png,0,33);
        split.write(chunk("IDAT",Arrays.copyOf(idat,2)));
        split.write(chunk("tEXt","key\0value".getBytes(StandardCharsets.US_ASCII)));
        split.write(chunk("IDAT",Arrays.copyOfRange(idat,2,idat.length))); split.write(png,png.length-12,12);
        assertRejected(split.toByteArray(),"image/png");
    }

    @Test void rejectsActiveEncryptedAndOver200PagePdf() throws Exception {
        for (Path pdf : new Path[]{pdf(1,true,false),pdf(1,false,true),pdf(201,false,false)}) {
            assertThat(check(pdf,"application/pdf")).isEqualTo("REJECTED");
        }
    }

    @Test void rejectsNestedPageActionsEmbeddedFilesAndTrailingPdf() throws Exception {
        try (var document=new PDDocument()) {
            var page=new PDPage(); document.addPage(page);
            var action=new COSDictionary(); action.setItem(COSName.S,COSName.getPDFName("Launch"));
            var additional=new COSDictionary(); additional.setItem(COSName.getPDFName("O"),action);
            page.getCOSObject().setItem(COSName.AA,additional);
            Path file=root.resolve("nested.pdf"); document.save(file.toFile());
            assertThat(check(file,"application/pdf")).isEqualTo("REJECTED");
            page.getCOSObject().removeItem(COSName.AA);
            var embedded=new COSDictionary(); embedded.setItem(COSName.EF,new COSDictionary());
            page.getCOSObject().setItem(COSName.getPDFName("PrivateData"),embedded);
            document.save(file.toFile());
            assertThat(check(file,"application/pdf")).isEqualTo("REJECTED");
        }
        Path file=pdf(1,false,false);
        Files.writeString(file,"PKZIP",StandardCharsets.US_ASCII,StandardOpenOption.APPEND);
        assertThat(check(file,"application/pdf")).isEqualTo("REJECTED");
    }

    @Test void rejectsPdfDecompressionBeyondBudgetAndByteCountMismatch() throws Exception {
        try (var document=new PDDocument()) {
            var page=new PDPage(); document.addPage(page);
            var stream=document.getDocument().createCOSStream();
            try (var output=stream.createOutputStream(COSName.FLATE_DECODE)) {
                byte[] zeros=new byte[8192];
                for (int i=0;i<8192+1;i++) output.write(zeros); // >64 MiB, tiny encoded stream.
            }
            page.getCOSObject().setItem(COSName.CONTENTS,stream);
            Path file=root.resolve("compressed.pdf"); document.save(file.toFile());
            assertThat(check(file,"application/pdf")).isEqualTo("REJECTED");
        }
        Path png=image("png");
        assertThat(AttachmentValidationMain.evaluate(png,"image/png",Files.size(png)+1)).isEqualTo("REJECTED");
    }

    private String check(Path file,String type) throws Exception {
        return AttachmentValidationMain.evaluate(file,type,Files.size(file));
    }
    private void assertRejected(byte[] bytes,String type) throws Exception {
        Path file=Files.createTempFile(root,"bad",".bin"); Files.write(file,bytes);
        assertThat(check(file,type)).isEqualTo("REJECTED");
    }
    private Path image(String format) throws Exception {
        Path file=Files.createTempFile(root,"valid",".bin");
        ImageIO.write(new BufferedImage(3,2,BufferedImage.TYPE_INT_RGB),format,file.toFile()); return file;
    }
    private Path pdf(int pages,boolean active,boolean encrypted) throws Exception {
        Path file=Files.createTempFile(root,"pdf",".bin");
        try (var document=new PDDocument()) {
            for(int i=0;i<pages;i++) document.addPage(new PDPage());
            if(active) {
                var action=new COSDictionary(); action.setItem(COSName.S,COSName.getPDFName("JavaScript"));
                action.setItem(COSName.JS,new COSString("app.alert(1)"));
                document.getDocumentCatalog().getCOSObject().setItem(COSName.OPEN_ACTION,action);
            }
            if(encrypted) document.protect(new StandardProtectionPolicy("owner-fixture","user-fixture",new AccessPermission()));
            document.save(file.toFile());
        }
        return file;
    }
    private byte[] chunk(String type,byte[] data) throws Exception {
        byte[] name=type.getBytes(StandardCharsets.US_ASCII);
        var crc=new CRC32(); crc.update(name); crc.update(data);
        return ByteBuffer.allocate(data.length+12).putInt(data.length).put(name).put(data).putInt((int)crc.getValue()).array();
    }
}
