package com.smartcattle.core_service.integration.attachment;

import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.zip.ZipFile;
import javax.imageio.ImageIO;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import static org.assertj.core.api.Assertions.assertThat;

/** Opt-in after package: proves the actual classifier JAR, not the test classpath. */
@EnabledIfSystemProperty(named="attachment.validator.artifact",matches=".+")
class AttachmentValidatorArtifactTest {
    @TempDir Path root;

    @Test void helperContainsOnlyParserDependenciesAndRunsAllFormats() throws Exception {
        Path artifact=Path.of(System.getProperty("attachment.validator.artifact")).toAbsolutePath();
        assertThat(artifact).isRegularFile();
        try(var main=new ZipFile(artifact.resolveSibling("core-service-0.0.1-SNAPSHOT.jar").toFile())) {
            assertThat(main.getEntry("BOOT-INF/classes/com/smartcattle/core_service/CoreServiceApplication.class")).isNotNull();
            // Dependencies belong in BOOT-INF/lib, not duplicated under application classes by inherited Shade.
            assertThat(main.getEntry("BOOT-INF/classes/org/springframework/context/ApplicationContext.class")).isNull();
            assertThat(main.getEntry("BOOT-INF/classes/org/apache/pdfbox/pdmodel/PDDocument.class")).isNull();
            assertThat(main.getEntry("BOOT-INF/lib/pdfbox-3.0.7.jar")).isNotNull();
        }
        try(var jar=new ZipFile(artifact.toFile())) {
            var classes=jar.stream().map(entry->entry.getName()).filter(name->name.endsWith(".class")).toList();
            String helper="com/smartcattle/core_service/integration/attachment/AttachmentValidationMain";
            assertThat(classes).contains(helper+".class");
            assertThat(classes).allMatch(name->name.equals(helper+".class") || name.startsWith(helper+"$")
                    || name.startsWith("org/apache/pdfbox/") || name.startsWith("org/apache/fontbox/")
                    || name.startsWith("org/apache/commons/logging/") || name.startsWith("META-INF/versions/"));
            assertThat(jar.stream().map(entry->entry.getName()).toList())
                    .noneMatch(name->name.startsWith("BOOT-INF/") || name.contains("application.properties")
                            || name.contains("application.yml") || name.endsWith(".env"));
        }
        try(var parser=new BoundedProcessAttachmentValidation(artifact.toString(),AttachmentValidationMain.class.getName(),root,Duration.ofSeconds(5))) {
            for(String type:new String[]{"image/png","image/jpeg","application/pdf"}) {
                Path input=root.resolve(type.endsWith("pdf") ? "passive.pdf" : type.endsWith("jpeg") ? "photo.jpg" : "photo.png");
                if(type.endsWith("pdf")) {
                    try(var document=new PDDocument()) { document.addPage(new PDPage()); document.save(input.toFile()); }
                } else ImageIO.write(new BufferedImage(3,2,BufferedImage.TYPE_INT_RGB),type.endsWith("jpeg") ? "jpeg" : "png",input.toFile());
                assertThat(parser.validate(input,type,Files.size(input)).outcome()).isEqualTo(AttachmentValidation.Outcome.VALID);
            }
        }
        try(var paths=Files.list(root)) { assertThat(paths.map(path->path.getFileName().toString()).toList()).noneMatch(name->name.startsWith("attachment-parser-")); }
    }
}
