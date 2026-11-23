package com.smartcattle.core_service.domain.diagnosis.workflow;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisReviews;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class DiagnosisReviewService implements DiagnosisReviews {
    private final DiagnosisService diagnoses;
    private final DiagnosisRecordRepository records;
    private final DiagnosisPreviewRepository previews;

    @Override
    public Held saveHeld(UUID farm, UUID previewId) {
        var saved = diagnoses.save(farm, previewId, true);
        return records.held(farm, saved.id())
            .orElseThrow(() -> new AppException(ErrorCode.CONFLICT, "Diagnosis history is incomplete"));
    }

    @Override
    public void attach(UUID farm, UUID scan, UUID task) { records.attach(farm, scan, task); }

    @Override
    public void decide(UUID farm, UUID task, boolean accepted) { records.decide(farm, task, accepted ? "ACCEPTED" : "REJECTED"); }

    @Override
    public Optional<Seen> preview(UUID farm, UUID actor, UUID previewId) {
        return previews.find(farm, actor, previewId).filter(p -> p.result() != null)
            .map(p -> new Seen(p.cattleId(), p.result().predictedLabel().name(),
                java.math.BigDecimal.valueOf(p.result().confidence())));
    }

    @Override
    public java.util.List<Held> allForTask(UUID farm, UUID task) { return records.allForTask(farm, task); }
}
