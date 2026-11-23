package com.smartcattle.core_service.domain.diagnosis.workflow;

import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisDtos;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisPreview;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisRecord;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisReviews;

import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.integration.ai.VisionResult;
import com.smartcattle.core_service.integration.ai.VisionAssessment;
import com.smartcattle.core_service.integration.ai.VisionInputAssessment;
import com.smartcattle.core_service.integration.ai.VisionScreeningGuidance;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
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
    private final ObjectMapper assessmentJson = new ObjectMapper();

    public DiagnosisRecord insert(UUID farm, DiagnosisPreview preview, String permanentKey,
                                  Instant analyzedAt, Instant createdAt) {
        return insert(farm, preview, permanentKey, analyzedAt, createdAt, "ACCEPTED");
    }

    /** reviewState PENDING keeps the scan out of the cow's record until the owner accepts it (DiagnosisReviews). */
    public DiagnosisRecord insert(UUID farm, DiagnosisPreview preview, String permanentKey,
                                  Instant analyzedAt, Instant createdAt, String reviewState) {
        VisionResult result = preview.result();
        jdbc.update("""
            INSERT INTO diagnosis_records(id,farm_id,cattle_id,preview_id,created_by,image_object_key,media_type,
                predicted_label,confidence,model_version,disease_name,description,is_healthy,processing_time_ms,
                disclaimer,analyzed_at,created_at,assessment,input_assessment,screening_guidance,review_state)
            VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?::jsonb,?::jsonb,?::jsonb,?)
            """, preview.id(), farm, preview.cattleId(), preview.id(), preview.createdBy(), permanentKey,
            preview.mediaType(), result.predictedLabel().name(), result.confidence(), result.modelVersion(),
            result.diseaseName(), result.description(), result.isHealthy(), result.processingTimeMs(),
            result.disclaimer(), timestamp(analyzedAt), timestamp(createdAt), encode(result.assessment()),
            encodeInput(result.inputAssessment()), encodeGuidance(result.screeningGuidance()), reviewState);
        // Return DB-normalized numerics/timestamps, exactly as replay and history do.
        return find(farm, preview.id()).orElseThrow(() ->
            new DataRetrievalFailureException("Inserted diagnosis record is missing"));
    }

    public Optional<DiagnosisRecord> find(UUID farm, UUID id) {
        return jdbc.query("SELECT * FROM diagnosis_records WHERE farm_id=? AND id=?", (row, index) -> read(row), farm, id)
            .stream().findFirst();
    }

    public PageResponse<DiagnosisDtos.DiagnosisRecordResponse> list(UUID farm, UUID cattleId, int page, int size) {
        PageResponse.validate(page, size);
        // The cow's record: a scan held for the owner, or refused, is not in it.
        StringBuilder where = new StringBuilder(" WHERE farm_id=? AND review_state='ACCEPTED'");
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

    /** Where a saved scan stands in the owner's review, and the work it was handed in with. */
    public Optional<DiagnosisReviews.Held> held(UUID farm, UUID id) {
        return jdbc.query(HELD + " WHERE farm_id=? AND id=?", this::held, farm, id).stream().findFirst();
    }

    public java.util.List<DiagnosisReviews.Held> allForTask(UUID farm, UUID task) {
        return jdbc.query(HELD + " WHERE farm_id=? AND work_task_id=? ORDER BY created_at,id", this::held, farm, task);
    }

    /** Ties a held scan to its work; a scan already tied, or no longer held, is left alone. */
    public void attach(UUID farm, UUID id, UUID task) {
        jdbc.update("UPDATE diagnosis_records SET work_task_id=? WHERE farm_id=? AND id=? AND review_state='PENDING' AND work_task_id IS NULL",
            task, farm, id);
    }

    /** The owner's decision for the work's held scans: ACCEPTED puts them in the cow's record, REJECTED never. */
    public void decide(UUID farm, UUID task, String state) {
        jdbc.update("UPDATE diagnosis_records SET review_state=? WHERE farm_id=? AND work_task_id=? AND review_state='PENDING'",
            state, farm, task);
    }

    private static final String HELD = """
        SELECT id,cattle_id,review_state,work_task_id,predicted_label,disease_name,confidence,analyzed_at
        FROM diagnosis_records
        """;

    private DiagnosisReviews.Held held(ResultSet row, int index) throws SQLException {
        return new DiagnosisReviews.Held(row.getObject("id", UUID.class), row.getObject("cattle_id", UUID.class),
            row.getString("review_state"), row.getObject("work_task_id", UUID.class), row.getString("predicted_label"),
            row.getString("disease_name"), row.getBigDecimal("confidence"), instant(row, "analyzed_at"));
    }

    private DiagnosisRecord read(ResultSet row) throws SQLException {
        try {
            VisionResult result = new VisionResult(
                VisionResult.Label.valueOf(row.getString("predicted_label")),
                row.getBigDecimal("confidence").doubleValue(), row.getString("model_version"),
                row.getString("disease_name"), row.getString("description"), row.getBoolean("is_healthy"),
                row.getBigDecimal("processing_time_ms").doubleValue(), row.getString("disclaimer"),
                decode(row.getString("assessment")), decodeInput(row.getString("input_assessment")),
                decodeGuidance(row.getString("screening_guidance")));
            return new DiagnosisRecord(row.getObject("id", UUID.class), row.getObject("farm_id", UUID.class),
                row.getObject("cattle_id", UUID.class), row.getObject("preview_id", UUID.class),
                row.getObject("created_by", UUID.class), row.getString("image_object_key"),
                row.getString("media_type"), result, instant(row, "analyzed_at"), instant(row, "created_at"));
        } catch (IllegalArgumentException | NullPointerException ex) {
            throw new DataRetrievalFailureException("Invalid stored diagnosis record");
        }
    }

    private String encode(VisionAssessment assessment) {
        try { return assessmentJson.writeValueAsString(assessment); }
        catch (JsonProcessingException invalid) { throw new IllegalStateException("Cannot encode diagnosis assessment"); }
    }
    private VisionAssessment decode(String value) {
        if (value == null) return VisionAssessment.legacy();
        try { return assessmentJson.readValue(value, VisionAssessment.class); }
        catch (JsonProcessingException invalid) { throw new DataRetrievalFailureException("Invalid stored diagnosis assessment"); }
    }

    private String encodeInput(VisionInputAssessment assessment) {
        try { return assessmentJson.writeValueAsString(assessment); }
        catch (JsonProcessingException invalid) { throw new IllegalStateException("Cannot encode diagnosis input assessment"); }
    }
    private VisionInputAssessment decodeInput(String value) {
        if (value == null) return VisionInputAssessment.notChecked();
        try { return assessmentJson.readValue(value, VisionInputAssessment.class); }
        catch (JsonProcessingException invalid) { throw new DataRetrievalFailureException("Invalid stored diagnosis input assessment"); }
    }

    private String encodeGuidance(VisionScreeningGuidance guidance) {
        try { return assessmentJson.writeValueAsString(guidance); }
        catch (JsonProcessingException invalid) { throw new IllegalStateException("Cannot encode diagnosis guidance"); }
    }
    private VisionScreeningGuidance decodeGuidance(String value) {
        if (value == null) return VisionScreeningGuidance.legacy();
        try {
            VisionScreeningGuidance guidance = assessmentJson.readValue(value, VisionScreeningGuidance.class);
            if (guidance == null) throw new DataRetrievalFailureException("Invalid stored diagnosis guidance");
            return guidance;
        } catch (JsonProcessingException invalid) { throw new DataRetrievalFailureException("Invalid stored diagnosis guidance"); }
    }

    private static Timestamp timestamp(Instant value) { return Timestamp.from(value); }
    private static Instant instant(ResultSet row, String column) throws SQLException {
        return row.getTimestamp(column).toInstant();
    }
}
