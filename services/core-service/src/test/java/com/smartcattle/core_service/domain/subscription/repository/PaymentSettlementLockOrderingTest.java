package com.smartcattle.core_service.domain.subscription.repository;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementPolicyCodec;
import com.smartcattle.core_service.domain.subscription.repository.PaymentSettlementRepository.PendingSettlement;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** SQL-boundary ordering: a journal lock before the farm lock recreates the reconciliation deadlock. */
@SuppressWarnings("unchecked")
class PaymentSettlementLockOrderingTest {
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final UUID event = UUID.randomUUID();
    private final UUID farm = UUID.randomUUID();
    private final PaymentSettlementRepository repository = new PaymentSettlementRepository(
            jdbc, new ObjectMapper(), mock(EntitlementPolicyCodec.class));

    @ParameterizedTest
    @ValueSource(strings = {"VERIFIED_PENDING_APPLY", "APPLIED"})
    void farmMustBeLockedBeforeOrderAndJournalIncludingReplay(String status) {
        PendingSettlement current = mock(PendingSettlement.class);
        when(current.status()).thenReturn(status);
        lookupAndLockedRows(List.of(farm), List.of(current));

        assertThat(repository.lockForApply(event)).containsSame(current);

        var order = inOrder(jdbc);
        order.verify(jdbc).query(argThat(sql -> !sql.contains("FOR UPDATE")
                && sql.contains("subscription_payment_settlements")), any(RowMapper.class), eq(event));
        order.verify(jdbc).queryForObject(argThat(sql -> sql.contains("FROM farms")
                && sql.contains("FOR UPDATE")), eq(UUID.class), eq(farm));
        order.verify(jdbc).query(contains("FOR UPDATE OF s,e,o"), any(RowMapper.class), eq(event), eq(farm));
        assertThat(repository.lockForApply(event).orElseThrow().status()).isEqualTo(status);
    }

    @Test
    void missingEventMustNotAcquireFarmOrJournalLocks() {
        lookupAndLockedRows(List.of(), List.of());

        assertThat(repository.lockForApply(event)).isEmpty();

        verify(jdbc, never()).queryForObject(anyString(), eq(UUID.class), any(UUID.class));
        verify(jdbc, never()).query(contains("FOR UPDATE"), any(RowMapper.class), eq(event));
        verify(jdbc, never()).query(contains("FOR UPDATE"), any(RowMapper.class), eq(event), eq(farm));
    }

    @Test
    void vanishedSettlementAfterFarmLookupMustNotReturnStaleData() {
        lookupAndLockedRows(List.of(farm), List.of());

        assertThat(repository.lockForApply(event)).isEmpty();

        var order = inOrder(jdbc);
        order.verify(jdbc).query(argThat(sql -> !sql.contains("FOR UPDATE")), any(RowMapper.class), eq(event));
        order.verify(jdbc).queryForObject(contains("FOR UPDATE"), eq(UUID.class), eq(farm));
        order.verify(jdbc).query(contains("FOR UPDATE OF s,e,o"), any(RowMapper.class), eq(event), eq(farm));
    }

    private void lookupAndLockedRows(List<UUID> farms, List<PendingSettlement> lockedRows) {
        doAnswer(call -> call.<String>getArgument(0).contains("FOR UPDATE OF") ? lockedRows : farms)
                .when(jdbc).query(anyString(), any(RowMapper.class), eq(event));
        doReturn(farm).when(jdbc).queryForObject(anyString(), eq(UUID.class), eq(farm));
        doReturn(lockedRows).when(jdbc).query(anyString(), any(RowMapper.class), eq(event), eq(farm));
    }
}
