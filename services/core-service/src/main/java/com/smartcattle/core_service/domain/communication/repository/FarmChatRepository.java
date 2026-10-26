package com.smartcattle.core_service.domain.communication.repository;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.communication.dto.FarmChatDtos.Conversation;
import com.smartcattle.core_service.domain.communication.dto.FarmChatDtos.ConversationStatus;
import com.smartcattle.core_service.domain.communication.dto.FarmChatDtos.ConversationType;
import com.smartcattle.core_service.domain.communication.dto.FarmChatDtos.CreateCommand;
import com.smartcattle.core_service.domain.communication.dto.FarmChatDtos.Member;
import com.smartcattle.core_service.domain.communication.dto.FarmChatDtos.Message;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class FarmChatRepository {
    private static final String CONVERSATION_COLUMNS = """
            c.id,
            c.farm_id,
            c.conversation_type,
            c.title,
            c.status,
            c.created_by,
            c.created_at,
            c.updated_at,
            (SELECT count(*) FROM farm_chat_messages message_count
                WHERE message_count.conversation_id = c.id) AS message_count,
            (SELECT count(*) FROM farm_chat_members member_count
                WHERE member_count.conversation_id = c.id) AS member_count
            """;

    private static final String MESSAGE_COLUMNS = """
            id,
            conversation_id,
            sender_membership_id,
            content,
            sequence,
            command_key,
            sent_at,
            message_status
            """;

    private final JdbcTemplate jdbc;

    public record State(UUID id, UUID farmId, ConversationType conversationType, long lastSequence) { }

    public Optional<UUID> findActiveMembership(UUID farmId, UUID userId) {
        return jdbc.query("""
                        SELECT m.id
                        FROM farm_memberships m
                        JOIN farms f ON f.id = m.farm_id
                        JOIN users u ON u.id = m.user_id
                        WHERE m.farm_id = ?
                          AND m.user_id = ?
                          AND m.status = 'ACTIVE'
                          AND f.status = 'ACTIVE'
                          AND u.enabled = TRUE
                        """,
                (row, number) -> row.getObject("id", UUID.class), farmId, userId)
                .stream()
                .findFirst();
    }

    public List<UUID> findValidTargetMemberships(UUID farmId, List<UUID> ids) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        String placeholders = ids.stream().map(ignored -> "?").collect(Collectors.joining(","));
        Object[] parameters = new Object[ids.size() + 1];
        parameters[0] = farmId;
        for (int index = 0; index < ids.size(); index++) {
            parameters[index + 1] = ids.get(index);
        }
        return jdbc.query("""
                        SELECT m.id
                        FROM farm_memberships m
                        JOIN farms f ON f.id = m.farm_id
                        JOIN users u ON u.id = m.user_id
                        WHERE m.farm_id = ?
                          AND m.id IN (%s)
                          AND m.status = 'ACTIVE'
                          AND f.status = 'ACTIVE'
                          AND u.enabled = TRUE
                          AND u.platform_role IS NULL
                        ORDER BY m.id
                        """.formatted(placeholders),
                (row, number) -> row.getObject("id", UUID.class), parameters);
    }

    public boolean existsDirectPair(UUID farmId, String directPairKey) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1
                    FROM farm_chat_conversations
                    WHERE farm_id = ?
                      AND conversation_type = 'DIRECT'
                      AND status = 'ACTIVE'
                      AND direct_pair_key = ?
                )
                """, Boolean.class, farmId, directPairKey));
    }

    public Optional<Conversation> findMine(UUID farmId, UUID membershipId, UUID id) {
        return jdbc.query("""
                        SELECT %s
                        FROM farm_chat_conversations c
                        WHERE c.id = ?
                          AND c.farm_id = ?
                          AND c.status = 'ACTIVE'
                          AND EXISTS (
                              SELECT 1
                              FROM farm_chat_members mine
                              WHERE mine.conversation_id = c.id
                                AND mine.membership_id = ?
                          )
                        """.formatted(CONVERSATION_COLUMNS),
                this::conversation, id, farmId, membershipId)
                .stream()
                .findFirst();
    }

    public List<Conversation> listMine(UUID farmId, UUID membershipId, int size, long offset) {
        return jdbc.query("""
                        SELECT %s
                        FROM farm_chat_conversations c
                        WHERE c.farm_id = ?
                          AND c.status = 'ACTIVE'
                          AND EXISTS (
                              SELECT 1
                              FROM farm_chat_members mine
                              WHERE mine.conversation_id = c.id
                                AND mine.membership_id = ?
                          )
                        ORDER BY c.updated_at DESC, c.id DESC
                        LIMIT ? OFFSET ?
                        """.formatted(CONVERSATION_COLUMNS),
                this::conversation, farmId, membershipId, size, offset);
    }

    public long countMine(UUID farmId, UUID membershipId) {
        return jdbc.queryForObject("""
                SELECT count(*)
                FROM farm_chat_conversations c
                WHERE c.farm_id = ?
                  AND c.status = 'ACTIVE'
                  AND EXISTS (
                      SELECT 1
                      FROM farm_chat_members mine
                      WHERE mine.conversation_id = c.id
                        AND mine.membership_id = ?
                  )
                """, Long.class, farmId, membershipId);
    }

    public List<Member> listMembers(UUID conversationId) {
        return jdbc.query("""
                        SELECT m.id AS membership_id,
                               u.id AS user_id,
                               COALESCE(NULLIF(u.display_name, ''), u.username) AS display_name,
                               m.farm_role,
                               cm.joined_at
                        FROM farm_chat_members cm
                        JOIN farm_memberships m ON m.id = cm.membership_id
                        JOIN users u ON u.id = m.user_id
                        WHERE cm.conversation_id = ?
                          AND m.status = 'ACTIVE'
                          AND u.enabled = TRUE
                        ORDER BY cm.membership_id
                        """,
                this::member, conversationId);
    }

    public State lockMine(UUID farmId, UUID conversationId, UUID membershipId) {
        return jdbc.query("""
                        SELECT c.id, c.farm_id, c.conversation_type, c.last_sequence
                        FROM farm_chat_conversations c
                        WHERE c.id = ?
                          AND c.farm_id = ?
                          AND c.status = 'ACTIVE'
                          AND EXISTS (
                              SELECT 1
                              FROM farm_chat_members mine
                              WHERE mine.conversation_id = c.id
                                AND mine.membership_id = ?
                          )
                        FOR UPDATE OF c
                        """,
                (row, number) -> new State(
                        row.getObject("id", UUID.class),
                        row.getObject("farm_id", UUID.class),
                        ConversationType.valueOf(row.getString("conversation_type")),
                        row.getLong("last_sequence")),
                conversationId, farmId, membershipId)
                .stream()
                .findFirst()
                .orElseThrow(() -> new AppException(ErrorCode.FARM_CHAT_CONVERSATION_NOT_FOUND));
    }

    public Optional<Message> replay(UUID conversationId, UUID senderMembershipId, String key) {
        return jdbc.query("""
                        SELECT %s
                        FROM farm_chat_messages
                        WHERE conversation_id = ?
                          AND sender_membership_id = ?
                          AND command_key = ?
                        """.formatted(MESSAGE_COLUMNS),
                this::message, conversationId, senderMembershipId, key)
                .stream()
                .findFirst();
    }

    public Message insertMessage(State state, UUID senderMembershipId, String key, String content) {
        long sequence = state.lastSequence() + 1;
        Message message = jdbc.queryForObject("""
                INSERT INTO farm_chat_messages(
                    id, conversation_id, sender_membership_id, content, sequence, command_key)
                VALUES (?, ?, ?, ?, ?, ?)
                RETURNING id, conversation_id, sender_membership_id, content,
                          sequence, command_key, sent_at, message_status
                """, this::message, UUID.randomUUID(), state.id(), senderMembershipId, content, sequence, key);
        int changed = jdbc.update("""
                UPDATE farm_chat_conversations
                SET last_sequence = ?, updated_at = CURRENT_TIMESTAMP
                WHERE id = ?
                  AND farm_id = ?
                  AND last_sequence = ?
                """, sequence, state.id(), state.farmId(), state.lastSequence());
        if (changed != 1) {
            throw new AppException(ErrorCode.CONFLICT, "Conversation was changed by another request");
        }
        return message;
    }

    public List<Message> listMessages(UUID conversationId, int size, long offset) {
        return jdbc.query("""
                        SELECT %s
                        FROM farm_chat_messages
                        WHERE conversation_id = ?
                        ORDER BY sequence ASC
                        LIMIT ? OFFSET ?
                        """.formatted(MESSAGE_COLUMNS),
                this::message, conversationId, size, offset);
    }

    public long countMessages(UUID conversationId) {
        return jdbc.queryForObject("""
                SELECT count(*)
                FROM farm_chat_messages
                WHERE conversation_id = ?
                """, Long.class, conversationId);
    }

    public Conversation create(UUID farmId, CreateCommand command, UUID actorUserId, UUID actorMembershipId) {
        UUID conversationId = UUID.randomUUID();
        List<UUID> targetMembershipIds = command.targetMembershipIds() == null
                ? List.of()
                : command.targetMembershipIds();
        List<UUID> allMembershipIds = new ArrayList<>(targetMembershipIds.size() + 1);
        allMembershipIds.add(actorMembershipId);
        allMembershipIds.addAll(targetMembershipIds);

        String directPairKey = command.conversationType() == ConversationType.DIRECT
                ? allMembershipIds.stream().sorted(Comparator.naturalOrder())
                .map(id -> id.toString()).collect(Collectors.joining(":"))
                : null;
        jdbc.update("""
                INSERT INTO farm_chat_conversations(
                    id, farm_id, created_by, conversation_type, title, direct_pair_key)
                VALUES (?, ?, ?, ?, ?, ?)
                """, conversationId, farmId, actorUserId, command.conversationType().name(),
                command.title(), directPairKey);

        for (UUID membershipId : allMembershipIds) {
            jdbc.update("""
                    INSERT INTO farm_chat_members(id, conversation_id, membership_id)
                    VALUES (?, ?, ?)
                    """, UUID.randomUUID(), conversationId, membershipId);
        }

        if (command.initialMessage() != null) {
            long sequence = 1;
            jdbc.update("""
                    INSERT INTO farm_chat_messages(
                        id, conversation_id, sender_membership_id, content, sequence, command_key)
                    VALUES (?, ?, ?, ?, ?, ?)
                    """, UUID.randomUUID(), conversationId, actorMembershipId, command.initialMessage(), sequence,
                    "initial:" + UUID.randomUUID());
            int changed = jdbc.update("""
                    UPDATE farm_chat_conversations
                    SET last_sequence = ?, updated_at = CURRENT_TIMESTAMP
                    WHERE id = ? AND last_sequence = 0
                    """, sequence, conversationId);
            if (changed != 1) {
                throw new AppException(ErrorCode.CONFLICT, "Conversation sequence could not be initialized");
            }
        }

        return findMine(farmId, actorMembershipId, conversationId)
                .orElseThrow(() -> new AppException(ErrorCode.FARM_CHAT_CONVERSATION_NOT_FOUND));
    }

    private Conversation conversation(ResultSet row, int number) throws SQLException {
        return new Conversation(
                row.getObject("id", UUID.class),
                row.getObject("farm_id", UUID.class),
                ConversationType.valueOf(row.getString("conversation_type")),
                row.getString("title"),
                ConversationStatus.valueOf(row.getString("status")),
                row.getObject("created_by", UUID.class),
                instant(row, "created_at"),
                instant(row, "updated_at"),
                row.getLong("message_count"),
                row.getLong("member_count"));
    }

    private Member member(ResultSet row, int number) throws SQLException {
        return new Member(
                row.getObject("membership_id", UUID.class),
                row.getObject("user_id", UUID.class),
                row.getString("display_name"),
                FarmRole.valueOf(row.getString("farm_role")),
                instant(row, "joined_at"));
    }

    private Message message(ResultSet row, int number) throws SQLException {
        return new Message(
                row.getObject("id", UUID.class),
                row.getObject("conversation_id", UUID.class),
                row.getObject("sender_membership_id", UUID.class),
                row.getString("content"),
                row.getLong("sequence"),
                row.getString("message_status"),
                instant(row, "sent_at"));
    }

    private Instant instant(ResultSet row, String column) throws SQLException {
        Timestamp timestamp = row.getTimestamp(column);
        return timestamp == null ? null : timestamp.toInstant();
    }
}
