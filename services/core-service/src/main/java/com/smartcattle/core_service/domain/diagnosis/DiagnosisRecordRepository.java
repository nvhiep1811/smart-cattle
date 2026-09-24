package com.smartcattle.core_service.domain.diagnosis;

import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.integration.ai.VisionResult;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataRetrievalFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class DiagnosisRecordRepository {
    private final JdbcTemplate jdbc;

    public DiagnosisRecord insert(UUID farm, DiagnosisPreview preview, String permanentKey,
                                  Instant analyzedAt, Instant createdAt) {
        VisionResult result = preview.result();
        jdbc.update("""
            INSERT INTO diagnosis_records(id,farm_id,cattle_id,preview_id,created_by,image_object_key,media_type,
                predicted_label,confidence,model_version,disease_name,description,is_healthy,processing_time_ms,
                disclaimer,analyzed_at,created_at)
            VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
            """, preview.id(), farm, preview.cattleId(), preview.id(), preview.createdBy(), permanentKey,
            preview.mediaType(), result.predictedLabel().name(), result.confidence(), result.modelVersion(),
            result.diseaseName(), result.description(), result.isHealthy(), result.processingTimeMs(),
            result.disclaimer(), timestamp(analyzedAt), timestamp(createdAt));
        return new DiagnosisRecord(preview.id(), farm, preview.cattleId(), preview.id(), preview.createdBy(),
            permanentKey, preview.mediaType(), result, analyzedAt, createdAt);
    }

    public Optional<DiagnosisRecord> find(UUID farm, UUID id) {
        return jdbc.query("SELECT * FROM diagnosis_records WHERE farm_id=? AND id=?", (row, index) -> read(row), farm, id)
            .stream().findFirst();
    }

    public PageResponse<DiagnosisDtos.DiagnosisRecordResponse> list(UUID farm, UUID cattleId, int page, int size) {
        PageResponse.validate(page, size);
        StringBuilder where = new StringBuilder(" WHERE farm_id=?");
        List<Object> args = new ArrayList<>(List.of(farm));
        if (cattleId != null) {
            where.append(" AND cattle_id=?");
            args.add(cattleId);
        }
        long total = jdbc.queryForObject("SELECT count(*) FROM diagnosis_records" + where, Long.class, args.toArray());
        args.add(size);
        args.add((long) page * size);
        List<DiagnosisDtos.DiagnosisRecordResponse> rows = jdbc.query("""
            SELECT * FROM diagnosis_records
            """ + where + " ORDER BY analyzed_at DESC,id DESC LIMIT ? OFFSET ?", (row, index) -> read(row).response(), args.toArray());
        return PageResponse.of(rows, page, size, total);
    }

    private DiagnosisRecord read(ResultSet row) throws SQLException {
        try {
            VisionResult result = new VisionResult(
                VisionResult.Label.valueOf(row.getString("predicted_label")),
                row.getBigDecimal("confidence").doubleValue(), row.getString("model_version"),
                row.getString("disease_name"), row.getString("description"), row.getBoolean("is_healthy"),
                row.getBigDecimal("processing_time_ms").doubleValue(), row.getString("disclaimer"));
            return new DiagnosisRecord(row.getObject("id", UUID.class), row.getObject("farm_id", UUID.class),
                row.getObject("cattle_id", UUID.class), row.getObject("preview_id", UUID.class),
                row.getObject("created_by", UUID.class), row.getString("image_object_key"),
                row.getString("media_type"), result, instant(row, "analyzed_at"), instant(row, "created_at"));
        } catch (IllegalArgumentException | NullPointerException ex) {
            throw new DataRetrievalFailureException("Invalid stored diagnosis record");
        }
    }

    private static Timestamp timestamp(Instant value) { return Timestamp.from(value); }
    private static Instant instant(ResultSet row, String column) throws SQLException {
        return row.getTimestamp(column).toInstant();
    }
}
