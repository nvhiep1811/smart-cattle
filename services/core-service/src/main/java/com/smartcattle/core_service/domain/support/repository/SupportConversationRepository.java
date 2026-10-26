package com.smartcattle.core_service.domain.support.repository;

import com.smartcattle.core_service.domain.support.exception.SupportConversationNotFoundException;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.support.dto.SupportConversationDtos.Content;
import com.smartcattle.core_service.domain.support.dto.SupportConversationDtos.Conversation;
import com.smartcattle.core_service.domain.support.dto.SupportConversationDtos.Message;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.MemberRole;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class SupportConversationRepository {
    private static final String CONVERSATION_COLUMNS =
            "id,farm_id,opened_by,created_at,updated_at,last_sequence,"
            + "(SELECT COALESCE(NULLIF(btrim(u.display_name),''),u.username) FROM users u"
            + " WHERE u.id=support_conversations.opened_by) AS opened_by_name,"
            + "(SELECT m.farm_role FROM farm_memberships m WHERE m.farm_id=support_conversations.farm_id"
            + " AND m.user_id=support_conversations.opened_by) AS opened_by_role";
    private static final String MESSAGE_COLUMNS =
            "id,conversation_id,sender_user_id,content,sequence,created_at";

    private final JdbcTemplate jdbc;

    public record State(UUID id, UUID farmId, UUID openedBy, long lastSequence) { }

    public Conversation create(UUID farm, UUID opener, String commandKey, Content request) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO support_conversations(id,farm_id,opened_by,last_sequence)
                VALUES (?,?,?,1)
                """, id, farm, opener);
        jdbc.update("""
                INSERT INTO support_messages(id,conversation_id,sender_user_id,command_scope,command_key,content,sequence)
                VALUES (?,?,?,'CREATE',?,?,1)
                """, UUID.randomUUID(), id, opener, commandKey, request.content());
        return findAdmin(id).orElseThrow(SupportConversationNotFoundException::new);
    }

    public Optional<Conversation> findMine(UUID farm, UUID opener, UUID id) {
        return jdbc.query("SELECT " + CONVERSATION_COLUMNS
                        + " FROM support_conversations WHERE id=? AND farm_id=? AND opened_by=?",
                this::conversation, id, farm, opener).stream().findFirst();
    }

    public Optional<Conversation> findAdmin(UUID id) {
        return jdbc.query("SELECT " + CONVERSATION_COLUMNS
                        + " FROM support_conversations WHERE id=?", this::conversation, id)
                .stream().findFirst();
    }

    public List<Conversation> listMine(UUID farm, UUID opener, int size, long offset) {
        return list(" WHERE farm_id=? AND opened_by=?", size, offset, farm, opener);
    }

    public long countMine(UUID farm, UUID opener) {
        return jdbc.queryForObject("SELECT count(*) FROM support_conversations WHERE farm_id=? AND opened_by=?",
                Long.class, farm, opener);
    }

    public List<Conversation> listAdmin(UUID farm, int size, long offset) {
        if (farm == null) return list("", size, offset);
        return list(" WHERE farm_id=?", size, offset, farm);
    }

    public long countAdmin(UUID farm) {
        if (farm == null) return jdbc.queryForObject("SELECT count(*) FROM support_conversations", Long.class);
        return jdbc.queryForObject("SELECT count(*) FROM support_conversations WHERE farm_id=?", Long.class, farm);
    }

    public State lockMine(UUID id, UUID farm, UUID opener) {
        return lock(" WHERE id=? AND farm_id=? AND opened_by=?", id, farm, opener);
    }

    public State lockAdmin(UUID id) {
        // Match the member farm -> conversation lock order before locking the conversation.
        var farms = jdbc.query("""
                SELECT f.id FROM farms f
                JOIN support_conversations c ON c.farm_id=f.id
                WHERE c.id=?
                FOR KEY SHARE OF f
                """, (row, number) -> row.getObject(1, UUID.class), id);
        if (farms.isEmpty()) throw new SupportConversationNotFoundException();
        return lock(" WHERE id=?", id);
    }

    public Optional<Message> replay(UUID conversation, UUID sender, String scope, String key) {
        return jdbc.query("SELECT " + MESSAGE_COLUMNS
                        + " FROM support_messages WHERE conversation_id=? AND sender_user_id=?"
                        + " AND command_scope=? AND command_key=?",
                this::message, conversation, sender, scope, key).stream().findFirst();
    }

    public Message insertMessage(State before, UUID sender, String scope, String key, String content) {
        long sequence = before.lastSequence() + 1;
        Message message = jdbc.queryForObject("""
                INSERT INTO support_messages(id,conversation_id,sender_user_id,command_scope,command_key,content,sequence)
                VALUES (?,?,?,?,?,?,?)
                RETURNING id,conversation_id,sender_user_id,content,sequence,created_at
                """, this::message, UUID.randomUUID(), before.id(), sender, scope, key, content, sequence);
        int changed = jdbc.update("""
                UPDATE support_conversations
                SET last_sequence=?,updated_at=CURRENT_TIMESTAMP
                WHERE id=? AND last_sequence=?
                """, sequence, before.id(), before.lastSequence());
        if (changed != 1) throw new AppException(ErrorCode.CONFLICT, "Conversation was changed by another request");
        return message;
    }

    public List<Message> listMessages(UUID conversation, int size, long offset) {
        return jdbc.query("SELECT " + MESSAGE_COLUMNS
                        + " FROM support_messages WHERE conversation_id=? ORDER BY sequence ASC LIMIT ? OFFSET ?",
                this::message, conversation, size, offset);
    }

    public long countMessages(UUID conversation) {
        return jdbc.queryForObject("SELECT count(*) FROM support_messages WHERE conversation_id=?",
                Long.class, conversation);
    }

    private List<Conversation> list(String filter, int size, long offset, Object... values) {
        Object[] parameters = new Object[values.length + 2];
        System.arraycopy(values, 0, parameters, 0, values.length);
        parameters[values.length] = size;
        parameters[values.length + 1] = offset;
        return jdbc.query("SELECT " + CONVERSATION_COLUMNS + " FROM support_conversations" + filter
                        + " ORDER BY created_at DESC,id DESC LIMIT ? OFFSET ?", this::conversation, parameters);
    }

    private State lock(String filter, Object... values) {
        return jdbc.query("SELECT id,farm_id,opened_by,last_sequence FROM support_conversations" + filter
                        + " FOR UPDATE", (row, number) -> new State(
                        row.getObject("id", UUID.class), row.getObject("farm_id", UUID.class),
                        row.getObject("opened_by", UUID.class), row.getLong("last_sequence")), values)
                .stream().findFirst().orElseThrow(SupportConversationNotFoundException::new);
    }

    private Conversation conversation(ResultSet row, int number) throws SQLException {
        return new Conversation(row.getObject("id", UUID.class), row.getObject("farm_id", UUID.class),
                row.getObject("opened_by", UUID.class), row.getTimestamp("created_at").toInstant(),
                row.getTimestamp("updated_at").toInstant(), row.getLong("last_sequence"),
                row.getString("opened_by_name"), role(row.getString("opened_by_role")));
    }

    private static MemberRole role(String value) {
        return value == null ? null : MemberRole.valueOf(value);
    }

    private Message message(ResultSet row, int number) throws SQLException {
        return new Message(row.getObject("id", UUID.class), row.getObject("conversation_id", UUID.class),
                row.getObject("sender_user_id", UUID.class), row.getString("content"), row.getLong("sequence"),
                row.getTimestamp("created_at").toInstant());
    }
}
