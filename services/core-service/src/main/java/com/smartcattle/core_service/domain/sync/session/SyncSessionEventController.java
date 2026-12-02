package com.smartcattle.core_service.domain.sync.session;

import com.smartcattle.core_service.common.annotation.RateLimit;
import jakarta.servlet.http.HttpServletResponse;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequestMapping("/sync/session-events")
@RequiredArgsConstructor
class SyncSessionEventController {
    private final SyncSessionEventService service;
    private final SyncSessionEventBroker broker;

    @GetMapping(produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @RateLimit(limit = 30, durationSeconds = 60, keyPrefix = "rate_limit:sync-session-events:")
    SseEmitter subscribe(@RequestHeader("X-Farm-Id") UUID farmId, HttpServletResponse response) {
        UUID userId = service.authorize(farmId);
        response.setHeader("Cache-Control", "no-cache");
        response.setHeader("X-Accel-Buffering", "no");
        return broker.subscribe(userId, farmId);
    }
}
