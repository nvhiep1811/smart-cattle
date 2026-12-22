package com.smartcattle.core_service.domain.attachment.internal;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.config.properties.AttachmentProperties;
import com.smartcattle.core_service.domain.attachment.api.AttachmentDtos.IntentRequest;
import com.smartcattle.core_service.domain.attachment.internal.AttachmentModels.Draft;
import com.smartcattle.core_service.domain.attachment.internal.AttachmentModels.Manifest;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Purpose;
import com.smartcattle.core_service.domain.attachment.internal.AttachmentModels.Receipt;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Scope;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.State;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Called inside a service transaction, after farm and parent authorization locks. */
@Repository
@RequiredArgsConstructor
public class AttachmentRepository {
    private static final long MIB = 1024 * 1024;
    private static final UUID GLOBAL = new UUID(0, 0);
    private final JdbcTemplate jdbc;

    boolean hasCurrentToken(UUID actor, long tokenVersion) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM users WHERE id=? AND token_version=?)", Boolean.class, actor, tokenVersion));
    }

    Optional<Manifest> find(UUID id, boolean lock) {
        return jdbc.query("SELECT * FROM attachments WHERE id=?" + (lock ? " FOR UPDATE" : ""), this::manifest, id).stream().findFirst();
    }

    Optional<Manifest> lockForBinding(UUID farm, UUID id) {
        return jdbc.query("SELECT * FROM attachments WHERE farm_id=? AND id=? FOR UPDATE", this::manifest, farm, id)
                .stream().findFirst();
    }

    Optional<Draft> draft(UUID id, boolean lock) {
        return jdbc.query("SELECT * FROM attachment_drafts WHERE id=?" + (lock ? " FOR UPDATE" : ""), (row, number) -> new Draft(
                row.getObject("id", UUID.class), row.getObject("farm_id", UUID.class), row.getObject("uploader_id", UUID.class),
                Purpose.valueOf(row.getString("purpose")), row.getTimestamp("expires_at").toInstant(), instant(row, "consumed_at")), id).stream().findFirst();
    }

    Optional<Receipt> receipt(UUID farm, UUID actor, String operation, String key) {
        return jdbc.query("SELECT request_hash,coalesce(attachment_id,draft_id) AS result_id FROM attachment_command_receipts"
                + " WHERE farm_id=? AND actor_id=? AND operation=? AND command_key=?",
                (row, number) -> new Receipt(row.getString("request_hash"), row.getObject("result_id", UUID.class)),
                farm, actor, operation, key).stream().findFirst();
    }

    void saveReceipt(UUID farm, UUID actor, String operation, String key, String hash, UUID id) {
        jdbc.update("INSERT INTO attachment_command_receipts(farm_id,actor_id,operation,command_key,request_hash,attachment_id,draft_id)"
                + " VALUES (?,?,?,?,?,?,?)", farm, actor, operation, key, hash,
                operation.equals("INTENT") ? id : null, operation.equals("DRAFT") ? id : null);
    }

    Draft insertDraft(UUID farm, UUID actor, Purpose purpose, Instant expiresAt) {
        // Separate metadata bounds, no file bytes or phantom upload reservation.
        long[] counts = jdbc.queryForObject("""
                SELECT count(*) FILTER (WHERE farm_id=?),count(*) FILTER (WHERE uploader_id=?)
                FROM attachment_drafts WHERE (farm_id=? OR uploader_id=?)
                    AND consumed_at IS NULL AND expires_at>CURRENT_TIMESTAMP
                """, (row, number) -> new long[]{row.getLong(1), row.getLong(2)}, farm, actor, farm, actor);
        if (counts[0] >= 100 || counts[1] >= 20) throw capacityExceeded();
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO attachment_drafts(id,farm_id,uploader_id,purpose,expires_at) VALUES (?,?,?,?,?)",
                id, farm, actor, purpose.name(), Timestamp.from(expiresAt));
        return draft(id, false).orElseThrow();
    }

    void lockCapacity(UUID farm) {
        jdbc.queryForObject("SELECT reserved_bytes FROM attachment_capacity WHERE scope='GLOBAL' AND scope_id=? FOR UPDATE", Long.class, GLOBAL);
        jdbc.update("INSERT INTO attachment_capacity(scope,scope_id,farm_id) VALUES ('FARM',?,?) ON CONFLICT DO NOTHING", farm, farm);
        jdbc.queryForObject("SELECT reserved_bytes FROM attachment_capacity WHERE scope='FARM' AND scope_id=? FOR UPDATE", Long.class, farm);
    }

    void reserve(Scope scope, long bytes, AttachmentProperties properties) {
        long[] limits = jdbc.queryForObject("""
                SELECT count(*) FILTER (WHERE farm_id=?),coalesce(sum(reserved_bytes) FILTER (WHERE farm_id=?),0),
                    count(*) FILTER (WHERE uploader_id=?),
                    coalesce(sum(reserved_bytes) FILTER (WHERE uploader_id=?),0)
                FROM attachments WHERE (farm_id=? OR uploader_id=?) AND state NOT IN ('BOUND','DELETED')
                """, (row, number) -> new long[]{row.getLong(1), row.getLong(2), row.getLong(3), row.getLong(4)},
                scope.farmId(), scope.farmId(), scope.uploaderId(), scope.uploaderId(), scope.farmId(), scope.uploaderId());
        if (limits[0] >= 100 || bytes > 500 * MIB - limits[1] || limits[2] >= 20 || bytes > 100 * MIB - limits[3]) {
            throw capacityExceeded();
        }
        int global = jdbc.update("UPDATE attachment_capacity SET reserved_bytes=reserved_bytes+? WHERE scope='GLOBAL' AND scope_id=? AND reserved_bytes<=?",
                bytes, GLOBAL, properties.storageMaxBytes() - bytes);
        int farm = jdbc.update("UPDATE attachment_capacity SET reserved_bytes=reserved_bytes+? WHERE scope='FARM' AND scope_id=? AND reserved_bytes<=?",
                bytes, scope.farmId(), properties.farmStorageMaxBytes() - bytes);
        if (global != 1 || farm != 1) throw capacityExceeded(); // Transaction rolls back both updates.
    }

    Manifest insert(Scope scope, IntentRequest request, Instant expiresAt) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO attachments(id,farm_id,uploader_id,purpose,chat_conversation_id,support_conversation_id,support_ticket_id,draft_id,
                    file_name,declared_media_type,expected_bytes,reserved_bytes,expires_at,vaccination_session_id,work_task_id,health_record_id,late_report_id)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                """, id, scope.farmId(), scope.uploaderId(), scope.purpose().name(),
                scope.purpose() == Purpose.FARM_CHAT_MESSAGE ? scope.parentId() : null,
                scope.purpose() == Purpose.SUPPORT_CONVERSATION_MESSAGE ? scope.parentId() : null,
                scope.purpose() == Purpose.SUPPORT_TICKET_MESSAGE ? scope.parentId() : null,
                scope.draftId(), request.fileName(), request.declaredMediaType(), request.expectedBytes(), request.expectedBytes(), Timestamp.from(expiresAt),
                scope.purpose()==Purpose.VACCINATION_EVIDENCE?scope.parentId():null,
                scope.purpose()==Purpose.WORK_TASK_EVIDENCE||scope.purpose()==Purpose.LOT_DOCUMENT?scope.parentId():null,
                scope.purpose()==Purpose.HEALTH_RECORD_EVIDENCE?scope.parentId():null,
                scope.purpose()==Purpose.LATE_HEALTH_EVIDENCE?scope.parentId():null);
        return find(id, false).orElseThrow();
    }

    Manifest cancel(Manifest before) {
        if (before.state() == State.BOUND) throw new AppException(ErrorCode.CONFLICT, "A bound attachment cannot be cancelled");
        if (before.state() == State.DELETED) return before;
        Boolean attempted = jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM attachment_upload_attempts WHERE attachment_id=?)", Boolean.class, before.id());
        // Only a never-started writer is provably absent. Expired lease or absent HEAD is not proof.
        boolean neverUploaded = !Boolean.TRUE.equals(attempted)
                && (before.state() == State.PENDING_UPLOAD || before.state() == State.EXPIRED);
        State state = neverUploaded ? State.DELETED : State.DELETE_PENDING;
        if (neverUploaded) {
            jdbc.update("UPDATE attachment_capacity SET reserved_bytes=reserved_bytes-? WHERE scope='GLOBAL' AND scope_id=?", before.reservedBytes(), GLOBAL);
            jdbc.update("UPDATE attachment_capacity SET reserved_bytes=reserved_bytes-? WHERE scope='FARM' AND scope_id=?", before.reservedBytes(), before.scope().farmId());
        }
        jdbc.update("UPDATE attachments SET state=?,reserved_bytes=?,version=version+1,updated_at=CURRENT_TIMESTAMP WHERE id=?",
                state.name(), neverUploaded ? 0 : before.reservedBytes(), before.id());
        return find(before.id(), false).orElseThrow();
    }

    /** A bound file let go: its binding gone, the recovery worker deletes the object and frees its capacity. */
    int releaseBound(UUID farm, UUID id) {
        jdbc.update("DELETE FROM attachment_bindings WHERE attachment_id=? AND farm_id=?", id, farm);
        return jdbc.update("UPDATE attachments SET state='DELETE_PENDING',version=version+1,next_io_at=CURRENT_TIMESTAMP,"
                + "updated_at=CURRENT_TIMESTAMP WHERE farm_id=? AND id=? AND state='BOUND'", farm, id);
    }

    void recordBinding(UUID attachment, UUID farm, Purpose purpose) {
        jdbc.update("INSERT INTO attachment_bindings(attachment_id,farm_id,purpose) VALUES (?,?,?)",
                attachment, farm, purpose.name());
    }

    int bindReady(UUID attachment, UUID farm) {
        return jdbc.update("""
                UPDATE attachments SET state='BOUND',version=version+1,io_token=NULL,io_lease_until=NULL,updated_at=clock_timestamp()
                WHERE id=? AND farm_id=? AND state='READY' AND expires_at>clock_timestamp()
                """, attachment, farm);
    }

    int consumeDraft(UUID draft) {
        return jdbc.update("""
                UPDATE attachment_drafts SET consumed_at=clock_timestamp()
                WHERE id=? AND consumed_at IS NULL AND expires_at>clock_timestamp()
                """, draft);
    }

    List<UUID> storedAttemptIds(UUID attachment, UUID farm) {
        return jdbc.query("SELECT id FROM attachment_upload_attempts WHERE attachment_id=? AND farm_id=? AND status='STORED'",
                (row, index) -> row.getObject(1, UUID.class), attachment, farm);
    }

    private Manifest manifest(ResultSet row, int number) throws SQLException {
        Purpose purpose = Purpose.valueOf(row.getString("purpose"));
        UUID parent = switch (purpose) {
            case FARM_CHAT_MESSAGE -> row.getObject("chat_conversation_id", UUID.class);
            case SUPPORT_CONVERSATION_MESSAGE -> row.getObject("support_conversation_id", UUID.class);
            case SUPPORT_TICKET_MESSAGE -> row.getObject("support_ticket_id", UUID.class);
            case VACCINATION_EVIDENCE -> row.getObject("vaccination_session_id", UUID.class);
            case WORK_TASK_EVIDENCE, LOT_DOCUMENT -> row.getObject("work_task_id", UUID.class);
            case LATE_HEALTH_EVIDENCE -> row.getObject("late_report_id", UUID.class);
            case HEALTH_RECORD_EVIDENCE -> row.getObject("health_record_id", UUID.class);
            default -> null;
        };
        Scope scope = new Scope(row.getObject("farm_id", UUID.class), row.getObject("uploader_id", UUID.class), purpose,
                parent, row.getObject("draft_id", UUID.class));
        return new Manifest(row.getObject("id", UUID.class), scope, row.getString("file_name"), row.getString("declared_media_type"),
                row.getString("verified_media_type"), row.getLong("expected_bytes"), row.getObject("actual_bytes", Long.class),
                row.getLong("reserved_bytes"), State.valueOf(row.getString("state")), row.getTimestamp("expires_at").toInstant());
    }

    private Instant instant(ResultSet row, String column) throws SQLException {
        Timestamp value = row.getTimestamp(column); return value == null ? null : value.toInstant();
    }
    private AppException capacityExceeded() { return new AppException(ErrorCode.CONFLICT, "Attachment storage capacity exceeded"); }
}
