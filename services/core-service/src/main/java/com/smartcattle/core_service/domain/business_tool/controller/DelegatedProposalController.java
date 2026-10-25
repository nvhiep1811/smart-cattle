package com.smartcattle.core_service.domain.business_tool.controller;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.Filter;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.View;
import com.smartcattle.core_service.domain.business_tool.service.DelegatedProposalService;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

@RestController @RequiredArgsConstructor @RequestMapping("/farms/{farmId}/delegated-proposals")
public class DelegatedProposalController {
    private final DelegatedProposalService service;
    @GetMapping @RateLimit(limit = 60, actorScoped = true, keyPrefix = "delegated-proposal-read:")
    public ApiResponse<PageResponse<View>> list(@PathVariable UUID farmId, @RequestHeader(value = "X-Farm-Id", required = false) UUID selected,
            @RequestParam(required = false) String status, @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        selector(farmId, selected);
        return ApiResponse.success("SUCCESS", "Delegated proposal metadata", service.list(farmId, new Filter(status, page, size)));
    }
    @GetMapping("/{id}") @RateLimit(limit = 60, actorScoped = true, keyPrefix = "delegated-proposal-read:")
    public ApiResponse<View> get(@PathVariable UUID farmId, @PathVariable UUID id, @RequestHeader(value = "X-Farm-Id", required = false) UUID selected) {
        selector(farmId, selected); return ApiResponse.success("SUCCESS", "Delegated proposal", service.find(farmId, id));
    }
    @PostMapping("/{id}/withdraw") @RateLimit(limit = 20, actorScoped = true, keyPrefix = "delegated-proposal-withdraw:")
    public ApiResponse<View> withdraw(@PathVariable UUID farmId, @PathVariable UUID id, @RequestHeader(value = "X-Farm-Id", required = false) UUID selected,
            @RequestBody(required = false) JsonNode body) {
        selector(farmId, selected);
        if (body != null && !(body.isObject() && body.isEmpty())) throw new AppException(ErrorCode.INVALID_INPUT);
        return ApiResponse.success("SUCCESS", "Delegated proposal withdrawn", service.withdraw(farmId, id));
    }
    private void selector(UUID farm, UUID selected) {
        if (selected != null && !farm.equals(selected)) throw new AppException(ErrorCode.INVALID_INPUT);
    }
}
