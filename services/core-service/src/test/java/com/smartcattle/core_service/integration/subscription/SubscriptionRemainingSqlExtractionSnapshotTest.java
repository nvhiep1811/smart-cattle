package com.smartcattle.core_service.integration.subscription;

import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.CoverageIssue;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementPolicyCodec;
import com.smartcattle.core_service.domain.subscription.entitlement.LegacyEntitlementReviewRepository;
import com.smartcattle.core_service.domain.subscription.entitlement.LegacyEntitlementReviewRepository.ExplicitSnapshot;
import com.smartcattle.core_service.domain.subscription.entitlement.LegacyEntitlementReviewService;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SubscriptionRemainingSqlExtractionSnapshotTest {
    private static final UUID FARM = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID ORDER = UUID.fromString("00000000-0000-0000-0000-000000000002");
    private static final UUID SECOND_ORDER = UUID.fromString("00000000-0000-0000-0000-000000000003");

    @Test void repositoryMapsRawFarmOrderAndPolicyExactlyWithoutDecodingOrReordering() throws Exception {
        var jdbc = mock(JdbcTemplate.class);
        var first = mock(ResultSet.class);
        when(first.getObject(1, UUID.class)).thenReturn(FARM);
        when(first.getObject(2, UUID.class)).thenReturn(ORDER);
        when(first.getString(3)).thenReturn("not-json");
        var second = mock(ResultSet.class);
        when(second.getObject(1, UUID.class)).thenReturn(FARM);
        when(second.getObject(2, UUID.class)).thenReturn(null);
        when(second.getString(3)).thenReturn(null);
        when(jdbc.query(anyString(), any(RowMapper.class))).thenAnswer(invocation -> {
            RowMapper<?> mapper = invocation.getArgument(1);
            return List.of(mapper.mapRow(first, 0), mapper.mapRow(second, 1));
        });

        var snapshots = new LegacyEntitlementReviewRepository(jdbc).inspectExplicitSnapshots();

        assertThat(snapshots).containsExactly(new ExplicitSnapshot(FARM, ORDER, "not-json"),
                new ExplicitSnapshot(FARM, null, null));
        verify(jdbc).query(eq("""
                SELECT farm_id,source_order_id,policy_snapshot FROM farm_entitlement_terms WHERE policy_origin='EXPLICIT'
                """), any(RowMapper.class));
    }

    @Test void serviceDecodesEverySnapshotAndKeepsBlockerOrderWithStableDeduplication() {
        var queries = mock(LegacyEntitlementReviewRepository.class);
        var codec = mock(EntitlementPolicyCodec.class);
        when(queries.migrationCutoff()).thenReturn(Timestamp.from(Instant.parse("2026-10-13T00:00:00Z")));
        when(queries.termCount()).thenReturn(3L);
        when(queries.dispatchedOrderCount()).thenReturn(2L);
        var existing = new CoverageIssue(FARM, SECOND_ORDER, "UNCONFIGURED_ORDER");
        when(queries.unconfiguredOrders()).thenReturn(List.of(existing));
        when(queries.inspectExplicitSnapshots()).thenReturn(List.of(
                new ExplicitSnapshot(FARM, ORDER, "bad-first"),
                new ExplicitSnapshot(FARM, SECOND_ORDER, "valid"),
                new ExplicitSnapshot(FARM, ORDER, "bad-repeat"),
                new ExplicitSnapshot(FARM, null, "bad-null-order")));
        when(codec.decode("bad-first")).thenThrow(new IllegalArgumentException("first"));
        when(codec.decode("bad-repeat")).thenThrow(new IllegalStateException("repeat"));
        when(codec.decode("bad-null-order")).thenThrow(new IllegalArgumentException("last"));

        var result = new LegacyEntitlementReviewService(queries, codec).inspect();

        assertThat(result.blockers()).containsExactly(existing,
                new CoverageIssue(FARM, ORDER, "INVALID_EXPLICIT_SNAPSHOT"),
                new CoverageIssue(FARM, null, "INVALID_EXPLICIT_SNAPSHOT"));
        assertThat(result.termCount()).isEqualTo(3L);
        assertThat(result.dispatchedOrderCount()).isEqualTo(2L);
        var order = inOrder(queries, codec);
        order.verify(queries).inspectExplicitSnapshots();
        order.verify(codec).decode("bad-first");
        order.verify(codec).decode("valid");
        order.verify(codec).decode("bad-repeat");
        order.verify(codec).decode("bad-null-order");
        order.verify(queries).termCount();
        order.verify(queries).dispatchedOrderCount();
    }

}
