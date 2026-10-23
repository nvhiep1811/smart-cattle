package com.smartcattle.core_service.integration.attachment;

import com.smartcattle.core_service.testsupport.attachment.AttachmentStorageFixture;

import com.smartcattle.core_service.domain.attachment.internal.AttachmentRecoveryService;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

class AttachmentCrashRecoveryIntegrationTest extends AttachmentStorageFixture {
    @TempDir Path owned;
    @Test void nativeWriterCrashAfterRemoteCommitKeepsDurableRecoveryEvidence() throws Exception {
        UUID id=intent(3);
        Path args=owned.resolve("java.args");
        String classpath=System.getProperty("surefire.test.class.path",System.getProperty("java.class.path"));
        Files.writeString(args,"-Xmx384m\n-Dspring.devtools.restart.enabled=false\n-cp\n"+quote(classpath)+"\n"+AttachmentCrashWriterMain.class.getName()+"\n"
                +actor.getId()+"\n"+farm+"\n"+id+"\n"+quote(owned.toAbsolutePath().toString())+"\n");
        Path executable=Path.of(System.getProperty("java.home"),"bin","java.exe");
        if (!Files.exists(executable)) executable=Path.of(System.getProperty("java.home"),"bin","java");
        Process process=new ProcessBuilder(executable.toString(),"@"+args.toAbsolutePath())
                .redirectErrorStream(true).redirectOutput(owned.resolve("child.log").toFile()).start();
        try {
            await().atMost(Duration.ofSeconds(50)).until(() -> Files.exists(owned.resolve("put-completed.marker")) || !process.isAlive());
            assertThat(process.isAlive()).as("Owned upload JVM must reach PUT, not fail startup").isTrue();
            UUID attempt=attempt(id);
            assertThat(state(id)).isEqualTo("UPLOADING");
            assertThat(Files.readString(owned.resolve("put-completed.marker"))).isEqualTo(attempt.toString());
            process.destroyForcibly(); assertThat(process.waitFor(10,TimeUnit.SECONDS)).isTrue();
            assertThat(process.isAlive()).isFalse();
            // Rebuild provider's persisted fake object in this process; no shared writer memory is retained.
            storage.objects.put(attempt,Files.readAllBytes(owned.resolve(attempt+".bin")));
            expireWriter(id);
            var restartedWorker=new AttachmentRecoveryService(properties,journal,storage,concurrency,Duration.ofSeconds(120));
            restartedWorker.runOnce(Instant.now());
            assertThat(state(id)).isEqualTo("QUARANTINED"); assertThat(reserved(id)).isEqualTo(3);
            assertThat(jdbc.queryForObject("SELECT writer_closed_at IS NULL FROM attachment_upload_attempts WHERE attachment_id=?",Boolean.class,id)).isTrue();
            asActor(() -> intents.cancel(caller(),id)); restartedWorker.runOnce(Instant.now().plusSeconds(3601));
            assertThat(state(id)).isEqualTo("DELETE_PENDING"); assertThat(reserved(id)).isEqualTo(3);
            assertThat(storage.deletes.get()).isZero();
        } finally {
            if (process.isAlive()) { process.destroyForcibly(); assertThat(process.waitFor(10,TimeUnit.SECONDS)).isTrue(); }
            if (!Files.exists(owned.resolve("put-completed.marker"))) {
                Path evidence=Path.of(System.getProperty("user.dir"),"..","..",".superpowers","attachment-native",farm.toString()).normalize();
                Files.createDirectories(evidence);
                Files.copy(owned.resolve("child.log"),evidence.resolve("child.log"));
            }
            // Only the killed child's fixture actor permit; never scan/delete shared Redis keys.
            redis.delete("attachment:upload:"+actor.getId());
        }
    }
    private String quote(String value) { return "\""+value.replace("\\","\\\\").replace("\"","\\\"")+"\""; }
}
