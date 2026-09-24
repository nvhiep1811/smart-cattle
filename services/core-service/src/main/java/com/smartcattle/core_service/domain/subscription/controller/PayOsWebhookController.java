package com.smartcattle.core_service.domain.subscription.controller;

import tools.jackson.databind.JsonNode;
import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.domain.subscription.service.PayOsWebhookService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Slf4j
@RestController
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.payos.enabled", havingValue = "true")
@RequestMapping("/webhooks/payos")
public class PayOsWebhookController {
    private final PayOsWebhookService service;

    @PostMapping
    @RateLimit(limit = 120, durationSeconds = 60, keyPrefix = "rate_limit:payos-webhook:")
    public ResponseEntity<Void> receive(@RequestBody JsonNode payload) {
        var settlement = service.receive(payload);
        log.info("Processed verified payOS webhook: eventId={}, orderId={}, state={}",
                settlement.eventId(), settlement.orderId(), settlement.state());
        return ResponseEntity.ok().build();
    }
}
