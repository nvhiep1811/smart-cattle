package com.smartcattle.core_service.domain.agent;

import com.smartcattle.core_service.domain.agent.advice.AgentAdviceSourcePolicy;
import com.smartcattle.core_service.domain.agent.advice.AgentAdviceSourceRepository;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.Message;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.ReplyKind;
import com.smartcattle.core_service.domain.business_tool.api.SourceRef;
import com.smartcattle.core_service.domain.operations.expense.ExpenseRepository;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AgentReadSnapshotPolicyTest {
    private final UUID farm = UUID.randomUUID(), actor = UUID.randomUUID(), membership = UUID.randomUUID();

    @Test void readHistoryRejectsOwnerOnlySnapshotForCurrentWorker() {
        var policy = new AgentAdviceSourcePolicy(new AgentAdviceSourceRepository(new VisibilityJdbc(false, true), mock(ExpenseRepository.class)));
        assertForbidden(() -> policy.requireHistoryVisible(farm, actor,
                List.of(message("finance.summary", List.of()))));
    }

    @Test void readHistoryRejectsNoLongerAssignedSource() {
        var policy = new AgentAdviceSourcePolicy(new AgentAdviceSourceRepository(new VisibilityJdbc(false, false), mock(ExpenseRepository.class)));
        assertForbidden(() -> policy.requireHistoryVisible(farm, actor,
                List.of(message("work.get", List.of(new SourceRef("WORK_TASK", UUID.randomUUID()))))));
    }

    @Test void readHistoryChecksEverySnapshotNotJustTheLatest() {
        var policy = new AgentAdviceSourcePolicy(new AgentAdviceSourceRepository(new VisibilityJdbc(false, true), mock(ExpenseRepository.class)));
        assertForbidden(() -> policy.requireHistoryVisible(farm, actor,
                List.of(message("finance.summary", List.of()), message("barn.list", List.of()))));
    }

    @Test void legacyCattleListWithoutReferencesStillChecksEachSavedRecord() {
        UUID removed = UUID.randomUUID();
        var policy = new AgentAdviceSourcePolicy(new AgentAdviceSourceRepository(new VisibilityJdbc(true, true) {
            @Override public <T> List<T> query(String sql, RowMapper<T> mapper, Object... args) {
                if (sql.contains("FROM cattle")) return List.of();
                return super.query(sql, mapper, args);
            }
        }, mock(ExpenseRepository.class)));
        Message saved = new Message(UUID.randomUUID(), "ASSISTANT", "Saved result", "cattle.list",
                Map.of("items", List.of(Map.of("id", removed.toString()))), null, null, Instant.EPOCH);
        assertForbidden(() -> policy.requireHistoryVisible(farm, actor, List.of(saved)));
    }

    @Test void visibleLegacyCattleSnapshotNeedsNoRedispatchOrDatabaseRewrite() {
        var policy = new AgentAdviceSourcePolicy(new AgentAdviceSourceRepository(new VisibilityJdbc(false, true), mock(ExpenseRepository.class)));
        Message saved = new Message(UUID.randomUUID(), "ASSISTANT", "Saved result", "cattle.get",
                Map.of("id", UUID.randomUUID().toString()), null, null, Instant.EPOCH);
        policy.requireHistoryVisible(farm, actor, List.of(saved));
    }

    private Message message(String tool, List<SourceRef> sources) {
        return new Message(UUID.randomUUID(), "ASSISTANT", "Saved result", tool, Map.of("value", 42),
                ReplyKind.READ, sources, Instant.EPOCH);
    }

    private void assertForbidden(Runnable operation) {
        assertThatThrownBy(operation::run).isInstanceOfSatisfying(AppException.class,
                error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));
    }

    private class VisibilityJdbc extends JdbcTemplate {
        private final boolean owner, assigned;
        private VisibilityJdbc(boolean owner, boolean assigned) { this.owner = owner; this.assigned = assigned; }

        @Override public <T> List<T> query(String sql, RowMapper<T> mapper, Object... args) {
            try {
                ResultSet row = mock(ResultSet.class);
                if (sql.contains("FROM farms")) {
                    when(row.getObject(1, UUID.class)).thenReturn(farm);
                } else if (sql.contains("FROM farm_memberships")) {
                    when(row.getObject(1, UUID.class)).thenReturn(membership);
                    when(row.getString(2)).thenReturn(owner ? "FARM_OWNER" : "FIELD_WORKER");
                } else if (sql.contains("assigned_membership_id")) {
                    if (!assigned) return List.of();
                    when(row.getObject(1, UUID.class)).thenReturn((UUID) args[1]);
                } else {
                    when(row.getObject(1, UUID.class)).thenReturn((UUID) args[1]);
                }
                return List.of(mapper.mapRow(row, 0));
            } catch (SQLException exception) { throw new AssertionError(exception); }
        }
    }
}
