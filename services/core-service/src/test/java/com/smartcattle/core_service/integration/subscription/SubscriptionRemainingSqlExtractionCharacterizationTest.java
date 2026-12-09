package com.smartcattle.core_service.integration.subscription;

import com.smartcattle.core_service.domain.cattle.repository.CommandReceiptRetentionRepository;
import com.smartcattle.core_service.domain.cattle.service.CommandReceiptRetentionService;
import com.smartcattle.core_service.domain.sales.repository.SalePreviewRetentionRepository;
import com.smartcattle.core_service.domain.sales.service.SalePreviewRetentionService;
import com.smartcattle.core_service.domain.sync.scope.SyncScopeVersionRepository;
import com.smartcattle.core_service.domain.sync.scope.SyncScopeVersionService;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Runs real repository methods and row mappers without a database or shared Maven target. */
class SubscriptionRemainingSqlExtractionCharacterizationTest {
    private static final UUID FARM = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID ID = UUID.fromString("00000000-0000-0000-0000-000000000002");
    private static final UUID PLAN = UUID.fromString("00000000-0000-0000-0000-000000000003");
    private static final UUID ORDER = UUID.fromString("00000000-0000-0000-0000-000000000004");
    private static final Instant NOW = Instant.parse("2026-10-13T01:02:03.123456Z");
    private final RecordingJdbc jdbc = new RecordingJdbc();

    @Test void scopeIncrementKeepsTenantAndOverflowPredicateAndExactRowCount() {
        var service = new SyncScopeVersionService(new SyncScopeVersionRepository(jdbc));
        service.touch(FARM, ID);
        assertThat(jdbc.calls.getFirst().sql()).isEqualTo("""
                update farm_memberships
                   set sync_scope_version = sync_scope_version + 1
                 where id = ? and farm_id = ? and sync_scope_version < ?
                """);
        assertThat(jdbc.calls.getFirst().args()).containsExactly(ID, FARM, Long.MAX_VALUE);
        jdbc.updated = 0;
        assertThatThrownBy(() -> service.touch(FARM, ID)).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Sync scope membership does not belong to farm");
        jdbc.updated = 2;
        assertThatThrownBy(() -> service.touch(FARM, ID)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void scopeValidationFailsBeforeAnyDatabaseWrite() {
        var service = new SyncScopeVersionService(new SyncScopeVersionRepository(jdbc));
        assertThatThrownBy(() -> service.touch(null, ID)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.touch(FARM, null)).isInstanceOf(IllegalArgumentException.class);
        assertThat(jdbc.calls).isEmpty();
        assertThat(SyncScopeVersionService.class.getAnnotation(Transactional.class).propagation())
                .isEqualTo(Propagation.MANDATORY);
    }

    @Test void receiptRetentionRedactsPayloadButNeverDeletesDeduplicationIdentity() {
        jdbc.updated = 17;
        int count = new CommandReceiptRetentionService(new CommandReceiptRetentionRepository(jdbc)).purgeExpired();
        assertThat(count).isEqualTo(17);
        assertThat(jdbc.calls).hasSize(1);
        assertThat(jdbc.calls.getFirst().sql()).isEqualTo("""
                WITH targets AS (
                    SELECT farm_id,user_id,method,route,command_key FROM cattle_command_receipts
                    WHERE response_redacted_at IS NULL AND created_at<=CURRENT_TIMESTAMP-INTERVAL '90 days'
                    ORDER BY created_at,farm_id,user_id,method,route,command_key
                    LIMIT 100 FOR UPDATE SKIP LOCKED
                )
                UPDATE cattle_command_receipts r SET response=NULL,response_redacted_at=CURRENT_TIMESTAMP
                FROM targets t WHERE r.farm_id=t.farm_id AND r.user_id=t.user_id
                    AND r.method=t.method AND r.route=t.route AND r.command_key=t.command_key
                """);
        assertThat(jdbc.calls.getFirst().args()).isEmpty();
    }

    @Test void previewRetentionKeepsScrubThenTombstonePurgeOrderingAndReceiptScope() {
        new SalePreviewRetentionService(new SalePreviewRetentionRepository(jdbc)).reconcileNow();
        assertThat(jdbc.calls).hasSize(3);
        assertThat(jdbc.calls.get(0).sql()).contains("sale_transaction_id IS NOT NULL AND payload IS NOT NULL",
                "ORDER BY created_at,id LIMIT 100 FOR UPDATE SKIP LOCKED",
                "payload=NULL,tombstone_expires_at=NULL", "r.farm_id=s.farm_id AND r.user_id=s.created_by",
                "r.method='POST'", "r.route='/sale-transactions/preview' AND r.response->>'id'=s.id::text");
        assertThat(jdbc.calls.get(1).sql()).contains("sale_transaction_id IS NULL AND payload IS NOT NULL AND expires_at<=clock_timestamp()",
                "ORDER BY expires_at,id LIMIT 100 FOR UPDATE SKIP LOCKED",
                "payload=NULL,tombstone_expires_at=clock_timestamp()+interval '30 days'",
                "r.farm_id=s.farm_id AND r.user_id=s.created_by", "r.method='POST'",
                "r.route='/sale-transactions/preview' AND r.response->>'id'=s.id::text");
        assertThat(jdbc.calls.get(2).sql()).contains("sale_transaction_id IS NULL AND payload IS NULL",
                "tombstone_expires_at<=clock_timestamp()", "ORDER BY tombstone_expires_at,id LIMIT 100 FOR UPDATE SKIP LOCKED",
                "DELETE FROM sale_previews p USING targets t WHERE p.id=t.id");
    }

    private record Call(String sql, List<Object> args) {}

    private static final class RecordingJdbc extends JdbcTemplate {
        private final List<Call> calls = new ArrayList<>();
        private final List<List<ResultSet>> rows = new ArrayList<>();
        private final List<Object> scalars = new ArrayList<>();
        private List<ResultSet> explicitRows = List.of();
        private Object scalarDefault;
        private int updated = 1;

        @Override public int update(String sql, Object... args) {
            calls.add(new Call(sql, Arrays.asList(args)));
            return updated;
        }
        @Override public int update(String sql) { return update(sql, new Object[0]); }
        @Override public void execute(String sql) { calls.add(new Call(sql, List.of())); }
        @Override public <T> T queryForObject(String sql, Class<T> type, Object... args) {
            calls.add(new Call(sql, Arrays.asList(args)));
            if (!scalars.isEmpty()) return type.cast(scalars.removeFirst());
            if (type == Long.class) return type.cast(0L);
            return type.cast(scalarDefault);
        }
        @Override public <T> T queryForObject(String sql, Class<T> type) {
            return queryForObject(sql, type, new Object[0]);
        }
        @Override public <T> List<T> query(String sql, RowMapper<T> mapper, Object... args) {
            calls.add(new Call(sql, Arrays.asList(args)));
            List<ResultSet> selected = sql.contains("policy_origin='EXPLICIT'") ? explicitRows
                    : rows.isEmpty() ? List.of() : rows.removeFirst();
            List<T> mapped = new ArrayList<>();
            try {
                for (int index = 0; index < selected.size(); index++) mapped.add(mapper.mapRow(selected.get(index), index));
            } catch (SQLException failure) {
                throw new AssertionError(failure);
            }
            return mapped;
        }
        @Override public <T> List<T> query(String sql, RowMapper<T> mapper) {
            return query(sql, mapper, new Object[0]);
        }
    }
}
