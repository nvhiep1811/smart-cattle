package com.smartcattle.core_service.domain.attachment.spi;

import java.util.UUID;

/** Persistence projection, including authorized messages that have no attachments. */
public record AttachmentMessageRow(UUID resourceId, UUID attachmentId, String fileName,
        String mediaType, long bytes, String state) { }
