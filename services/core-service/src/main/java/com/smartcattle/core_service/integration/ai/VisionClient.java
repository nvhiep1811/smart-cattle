package com.smartcattle.core_service.integration.ai;

import java.util.concurrent.CompletableFuture;

/** Internal port; application authorization must run before calling it. */
public interface VisionClient {
    VisionResult diagnose(byte[] image, String mediaType);

    CompletableFuture<VisionResult> diagnoseAsync(byte[] image, String mediaType);
}
