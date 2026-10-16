package com.smartcattle.core_service.domain.operations.fcr;

import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class OperationsRemainingSqlExtractionBatchMembershipTest {
    private final UUID farm=UUID.randomUUID(), cattle=UUID.randomUUID(), batch=UUID.randomUUID();
    private final LocalDateTime now=LocalDateTime.of(2026,10,13,10,0);

    @Test void closeLocksCurrentTenantIntervalAndKeepsFutureIntakeAsAnEmptyInterval() throws Exception {
        var jdbc=mock(JdbcTemplate.class);var clock=mock(OperationsClock.class);
        var future=now.plusDays(1);
        when(jdbc.query(anyString(),any(RowMapper.class),any(Object[].class))).thenAnswer(call->{
            assertThat(call.getArgument(0,String.class)).isEqualTo("select effective_from from cattle_batch_memberships where farm_id=? and cattle_id=? and effective_to is null for update");
            assertThat(call.getArguments()).hasSize(4);
            assertThat(List.of(call.getArguments()).subList(2,4)).containsExactly(farm,cattle);
            var row=mock(ResultSet.class);when(row.getTimestamp(1)).thenReturn(Timestamp.valueOf(future));
            return List.of(call.getArgument(1,RowMapper.class).mapRow(row,0));
        });
        when(clock.now()).thenReturn(now);
        var service=new BatchMembershipService(new BatchMembershipRepository(jdbc),clock);
        assertThat(service.close(farm,cattle)).isEqualTo(future);
        verify(jdbc).update("update cattle_batch_memberships set effective_to=? where farm_id=? and cattle_id=? and effective_to is null",future,farm,cattle);
    }

    @Test void invalidCurrentIntervalCardinalityFailsBeforeReadingClockOrWriting() {
        var repository=mock(BatchMembershipRepository.class);var clock=mock(OperationsClock.class);
        when(repository.currentStartsForUpdate(farm,cattle)).thenReturn(List.of(now,now.plusDays(1)));
        assertThatThrownBy(()->new BatchMembershipService(repository,clock).close(farm,cattle))
                .isInstanceOf(IllegalStateException.class).hasMessage("Active cattle must have exactly one current membership interval");
        verify(repository,never()).closeCurrent(any(),any(),any());verifyNoInteractions(clock);
    }

    @Test void reassignClosesBeforeInsertingNewIntervalAtTheSameBoundary() {
        var repository=mock(BatchMembershipRepository.class);var clock=mock(OperationsClock.class);
        when(repository.currentStartsForUpdate(farm,cattle)).thenReturn(List.of(now.minusDays(1)));
        when(clock.now()).thenReturn(now);
        new BatchMembershipService(repository,clock).reassign(farm,cattle,batch);
        var order=inOrder(repository);
        order.verify(repository).currentStartsForUpdate(farm,cattle);
        order.verify(repository).closeCurrent(farm,cattle,now);
        order.verify(repository).insert(any(UUID.class),eq(farm),eq(cattle),eq(batch),eq(now),eq("REASSIGN"));
    }

    @Test void insertKeepsGeneratedIdAndNullableBatchInOriginalParameterOrder() {
        var jdbc=mock(JdbcTemplate.class);UUID id=UUID.randomUUID();
        new BatchMembershipRepository(jdbc).insert(id,farm,cattle,null,now,"INTAKE");
        verify(jdbc).update("insert into cattle_batch_memberships(id,farm_id,cattle_id,production_batch_id,effective_from,source) values (?,?,?,?,?,?)",
                id,farm,cattle,null,now,"INTAKE");
    }
}
