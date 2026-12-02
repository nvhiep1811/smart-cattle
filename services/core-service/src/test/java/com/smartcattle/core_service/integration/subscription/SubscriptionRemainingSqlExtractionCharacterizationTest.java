package com.smartcattle.core_service.integration.subscription;

import com.smartcattle.core_service.domain.cattle.repository.CommandReceiptRetentionRepository;
import com.smartcattle.core_service.domain.cattle.service.CommandReceiptRetentionService;
import com.smartcattle.core_service.domain.sales.repository.SalePreviewRetentionRepository;
import com.smartcattle.core_service.domain.sales.service.SalePreviewRetentionService;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementPolicyCodec;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementReadinessRepository;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementReadinessService;
import com.smartcattle.core_service.domain.subscription.entitlement.LegacyEntitlementReviewRepository;
import com.smartcattle.core_service.domain.subscription.entitlement.LegacyEntitlementReviewService;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionCancellationActivationRepository;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionChangeActivationRepository;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionChangeActivationRepository.Change;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionChangeActivationRepository.DueChange;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionEntitlementRepository;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionExpiryReminderRepository;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionExpiryReminderRepository.Candidate;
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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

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

    @Test void cancellationActivationRetainsDistinctLocksAndDefaultEnrollmentParameters() throws Exception {
        ResultSet active = mock(ResultSet.class);
        when(active.getObject("id", UUID.class)).thenReturn(ID);
        when(active.getTimestamp("expires_at")).thenReturn(null);
        jdbc.rows.add(List.of(active));
        var repository = new SubscriptionCancellationActivationRepository(jdbc);
        repository.setLocalLockTimeout();
        assertThat(repository.lockActive(FARM).getFirst().expiresAt()).isNull();
        repository.lockDefaultPlans();
        repository.expire(ID);
        repository.insertDefault(ORDER, FARM, PLAN, Timestamp.from(NOW));
        assertThat(jdbc.calls.get(0).sql()).isEqualTo("SET LOCAL lock_timeout = '1s'");
        assertThat(jdbc.calls.get(1)).isEqualTo(new Call("SELECT id,expires_at FROM farm_subscriptions WHERE farm_id=? AND status='ACTIVE' FOR UPDATE", List.of(FARM)));
        assertThat(jdbc.calls.get(2).sql()).isEqualTo("SELECT id FROM service_plans WHERE is_default=true AND status='ACTIVE' AND price=0 FOR SHARE");
        assertThat(jdbc.calls.get(3)).isEqualTo(new Call("UPDATE farm_subscriptions SET status='EXPIRED',auto_renew=false WHERE id=?", List.of(ID)));
        assertThat(jdbc.calls.get(4).args()).containsExactly(ORDER, FARM, PLAN, Timestamp.from(NOW));
        assertThat(jdbc.calls.get(4).sql()).contains("VALUES (?,?,?,'ACTIVE',?,false)");
    }

    @Test void changePaginationKeepsFarmEffectiveTimeIdentityCursorAndDatabaseClock() {
        var repository = new SubscriptionChangeActivationRepository(jdbc);
        repository.firstDue(50);
        repository.dueAfter(new DueChange(ID, FARM, NOW), 50);
        assertThat(jdbc.calls.get(0).args()).containsExactly(50);
        assertThat(jdbc.calls.get(0).sql()).contains("effective_at<=CURRENT_TIMESTAMP", "ORDER BY farm_id,effective_at,id LIMIT ?")
                .doesNotContain("AND (farm_id,effective_at,id)");
        assertThat(jdbc.calls.get(1).sql()).contains("AND (farm_id,effective_at,id)>(?,?,?)", "ORDER BY farm_id,effective_at,id LIMIT ?");
        assertThat(jdbc.calls.get(1).args()).containsExactly(FARM, Timestamp.from(NOW), ID, 50);
    }

    @Test void lockedChangeMapsOnlyLiveTimingAndStatusOntoOriginalIdentity() throws Exception {
        ResultSet row = mock(ResultSet.class);
        when(row.getTimestamp("effective_at")).thenReturn(Timestamp.from(NOW));
        when(row.getTimestamp("expires_at")).thenReturn(Timestamp.from(NOW.plusSeconds(60)));
        when(row.getString("status")).thenReturn("APPLIED");
        jdbc.rows.add(List.of(row));
        var original = new Change(ID, FARM, PLAN, NOW.minusSeconds(60), NOW, "SCHEDULED");
        var result = new SubscriptionChangeActivationRepository(jdbc).lockChange(original).getFirst();
        assertThat(result).isEqualTo(new Change(ID, FARM, PLAN, NOW, NOW.plusSeconds(60), "APPLIED"));
        assertThat(jdbc.calls.getFirst()).isEqualTo(new Call("SELECT status,effective_at,expires_at FROM farm_subscription_changes WHERE id=? FOR UPDATE", List.of(ID)));
    }

    @Test void changeUpdatesKeepAtomicActiveAndScheduledPredicates() {
        var repository = new SubscriptionChangeActivationRepository(jdbc);
        repository.extendActive(Timestamp.from(NOW), ID);
        repository.expireActive(Timestamp.from(NOW), ID);
        repository.markApplied(Timestamp.from(NOW), ORDER);
        assertThat(jdbc.calls.get(0).sql()).contains(
                "UPDATE farm_subscriptions",
                "SET expires_at=?",
                "contracted_price_vnd=COALESCE(?, contracted_price_vnd)",
                "contracted_billing_period_months=COALESCE(?, contracted_billing_period_months)",
                "WHERE id=? AND status='ACTIVE'");
        assertThat(jdbc.calls.get(0).args()).isEqualTo(Arrays.asList(Timestamp.from(NOW), null, null, ID));
        assertThat(jdbc.calls.get(1)).isEqualTo(new Call("UPDATE farm_subscriptions SET status='EXPIRED',expires_at=? WHERE id=? AND status='ACTIVE'", List.of(Timestamp.from(NOW), ID)));
        assertThat(jdbc.calls.get(2)).isEqualTo(new Call("UPDATE farm_subscription_changes SET status='APPLIED',applied_at=? WHERE id=? AND status='SCHEDULED'", List.of(Timestamp.from(NOW), ORDER)));
    }

    @Test void settlementQueriesPreserveCancellationRecoveryBooleanParametersAndFarmScope() {
        var repository = new SubscriptionEntitlementRepository(jdbc);
        jdbc.scalars.add(true);
        assertThat(repository.hasCancelledBasis(FARM, ID, Timestamp.from(NOW), false, true)).isTrue();
        assertThat(jdbc.calls.getFirst().sql()).contains("farm_id=? AND subscription_id=? AND effective_at<=?",
                "((status='APPLIED' AND ?=true) OR (status='SCHEDULED' AND ?=true))");
        assertThat(jdbc.calls.getFirst().args()).containsExactly(FARM, ID, Timestamp.from(NOW), false, true);
        repository.supersedeCancellations(Timestamp.from(NOW), FARM);
        assertThat(jdbc.calls.getLast().sql()).contains("status='SUPERSEDED',resolution='PAYMENT_APPLIED',resolved_at=?",
                "WHERE farm_id=? AND status='SCHEDULED'", "RETURNING id");
        assertThat(jdbc.calls.getLast().args()).containsExactly(Timestamp.from(NOW), FARM);
    }

    @Test void scheduledChangeWritesRetainIdempotencyAndExactTimestampOrder() {
        var repository = new SubscriptionEntitlementRepository(jdbc);
        Timestamp end = Timestamp.from(NOW.plusSeconds(100));
        repository.insertScheduledChange(ID, FARM, ORDER, PLAN, Timestamp.from(NOW), end, Timestamp.from(NOW.minusSeconds(1)));
        assertThat(jdbc.calls.getFirst().sql()).contains("VALUES (?,?,?,?,?,?,'SCHEDULED',?)", "ON CONFLICT (source_order_id) DO NOTHING");
        assertThat(jdbc.calls.getFirst().args()).containsExactly(ID, FARM, ORDER, PLAN, Timestamp.from(NOW), end, Timestamp.from(NOW.minusSeconds(1)));
        repository.shiftScheduledChange(Timestamp.from(NOW), end, ID);
        assertThat(jdbc.calls.getLast()).isEqualTo(new Call("UPDATE farm_subscription_changes SET effective_at=?,expires_at=? WHERE id=? AND status='SCHEDULED'", List.of(Timestamp.from(NOW), end, ID)));
        repository.lockScheduledChanges(FARM);
        assertThat(jdbc.calls.getLast().sql()).contains("WHERE farm_id=? AND status='SCHEDULED' FOR UPDATE");
        assertThat(jdbc.calls.getLast().args()).containsExactly(FARM);
    }

    @Test void reminderPaginationKeepsExclusiveNowInclusiveHorizonAndExactCursor() {
        var repository = new SubscriptionExpiryReminderRepository(jdbc);
        Instant horizon = NOW.plusSeconds(604800);
        repository.due(horizon, NOW, null, 50);
        repository.due(horizon, NOW, new Candidate(ID, FARM, NOW.plusSeconds(60)), 50);
        assertThat(jdbc.calls.get(0).args()).containsExactly(Timestamp.from(NOW), Timestamp.from(horizon), 50);
        assertThat(jdbc.calls.get(0).sql()).contains("p.is_default=false AND s.expires_at>? AND s.expires_at<=?",
                "ORDER BY s.expires_at,s.id LIMIT ?").doesNotContain("AND (s.expires_at,s.id)");
        assertThat(jdbc.calls.get(1).args()).containsExactly(Timestamp.from(NOW), Timestamp.from(horizon), Timestamp.from(NOW.plusSeconds(60)), ID, 50);
        assertThat(jdbc.calls.get(1).sql()).contains("AND (s.expires_at,s.id)>(?,?)");
    }

    @Test void reminderLocksOnlySubscriptionAfterFarmAndChecksLivePaidRights() {
        var repository = new SubscriptionExpiryReminderRepository(jdbc);
        repository.lockFarm(FARM);
        repository.lockActive(ID, FARM);
        jdbc.scalars.add(true);
        repository.hasFuturePaidRights(FARM, Timestamp.from(NOW));
        jdbc.scalars.add(false);
        repository.hasPendingCancellation(FARM, ID);
        assertThat(jdbc.calls.get(0)).isEqualTo(new Call("SELECT id FROM farms WHERE id=? FOR UPDATE", List.of(FARM)));
        assertThat(jdbc.calls.get(1).sql()).contains("WHERE s.id=? AND s.farm_id=? AND s.status='ACTIVE' FOR UPDATE OF s");
        assertThat(jdbc.calls.get(1).args()).containsExactly(ID, FARM);
        assertThat(jdbc.calls.get(2).sql()).contains("farm_id=? AND status IN ('SCHEDULED','RETRYABLE') AND expires_at>?");
        assertThat(jdbc.calls.get(2).args()).containsExactly(FARM, Timestamp.from(NOW));
        assertThat(jdbc.calls.get(3).args()).containsExactly(FARM, ID);
    }

    @Test void readinessPreservesDefaultSchemaValidationAndNullableLegacyFlag() {
        var repository = new EntitlementReadinessRepository(jdbc);
        jdbc.scalars.add(null);
        assertThat(repository.legacyReviewed()).isNull();
        jdbc.scalars.add(1L);
        assertThat(repository.configuredDefaultCount()).isEqualTo(1L);
        jdbc.scalars.add(true);
        assertThat(repository.hasUnconfiguredOfferedPolicy()).isTrue();
        assertThat(jdbc.calls.get(1).sql()).contains("is_default AND status='ACTIVE' AND price=0",
                "entitlement_policy_revision>0", "subscription_entitlement_policy_valid(entitlement_policy)", "entitlement_policy->>'schemaVersion'='2'");
        assertThat(jdbc.calls.get(2).sql()).contains("status='ACTIVE' AND NOT is_default AND price>0",
                "entitlement_policy_revision<=0", "entitlement_policy->>'schemaVersion'<>'2'");
    }

    @Test void legacyReviewQueriesPreserveGlobalLockOrderAndInventoryMarkPredicate() {
        var repository = new LegacyEntitlementReviewRepository(jdbc);
        repository.lockRollout();
        repository.lockFarms();
        repository.markInventoryReviewed(Timestamp.from(NOW));
        repository.markLegacyReviewed();
        assertThat(jdbc.calls).containsExactly(
                new Call("SELECT id FROM subscription_entitlement_rollout WHERE id=1 FOR UPDATE", List.of()),
                new Call("SELECT id FROM farms ORDER BY id FOR UPDATE", List.of()),
                new Call("UPDATE subscription_entitlement_legacy_inventory SET reviewed_at=? WHERE reviewed_at IS NULL", List.of(Timestamp.from(NOW))),
                new Call("UPDATE subscription_entitlement_rollout SET legacy_reviewed=true WHERE id=1", List.of()));
    }

    @Test void legacyCandidatesRetainRangeSubtractionAndLiveChangeEvidence() throws Exception {
        ResultSet row = mock(ResultSet.class);
        when(row.getObject("farm_id", UUID.class)).thenReturn(FARM);
        when(row.getObject("service_plan_id", UUID.class)).thenReturn(PLAN);
        when(row.getObject("subscription_id", UUID.class)).thenReturn(ID);
        when(row.getObject("source_order_id", UUID.class)).thenReturn(null);
        when(row.getTimestamp("effective_at")).thenReturn(Timestamp.from(NOW));
        when(row.getTimestamp("expires_at")).thenReturn(Timestamp.from(NOW.plusSeconds(60)));
        jdbc.rows.add(List.of(row));
        var result = new LegacyEntitlementReviewRepository(jdbc).candidates().getFirst();
        assertThat(result.farm()).isEqualTo(FARM);
        assertThat(result.plan()).isEqualTo(PLAN);
        assertThat(result.subscription()).isEqualTo(ID);
        assertThat(result.order()).isNull();
        assertThat(result.start()).isEqualTo(NOW);
        assertThat(result.end()).isEqualTo(NOW.plusSeconds(60));
        assertThat(jdbc.calls.getFirst().sql()).contains("- COALESCE(existing.covered,'{}'::tstzmultirange)",
                "changed.expires_at-changed.effective_at=i.expires_at-i.effective_at",
                "ORDER BY i.farm_id,effective_at,i.source_id", "i.reviewed_at IS NULL");
    }

    @Test void legacyCoverageUsesFourSameInstantParametersAndKeepsRetryableChanges() {
        Timestamp at = Timestamp.from(NOW);
        new LegacyEntitlementReviewRepository(jdbc).uncoveredPaidCoverage(at, at, at, at);
        assertThat(jdbc.calls.getFirst().args()).containsExactly(at, at, at, at);
        assertThat(jdbc.calls.getFirst().sql()).contains("GREATEST(s.started_at,?::timestamptz)",
                "GREATEST(s.effective_at,?::timestamptz)", "s.status IN ('SCHEDULED','RETRYABLE','APPLIED')",
                "c.farm_id=s.farm_id AND c.service_plan_id=s.service_plan_id");
    }

    @Test void legacySnapshotValidationStillRunsInServiceAndReportsInvalidPolicy() throws Exception {
        ResultSet invalid = mock(ResultSet.class);
        when(invalid.getString(3)).thenReturn("not-json");
        when(invalid.getObject(1, UUID.class)).thenReturn(FARM);
        when(invalid.getObject(2, UUID.class)).thenReturn(ORDER);
        jdbc.explicitRows = List.of(invalid);
        jdbc.scalarDefault = Timestamp.from(NOW);
        var result = new LegacyEntitlementReviewService(new LegacyEntitlementReviewRepository(jdbc), new EntitlementPolicyCodec()).inspect();
        assertThat(result.blockers()).hasSize(1);
        assertThat(result.blockers().getFirst().reason()).isEqualTo("INVALID_EXPLICIT_SNAPSHOT");
        assertThat(result.blockers().getFirst().farmId()).isEqualTo(FARM);
        assertThat(result.blockers().getFirst().orderId()).isEqualTo(ORDER);
        assertThat(result.cutoff()).isEqualTo(NOW);
    }

    @Test void serviceReadOnlyAndRetentionTransactionAnnotationsAreUnchanged() throws Exception {
        assertThat(EntitlementReadinessService.class.getMethod("validate").getAnnotation(Transactional.class).readOnly()).isTrue();
        assertThat(LegacyEntitlementReviewService.class.getMethod("inspect").getAnnotation(Transactional.class).readOnly()).isTrue();
        assertThat(LegacyEntitlementReviewService.class.getMethod("review").getAnnotation(Transactional.class).readOnly()).isFalse();
        assertThat(CommandReceiptRetentionService.class.getMethod("purgeExpired").getAnnotation(Transactional.class)).isNotNull();
        assertThat(SalePreviewRetentionService.class.getMethod("reconcileNow").getAnnotation(Transactional.class)).isNotNull();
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
