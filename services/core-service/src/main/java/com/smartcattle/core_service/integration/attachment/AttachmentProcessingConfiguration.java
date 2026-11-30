package com.smartcattle.core_service.integration.attachment;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods=false)
public class AttachmentProcessingConfiguration {
    @Bean(destroyMethod="close")
    public BoundedProcessAttachmentValidation attachmentValidation(@Value("${app.attachments.validator-classpath:}") String classpath,
            @Value("${app.attachments.spool-dir:}") String spoolDirectory) {
        Path base=spoolDirectory.isBlank() ? Path.of(System.getProperty("java.io.tmpdir")) : Path.of(spoolDirectory).toAbsolutePath();
        return new BoundedProcessAttachmentValidation(classpath,AttachmentValidationMain.class.getName(),base,Duration.ofSeconds(5));
    }
    @Bean public AttachmentScanner attachmentScanner(@Value("${app.attachments.scanner-host:}") String host,
            @Value("${app.attachments.scanner-port:3310}") int port,
            @Value("${app.attachments.scanner-max-signature-age:PT48H}") Duration maxSignatureAge) {
        return new ClamAvAttachmentScanner(host,port,Duration.ofSeconds(30),Clock.systemUTC(),maxSignatureAge);
    }
}
