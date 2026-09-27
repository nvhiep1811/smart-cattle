package com.smartcattle.core_service.domain.agent;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.agent.AgentDtos.Conversation;
import com.smartcattle.core_service.domain.agent.AgentDtos.Message;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class AgentConversationRepository {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    public Conversation create(UUID farmId, UUID userId) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO agent_conversations(id,farm_id,created_by) VALUES (?,?,?)", id, farmId, userId);
        return get(farmId, userId, id);
    }

    public Conversation get(UUID farmId, UUID userId, UUID id) {
        List<Conversation> rows = jdbc.query("""
                        SELECT id,farm_id,created_at,updated_at FROM agent_conversations
                        WHERE id=? AND farm_id=? AND created_by=?
                        """, (result, row) -> new Conversation(
                        result.getObject("id", UUID.class), result.getObject("farm_id", UUID.class),
                        result.getObject("created_at", Timestamp.class).toInstant(),
                        result.getObject("updated_at", Timestamp.class).toInstant(), messages(id, farmId)),
                id, farmId, userId);
        return rows.stream().findFirst().orElseThrow(AgentConversationNotFoundException::new);
    }

    @Transactional
    public Message saveExchange(UUID farmId, UUID userId, UUID conversationId,
                                String prompt, AgentReadTools.Result result) {
        lockForTwoMessages(farmId, userId, conversationId);
        String serialized = encode(result.data());
        UUID assistantId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO agent_messages(id,conversation_id,farm_id,role,content,created_at)
                VALUES (?,?,?,'USER',?,clock_timestamp())
                """, UUID.randomUUID(), conversationId, farmId, prompt);
        jdbc.update("""
                INSERT INTO agent_messages(id,conversation_id,farm_id,role,content,tool_name,tool_result,created_at)
                VALUES (?,?,?,'ASSISTANT',?,?,?::jsonb,clock_timestamp())
                """, assistantId, conversationId, farmId, result.reply(), result.toolName(), serialized);
        jdbc.update("UPDATE agent_conversations SET updated_at=clock_timestamp() WHERE id=?", conversationId);
        return message(assistantId, conversationId);
    }

    @Transactional
    public void saveDraftExchange(UUID farmId, UUID userId, UUID conversationId,
                                  String prompt, String safeReply) {
        lockForTwoMessages(farmId, userId, conversationId);
        jdbc.update("""
                INSERT INTO agent_messages(id,conversation_id,farm_id,role,content,created_at)
                VALUES (?,?,?,'USER',?,clock_timestamp())
                """, UUID.randomUUID(), conversationId, farmId, prompt);
        jdbc.update("""
                INSERT INTO agent_messages(id,conversation_id,farm_id,role,content,created_at)
                VALUES (?,?,?,'ASSISTANT',?,clock_timestamp())
                """, UUID.randomUUID(), conversationId, farmId, safeReply);
        jdbc.update("UPDATE agent_conversations SET updated_at=clock_timestamp() WHERE id=?", conversationId);
    }

    private void lockForTwoMessages(UUID farmId, UUID userId, UUID conversationId) {
        List<UUID> owned = jdbc.query("""
                SELECT id FROM agent_conversations WHERE id=? AND farm_id=? AND created_by=? FOR UPDATE
                """, (row, number) -> row.getObject(1, UUID.class), conversationId, farmId, userId);
        if (owned.isEmpty()) throw new AgentConversationNotFoundException();
        Integer count = jdbc.queryForObject("SELECT count(*) FROM agent_messages WHERE conversation_id=?",
                Integer.class, conversationId);
        if (count == null || count > 98) {
            throw new AppException(ErrorCode.CONFLICT, "Agent conversation is full");
        }
    }

    private List<Message> messages(UUID conversationId, UUID farmId) {
        List<Message> newest = jdbc.query("""
                SELECT id,role,content,tool_name,tool_result::text AS tool_result,created_at
                FROM agent_messages WHERE conversation_id=? AND farm_id=?
                ORDER BY created_at DESC,id DESC LIMIT 20
                """, (row, number) -> new Message(row.getObject("id", UUID.class), row.getString("role"),
                row.getString("content"), row.getString("tool_name"), decode(row.getString("tool_result")),
                row.getObject("created_at", Timestamp.class).toInstant()), conversationId, farmId);
        Collections.reverse(newest);
        return newest;
    }

    private Message message(UUID id, UUID conversationId) {
        return jdbc.query("""
                SELECT id,role,content,tool_name,tool_result::text AS tool_result,created_at
                FROM agent_messages WHERE id=? AND conversation_id=?
                """, (row, number) -> new Message(row.getObject("id", UUID.class), row.getString("role"),
                row.getString("content"), row.getString("tool_name"), decode(row.getString("tool_result")),
                row.getObject("created_at", Timestamp.class).toInstant()), id, conversationId).getFirst();
    }

    private String encode(Object data) {
        if (data == null) return null;
        try {
            byte[] bytes = json.writeValueAsBytes(data);
            if (bytes.length > 30000) {
                throw new AppException(ErrorCode.SERVICE_UNAVAILABLE, "Agent result is too large");
            }
            return new String(bytes, StandardCharsets.UTF_8);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Cannot encode agent result", exception);
        }
    }

    private Object decode(String value) {
        if (value == null) return null;
        try {
            return json.readValue(value, Object.class);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Cannot decode agent result", exception);
        }
    }
}
