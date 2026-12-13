package com.smartcattle.core_service.domain.agent.dialogue;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.agent.dialogue.AgentDraftContext.TurnEntry;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

/** Durable PostgreSQL persistence for bounded multi-turn action draft context across restarts and concurrency. */
@Repository
@RequiredArgsConstructor
public class AgentDraftContextRepository {
    private final JdbcTemplate jdbc;
    private final JsonMapper json;

    /** {@code proposalId}: the proposal the last drafted turn produced, which an explicit edit may replace. */
    record StoredState(List<TurnEntry> activeTurns, List<TurnEntry> recentHistory, UUID proposalId,
                       @JsonInclude(JsonInclude.Include.NON_NULL) Boolean awaitsWorkFinish) {
        StoredState {
            activeTurns = activeTurns == null ? List.of() : List.copyOf(activeTurns);
            recentHistory = recentHistory == null ? List.of() : List.copyOf(recentHistory);
        }

        StoredState(List<TurnEntry> activeTurns, List<TurnEntry> recentHistory) {
            this(activeTurns, recentHistory, null, null);
        }
    }

    record LoadedContext(
            String status,
            long version,
            int messageCount,
            List<TurnEntry> activeTurns,
            List<TurnEntry> recentHistory,
            UUID proposalId,
            boolean awaitsWorkFinish) {
        LoadedContext(String status, long version, int messageCount,
                      List<TurnEntry> activeTurns, List<TurnEntry> recentHistory) {
            this(status, version, messageCount, activeTurns, recentHistory, null, false);
        }
    }

    LoadedContext load(UUID farmId, UUID actorId, UUID conversationId, ZoneId fallbackZone) {
        Integer messageCount = jdbc.queryForObject("""
                SELECT count(*) FROM agent_messages m
                JOIN agent_conversations c ON c.id=m.conversation_id AND c.farm_id=m.farm_id
                WHERE c.id=? AND c.farm_id=? AND c.created_by=?
                """, Integer.class, conversationId, farmId, actorId);
        int count = messageCount == null ? 0 : messageCount;

        record RowSnapshot(String status, long version, java.sql.Timestamp updatedAt, boolean expiredOpen, StoredState state) { }
        List<RowSnapshot> rows = jdbc.query("""
                SELECT status, version, updated_at,
                       (status = 'OPEN' AND updated_at < clock_timestamp() - interval '24 hours') AS expired_open,
                       context_json::text AS context_json
                FROM agent_draft_contexts
                WHERE conversation_id=? AND farm_id=? AND created_by=?
                """, (row, num) -> new RowSnapshot(
                row.getString("status"),
                row.getLong("version"),
                row.getTimestamp("updated_at"),
                row.getBoolean("expired_open"),
                decodeState(row.getString("context_json"))), conversationId, farmId, actorId);

        if (!rows.isEmpty()) {
            RowSnapshot snapshot = rows.getFirst();
            // Include successful /messages turns since the last draft update, not failed draft attempts.
            List<TurnEntry> newerMessages = jdbc.query("""
                    SELECT LEFT(m.content, 300) AS content, m.created_at
                    FROM agent_messages m
                    JOIN agent_conversations c ON c.id=m.conversation_id AND c.farm_id=m.farm_id
                    WHERE c.id=? AND c.farm_id=? AND c.created_by=? AND m.role='USER' AND m.created_at > ?
                      AND m.tool_result->>'draftOutcome' IS DISTINCT FROM 'FAILED'
                    ORDER BY m.created_at ASC, m.id ASC
                    """, (row, num) -> new TurnEntry(
                    row.getString("content"),
                    LocalDateTime.ofInstant(row.getTimestamp("created_at").toInstant(), fallbackZone),
                    fallbackZone.getId()),
                    conversationId, farmId, actorId, snapshot.updatedAt());

            List<TurnEntry> mergedRecent = new ArrayList<>(snapshot.state().recentHistory());
            mergedRecent.addAll(newerMessages);
            if (mergedRecent.size() > AgentDraftContext.MAX_CONTEXT_TURNS) {
                mergedRecent = mergedRecent.subList(
                        mergedRecent.size() - AgentDraftContext.MAX_CONTEXT_TURNS, mergedRecent.size());
            }
            boolean keepOpen = "OPEN".equals(snapshot.status()) && !snapshot.expiredOpen() && newerMessages.isEmpty();
            String effectiveStatus = keepOpen ? "OPEN" : "COMPLETED";
            List<TurnEntry> effectiveActive = keepOpen ? snapshot.state().activeTurns() : List.of();
            return new LoadedContext(effectiveStatus, snapshot.version(), count,
                    effectiveActive, List.copyOf(mergedRecent), keepOpen ? snapshot.state().proposalId() : null,
                    keepOpen && Boolean.TRUE.equals(snapshot.state().awaitsWorkFinish()));
        }
        // Fallback for conversations created before V159 or where only messages exist yet.
        List<TurnEntry> recent = jdbc.query("""
                SELECT LEFT(m.content, 300) AS content, m.created_at
                FROM agent_messages m
                JOIN agent_conversations c ON c.id=m.conversation_id AND c.farm_id=m.farm_id
                WHERE c.id=? AND c.farm_id=? AND c.created_by=? AND m.role='USER'
                  AND m.tool_result->>'draftOutcome' IS DISTINCT FROM 'FAILED'
                ORDER BY m.created_at DESC, m.id DESC
                LIMIT ?
                """, (row, num) -> new TurnEntry(
                row.getString("content"),
                LocalDateTime.ofInstant(row.getTimestamp("created_at").toInstant(), fallbackZone),
                fallbackZone.getId()),
                conversationId, farmId, actorId, AgentDraftContext.MAX_CONTEXT_TURNS);
        List<TurnEntry> chronological = new ArrayList<>(recent);
        Collections.reverse(chronological);
        return new LoadedContext("COMPLETED", 0L, count, List.of(), List.copyOf(chronological));
    }

    /**
     * Verifies under the conversation row lock that no concurrent turn mutated conversation state during
     * model I/O, then persists the updated multi-turn state atomically in the same transaction.
     */
    void verifyAndSave(UUID farmId, UUID actorId, UUID conversationId,
                       long expectedVersion, int expectedMessageCount,
                       int messageCountDelta, String nextStatus, StoredState nextState) {
        Integer currentCount = jdbc.queryForObject(
                "SELECT count(*) FROM agent_messages WHERE conversation_id=? AND farm_id=?",
                Integer.class, conversationId, farmId);
        int actualCount = currentCount == null ? 0 : currentCount;
        if (actualCount != expectedMessageCount + messageCountDelta) {
            throw new AppException(ErrorCode.CONFLICT, "Conversation changed while planning action draft");
        }
        List<Long> versions = jdbc.query("""
                SELECT version FROM agent_draft_contexts
                WHERE conversation_id=? AND farm_id=? AND created_by=?
                FOR UPDATE
                """, (row, num) -> row.getLong("version"), conversationId, farmId, actorId);
        long actualVersion = versions.isEmpty() ? 0L : versions.getFirst();
        if (actualVersion != expectedVersion) {
            throw new AppException(ErrorCode.CONFLICT, "Draft context changed while planning action draft");
        }

        String encoded = encodeState(nextState);
        if (versions.isEmpty()) {
            jdbc.update("""
                    INSERT INTO agent_draft_contexts(conversation_id, farm_id, created_by, status, version, context_json, updated_at)
                    VALUES (?, ?, ?, ?, 1, ?::jsonb, clock_timestamp())
                    """, conversationId, farmId, actorId, nextStatus, encoded);
        } else {
            int updated = jdbc.update("""
                    UPDATE agent_draft_contexts
                    SET status=?, version=version+1, context_json=?::jsonb, updated_at=clock_timestamp()
                    WHERE conversation_id=? AND farm_id=? AND created_by=? AND version=?
                    """, nextStatus, encoded, conversationId, farmId, actorId, expectedVersion);
            if (updated != 1) {
                throw new AppException(ErrorCode.CONFLICT, "Draft context changed while planning action draft");
            }
        }
    }

    private StoredState decodeState(String raw) {
        if (raw == null || raw.isBlank()) return new StoredState(List.of(), List.of());
        try {
            return json.readValue(raw, StoredState.class);
        } catch (RuntimeException invalid) {
            return new StoredState(List.of(), List.of());
        }
    }

    private String encodeState(StoredState state) {
        try {
            return json.writeValueAsString(state);
        } catch (RuntimeException error) {
            throw new AppException(ErrorCode.INTERNAL_SERVER_ERROR, "Unable to encode draft context");
        }
    }
}
