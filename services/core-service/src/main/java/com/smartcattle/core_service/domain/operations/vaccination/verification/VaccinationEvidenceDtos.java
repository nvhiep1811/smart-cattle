package com.smartcattle.core_service.domain.operations.vaccination.verification;

import com.smartcattle.core_service.domain.attachment.api.AttachmentDtos.FileSummary;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

public final class VaccinationEvidenceDtos {
    private VaccinationEvidenceDtos() {}
    public enum Kind {VIAL_LABEL_BEFORE,VIAL_LABEL_AFTER,EMPTY_VIAL,CATTLE_IDENTIFICATION,REVIEW_OBSERVATION}
    public enum CaptureSource {IN_APP_CAMERA,LIBRARY,UNKNOWN}
    public record Declare(@Positive long expectedVersion,UUID recordId,@NotNull Kind kind,
            @NotBlank @Size(max=128) String clientCaptureId,@NotNull CaptureSource captureSource,
            LocalDateTime claimedCapturedAt,Double latitude,Double longitude,Double accuracyMeters,
            @Size(max=2000) String note,@NotNull @Size(min=1,max=5) List<@NotNull UUID> attachmentIds) {}
    public record EvidenceView(UUID id,UUID sessionId,UUID recordId,Kind kind,UUID uploaderId,String clientCaptureId,
            CaptureSource captureSource,LocalDateTime claimedCapturedAt,Instant serverReceivedAt,
            Double latitude,Double longitude,Double accuracyMeters,String note,long sessionVersion,
            List<FileSummary> attachments,boolean duplicateHashWarning) {}
}
