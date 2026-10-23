package com.smartcattle.core_service.integration.attachment;

import com.smartcattle.core_service.CoreServiceApplication;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.AccessChannel;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Caller;
import com.smartcattle.core_service.domain.attachment.internal.AttachmentUploadService;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.integration.attachment.AttachmentObjectStorage;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** Test-only subprocess: actual upload orchestration; private local stand-in for a lost PUT response. */
public final class AttachmentCrashWriterMain {
    private AttachmentCrashWriterMain() {}
    public static void main(String[] args) throws Exception {
        UUID actor=UUID.fromString(args[0]),farm=UUID.fromString(args[1]),id=UUID.fromString(args[2]);
        Path root=Path.of(args[3]).toAbsolutePath();
        System.setProperty("attachment.crash-fixture-root",root.toString());
        var application=new SpringApplication(CoreServiceApplication.class,StorageConfig.class);
        try (var context=application.run("--server.port=0","--server.address=127.0.0.1",
                // This child does not inherit Surefire JVM property overrides.
                // Its storage is local: never bind a partially inherited R2
                // configuration or instantiate a configured provider by accident.
                "--app.r2.endpoint=","--app.r2.access-key=","--app.r2.secret-key=","--app.r2.bucket=",
                "--app.email.outbox.delivery-enabled=false","--app.payos.enabled=false",
                "--app.attachments.enabled=true","--app.attachments.storage-max-bytes=4294967296",
                "--app.attachments.farm-storage-max-bytes=1073741824","--app.attachments.worker.enabled=false",
                "--app.attachments.spool-dir="+root.resolve("spool"))) {
            User principal=context.getBean(UserRepository.class).findById(actor).orElseThrow();
            RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest()));
            SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(principal,null,List.of()));
            context.getBean(AttachmentUploadService.class).upload(new Caller(actor,farm,AccessChannel.TENANT),id,"image/png",
                    new ByteArrayInputStream(new byte[]{1,2,3}));
        }
    }

    @TestConfiguration(proxyBeanMethods=false)
    static class StorageConfig {
        @Bean @Primary AttachmentObjectStorage crashFixtureStorage() {
            return new CrashStorage(Path.of(System.getProperty("attachment.crash-fixture-root")));
        }
    }
    private record CrashStorage(Path root) implements AttachmentObjectStorage {
        @Override public void put(UUID farm,UUID id,UUID attempt,Path file,String hash) {
            try {
                Files.copy(file,root.resolve(attempt+".bin")); // CREATE_NEW, never overwrite. Fake remote has committed.
                Files.writeString(root.resolve("put-completed.marker"),attempt.toString());
                new CountDownLatch(1).await(); // No response/ACK; test kills this exact owned JVM.
            } catch (Exception exception) { throw new IllegalStateException(exception); }
        }
        @Override public Optional<StoredObject> head(UUID farm,UUID id,UUID attempt) { throw new UnsupportedOperationException(); }
        @Override public InputStream open(UUID farm,UUID id,UUID attempt) { throw new UnsupportedOperationException(); }
        @Override public void delete(UUID farm,UUID id,UUID attempt) { throw new UnsupportedOperationException(); }
    }
}
