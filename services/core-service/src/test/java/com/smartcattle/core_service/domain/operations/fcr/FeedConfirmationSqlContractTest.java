package com.smartcattle.core_service.domain.operations.fcr;

import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FeedConfirmationSqlContractTest {
    private final UUID farm = UUID.randomUUID(), batch = UUID.randomUUID(), id = UUID.randomUUID(), actor = UUID.randomUUID();
    private final LocalDateTime from = LocalDateTime.of(2090, 1, 2, 10, 0), to = from.plusHours(1);

    @Test void confirmationWritesRevisionThenConfirmationThenAuditWithUnchangedArguments() throws Exception {
        var jdbc = mock(JdbcTemplate.class);
        var calls = new ArrayList<List<Object>>();
        when(jdbc.update(anyString(), any(Object[].class))).thenAnswer(call -> { calls.add(List.of(call.getArguments())); return 1; });
        var repo = new FcrRepository(jdbc);
        repo.getClass().getMethod("createConfirmation", UUID.class, UUID.class, UUID.class, LocalDateTime.class, LocalDateTime.class, UUID.class)
                .invoke(repo, farm, batch, id, from, to, actor);
        assertThat(calls).hasSize(3);
        assertThat(calls.get(0)).containsExactly("insert into batch_feed_revisions(farm_id,production_batch_id,revision) values (?,?,0) on conflict do nothing", farm, batch);
        assertThat(calls.get(1)).containsExactly("""
                insert into feed_completeness_confirmations(id,farm_id,production_batch_id,period_from,period_to,source_revision,confirmed_by)
                select ?,farm_id,production_batch_id,?,?,revision,? from batch_feed_revisions where farm_id=? and production_batch_id=?
                """, id, from, to, actor, farm, batch);
        assertThat(calls.get(2).get(0)).isEqualTo("insert into operations_audit_logs(id,farm_id,actor_id,action,source_type,source_id,detail) values (?,?,?,'CONFIRM','FEED_CONFIRMATION',?,?)");
        assertThat(calls.get(2).get(1)).isInstanceOf(UUID.class);
        assertThat(calls.get(2).subList(2, 6)).containsExactly(farm, actor, id, "Owner attested feed completeness for [2090-01-02T10:00,2090-01-02T11:00)");
    }

    @Test void invalidationKeepsRevisionFirstAndHalfOpenPeriod() throws Exception {
        var jdbc = mock(JdbcTemplate.class);
        var calls = new ArrayList<List<Object>>();
        when(jdbc.update(anyString(), any(Object[].class))).thenAnswer(call -> { calls.add(List.of(call.getArguments())); return 1; });
        var repo = new FcrRepository(jdbc);
        repo.getClass().getMethod("invalidateConfirmations", UUID.class, UUID.class, LocalDateTime.class).invoke(repo, farm, batch, from);
        assertThat(calls).containsExactly(List.of("""
                insert into batch_feed_revisions(farm_id,production_batch_id,revision) values (?,?,1)
                on conflict(farm_id,production_batch_id) do update set revision=batch_feed_revisions.revision+1
                """, farm, batch), List.of("""
                update feed_completeness_confirmations set invalidated_at=now()
                where farm_id=? and production_batch_id=? and invalidated_at is null and period_from<=? and period_to>?
                """, farm, batch, from, from));
    }

    @Test void currentConfirmationReadsTenantBatchAndLiveInvalidationStatus() throws Exception {
        var jdbc = mock(JdbcTemplate.class);
        var invalidated = Instant.parse("2026-10-12T00:00:00Z");
        when(jdbc.query(anyString(), any(RowMapper.class), any(Object[].class))).thenAnswer(call -> {
            assertThat(call.getArgument(0, String.class)).isEqualTo("select * from feed_completeness_confirmations where farm_id=? and production_batch_id=? and id=?");
            assertThat(List.of(call.getArguments()).subList(2, 5)).containsExactly(farm, batch, id);
            var row = mock(ResultSet.class);
            when(row.getObject("id", UUID.class)).thenReturn(id);
            when(row.getObject("confirmed_by", UUID.class)).thenReturn(actor);
            when(row.getTimestamp("period_from")).thenReturn(Timestamp.valueOf(from));
            when(row.getTimestamp("period_to")).thenReturn(Timestamp.valueOf(to));
            when(row.getLong("source_revision")).thenReturn(3L);
            when(row.getTimestamp("confirmed_at")).thenReturn(Timestamp.from(invalidated.minusSeconds(60)));
            when(row.getTimestamp("invalidated_at")).thenReturn(Timestamp.from(invalidated));
            return List.of(call.getArgument(1, RowMapper.class).mapRow(row, 0));
        });
        var repo = new FcrRepository(jdbc);
        var result = (FeedConfirmationDtos.Confirmation) repo.getClass().getMethod("confirmation", UUID.class, UUID.class, UUID.class).invoke(repo, farm, batch, id);
        assertThat(result.current()).isFalse();
        assertThat(result.invalidatedAt()).isEqualTo(invalidated);
        assertThat(result.sourceRevision()).isEqualTo(3);
        assertThat(result.productionBatchId()).isEqualTo(batch);
    }
}
