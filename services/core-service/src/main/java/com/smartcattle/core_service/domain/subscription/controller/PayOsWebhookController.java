package com.smartcattle.core_service.domain.subscription.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.domain.subscription.service.PayOsWebhookService;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.payos.enabled", havingValue = "true")
@RequestMapping("/webhooks/payos")
public class PayOsWebhookController {
    private final PayOsWebhookService service;

    @PostMapping
    @RateLimit(limit = 120, durationSeconds = 60, keyPrefix = "rate_limit:payos-webhook:")
    public ResponseEntity<Void> receive(@RequestBody JsonNode payload) {
        service.receive(payload);
        return ResponseEntity.ok().build();
    }
}
