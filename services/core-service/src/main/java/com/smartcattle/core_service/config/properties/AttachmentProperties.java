package com.smartcattle.core_service.config.properties;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** No implicit unlimited storage budget. Activation is explicit and fail-closed. */
@ConfigurationProperties("app.attachments")
public record AttachmentProperties(@DefaultValue("false") boolean enabled,
        @DefaultValue("0") long storageMaxBytes, @DefaultValue("0") long farmStorageMaxBytes) {
    public AttachmentProperties {
        if (storageMaxBytes < 0 || farmStorageMaxBytes < 0
                || (enabled && (storageMaxBytes == 0 || farmStorageMaxBytes == 0))) {
            throw new IllegalArgumentException("Enabled attachments require positive global and farm storage budgets");
        }
    }
}
