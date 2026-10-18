package com.smartcattle.core_service.domain.ai_settings.controller;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.ai_settings.dto.FarmAiDtos.*;
import com.smartcattle.core_service.domain.ai_settings.service.FarmAiSettingsService;
import com.smartcattle.core_service.integration.ai.gateway.AiGatewayDtos.Provider;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController @RequiredArgsConstructor
@RequestMapping("/farms/{farmId}")
public class FarmAiSettingsController {
    private final FarmAiSettingsService service;
    private void selector(UUID farm, UUID selected) { if (selected != null && !farm.equals(selected)) throw new AppException(ErrorCode.INVALID_INPUT); }
    private void fields(Map<String, Object> body, Set<String> allowed) {
        if (body == null || body.isEmpty() || !allowed.containsAll(body.keySet())) throw new AppException(ErrorCode.INVALID_INPUT);
    }
    private long revision(Object value) {
        if (!(value instanceof Integer || value instanceof Long) || ((Number) value).longValue() < 0) throw new AppException(ErrorCode.INVALID_INPUT);
        return ((Number) value).longValue();
    }
    @GetMapping("/ai-settings") @RateLimit(limit=30, actorScoped=true, keyPrefix="farm-ai-settings:")
    public ApiResponse<Settings> get(@PathVariable UUID farmId, @RequestHeader(value="X-Farm-Id",required=false) UUID selected) {
        selector(farmId, selected); return ApiResponse.success("SUCCESS", "AI settings retrieved", service.get(farmId));
    }
    @PutMapping("/ai-settings") @RateLimit(limit=10, actorScoped=true, keyPrefix="farm-ai-settings:")
    public ApiResponse<Settings> change(@PathVariable UUID farmId, @RequestHeader(value="X-Farm-Id",required=false) UUID selected,
                                       @RequestBody Map<String, Object> body) {
        selector(farmId, selected); fields(body, Set.of("mode", "expectedRevision", "platformFallbackConsent"));
        if (!(body.get("mode") instanceof String mode) || body.containsKey("platformFallbackConsent") && !(body.get("platformFallbackConsent") instanceof Boolean))
            throw new AppException(ErrorCode.INVALID_INPUT);
        Mode parsed;
        try { parsed = Mode.valueOf(mode); } catch (IllegalArgumentException invalid) { throw new AppException(ErrorCode.INVALID_INPUT); }
        return ApiResponse.success("SUCCESS", "AI settings updated", service.change(farmId,
                new PolicyChange(parsed, revision(body.get("expectedRevision")), Boolean.TRUE.equals(body.get("platformFallbackConsent")))));
    }
    @PutMapping("/ai-provider-keys/{provider}") @RateLimit(limit=10, actorScoped=true, keyPrefix="farm-ai-keys:")
    public ApiResponse<CredentialMetadata> save(@PathVariable UUID farmId, @PathVariable Provider provider,
            @RequestHeader(value="X-Farm-Id",required=false) UUID selected, @RequestBody Map<String, Object> body) {
        selector(farmId, selected); fields(body, Set.of("key", "expectedRevision"));
        if (!(body.get("key") instanceof String key)) throw new AppException(ErrorCode.INVALID_INPUT);
        return ApiResponse.success("SUCCESS", "AI credential saved", service.saveKey(farmId, provider, new KeyChange(key, revision(body.get("expectedRevision")))));
    }
    @DeleteMapping("/ai-provider-keys/{provider}") @RateLimit(limit=10, actorScoped=true, keyPrefix="farm-ai-keys:")
    public ApiResponse<CredentialMetadata> revoke(@PathVariable UUID farmId, @PathVariable Provider provider,
            @RequestHeader(value="X-Farm-Id",required=false) UUID selected, @RequestParam long expectedRevision) {
        selector(farmId, selected);
        return ApiResponse.success("SUCCESS", "AI credential revoked", service.revokeKey(farmId, provider, expectedRevision));
    }
}
