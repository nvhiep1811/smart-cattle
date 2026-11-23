package com.smartcattle.core_service.integration.communication;

import com.smartcattle.core_service.testsupport.database.FreshPgActivity;
import com.smartcattle.core_service.domain.communication.dto.FarmChatDtos.MessageRequest;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

class AttachmentBindingRaceIntegrationTest extends FarmChatAttachmentFixture {
    @Test void bindCommitsWhileExpiredCleanupWaitsForFarmLock() throws Exception {
        UUID id=ready(); long held=reserved(id);
        Instant expiry=Instant.now().plusSeconds(2);
        jdbc.update("UPDATE attachments SET expires_at=? WHERE id=?",Timestamp.from(expiry),id);
        var pool=Executors.newFixedThreadPool(2);
        var bound=new CountDownLatch(1); var release=new CountDownLatch(1);
        var holder=new AtomicInteger();
        try {
            var binding=pool.submit(()->asActor(()->transactions.execute(status->{
                holder.set(jdbc.queryForObject("SELECT pg_backend_pid()",Integer.class));
                var message=chat.send(farm,conversation,"bind-wins",new MessageRequest("hello",List.of(id)));
                assertThat(message.attachments()).hasSize(1); bound.countDown();
                await().atMost(Duration.ofSeconds(8)).until(()->release.getCount()==0);
                return message;
            })));
            assertThat(bound.await(5,TimeUnit.SECONDS)).isTrue();
            await().atMost(Duration.ofSeconds(3)).until(()->Instant.now().isAfter(expiry));
            var cleanup=pool.submit(()->recovery.runOnce(Instant.now()));
            await().atMost(Duration.ofSeconds(5)).until(()->Boolean.TRUE.equals(FreshPgActivity.queryForObject(jdbc,
                    "SELECT EXISTS(SELECT 1 FROM pg_stat_activity WHERE datname=current_database() AND wait_event_type='Lock' AND ?=ANY(pg_blocking_pids(pid)))",
                    Boolean.class,holder.get())));
            release.countDown();
            assertThat(binding.get(5,TimeUnit.SECONDS).attachments()).hasSize(1);
            assertThat(cleanup.get(5,TimeUnit.SECONDS)).isZero();
            assertThat(state(id)).isEqualTo("BOUND"); assertThat(reserved(id)).isEqualTo(held);
            assertThat(storage.deletes.get()).isZero(); assertThat(storage.objects).containsKey(attempt(id));
            assertThat(sequence()).isEqualTo(1);
        } finally {
            release.countDown(); pool.shutdownNow(); assertThat(pool.awaitTermination(10,TimeUnit.SECONDS)).isTrue();
        }
    }

    @Test void cleanupClaimWinsBeforeBindingAndRetainsCapacityUntilDeleteConfirmed() throws Exception {
        UUID id=ready(); long held=reserved(id);
        asActor(()->intents.cancel(caller(),id));
        var deleting=new CountDownLatch(1); var release=new CountDownLatch(1);
        var pool=Executors.newSingleThreadExecutor();
        storage.beforeDelete=()->{deleting.countDown(); await().atMost(Duration.ofSeconds(8)).until(()->release.getCount()==0);};
        try {
            var cleanup=pool.submit(()->recovery.runOnce(Instant.now()));
            assertThat(deleting.await(5,TimeUnit.SECONDS)).isTrue();
            assertThat(send("cleanup-wins","hello",List.of(id)).getResponse().getStatus()).isEqualTo(409);
            assertThat(sequence()).isZero(); assertThat(state(id)).isEqualTo("DELETE_PENDING");
            assertThat(reserved(id)).isEqualTo(held);
            release.countDown(); assertThat(cleanup.get(5,TimeUnit.SECONDS)).isEqualTo(1);
            assertThat(state(id)).isEqualTo("DELETED"); assertThat(reserved(id)).isZero();
            assertThat(storage.objects).doesNotContainKey(attempt(id));
            assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_chat_attachment_links WHERE attachment_id=?",Long.class,id)).isZero();
        } finally {
            release.countDown(); storage.beforeDelete=()->{}; pool.shutdownNow();
            assertThat(pool.awaitTermination(10,TimeUnit.SECONDS)).isTrue();
        }
    }

    @Test void simultaneousMessagesCannotShareAttachmentOrConsumeTwoSequences() throws Exception {
        UUID id=ready(); var pool=Executors.newFixedThreadPool(2); var start=new CountDownLatch(1);
        try {
            var first=pool.submit(()->{start.await();return send("race-a","hello",List.of(id));});
            var second=pool.submit(()->{start.await();return send("race-b","hello",List.of(id));});
            start.countDown();
            assertThat(List.of(first.get(10,TimeUnit.SECONDS).getResponse().getStatus(),second.get(10,TimeUnit.SECONDS).getResponse().getStatus()))
                    .containsExactlyInAnyOrder(201,409);
            assertThat(sequence()).isEqualTo(1); assertThat(state(id)).isEqualTo("BOUND");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_chat_attachment_links WHERE attachment_id=?",Long.class,id)).isEqualTo(1);
        } finally {start.countDown();pool.shutdownNow();assertThat(pool.awaitTermination(10,TimeUnit.SECONDS)).isTrue();}
    }
}
