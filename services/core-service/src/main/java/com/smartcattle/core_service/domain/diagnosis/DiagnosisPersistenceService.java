package com.smartcattle.core_service.domain.diagnosis;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class DiagnosisPersistenceService {
    private final JdbcTemplate jdbc;
    private final DiagnosisPreviewRepository previews;
    private final DiagnosisRecordRepository records;
    private final DiagnosisImageCleanupRepository cleanupTasks;

    /** Network-free transaction: rechecks cattle state and atomically inserts history + SAVED transition. */
    @Transactional
    public DiagnosisDtos.DiagnosisRecordResponse finalizeSave(UUID farm, UUID actor, UUID previewId,
                                                              UUID attemptToken, String permanentKey, Instant now) {
        DiagnosisPreview preview = previews.findForUpdate(farm, actor, previewId)
            .orElseThrow(() -> new AppException(ErrorCode.FORBIDDEN, "Diagnosis preview is not accessible"));
        if (preview.state() == DiagnosisPreview.State.SAVED) {
            return records.find(farm, preview.id())
                .orElseThrow(() -> new AppException(ErrorCode.CONFLICT, "Diagnosis history is incomplete"))
                .response();
        }
        boolean active = Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT EXISTS(SELECT 1 FROM cattle WHERE farm_id=? AND id=? AND status='ACTIVE' AND deleted_at IS NULL)
            """, Boolean.class, farm, preview.cattleId()));
        if (!active) throw new AppException(ErrorCode.CONFLICT, "Cattle is no longer active");

        DiagnosisPreview saved = preview.complete(attemptToken, now);
        DiagnosisRecord record = records.insert(farm, saved, permanentKey, saved.createdAt(), now);
        cleanupTasks.enqueueAfterSuccessfulSave(preview.imageObjectKey(), now);
        if (!previews.compareAndSet(preview, saved)) {
            throw new AppException(ErrorCode.CONFLICT, "Diagnosis preview changed; retry the save");
        }
        return record.response();
    }
}
