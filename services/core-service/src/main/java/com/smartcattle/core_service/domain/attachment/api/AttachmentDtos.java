package com.smartcattle.core_service.domain.attachment.api;

import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Purpose;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.State;
import java.time.Instant;
import java.util.UUID;

public final class AttachmentDtos {
    private AttachmentDtos() { }
    public record DraftRequest(Purpose purpose) { }
    public record DraftView(UUID id, Instant expiresAt) { }
    public record IntentRequest(Purpose purpose, UUID parentId, UUID draftId, String fileName,
            String declaredMediaType, long expectedBytes) { }
    public record Metadata(UUID id, State state, String fileName, String mediaType, Long sizeBytes,
            Instant expiresAt, String uploadPath, String statusPath, String downloadPath) { }
    public record FileSummary(UUID id, String fileName, String mediaType, long sizeBytes, State state, String downloadPath) { }
    public record UploadResult(Metadata attachment, boolean replay) { }
}
