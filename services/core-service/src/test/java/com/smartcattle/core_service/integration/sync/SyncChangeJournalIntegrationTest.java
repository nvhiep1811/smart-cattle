package com.smartcattle.core_service.integration.sync;

import com.smartcattle.core_service.domain.sync.journal.SyncChange;
import com.smartcattle.core_service.domain.sync.journal.SyncChangeJournal;
import com.smartcattle.core_service.domain.sync.journal.SyncChangeLogRepository;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.UnexpectedRollbackException;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
class SyncChangeJournalIntegrationTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;
    @Autowired SyncChangeJournal journal;
    @Autowired SyncChangeLogRepository repository;
    @Autowired JsonMapper mapper;
    private UUID farm;
    private TransactionTemplate tx;

    @BeforeEach void setup() {
        tx = new TransactionTemplate(transactions);
        farm = UUID.randomUUID();
        jdbc.update("insert into farms(id,name) values (?,?)", farm, "journal_" + farm);
    }

    @AfterEach void cleanup() {
        tx.executeWithoutResult(status -> {
            jdbc.update("delete from sync_change_logs where farm_id=?", farm);
            jdbc.update("delete from sync_farm_counters where farm_id=?", farm);
            jdbc.update("delete from farms where id=?", farm);
        });
    }

    private SyncChange change() {
        return new SyncChange(farm, SyncChange.EntityType.CATTLE, UUID.randomUUID(),
                SyncChange.Operation.UPSERT, mapper.createObjectNode().put("code", "C01"), null, null);
    }

    @Test void appendRequiresTransaction() {
        assertThatThrownBy(() -> journal.append(change())).isInstanceOf(IllegalTransactionStateException.class);
        assertThat(jdbc.queryForObject("select count(*) from sync_change_logs where farm_id=?", Integer.class, farm)).isZero();
    }

    @Test void rollbackRestoresCounterAndRetryCommitsOneEvent() {
        tx.executeWithoutResult(status -> {
            assertThat(journal.append(change())).isEqualTo(1L);
            status.setRollbackOnly();
        });
        long before = tx.execute(status -> repository.watermark(farm));
        assertThat(before).isZero();
        long sequence = tx.execute(status -> journal.append(change()));
        assertThat(sequence).isEqualTo(1L);
        assertThat(jdbc.queryForObject("select count(*) from sync_change_logs where farm_id=?", Integer.class, farm)).isEqualTo(1);
    }

    @Test void deleteHasNoPayloadAndInvalidPayloadsCannotAdvanceCounter() {
        for (var invalid : new SyncChange[]{
                new SyncChange(farm, SyncChange.EntityType.CATTLE, UUID.randomUUID(), SyncChange.Operation.DELETE,
                        mapper.createObjectNode(), null, null),
                new SyncChange(farm, SyncChange.EntityType.CATTLE, UUID.randomUUID(), SyncChange.Operation.UPSERT,
                        mapper.createArrayNode(), null, null),
                new SyncChange(farm, SyncChange.EntityType.CATTLE, UUID.randomUUID(), SyncChange.Operation.UPSERT,
                        mapper.createObjectNode().put("note", "x".repeat(256 * 1024)), null, null)}) {
            assertThatThrownBy(() -> tx.execute(status -> journal.append(invalid))).isInstanceOf(IllegalArgumentException.class);
        }
        long sequence = tx.execute(status -> journal.append(new SyncChange(farm, SyncChange.EntityType.CATTLE,
                UUID.randomUUID(), SyncChange.Operation.DELETE, null, null, null)));
        assertThat(sequence).isEqualTo(1L);
        assertThat(jdbc.queryForObject("select payload is null from sync_change_logs where farm_id=?", Boolean.class, farm)).isTrue();
    }

    @Test void inventedActorOrDeviceCannotBeRecorded() {
        var base = change();
        for (var invalid : new SyncChange[]{
                new SyncChange(farm, base.entityType(), base.entityId(), base.operation(), base.payload(), null, UUID.randomUUID()),
                new SyncChange(farm, base.entityType(), base.entityId(), base.operation(), base.payload(), UUID.randomUUID(), null)}) {
            assertThatThrownBy(() -> tx.execute(status -> journal.append(invalid))).isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(jdbc.queryForObject("select count(*) from sync_farm_counters where farm_id=?", Integer.class, farm)).isZero();
    }

    @Test void countersAreIndependentAcrossFarms() {
        tx.executeWithoutResult(status -> {
            status.setRollbackOnly();
            UUID otherFarm = UUID.randomUUID();
            jdbc.update("insert into farms(id,name) values (?,?)", otherFarm, "journal_" + otherFarm);
            assertThat(journal.append(change())).isEqualTo(1L);
            assertThat(journal.append(change())).isEqualTo(2L);
            var base = change();
            assertThat(journal.append(new SyncChange(otherFarm, base.entityType(), base.entityId(),
                    base.operation(), base.payload(), null, null))).isEqualTo(1L);
        });
    }

    @Test void existingDeviceAndActorMustMatchFarmBinding() {
        for (boolean wrongActor : new boolean[]{true, false}) {
            assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
                status.setRollbackOnly();
                UUID otherFarm = UUID.randomUUID(), user = UUID.randomUUID(), member = UUID.randomUUID(), device = UUID.randomUUID();
                jdbc.update("insert into farms(id,name) values (?,?)", otherFarm, "journal_" + otherFarm);
                jdbc.update("insert into users(id,username,email,password) values (?,?,?,'test-only')", user, "journal_" + user, user + "@example.test");
                jdbc.update("insert into farm_memberships(id,farm_id,user_id,farm_role) values (?,?,?,'FIELD_WORKER')", member, otherFarm, user);
                jdbc.update("""
                        insert into sync_devices(id,user_id,farm_membership_id,installation_id,platform,app_version)
                        values (?,?,?,?,'ANDROID','1.0')
                        """, device, user, member, UUID.randomUUID());
                var base = change();
                // Positive control: the same metadata is valid in its actual farm.
                assertThat(journal.append(new SyncChange(otherFarm, base.entityType(), base.entityId(),
                        base.operation(), base.payload(), device, user))).isEqualTo(1L);
                if (!wrongActor) {
                    // Actor belongs to both farms, but the device is bound only to the other farm.
                    jdbc.update("insert into farm_memberships(id,farm_id,user_id,farm_role) values (?,?,?,'FIELD_WORKER')", UUID.randomUUID(), farm, user);
                }
                journal.append(new SyncChange(farm, base.entityType(), base.entityId(), base.operation(),
                        base.payload(), wrongActor ? null : device, user));
            })).isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(jdbc.queryForObject("select count(*) from sync_change_logs where farm_id=?", Integer.class, farm)).isZero();
    }

    @Test void caughtInsertFailureStillRollsBackDomainMutationAndCounter() {
        String before = jdbc.queryForObject("select name from farms where id=?", String.class, farm);
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
            jdbc.update("update farms set name='must-rollback' where id=?", farm);
            long sequence = repository.nextSequence(farm);
            repository.insert(sequence, change());
            try { repository.insert(sequence, change()); }
            catch (DataIntegrityViolationException expected) { /* Caller must not be able to commit partial work. */ }
        })).isInstanceOf(UnexpectedRollbackException.class);
        assertThat(jdbc.queryForObject("select name from farms where id=?", String.class, farm)).isEqualTo(before);
        assertThat(jdbc.queryForObject("select count(*) from sync_farm_counters where farm_id=?", Integer.class, farm)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from sync_change_logs where farm_id=?", Integer.class, farm)).isZero();
    }

    @Test void concurrentWriterCannotExposeSequenceAheadOfUncommittedWriter() throws Exception {
        var allocated = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var secondStarted = new CountDownLatch(1);
        var firstPid = new AtomicInteger();
        var secondPid = new AtomicInteger();
        var pool = Executors.newFixedThreadPool(2);
        try {
            var first = pool.submit(() -> tx.execute(status -> {
                firstPid.set(jdbc.queryForObject("select pg_backend_pid()", Integer.class));
                long sequence = journal.append(change());
                allocated.countDown();
                try { if (!release.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Release timed out"); }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IllegalStateException(e); }
                return sequence;
            }));
            assertThat(allocated.await(10, TimeUnit.SECONDS)).isTrue();
            var second = pool.submit(() -> tx.execute(status -> {
                secondPid.set(jdbc.queryForObject("select pg_backend_pid()", Integer.class));
                secondStarted.countDown();
                return journal.append(change());
            }));
            assertThat(secondStarted.await(10, TimeUnit.SECONDS)).isTrue();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            boolean blocked;
            do {
                blocked = Boolean.TRUE.equals(jdbc.queryForObject(
                        "select ? = any(pg_blocking_pids(?))", Boolean.class, firstPid.get(), secondPid.get()));
                if (!blocked) TimeUnit.MILLISECONDS.sleep(20);
            } while (!blocked && System.nanoTime() < deadline);
            assertThat(blocked).as("writer B must wait on writer A before A commits").isTrue();
            long visible = tx.execute(status -> repository.watermark(farm));
            assertThat(visible).isZero();
            release.countDown();
            assertThat(first.get(10, TimeUnit.SECONDS)).isEqualTo(1L);
            assertThat(second.get(10, TimeUnit.SECONDS)).isEqualTo(2L);
            assertThat(jdbc.queryForList("select sequence from sync_change_logs where farm_id=? order by sequence", Long.class, farm))
                    .containsExactly(1L, 2L);
        } finally {
            release.countDown();
            pool.shutdownNow();
            assertThat(pool.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }
    }
}
