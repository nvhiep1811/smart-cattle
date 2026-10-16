package com.smartcattle.core_service.domain.support.controller;

import com.smartcattle.core_service.domain.support.service.SupportTicketService;
import com.smartcattle.core_service.domain.support.service.SupportTicketWorkflowService;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.CreateRequest;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.Detail;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.Status;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.Summary;
import com.smartcattle.core_service.domain.support.dto.SupportTicketWorkflowDtos.Accept;
import com.smartcattle.core_service.domain.support.dto.SupportTicketWorkflowDtos.Reopen;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.Quota;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@RequestMapping("/support-tickets")
public class SupportTicketController {
    private final SupportTicketService service;
    private final SupportTicketWorkflowService workflow;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @RateLimit(limit = 10, keyPrefix = "support_create:")
    public ApiResponse<Detail> create(@RequestHeader(value = "X-Farm-Id", required = false) UUID farm,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @Valid @RequestBody CreateRequest request) {
        return ApiResponse.success("SUCCESS", "Support ticket created", service.create(farm, key, request));
    }

    @GetMapping
    @RateLimit(limit = 120, keyPrefix = "support_read:")
    public ApiResponse<PageResponse<Summary>> list(@RequestHeader(value = "X-Farm-Id", required = false) UUID farm,
            @RequestParam(required = false) Status status,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.success("SUCCESS", "Support tickets", service.list(farm, status, page, size));
    }

    @GetMapping("/quota")
    @RateLimit(limit = 120, keyPrefix = "support_read:")
    public ApiResponse<Quota> quota(@RequestHeader(value = "X-Farm-Id", required = false) UUID farm) {
        return ApiResponse.success("SUCCESS", "Support ticket quota", service.quota(farm));
    }

    @GetMapping("/{id}")
    @RateLimit(limit = 120, keyPrefix = "support_read:")
    public ApiResponse<Detail> get(@RequestHeader(value = "X-Farm-Id", required = false) UUID farm, @PathVariable UUID id) {
        return ApiResponse.success("SUCCESS", "Support ticket", service.get(farm, id));
    }

    @PostMapping("/{id}/accept")
    @RateLimit(limit = 30, keyPrefix = "support_decision:")
    public ApiResponse<Detail> accept(@RequestHeader(value = "X-Farm-Id", required = false) UUID farm,
            @PathVariable UUID id, @Valid @RequestBody Accept request) {
        return ApiResponse.success("SUCCESS", "Support ticket closed", workflow.acceptMember(farm, id, request));
    }

    @PostMapping("/{id}/reopen")
    @RateLimit(limit = 30, keyPrefix = "support_decision:")
    public ApiResponse<Detail> reopen(@RequestHeader(value = "X-Farm-Id", required = false) UUID farm,
            @PathVariable UUID id, @Valid @RequestBody Reopen request) {
        return ApiResponse.success("SUCCESS", "Support ticket reopened", workflow.reopenMember(farm, id, request));
    }
}
