package com.smartcattle.core_service.testsupport.attachment;

import com.smartcattle.core_service.domain.attachment.api.AttachmentDtos.IntentRequest;
import com.smartcattle.core_service.domain.attachment.internal.AttachmentIntentService;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.AccessChannel;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Caller;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Purpose;
import com.smartcattle.core_service.domain.attachment.internal.AttachmentRecoveryService;
import com.smartcattle.core_service.domain.attachment.internal.AttachmentUploadService;
import com.smartcattle.core_service.domain.attachment.internal.AttachmentUploadJournal;
import com.smartcattle.core_service.domain.attachment.internal.AttachmentConcurrencyGuard;
import com.smartcattle.core_service.config.properties.AttachmentProperties;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.integration.attachment.AttachmentObjectStorage;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = {"app.attachments.enabled=true", "app.attachments.storage-max-bytes=4294967296",
        "app.attachments.farm-storage-max-bytes=1073741824"})
@Import(AttachmentStorageFixture.StorageConfig.class)
public abstract class AttachmentStorageFixture {
    @Autowired protected AttachmentIntentService intents;
    @Autowired protected AttachmentUploadService uploads;
    @Autowired protected AttachmentRecoveryService recovery;
    @Autowired protected AttachmentUploadJournal journal;
    @Autowired protected AttachmentConcurrencyGuard concurrency;
    @Autowired protected AttachmentProperties properties;
    @Autowired protected StringRedisTemplate redis;
    @Autowired protected JdbcTemplate jdbc;
    @Autowired protected UserRepository users;
    @Autowired protected FakeStorage storage;
    protected UUID farm;
    protected UUID parent;
    protected User actor;
    protected String triggerName;

    @BeforeEach protected void fixture() {
        storage.reset();
        actor = users.saveAndFlush(User.builder().username("upload_" + UUID.randomUUID())
                .email(UUID.randomUUID() + "@example.test").password("unused").build());
        farm = UUID.randomUUID(); parent = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name,status) VALUES (?,'upload fixture','ACTIVE')", farm);
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status) VALUES (?,?,?,'FARM_OWNER','ACTIVE')",
                UUID.randomUUID(), farm, actor.getId());
        jdbc.update("INSERT INTO support_conversations(id,farm_id,opened_by) VALUES (?,?,?)", parent, farm, actor.getId());
    }

    @AfterEach protected void cleanup() {
        dropFailure();
        long held = jdbc.queryForObject("SELECT coalesce(sum(reserved_bytes),0) FROM attachments WHERE farm_id=?", Long.class, farm);
        jdbc.update("UPDATE attachment_capacity SET reserved_bytes=reserved_bytes-? WHERE scope='GLOBAL'", held);
        jdbc.update("DELETE FROM attachment_command_receipts WHERE farm_id=?", farm);
        jdbc.update("DELETE FROM attachment_upload_attempts WHERE farm_id=?", farm);
        jdbc.update("DELETE FROM attachments WHERE farm_id=?", farm);
        jdbc.update("DELETE FROM attachment_drafts WHERE farm_id=?", farm);
        jdbc.update("DELETE FROM attachment_capacity WHERE farm_id=?", farm);
        jdbc.update("DELETE FROM support_conversations WHERE id=?", parent);
        jdbc.update("DELETE FROM farm_memberships WHERE farm_id=?", farm);
        jdbc.update("DELETE FROM farms WHERE id=?", farm);
        users.deleteById(actor.getId()); storage.reset();
    }

    protected UUID intent(int bytes) {
        return asActor(() -> intents.create(caller(), UUID.randomUUID().toString(), new IntentRequest(
                Purpose.SUPPORT_CONVERSATION_MESSAGE, parent, null, "fixture.png", "image/png", bytes)).id());
    }
    protected Caller caller() { return new Caller(actor.getId(), farm, AccessChannel.TENANT); }
    protected <T> T asActor(Supplier<T> operation) {
        var attributes = new ServletRequestAttributes(new MockHttpServletRequest());
        RequestContextHolder.setRequestAttributes(attributes);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(actor, null, List.of()));
        try { return operation.get(); }
        finally { SecurityContextHolder.clearContext(); attributes.requestCompleted(); RequestContextHolder.resetRequestAttributes(); }
    }
    protected String state(UUID id) { return jdbc.queryForObject("SELECT state FROM attachments WHERE id=?", String.class, id); }
    protected long reserved(UUID id) { return jdbc.queryForObject("SELECT reserved_bytes FROM attachments WHERE id=?", Long.class, id); }
    protected UUID attempt(UUID id) { return jdbc.queryForObject("SELECT id FROM attachment_upload_attempts WHERE attachment_id=?", UUID.class, id); }
    protected void expireWriter(UUID id) {
        jdbc.update("UPDATE attachment_upload_attempts SET lease_until=?,created_at=? WHERE attachment_id=?",
                Timestamp.from(Instant.now().minusSeconds(600)), Timestamp.from(Instant.now().minusSeconds(900)), id);
    }
    protected void failDb(String table, String event, String condition) {
        triggerName = "attachment_test_" + UUID.randomUUID().toString().replace("-", "");
        // Generated identifiers and fixed test-only fragments; affects only this fixture's farm.
        jdbc.execute("CREATE FUNCTION " + triggerName + "() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN IF NEW.farm_id='"
                + farm + "'::uuid AND (" + condition + ") THEN RAISE EXCEPTION 'attachment fixture failure'; END IF; RETURN NEW; END $$");
        jdbc.execute("CREATE TRIGGER " + triggerName + " BEFORE " + event + " ON " + table
                + " FOR EACH ROW EXECUTE FUNCTION " + triggerName + "()");
    }
    protected void dropFailure() {
        if (triggerName == null) return;
        jdbc.execute("DROP FUNCTION IF EXISTS " + triggerName + "() CASCADE"); triggerName = null;
    }

    @TestConfiguration(proxyBeanMethods = false)
    public static class StorageConfig {
        @Bean @Primary FakeStorage attachmentFakeStorage() { return new FakeStorage(); }
    }
    public static class FakeStorage implements AttachmentObjectStorage {
        public final Map<UUID, byte[]> objects = new ConcurrentHashMap<>();
        public final AtomicInteger puts = new AtomicInteger();
        public final AtomicInteger deletes = new AtomicInteger();
        public volatile Runnable beforePut = () -> {};
        public volatile Runnable afterPut = () -> {};
        public volatile Runnable beforeDelete = () -> {};
        public volatile boolean failDelete;
        public volatile boolean losePutResponse;
        public volatile boolean remainAfterDelete;
        public volatile boolean lieAboutHash;
        public volatile Path lastSpool;
        public volatile Supplier<InputStream> readFactory;
        @Override public void put(UUID farmId, UUID id, UUID attempt, Path file, String sha256) {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            lastSpool = file;
            beforePut.run(); puts.incrementAndGet();
            try {
                byte[] bytes = Files.readAllBytes(file); // Test-only bounded fixture, never production upload.
                assertThat(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))).isEqualTo(sha256);
                if (objects.putIfAbsent(attempt, bytes) != null) throw new IllegalStateException("Overwrite attempted");
            } catch (Exception exception) { throw new IllegalStateException(exception); }
            afterPut.run();
            if (losePutResponse) throw new IllegalStateException("Response lost after remote commit");
        }
        @Override public Optional<StoredObject> head(UUID farmId, UUID id, UUID attempt) {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            byte[] bytes = objects.get(attempt);
            if (bytes == null) return Optional.empty();
            try { return Optional.of(new StoredObject(bytes.length, lieAboutHash ? "0".repeat(64)
                    : HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)))); }
            catch (Exception exception) { throw new IllegalStateException(exception); }
        }
        @Override public InputStream open(UUID farmId, UUID id, UUID attempt) {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            if (readFactory!=null) return readFactory.get();
            return new ByteArrayInputStream(objects.get(attempt));
        }
        @Override public void delete(UUID farmId, UUID id, UUID attempt) {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            beforeDelete.run();
            deletes.incrementAndGet();
            if (failDelete) throw new IllegalStateException("Delete failed");
            if (!remainAfterDelete) objects.remove(attempt);
        }
        public void reset() {
            objects.clear(); puts.set(0); deletes.set(0); beforePut = () -> {}; afterPut = () -> {};
            beforeDelete = () -> {};
            failDelete = false; losePutResponse = false; remainAfterDelete = false; lieAboutHash = false;
            lastSpool = null;
            readFactory = null;
        }
    }
}
