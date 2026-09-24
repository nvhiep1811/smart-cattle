package com.smartcattle.core_service.domain.diagnosis;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.integration.ai.VisionResult;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataRetrievalFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Persistence for server-owned previews, not a public authorization boundary.
 * Current membership and cattle state must be checked by the application service.
 * Final save must join the same transaction as permanent history and audit insertion.
 */
@Repository
@RequiredArgsConstructor
public class DiagnosisPreviewRepository {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    public void insert(DiagnosisPreview preview) {
        if (preview.state() != DiagnosisPreview.State.PENDING_SAVE || preview.version() != 0) {
            throw new IllegalArgumentException("Only a new pending preview may be inserted");
        }
        jdbc.update("""
            INSERT INTO diagnosis_previews(id,farm_id,cattle_id,created_by,result,image_sha256,media_type,note,
                image_object_key,created_at,expires_at,state,version)
            VALUES (?,?,?,?,?::jsonb,?,?,?,?,?,?,'PENDING_SAVE',0)
            """, preview.id(), preview.farmId(), preview.cattleId(), preview.createdBy(), encode(preview.result()),
            preview.imageSha256(), preview.mediaType(), preview.note(), preview.imageObjectKey(),
            timestamp(preview.createdAt()), timestamp(preview.expiresAt()));
    }

    public Optional<DiagnosisPreview> find(UUID farm, UUID actor, UUID id) {
        return jdbc.query("SELECT * FROM diagnosis_previews WHERE farm_id=? AND created_by=? AND id=?",
            (row, index) -> read(row), farm, actor, id).stream().findFirst();
    }

    public Optional<DiagnosisPreview> findForUpdate(UUID farm, UUID actor, UUID id) {
        return jdbc.query("SELECT * FROM diagnosis_previews WHERE farm_id=? AND created_by=? AND id=? FOR UPDATE",
            (row, index) -> read(row), farm, actor, id).stream().findFirst();
    }

    /** A false result means a concurrent transition won; reload before doing further work. */
    public boolean compareAndSet(DiagnosisPreview before, DiagnosisPreview after) {
        if (!sameSnapshot(before, after) || !allowedTransition(before, after)
            || after.version() != Math.incrementExact(before.version())) {
            throw new IllegalArgumentException("Transition must preserve snapshot and increment version once");
        }
        return jdbc.update("""
            UPDATE diagnosis_previews SET state=?,version=?,attempt_token=?,lease_expires_at=?,diagnosis_id=?
            WHERE id=? AND farm_id=? AND created_by=? AND version=? AND state=?
                AND attempt_token IS NOT DISTINCT FROM ?
            """, after.state().name(), after.version(), after.attemptToken(), timestamp(after.leaseExpiresAt()),
            after.diagnosisId(), before.id(), before.farmId(), before.createdBy(), before.version(),
            before.state().name(), before.attemptToken()) == 1;
    }

    private static boolean allowedTransition(DiagnosisPreview before, DiagnosisPreview after) {
        return switch (before.state()) {
            case SAVED, EXPIRED -> false;
            case PENDING_SAVE -> after.state() == DiagnosisPreview.State.SAVING
                || after.state() == DiagnosisPreview.State.EXPIRED;
            case SAVING -> switch (after.state()) {
                case PENDING_SAVE, EXPIRED -> true;
                case SAVED -> before.attemptToken().equals(after.attemptToken());
                case SAVING -> !before.attemptToken().equals(after.attemptToken());
            };
        };
    }

    private static boolean sameSnapshot(DiagnosisPreview a, DiagnosisPreview b) {
        return a.id().equals(b.id()) && a.farmId().equals(b.farmId()) && a.cattleId().equals(b.cattleId())
            && a.createdBy().equals(b.createdBy()) && a.result().equals(b.result())
            && a.imageSha256().equals(b.imageSha256()) && a.mediaType().equals(b.mediaType())
            && a.imageObjectKey().equals(b.imageObjectKey())
            && Objects.equals(a.note(), b.note()) && a.createdAt().equals(b.createdAt()) && a.expiresAt().equals(b.expiresAt());
    }

    private DiagnosisPreview read(ResultSet row) throws SQLException {
        try {
            return new DiagnosisPreview(row.getObject("id", UUID.class), row.getObject("farm_id", UUID.class),
                row.getObject("cattle_id", UUID.class), row.getObject("created_by", UUID.class),
                json.readValue(row.getString("result"), VisionResult.class), row.getString("image_sha256"),
                row.getString("media_type"), row.getString("image_object_key"), row.getString("note"), row.getTimestamp("created_at").toInstant(),
                row.getTimestamp("expires_at").toInstant(), DiagnosisPreview.State.valueOf(row.getString("state")),
                row.getLong("version"), row.getObject("attempt_token", UUID.class),
                instant(row.getTimestamp("lease_expires_at")), row.getObject("diagnosis_id", UUID.class));
        } catch (JsonProcessingException | IllegalArgumentException e) {
            // No image/result payload or unsafe cause text in the outward exception.
            throw new DataRetrievalFailureException("Invalid stored diagnosis preview");
        }
    }

    private String encode(VisionResult result) {
        try { return json.writeValueAsString(result); }
        catch (JsonProcessingException e) { throw new IllegalStateException("Cannot encode diagnosis preview"); }
    }

    private static Timestamp timestamp(Instant value) { return value == null ? null : Timestamp.from(value); }
    private static Instant instant(Timestamp value) { return value == null ? null : value.toInstant(); }
}
