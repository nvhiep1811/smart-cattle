package com.smartcattle.core_service.domain.operations.acceptance;

import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.ReviewRequest;
import com.smartcattle.core_service.domain.operations.spi.CaseReadings;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The readings a health case waits on, decided from the case (design: dấu hiệu bệnh vào sổ chờ duyệt). */
@Service
@RequiredArgsConstructor
public class CaseReadingsReview implements CaseReadings {
    private final ReadingsRepository readings;
    private final TaskReviewService reviews;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Waiting waiting(UUID farm, UUID caseId) {
        var waiting = readings.waitingOn(farm, caseId);
        if (waiting.isEmpty()) return Waiting.NONE;
        return waiting.stream().anyMatch(w -> "HOLD".equals(w.choice())) ? Waiting.HELD : Waiting.READINGS;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void takenUp(UUID farm, UUID caseId, UUID owner, String action) {
        String note = "Duyệt từ sổ bệnh: " + ("WATCH".equals(action) ? "theo dõi" : "xử lý");
        for (var w : readings.waitingOn(farm, caseId)) reviews.review(farm, w.task(), new ReviewRequest("ACCEPT", note, null));
    }
}
