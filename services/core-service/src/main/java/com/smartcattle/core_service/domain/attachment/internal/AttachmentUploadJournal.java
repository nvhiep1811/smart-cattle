package com.smartcattle.core_service.domain.attachment.internal;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.attachment.api.AttachmentDtos.Metadata;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Caller;
import com.smartcattle.core_service.domain.attachment.internal.AttachmentModels.Manifest;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.State;
import com.smartcattle.core_service.integration.attachment.AttachmentValidation;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Short transactions only. All storage/scanner calls belong outside this journal. */
@Repository
@RequiredArgsConstructor
public class AttachmentUploadJournal {
    private static final Duration UPLOAD_LEASE = Duration.ofMinutes(3);
    private static final Duration UNKNOWN_GRACE = Duration.ofMinutes(5);
    private final AttachmentRepository manifests;
    private final AttachmentAuthorizer authorizer;
    private final JdbcTemplate jdbc;

    record Attempt(UUID id, UUID attachmentId, UUID farmId, long fence, long bytes, String hash,
            Instant leaseUntil, Instant closedAt, String status) {}
    record Claim(Manifest manifest, Attempt attempt, boolean replay) {}
    record Work(Manifest manifest, Attempt attempt, UUID token, long version) {}
    record ProcessingCandidate(UUID id,UUID attemptId,long version) {}

    @Transactional(timeout = 10)
    public Manifest inspect(Caller caller, UUID id) {
        authorizer.authorizeAccess(caller,id,true);
        Manifest manifest = manifests.find(id,true).orElseThrow();
        if (!manifest.expiresAt().isAfter(Instant.now()) || manifest.state() == State.DELETE_PENDING
                || manifest.state() == State.DELETED) throw conflict();
        return manifest;
    }

    @Transactional(timeout = 10)
    public Claim claim(Caller caller, UUID id, long bytes, String hash, Instant now) {
        authorizer.authorizeAccess(caller,id,true);
        Manifest before = manifests.find(id,false).orElseThrow();
        manifests.lockCapacity(before.scope().farmId());
        Manifest manifest = manifests.find(id,true).orElseThrow();
        if (!manifest.expiresAt().isAfter(now) || manifest.expectedBytes() != bytes) throw conflict();
        Attempt existing = attempt(id);
        if (existing != null) {
            if (existing.bytes() != bytes || !hash.equals(existing.hash())) throw conflict();
            if (existing.status().equals("STORED") && (manifest.state() == State.QUARANTINED || manifest.state() == State.READY)) {
                return new Claim(manifest,existing,true);
            }
            throw conflict(); // Never create a second attempt, including expired/unknown writers.
        }
        if (manifest.state() != State.PENDING_UPLOAD) throw conflict();
        UUID attempt = UUID.randomUUID();
        jdbc.update("UPDATE attachments SET state='UPLOADING',actual_bytes=?,sha256=?,version=version+1,updated_at=? WHERE id=?",
                bytes,hash,Timestamp.from(now),id);
        long fence = version(id);
        jdbc.update("INSERT INTO attachment_upload_attempts(id,attachment_id,farm_id,status,fence,lease_until) VALUES (?,?,?,'CLAIMED',?,?)",
                attempt,id,manifest.scope().farmId(),fence,Timestamp.from(now.plus(UPLOAD_LEASE)));
        return new Claim(manifests.find(id,false).orElseThrow(),attempt(id),false);
    }

    @Transactional(timeout = 10)
    public boolean dispatch(Attempt expected,Instant now) {
        Manifest manifest=systemLock(expected.attachmentId());
        Attempt current=attempt(manifest.id()); requireAttempt(expected,current);
        if (!current.status().equals("CLAIMED") || manifest.state()!=State.UPLOADING
                || version(manifest.id())!=expected.fence() || !manifest.expiresAt().isAfter(now)) return false;
        jdbc.update("UPDATE attachment_upload_attempts SET status='WRITING',updated_at=? WHERE id=? AND fence=?",
                Timestamp.from(now),current.id(),current.fence());
        return true;
    }

    @Transactional(timeout = 10)
    public void fenceClaimed(Attempt expected,Instant now) { fenceUnsent(expected,now,false); }

    @Transactional(timeout = 10)
    public void fenceBeforeStorage(Attempt expected,Instant now) { fenceUnsent(expected,now,true); }

    private void fenceUnsent(Attempt expected,Instant now,boolean locallyNeverInvoked) {
        Manifest manifest=systemLock(expected.attachmentId());
        Attempt current=attempt(manifest.id()); requireAttempt(expected,current);
        if (!current.status().equals("CLAIMED") && !(locallyNeverInvoked && current.status().equals("WRITING"))) return;
        jdbc.update("UPDATE attachment_upload_attempts SET status='FENCED',writer_closed_at=?,updated_at=? WHERE id=? AND fence=?",
                Timestamp.from(now),Timestamp.from(now),current.id(),current.fence());
        if (manifest.state()!=State.BOUND && manifest.state()!=State.DELETED) {
            jdbc.update("UPDATE attachments SET state='DELETE_PENDING',version=version+1,next_io_at=?,updated_at=? WHERE id=?",
                    Timestamp.from(now),Timestamp.from(now),manifest.id());
        }
    }

    @Transactional(timeout = 10)
    public void acknowledge(Attempt expected, Instant now) {
        Manifest manifest = systemLock(expected.attachmentId());
        Attempt current = attempt(manifest.id());
        requireAttempt(expected,current);
        if (manifest.state() == State.DELETED) throw conflict();
        if (!List.of("WRITING","UNKNOWN","STORED").contains(current.status())) throw conflict();
        // ACK is persisted independently from finalize. An absent HEAD/expired lease never sets this field.
        jdbc.update("UPDATE attachment_upload_attempts SET status='STORED',writer_closed_at=?,updated_at=? WHERE id=? AND fence=?",
                Timestamp.from(now),Timestamp.from(now),current.id(),expected.fence());
        jdbc.update("UPDATE attachments SET next_io_at=? WHERE id=?",Timestamp.from(now),manifest.id());
    }

    @Transactional(timeout = 10)
    public void unknown(Attempt expected, Instant now) {
        systemLock(expected.attachmentId());
        Attempt current = attempt(expected.attachmentId()); requireAttempt(expected,current);
        if (current.closedAt() != null || current.status().equals("STORED")) return;
        jdbc.update("UPDATE attachment_upload_attempts SET status='UNKNOWN',updated_at=? WHERE id=? AND fence=?",
                Timestamp.from(now),current.id(),expected.fence());
    }

    @Transactional(timeout = 10)
    public Metadata finish(Caller caller, Attempt expected) {
        authorizer.authorizeAccess(caller,expected.attachmentId(),false);
        Manifest before = manifests.find(expected.attachmentId(),false).orElseThrow();
        manifests.lockCapacity(before.scope().farmId());
        Manifest manifest = manifests.find(before.id(),true).orElseThrow();
        Attempt current = attempt(manifest.id()); requireAttempt(expected,current);
        if (manifest.state() == State.UPLOADING && version(manifest.id()) == expected.fence()
                && current.closedAt() != null && current.status().equals("STORED")) {
            jdbc.update("UPDATE attachments SET state='QUARANTINED',version=version+1,updated_at=CURRENT_TIMESTAMP WHERE id=?",manifest.id());
        }
        return metadata(manifests.find(manifest.id(),false).orElseThrow());
    }

    public List<UUID> due(Instant now) {
        return jdbc.query("""
                SELECT id FROM attachments WHERE state NOT IN ('BOUND','DELETED') AND next_io_at<=?
                    AND (io_lease_until IS NULL OR io_lease_until<=?)
                    AND (state IN ('UPLOADING','DELETE_PENDING','REJECTED','EXPIRED','CANCELLED') OR expires_at<=?)
                ORDER BY next_io_at,id LIMIT 20
                """,(row,number)->row.getObject(1,UUID.class),Timestamp.from(now),Timestamp.from(now),Timestamp.from(now));
    }

    public List<ProcessingCandidate> processingDue(Instant now) {
        return jdbc.query("""
                SELECT m.id,a.id AS attempt_id,m.version FROM attachments m
                    JOIN attachment_upload_attempts a ON a.attachment_id=m.id
                WHERE m.state='QUARANTINED' AND a.status='STORED' AND m.expires_at>?
                    AND m.next_io_at<=? AND (m.io_lease_until IS NULL OR m.io_lease_until<=?)
                ORDER BY m.next_io_at,m.id LIMIT 20
                """,(row,number)->new ProcessingCandidate(row.getObject("id",UUID.class),row.getObject("attempt_id",UUID.class),
                row.getLong("version")),Timestamp.from(now),Timestamp.from(now),Timestamp.from(now));
    }

    @Transactional(timeout=10)
    public Work claimProcessing(UUID id,UUID expectedAttempt,long expectedVersion,Instant now) {
        Manifest manifest=systemLock(id);
        if(manifest.state()!=State.QUARANTINED || !manifest.expiresAt().isAfter(now) || version(id)!=expectedVersion) return null;
        Attempt attempt=attempt(id);
        if(attempt==null || !attempt.id().equals(expectedAttempt) || !attempt.status().equals("STORED")) return null;
        boolean busy=Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT coalesce(io_lease_until>?,false) OR next_io_at>? FROM attachments WHERE id=?",Boolean.class,
                Timestamp.from(now),Timestamp.from(now),id));
        if(busy) return null;
        UUID token=UUID.randomUUID();
        jdbc.update("UPDATE attachments SET io_token=?,io_lease_until=? WHERE id=?",token,Timestamp.from(now.plus(UPLOAD_LEASE)),id);
        return new Work(manifest,attempt,token,expectedVersion);
    }

    @Transactional(timeout=10)
    public boolean completeProcessing(Work work,String verifiedType,String rejectionReason,Instant now) {
        Manifest manifest=systemLock(work.manifest().id());
        Instant afterLock=Instant.now(); if(afterLock.isAfter(now)) now=afterLock;
        if(manifest.state()!=State.QUARANTINED || !manifest.expiresAt().isAfter(now) || !ownsWork(work,manifest,now)) {
            // Processing I/O has ended. Release only our token after cancellation/expiry/version fencing,
            // so cleanup need not wait three minutes; a successor's token is never touched.
            clearLease(work,now,"PROCESSING_FENCED"); return false;
        }
        if(verifiedType!=null && (!AttachmentValidation.allowed(verifiedType) || !verifiedType.equals(manifest.declaredMediaType())
                || rejectionReason!=null)) throw new IllegalArgumentException("Invalid verified attachment type");
        if(verifiedType==null && !List.of("VALIDATION_REJECTED","CONTENT_MISMATCH","MALWARE").contains(rejectionReason)) {
            throw new IllegalArgumentException("Invalid attachment rejection reason");
        }
        boolean ready=verifiedType!=null;
        jdbc.update("UPDATE attachments SET state=?,verified_media_type=?,version=version+1,io_failures=0,updated_at=? WHERE id=?",
                ready ? "READY" : "REJECTED",verifiedType,Timestamp.from(now),manifest.id());
        clearLease(work,now,ready ? "VERIFIED_CLEAN" : rejectionReason);
        return ready;
    }

    @Transactional(timeout = 10)
    public Work claimWork(UUID id, Instant now) {
        Manifest manifest = systemLock(id);
        // Account for a blocking row-lock wait before checking or granting a lease.
        Instant acquiredAt=Instant.now();
        if (acquiredAt.isAfter(now)) now=acquiredAt;
        if (manifest.state() == State.BOUND || manifest.state() == State.DELETED) return null;
        boolean lease = Boolean.TRUE.equals(jdbc.queryForObject("SELECT io_lease_until>? OR next_io_at>? FROM attachments WHERE id=?",
                Boolean.class,Timestamp.from(now),Timestamp.from(now),id));
        if (lease) return null;
        if (!manifest.expiresAt().isAfter(now) || manifest.state() == State.REJECTED || manifest.state() == State.EXPIRED
                || manifest.state() == State.CANCELLED) {
            manifest = manifests.cancel(manifest);
            if (manifest.state() == State.DELETED) return null;
        }
        if (manifest.state() != State.UPLOADING && manifest.state() != State.DELETE_PENDING) return null;
        Attempt attempt = attempt(id);
        if (attempt != null && attempt.closedAt() == null && attempt.leaseUntil() != null
                && attempt.leaseUntil().plus(UNKNOWN_GRACE).isAfter(now)) return null;
        if (attempt!=null && attempt.status().equals("CLAIMED")) {
            // Atomically prevent dispatch before closing an undispatched attempt after restart.
            fenceUnsent(attempt,now,false);
            manifest=manifests.find(id,false).orElseThrow(); attempt=attempt(id);
        }
        UUID token = UUID.randomUUID();
        jdbc.update("UPDATE attachments SET io_token=?,io_lease_until=? WHERE id=?",token,Timestamp.from(now.plus(UPLOAD_LEASE)),id);
        return new Work(manifest,attempt,token,version(id));
    }

    @Transactional(timeout = 10)
    public void reconciled(Work work, boolean valid, Instant now) {
        Manifest manifest = systemLock(work.manifest().id());
        if (!ownsWork(work,manifest,now)) return;
        if (!valid) {
            jdbc.update("UPDATE attachments SET state='DELETE_PENDING',version=version+1 WHERE id=?",manifest.id());
        } else if (manifest.state() == State.UPLOADING) {
            jdbc.update("UPDATE attachment_upload_attempts SET status='STORED',updated_at=? WHERE id=? AND fence=?",
                    Timestamp.from(now),work.attempt().id(),work.attempt().fence());
            // Conditional immutable PUT makes verified content stable, but does NOT prove unknown request termination.
            jdbc.update("UPDATE attachments SET state='QUARANTINED',version=version+1 WHERE id=?",manifest.id());
        }
        clearLease(work,now.plusSeconds(30),valid ? "STORED" : "CONTENT_MISMATCH");
    }

    @Transactional(timeout = 10)
    public void deleted(Work work, Instant now) {
        Manifest manifest = systemLock(work.manifest().id());
        if (!ownsWork(work,manifest,now) || manifest.state() != State.DELETE_PENDING) return;
        Attempt attempt = attempt(manifest.id());
        if (attempt != null && attempt.closedAt() == null) throw conflict();
        jdbc.update("UPDATE attachment_capacity SET reserved_bytes=reserved_bytes-? WHERE scope='GLOBAL'",manifest.reservedBytes());
        jdbc.update("UPDATE attachment_capacity SET reserved_bytes=reserved_bytes-? WHERE scope='FARM' AND scope_id=?",
                manifest.reservedBytes(),manifest.scope().farmId());
        if (attempt != null) jdbc.update("UPDATE attachment_upload_attempts SET status='DELETED',updated_at=? WHERE id=?",
                Timestamp.from(now),attempt.id());
        jdbc.update("UPDATE attachments SET state='DELETED',reserved_bytes=0,version=version+1,io_token=NULL,io_lease_until=NULL,"
                + "io_reason='DELETED',updated_at=? WHERE id=?",Timestamp.from(now),manifest.id());
    }

    @Transactional(timeout = 10)
    public void retry(Work work, Instant now, String reason) {
        systemLock(work.manifest().id());
        Integer count = jdbc.queryForObject("SELECT io_failures FROM attachments WHERE id=?",Integer.class,work.manifest().id());
        long delay = Math.min(3600,30L << Math.min(7,count));
        jdbc.update("UPDATE attachments SET io_failures=least(io_failures,2147483646)+1 WHERE id=? AND io_token=?",
                work.manifest().id(),work.token());
        clearLease(work,now.plusSeconds(delay),reason);
    }

    private Manifest systemLock(UUID id) {
        Manifest before = manifests.find(id,false).orElseThrow();
        UUID farm = before.scope().farmId();
        jdbc.queryForObject("SELECT id FROM farms WHERE id=? FOR UPDATE",UUID.class,farm);
        String table = switch (before.scope().purpose()) {
            case FARM_CHAT_MESSAGE -> "farm_chat_conversations";
            case SUPPORT_CONVERSATION_MESSAGE -> "support_conversations";
            case SUPPORT_TICKET_MESSAGE -> "support_tickets";
            case SUPPORT_CONVERSATION_CREATE, SUPPORT_TICKET_CREATE, LOT_DOCUMENT_CREATE -> "attachment_drafts";
            case VACCINATION_EVIDENCE -> "vaccination_execution_sessions";
            case WORK_TASK_EVIDENCE, LOT_DOCUMENT -> "work_tasks";
            case LATE_HEALTH_EVIDENCE -> "late_health_reports";
            case HEALTH_RECORD_EVIDENCE -> "health_records";
            default -> throw conflict();
        };
        UUID parent = before.scope().draftId() != null ? before.scope().draftId() : before.scope().parentId();
        jdbc.queryForObject("SELECT id FROM " + table + " WHERE id=? AND farm_id=? FOR UPDATE",UUID.class,parent,farm);
        manifests.lockCapacity(farm);
        return manifests.find(id,true).orElseThrow();
    }
    private Attempt attempt(UUID id) {
        return jdbc.query("""
                SELECT a.*,m.actual_bytes,m.sha256 FROM attachment_upload_attempts a JOIN attachments m ON m.id=a.attachment_id
                    WHERE a.attachment_id=? FOR UPDATE OF a
                """,(row,number)->new Attempt(row.getObject("id",UUID.class),id,row.getObject("farm_id",UUID.class),
                row.getLong("fence"),row.getLong("actual_bytes"),row.getString("sha256"),
                instant(row.getTimestamp("lease_until")),instant(row.getTimestamp("writer_closed_at")),row.getString("status")),id)
                .stream().findFirst().orElse(null);
    }
    private boolean ownsWork(Work work, Manifest manifest, Instant now) {
        Instant wallClock=Instant.now();
        if (wallClock.isAfter(now)) now=wallClock;
        return version(manifest.id()) == work.version() && Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT io_token=? AND io_lease_until>? FROM attachments WHERE id=?",Boolean.class,
                work.token(),Timestamp.from(now),manifest.id()));
    }
    private long version(UUID id) { return jdbc.queryForObject("SELECT version FROM attachments WHERE id=?",Long.class,id); }
    private void clearLease(Work work, Instant next, String reason) {
        jdbc.update("UPDATE attachments SET io_token=NULL,io_lease_until=NULL,next_io_at=?,io_reason=?,updated_at=CURRENT_TIMESTAMP WHERE id=? AND io_token=?",
                Timestamp.from(next),reason,work.manifest().id(),work.token());
    }
    private void requireAttempt(Attempt expected, Attempt actual) {
        if (actual == null || !expected.id().equals(actual.id()) || expected.fence()!=actual.fence()) throw conflict();
    }
    private Instant instant(Timestamp value) { return value == null ? null : value.toInstant(); }
    private AppException conflict() { return new AppException(ErrorCode.CONFLICT,"Attachment upload cannot be replayed or restarted in this state"); }
    private Metadata metadata(Manifest manifest) {
        return new Metadata(manifest.id(),manifest.state(),manifest.fileName(),manifest.verifiedMediaType(),manifest.actualBytes(),
                manifest.expiresAt(),null,null,null);
    }
}
