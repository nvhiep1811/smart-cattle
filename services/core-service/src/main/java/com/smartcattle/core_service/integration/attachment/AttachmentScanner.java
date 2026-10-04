package com.smartcattle.core_service.integration.attachment;

import java.nio.file.Path;

public interface AttachmentScanner {
    enum Result { CLEAN, MALWARE, INCOMPLETE, UNAVAILABLE }
    Result scan(Path file,long expectedBytes);
}
