package com.smartcattle.core_service.domain.support.repository;

import com.smartcattle.core_service.domain.support.exception.SupportTicketNotFoundException;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.Status;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.Detail;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.Category;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.Priority;
import com.smartcattle.core_service.domain.support.dto.SupportTicketWorkflowDtos.Message;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.CloseReason;
import com.smartcattle.core_service.domain.support.dto.SupportTicketWorkflowDtos.MessageKind;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class SupportTicketWorkflowRepository {
    private final JdbcTemplate jdbc;
    private static final String MESSAGE_COLUMNS = "id,ticket_id,sender_user_id,content,sequence,created_at,command_key";
    /** Command-key prefix of the message a member's "Chưa ổn" writes; replies may not use it. */
    public static final String REOPEN_KEY_PREFIX = "reopen:";
    public record State(UUID id, UUID farmId, UUID creator, Status status, UUID assignee, long version) { }

    public List<UUID> findOpeningMessageIds(UUID ticketId) {
        return jdbc.query("SELECT id FROM support_ticket_messages WHERE ticket_id=? AND command_scope='OPENING' AND sequence=0",
                (row,n)->row.getObject(1,UUID.class),ticketId);
    }

    public State lockMine(UUID id, UUID farm, UUID actor) {
        return lock(" WHERE id=? AND farm_id=? AND created_by=?", id, farm, actor);
    }

    public State lockAdmin(UUID id) {
        // Inbox insertion takes a foreign-key lock on farm. Acquire it before ticket,
        // matching the member farm -> ticket order; do not require an ACTIVE farm for admin.
        var farms = jdbc.query("""
                SELECT f.id FROM farms f JOIN support_tickets t ON t.farm_id=f.id
                WHERE t.id=? FOR KEY SHARE OF f
                """, (r,n) -> r.getObject(1, UUID.class), id);
        if (farms.isEmpty()) throw new SupportTicketNotFoundException();
        return lock(" WHERE id=?", id);
    }

    private State lock(String filter, Object... values) {
        return jdbc.query("SELECT id,farm_id,created_by,status,assigned_admin_id,version FROM support_tickets" + filter + " FOR UPDATE",
                (r,n) -> new State(r.getObject("id", UUID.class), r.getObject("farm_id", UUID.class),
                        r.getObject("created_by", UUID.class), Status.valueOf(r.getString("status")),
                        r.getObject("assigned_admin_id", UUID.class), r.getLong("version")), values)
                .stream().findFirst().orElseThrow(SupportTicketNotFoundException::new);
    }

    public Optional<Message> replay(UUID ticket, UUID actor, String key) {
        return jdbc.query("SELECT " + MESSAGE_COLUMNS + " FROM support_ticket_messages WHERE ticket_id=? AND sender_user_id=? AND command_key=? AND command_scope='MESSAGE'",
                this::message, ticket, actor, key).stream().findFirst();
    }

    public Message insertOpening(Detail ticket, String key) {
        return jdbc.queryForObject("INSERT INTO support_ticket_messages(id,ticket_id,sender_user_id,command_key,content,sequence,command_scope)"
                + " VALUES (?,?,?,?,?,0,'OPENING') RETURNING " + MESSAGE_COLUMNS,
                this::message,UUID.randomUUID(),ticket.id(),ticket.createdBy(),key,ticket.content());
    }

    public Message insertMessage(State before, UUID actor, String key, String content) {
        return jdbc.queryForObject("""
                INSERT INTO support_ticket_messages(id,ticket_id,sender_user_id,command_key,content,sequence)
                VALUES (?,?,?,?,?,?) RETURNING id,ticket_id,sender_user_id,content,sequence,created_at,command_key
                """, this::message, UUID.randomUUID(), before.id(), actor, key, content, before.version()+1);
    }

    public void updateAndAudit(State before, UUID actor, String action, Status status, UUID assignee) {
        // Admin is the only other path that can close a ticket through a plain status change.
        updateAndAudit(before, actor, action, status, assignee, status == Status.CLOSED ? CloseReason.ADMIN : null, null, null);
    }

    /** Status change with resolution bookkeeping; rating only applies to a member acceptance. */
    public void updateAndAudit(State before, UUID actor, String action, Status status, UUID assignee,
            CloseReason closeReason, Integer rating, String ratingComment) {
        boolean closing = status == Status.CLOSED && before.status() != Status.CLOSED;
        // resolved_at survives replies while RESOLVED and is kept on close (only RESOLVED can close), so the
        // history still shows when it was solved; reopening clears it.
        int changed = jdbc.update("""
                UPDATE support_tickets SET status=?,assigned_admin_id=?,version=version+1,updated_at=CURRENT_TIMESTAMP,
                    resolved_at=CASE WHEN ?='RESOLVED' THEN COALESCE(CASE WHEN status='RESOLVED' THEN resolved_at END, CURRENT_TIMESTAMP)
                        WHEN ?='CLOSED' THEN resolved_at END,
                    closed_at=CASE WHEN ? THEN CURRENT_TIMESTAMP ELSE closed_at END,
                    close_reason=CASE WHEN ? THEN ? ELSE close_reason END,
                    rating=CASE WHEN ? THEN ? ELSE rating END,
                    rating_comment=CASE WHEN ? THEN ? ELSE rating_comment END
                WHERE id=? AND version=?
                """, status.name(), assignee, status.name(), status.name(),
                closing, closing, closeReason == null ? null : closeReason.name(),
                closing, rating, closing, ratingComment, before.id(), before.version());
        if (changed != 1) throw new AppException(ErrorCode.CONFLICT, "Ticket was changed by another request");
        jdbc.update("""
                INSERT INTO support_ticket_audit_logs(id,ticket_id,farm_id,actor_id,action,from_version,to_version,detail)
                VALUES (?,?,?,?,?,?,?,jsonb_build_object('fromStatus',?::text,'toStatus',?::text,
                    'fromAssignedAdminId',?::uuid,'toAssignedAdminId',?::uuid))
                """, UUID.randomUUID(), before.id(), before.farmId(), actor, action, before.version(), before.version()+1,
                before.status().name(), status.name(), before.assignee(), assignee);
    }

    public List<Message> list(UUID ticket, int size, long offset) {
        return jdbc.query("SELECT " + MESSAGE_COLUMNS + " FROM support_ticket_messages WHERE ticket_id=? ORDER BY sequence ASC LIMIT ? OFFSET ?",
                this::message, ticket, size, offset);
    }

    public void updateClassificationAndAudit(Detail before, UUID actor, Category category, Priority priority) {
        int changed = jdbc.update("""
                UPDATE support_tickets SET category=?,priority=?,version=version+1,updated_at=CURRENT_TIMESTAMP
                WHERE id=? AND version=?
                """, category.name(), priority.name(), before.id(), before.version());
        if (changed != 1) throw new AppException(ErrorCode.CONFLICT, "Ticket was changed by another request");
        jdbc.update("""
                INSERT INTO support_ticket_audit_logs(id,ticket_id,farm_id,actor_id,action,from_version,to_version,detail)
                VALUES (?,?,?,?,'UPDATE_CLASSIFICATION',?,?,jsonb_build_object(
                    'fromCategory',?::text,'toCategory',?::text,'fromPriority',?::text,'toPriority',?::text))
                """, UUID.randomUUID(), before.id(), before.farmId(), actor, before.version(), before.version()+1,
                before.category().name(), category.name(), before.priority().name(), priority.name());
    }

    /** Farm before ticket, like member/admin commands; a busy farm is retried on the next scan. */
    public List<UUID> autoCloseDue(java.time.Duration window, int limit) {
        List<UUID> farms = jdbc.query("""
                SELECT f.id FROM farms f WHERE f.id IN (
                    SELECT farm_id FROM support_tickets
                    WHERE status='RESOLVED' AND resolved_at <= CURRENT_TIMESTAMP - make_interval(secs => ?)
                    ORDER BY resolved_at,id LIMIT ?)
                ORDER BY f.id FOR KEY SHARE OF f SKIP LOCKED
                """, (row, index) -> row.getObject(1, UUID.class), (double) window.toSeconds(), limit);
        if (farms.isEmpty()) return List.of();
        var parameters = new ArrayList<Object>();
        parameters.add((double) window.toSeconds());
        parameters.addAll(farms);
        parameters.add(limit);
        List<State> due = jdbc.query("""
                SELECT id,farm_id,created_by,status,assigned_admin_id,version FROM support_tickets
                WHERE status='RESOLVED' AND resolved_at <= CURRENT_TIMESTAMP - make_interval(secs => ?)
                    AND farm_id IN (%s)
                ORDER BY resolved_at, id LIMIT ? FOR UPDATE SKIP LOCKED
                """.formatted(String.join(",", Collections.nCopies(farms.size(), "?"))),
                (r,n) -> new State(r.getObject("id", UUID.class), r.getObject("farm_id", UUID.class),
                        r.getObject("created_by", UUID.class), Status.valueOf(r.getString("status")),
                        r.getObject("assigned_admin_id", UUID.class), r.getLong("version")),
                parameters.toArray());
        for (State ticket : due) {
            updateAndAudit(ticket, null, "AUTO_CLOSE", Status.CLOSED, ticket.assignee(), CloseReason.AUTO, null, null);
        }
        return due.stream().map(state -> state.id()).toList();
    }

    public long count(UUID ticket) {
        return jdbc.queryForObject("SELECT count(*) FROM support_ticket_messages WHERE ticket_id=?", Long.class, ticket);
    }

    private Message message(ResultSet row, int number) throws SQLException {
        MessageKind kind = row.getString("command_key").startsWith(REOPEN_KEY_PREFIX) ? MessageKind.REOPEN_REASON : MessageKind.REPLY;
        // Files are attached by SupportTicketWorkflowService from the attachment bindings.
        return new Message(row.getObject("id", UUID.class), row.getObject("ticket_id", UUID.class),
                row.getObject("sender_user_id", UUID.class), row.getString("content"), row.getLong("sequence"),
                row.getTimestamp("created_at").toInstant(), kind, List.of());
    }
}
