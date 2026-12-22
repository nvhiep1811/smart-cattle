package com.smartcattle.core_service.domain.agent.dialogue;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.Conversation;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.ConversationSummary;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.AgentTurn;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.Message;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.ReplyKind;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.SuggestedAction;
import com.smartcattle.core_service.domain.business_tool.api.SourceRef;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.CattleResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class AgentConversationRepository {
    enum DraftHistoryOutcome { CLARIFICATION, CANCELLED, FAILED }

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    public Conversation create(UUID farmId, UUID userId) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO agent_conversations(id,farm_id,created_by) VALUES (?,?,?)", id, farmId, userId);
        return get(farmId, userId, id);
    }

    public List<ConversationSummary> list(UUID farmId, UUID userId, int size, long offset) {
        return jdbc.query("""
                SELECT id,farm_id,created_at,updated_at,title FROM agent_conversations
                WHERE farm_id=? AND created_by=?
                ORDER BY updated_at DESC,id DESC LIMIT ? OFFSET ?
                """, (row, number) -> new ConversationSummary(
                row.getObject("id", UUID.class), row.getObject("farm_id", UUID.class),
                row.getTimestamp("created_at").toInstant(), row.getTimestamp("updated_at").toInstant(),
                row.getString("title")),
                farmId, userId, size, offset);
    }

    public long count(UUID farmId, UUID userId) {
        return jdbc.queryForObject("SELECT count(*) FROM agent_conversations WHERE farm_id=? AND created_by=?",
                Long.class, farmId, userId);
    }

    public void requireOwned(UUID farmId, UUID userId, UUID conversationId) {
        Boolean owned = jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM agent_conversations WHERE id=? AND farm_id=? AND created_by=?)
                """, Boolean.class, conversationId, farmId, userId);
        if (!Boolean.TRUE.equals(owned)) throw new AgentConversationNotFoundException();
    }

    private static final String SAFE_SUGGESTED_ACTION_SQL = """
            CASE WHEN m.suggested_action IS NOT NULL AND EXISTS (
                SELECT 1 FROM agent_messages u
                WHERE u.id = (m.suggested_action->>'sourceMessageId')::uuid
                  AND u.conversation_id = m.conversation_id
                  AND u.farm_id = m.farm_id
                  AND u.role = 'USER'
            ) THEN m.suggested_action::text ELSE NULL END AS suggested_action
            """;

    record StoredMessage(Message message, String replyLocale, Integer presentationVersion) { }
    record StoredConversation(Conversation conversation, List<StoredMessage> messages) { }
    record StoredReplay(StoredMessage stored, boolean activeOwner) { }

    /** Newest pages first, but chronological messages inside each bounded page. */
    public List<Message> listMessages(UUID farmId, UUID userId, UUID conversationId, int size, long offset) {
        return listStoredMessages(farmId, userId, conversationId, size, offset).stream()
                .map(StoredMessage::message).toList();
    }

    List<StoredMessage> listStoredMessages(UUID farmId, UUID userId, UUID conversationId, int size, long offset) {
        List<StoredMessage> newest = jdbc.query("""
                SELECT m.id,m.role,m.content,m.tool_name,m.tool_result::text AS tool_result,
                       m.reply_kind,m.source_refs::text AS source_refs,m.created_at,
                       m.reply_locale,m.presentation_version,
                """ + SAFE_SUGGESTED_ACTION_SQL + """
                FROM agent_messages m
                JOIN agent_conversations c ON c.id=m.conversation_id AND c.farm_id=m.farm_id
                WHERE c.id=? AND c.farm_id=? AND c.created_by=?
                ORDER BY m.created_at DESC,m.id DESC LIMIT ? OFFSET ?
                """, (row, number) -> mapStoredMessage(row.getObject("id", UUID.class), row.getString("role"),
                row.getString("content"), row.getString("tool_name"), row.getString("tool_result"),
                row.getString("reply_kind"), row.getString("source_refs"),
                row.getTimestamp("created_at").toInstant(), row.getString("reply_locale"),
                row.getObject("presentation_version", Integer.class), row.getString("suggested_action")),
                conversationId, farmId, userId, size, offset);
        Collections.reverse(newest);
        return newest;
    }

    public long countMessages(UUID farmId, UUID userId, UUID conversationId) {
        return jdbc.queryForObject("""
                SELECT count(*) FROM agent_messages m
                JOIN agent_conversations c ON c.id=m.conversation_id AND c.farm_id=m.farm_id
                WHERE c.id=? AND c.farm_id=? AND c.created_by=?
                """, Long.class, conversationId, farmId, userId);
    }

    public Conversation get(UUID farmId, UUID userId, UUID id) {
        StoredConversation stored = getStored(farmId, userId, id);
        return stored.conversation();
    }

    StoredConversation getStored(UUID farmId, UUID userId, UUID id) {
        List<Conversation> rows = jdbc.query("""
                        SELECT id,farm_id,created_at,updated_at,title FROM agent_conversations
                        WHERE id=? AND farm_id=? AND created_by=?
                        """, (result, row) -> new Conversation(
                        result.getObject("id", UUID.class), result.getObject("farm_id", UUID.class),
                        result.getObject("created_at", Timestamp.class).toInstant(),
                        result.getObject("updated_at", Timestamp.class).toInstant(), List.of(),
                        result.getString("title")),
                id, farmId, userId);
        Conversation header = rows.stream().findFirst().orElseThrow(AgentConversationNotFoundException::new);
        // Finish the header query before loading messages; a nested row-mapper query can exhaust the pool.
        List<StoredMessage> storedMessages = messagesStored(id, farmId);
        Conversation conversation = new Conversation(header.id(), header.farmId(), header.createdAt(),
                header.updatedAt(), storedMessages.stream().map(StoredMessage::message).toList(), header.title());
        return new StoredConversation(conversation, storedMessages);
    }

    public ConversationSummary rename(UUID farmId, UUID userId, UUID id, String title) {
        return jdbc.query("""
                UPDATE agent_conversations SET title=?,updated_at=clock_timestamp()
                WHERE id=? AND farm_id=? AND created_by=?
                RETURNING id,farm_id,created_at,updated_at,title
                """, (row, number) -> new ConversationSummary(row.getObject("id", UUID.class),
                row.getObject("farm_id", UUID.class), row.getTimestamp("created_at").toInstant(),
                row.getTimestamp("updated_at").toInstant(), row.getString("title")), title, id, farmId, userId)
                .stream().findFirst().orElseThrow(AgentConversationNotFoundException::new);
    }

    /** Runs under the conversation row lock, before inserting the first USER message. */
    private void touch(UUID farmId, UUID userId, UUID id, String prompt) {
        jdbc.update("""
                UPDATE agent_conversations c SET updated_at=clock_timestamp(),
                  title=CASE WHEN c.title IS NULL AND NOT EXISTS (
                    SELECT 1 FROM agent_messages m WHERE m.conversation_id=c.id AND m.farm_id=c.farm_id AND m.role='USER'
                  ) THEN ? ELSE c.title END
                WHERE c.id=? AND c.farm_id=? AND c.created_by=?
                """, AgentConversationTitle.fromPrompt(prompt), id, farmId, userId);
    }

    public List<String> recentUserText(UUID farmId, UUID userId, UUID conversationId) {
        List<String> recent = jdbc.query("""
                SELECT LEFT(m.content,300) AS content
                FROM agent_messages m
                JOIN agent_conversations c ON c.id=m.conversation_id
                WHERE c.id=? AND c.farm_id=? AND c.created_by=? AND m.farm_id=? AND m.role='USER'
                ORDER BY m.created_at DESC,m.id DESC LIMIT 4
                """, (row, number) -> row.getString("content"), conversationId, farmId, userId, farmId);
        List<String> chronological = new ArrayList<>(recent);
        Collections.reverse(chronological);
        return List.copyOf(chronological);
    }

    /** Advisory preflight only; the final locked guard still arbitrates concurrent exchanges. */
    @Transactional(readOnly = true)
    public void requireRoomForExchange(UUID farmId, UUID userId, UUID conversationId) {
        List<Integer> counts = jdbc.query("""
                SELECT count(m.id) AS message_count
                FROM agent_conversations c
                LEFT JOIN agent_messages m ON m.conversation_id=c.id AND m.farm_id=c.farm_id
                WHERE c.id=? AND c.farm_id=? AND c.created_by=?
                GROUP BY c.id
                """, (row, number) -> row.getInt("message_count"), conversationId, farmId, userId);
        if (counts.isEmpty()) throw new AgentConversationNotFoundException();
        if (counts.getFirst() > 98) {
            throw new AppException(ErrorCode.CONFLICT, "Agent conversation is full");
        }
    }

    @Transactional
    public Message saveExchange(UUID farmId, UUID userId, UUID conversationId,
                                String prompt, AgentTurn turn) {
        if (turn == null || turn.kind() == null) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Invalid agent reply kind");
        }
        List<SourceRef> sources = turn.sources();
        if (turn.kind() == ReplyKind.READ && "cattle.get".equals(turn.toolName())
                && (sources == null || sources.isEmpty()) && turn.data() instanceof CattleResponse cattle) {
            sources = List.of(new SourceRef("CATTLE", cattle.id()));
        }
        String serialized = encode(turn.data());
        String sourceRefs = encodeSources(sources);
        String replyLocale = normalizeReplyLocale(turn.replyLocale());
        Integer presentationVersion = turn.presentationVersion();
        if (presentationVersion != null && presentationVersion < 1) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Invalid presentation version");
        }
        lockForTwoMessages(farmId, userId, conversationId);
        touch(farmId, userId, conversationId, prompt);
        UUID userMessageId = UUID.randomUUID();
        UUID assistantId = UUID.randomUUID();
        String suggestedAction = resolveSuggestedActionInTransaction(farmId, userId, userMessageId, turn);
        jdbc.update("""
                INSERT INTO agent_messages(id,conversation_id,farm_id,role,content,created_at)
                VALUES (?,?,?,'USER',?,clock_timestamp())
                """, userMessageId, conversationId, farmId, prompt);
        jdbc.update("""
                INSERT INTO agent_messages(id,conversation_id,farm_id,role,content,tool_name,tool_result,
                                           reply_kind,source_refs,reply_locale,presentation_version,suggested_action,created_at)
                VALUES (?,?,?,'ASSISTANT',?,?,?::jsonb,?,?::jsonb,?,?,?::jsonb,clock_timestamp())
                """, assistantId, conversationId, farmId, turn.reply(), turn.toolName(), serialized,
                turn.kind().name(), sourceRefs, replyLocale, presentationVersion, suggestedAction);
        return message(assistantId, conversationId);
    }

    @Transactional(readOnly = true)
    public String requireSourceUserMessage(UUID farmId, UUID userId, UUID conversationId, UUID sourceMessageId) {
        if (sourceMessageId == null) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Invalid source message");
        }
        requireOwned(farmId, userId, conversationId);
        record Row(String role, String content) { }
        List<Row> rows = jdbc.query("""
                SELECT m.role,m.content
                FROM agent_messages m
                JOIN agent_conversations c ON c.id=m.conversation_id AND c.farm_id=m.farm_id
                JOIN farms f ON f.id=c.farm_id
                JOIN farm_memberships fm ON fm.farm_id=f.id AND fm.user_id=c.created_by
                JOIN users u ON u.id=fm.user_id
                WHERE m.id=? AND c.id=? AND c.farm_id=? AND c.created_by=?
                  AND f.status='ACTIVE' AND fm.status='ACTIVE'
                  AND fm.farm_role IN ('FARM_OWNER','FIELD_WORKER')
                  AND u.enabled=true AND u.platform_role IS NULL
                """, (row, number) -> new Row(row.getString("role"), row.getString("content")),
                sourceMessageId, conversationId, farmId, userId);
        Row found = rows.stream().findFirst().orElseThrow(AgentConversationNotFoundException::new);
        if (!"USER".equals(found.role())) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Source message must be a user message");
        }
        return found.content();
    }

    @Transactional
    public UUID saveDraftExchange(UUID farmId, UUID userId, UUID conversationId,
                                  String prompt, String safeReply) {
        return saveDraftExchange(farmId, userId, conversationId, prompt, safeReply, null);
    }

    @Transactional
    UUID saveDraftExchange(UUID farmId, UUID userId, UUID conversationId,
                           String prompt, String safeReply, DraftHistoryOutcome outcome) {
        return saveDraftExchange(farmId, userId, conversationId, prompt, safeReply, outcome, null);
    }

    @Transactional
    UUID saveDraftExchange(UUID farmId, UUID userId, UUID conversationId,
                           String prompt, String safeReply, DraftHistoryOutcome outcome, UUID supersededProposalId) {
        lockForTwoMessages(farmId, userId, conversationId);
        touch(farmId, userId, conversationId, prompt);
        boolean failed = outcome == DraftHistoryOutcome.FAILED;
        // USER metadata is private and written in the same transaction as the proposal replacement.
        String metadata = failed ? encode(Map.of("draftOutcome", outcome.name()))
                : supersededProposalId == null ? null : encode(Map.of("supersededProposalId", supersededProposalId));
        jdbc.update("""
                INSERT INTO agent_messages(id,conversation_id,farm_id,role,content,tool_result,created_at)
                VALUES (?,?,?,'USER',?,CAST(? AS jsonb),clock_timestamp())
                """, UUID.randomUUID(), conversationId, farmId, prompt,
                metadata);
        UUID assistantId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO agent_messages(id,conversation_id,farm_id,role,content,tool_result,reply_kind,created_at)
                VALUES (?,?,?,'ASSISTANT',?,CAST(? AS jsonb),?,clock_timestamp())
                """, assistantId, conversationId, farmId, safeReply,
                outcome == null || failed ? null : encode(Map.of("draftOutcome", outcome.name())),
                failed ? "FAILURE" : null);
        return assistantId;
    }

    Set<UUID> supersededProposals(UUID farmId, UUID actorId, List<UUID> proposalIds) {
        if (proposalIds.isEmpty()) return Set.of();
        return Set.copyOf(jdbc.query("""
                SELECT p.id FROM agent_action_proposals p
                JOIN agent_messages m ON m.farm_id=p.farm_id AND m.conversation_id=p.conversation_id
                WHERE p.farm_id=? AND p.created_by=? AND p.id=ANY(?::uuid[])
                  AND p.confirmation_status='REJECTED' AND p.approval_mode='SELF'
                  AND m.role='USER' AND m.tool_result->>'supersededProposalId'=p.id::text
                """, (row, n) -> row.getObject("id", UUID.class), farmId, actorId, proposalIds.toArray(UUID[]::new)));
    }

    @Transactional(readOnly = true)
    public void requireDraftMessage(UUID farmId, UUID userId, UUID conversationId, UUID messageId) {
        Boolean owned = jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM agent_messages m
                    JOIN agent_conversations c ON c.id=m.conversation_id AND c.farm_id=m.farm_id
                    JOIN farms f ON f.id=c.farm_id
                    JOIN farm_memberships fm ON fm.farm_id=f.id AND fm.user_id=c.created_by
                    JOIN users u ON u.id=fm.user_id
                    WHERE m.id=? AND c.id=? AND c.farm_id=? AND c.created_by=?
                        AND m.role='ASSISTANT' AND m.reply_kind IS NULL
                        AND f.status='ACTIVE' AND fm.status='ACTIVE'
                        AND fm.farm_role IN ('FARM_OWNER','FIELD_WORKER') AND u.enabled=true AND u.platform_role IS NULL)
                """, Boolean.class, messageId, conversationId, farmId, userId);
        if (!Boolean.TRUE.equals(owned)) throw new AgentConversationNotFoundException();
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

    private List<StoredMessage> messagesStored(UUID conversationId, UUID farmId) {
        List<StoredMessage> newest = jdbc.query("""
                SELECT m.id,m.role,m.content,m.tool_name,m.tool_result::text AS tool_result,
                       m.reply_kind,m.source_refs::text AS source_refs,m.created_at,
                       m.reply_locale,m.presentation_version,
                """ + SAFE_SUGGESTED_ACTION_SQL + """
                FROM agent_messages m WHERE m.conversation_id=? AND m.farm_id=?
                ORDER BY m.created_at DESC,m.id DESC LIMIT 20
                """, (row, number) -> mapStoredMessage(row.getObject("id", UUID.class), row.getString("role"),
                row.getString("content"), row.getString("tool_name"), row.getString("tool_result"),
                row.getString("reply_kind"), row.getString("source_refs"),
                row.getObject("created_at", Timestamp.class).toInstant(), row.getString("reply_locale"),
                row.getObject("presentation_version"), row.getString("suggested_action")), conversationId, farmId);
        Collections.reverse(newest);
        return newest;
    }

    private Message message(UUID id, UUID conversationId) {
        return jdbc.query("""
                SELECT m.id,m.role,m.content,m.tool_name,m.tool_result::text AS tool_result,
                       m.reply_kind,m.source_refs::text AS source_refs,m.created_at,
                       m.reply_locale,m.presentation_version,
                """ + SAFE_SUGGESTED_ACTION_SQL + """
                FROM agent_messages m WHERE m.id=? AND m.conversation_id=?
                """, (row, number) -> mapStoredMessage(row.getObject("id", UUID.class), row.getString("role"),
                row.getString("content"), row.getString("tool_name"), row.getString("tool_result"),
                row.getString("reply_kind"), row.getString("source_refs"),
                row.getObject("created_at", Timestamp.class).toInstant(), row.getString("reply_locale"),
                row.getObject("presentation_version"), row.getString("suggested_action")).message(),
                id, conversationId).getFirst();
    }

    /** Exact saved result lookup, not the conversation's bounded recent-history window. */
    @Transactional(readOnly = true)
    public Message getMessage(UUID farmId, UUID actorId, UUID conversationId, UUID messageId) {
        return getStoredReplay(farmId, actorId, conversationId, messageId).stored().message();
    }

    @Transactional(readOnly = true)
    StoredReplay getStoredReplay(UUID farmId, UUID actorId, UUID conversationId, UUID messageId) {
        return jdbc.query("""
                SELECT m.id,m.role,m.content,m.tool_name,m.tool_result::text AS tool_result,
                       m.reply_kind,m.source_refs::text AS source_refs,m.created_at,
                       m.reply_locale,m.presentation_version,membership.farm_role,
                """ + SAFE_SUGGESTED_ACTION_SQL + """
                FROM agent_messages m
                JOIN agent_conversations c ON c.id=m.conversation_id AND c.farm_id=m.farm_id
                JOIN farms f ON f.id=c.farm_id
                JOIN farm_memberships membership ON membership.farm_id=c.farm_id AND membership.user_id=c.created_by
                JOIN users u ON u.id=c.created_by
                WHERE m.id=? AND c.id=? AND c.farm_id=? AND c.created_by=?
                  AND m.role='ASSISTANT' AND m.reply_kind IS NOT NULL AND m.reply_kind<>'FAILURE'
                  AND f.status='ACTIVE' AND membership.status='ACTIVE'
                  AND membership.farm_role IN ('FARM_OWNER','FIELD_WORKER')
                  AND u.enabled=true AND u.platform_role IS NULL
                """, (row, number) -> new StoredReplay(mapStoredMessage(row.getObject("id", UUID.class), row.getString("role"),
                row.getString("content"), row.getString("tool_name"), row.getString("tool_result"),
                row.getString("reply_kind"), row.getString("source_refs"),
                row.getObject("created_at", Timestamp.class).toInstant(), row.getString("reply_locale"),
                row.getObject("presentation_version"), row.getString("suggested_action")),
                "FARM_OWNER".equals(row.getString("farm_role"))),
                messageId, conversationId, farmId, actorId)
                .stream().findFirst().orElseThrow(AgentConversationNotFoundException::new);
    }

    private StoredMessage mapStoredMessage(UUID id, String role, String content, String toolName,
                                         String toolResult, String replyKind, String sourceRefs,
                                         java.time.Instant createdAt, String replyLocale,
                                         Object presentationVersionRaw, String suggestedActionRaw) {
        Integer presentationVersion = presentationVersionRaw instanceof Number n ? n.intValue() : null;
        SuggestedAction suggestedAction = decodeSuggestedAction(suggestedActionRaw);
        Boolean answered = presentationVersion != null && presentationVersion == AgentReadPresentation.COMPOSED_VERSION
                ? Boolean.TRUE : null;
        return new StoredMessage(new Message(id, role, content, toolName, "USER".equals(role) ? null : decode(toolResult),
                decodeKind(replyKind), decodeSources(sourceRefs), createdAt, suggestedAction, answered),
                replyLocale, presentationVersion);
    }

    private String resolveSuggestedActionInTransaction(UUID farmId, UUID userId, UUID userMessageId, AgentTurn turn) {
        if (turn.suggestedToolName() == null) {
            return null;
        }
        if (turn.kind() != ReplyKind.READ) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Action suggestion requires a READ reply");
        }
        boolean ownerOnly = AgentProposalToolRoles.ownerOnly(turn.suggestedToolName());
        List<String> roles = jdbc.query("""
                SELECT fm.farm_role
                FROM farm_memberships fm
                JOIN farms f ON f.id=fm.farm_id
                JOIN users u ON u.id=fm.user_id
                WHERE fm.farm_id=? AND fm.user_id=? AND fm.status='ACTIVE'
                  AND f.status='ACTIVE' AND fm.farm_role IN ('FARM_OWNER','FIELD_WORKER')
                  AND u.enabled=true AND u.platform_role IS NULL
                """, (row, number) -> row.getString("farm_role"), farmId, userId);
        if (roles.isEmpty()) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
        if (ownerOnly && !"FARM_OWNER".equals(roles.getFirst())) {
            return null;
        }
        return encodeSuggestedAction(new SuggestedAction(turn.suggestedToolName(), userMessageId));
    }

    private static String normalizeReplyLocale(String replyLocale) {
        if (replyLocale == null) return null;
        String trimmed = replyLocale.strip();
        if (trimmed.isEmpty() || trimmed.length() > 64
                || trimmed.chars().anyMatch(ch -> ch < 0x20 || ch == 0x7F)) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Invalid reply locale");
        }
        return trimmed;
    }

    private String encodeSuggestedAction(SuggestedAction action) {
        if (action == null) return null;
        if (action.sourceMessageId() == null || action.toolName() == null || action.toolName().isBlank()) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Invalid suggested action");
        }
        try {
            byte[] bytes = json.writeValueAsBytes(action);
            if (bytes.length > 2048) {
                throw new AppException(ErrorCode.INVALID_INPUT, "Suggested action is too large");
            }
            return new String(bytes, StandardCharsets.UTF_8);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Cannot encode suggested action", exception);
        }
    }

    private SuggestedAction decodeSuggestedAction(String value) {
        if (value == null) return null;
        try {
            return json.readValue(value, SuggestedAction.class);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Cannot decode suggested action", exception);
        }
    }

    private static ReplyKind decodeKind(String value) {
        return value == null ? null : ReplyKind.valueOf(value);
    }

    private String encodeSources(List<SourceRef> sources) {
        if (sources == null) return null;
        if (sources.size() > 10 || sources.stream().anyMatch(source -> source == null
                || source.resourceId() == null || source.resourceType() == null
                || !source.resourceType().matches("[A-Z_]{1,40}"))) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Invalid agent sources");
        }
        try {
            byte[] bytes = json.writeValueAsBytes(sources);
            if (bytes.length > 2048) {
                throw new AppException(ErrorCode.INVALID_INPUT, "Agent sources are too large");
            }
            return new String(bytes, StandardCharsets.UTF_8);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Cannot encode agent sources", exception);
        }
    }

    private List<SourceRef> decodeSources(String value) {
        if (value == null) return null;
        try {
            return json.readValue(value, new TypeReference<List<SourceRef>>() { });
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Cannot decode agent sources", exception);
        }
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
