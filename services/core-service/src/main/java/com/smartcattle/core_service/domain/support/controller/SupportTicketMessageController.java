package com.smartcattle.core_service.domain.support.controller;

import com.smartcattle.core_service.domain.support.service.SupportTicketWorkflowService;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.support.dto.SupportTicketWorkflowDtos.Message;
import com.smartcattle.core_service.domain.support.dto.SupportTicketWorkflowDtos.Reply;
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
@RequestMapping("/support-tickets/{id}/messages")
public class SupportTicketMessageController {
    private final SupportTicketWorkflowService service;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @RateLimit(limit = 30, keyPrefix = "support_reply:")
    public ApiResponse<Message> reply(@PathVariable UUID id,
            @RequestHeader(value = "X-Farm-Id", required = false) UUID farm,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @Valid @RequestBody Reply request) {
        return ApiResponse.success("SUCCESS", "Support reply recorded", service.replyMember(farm, id, key, request));
    }

    @GetMapping
    @RateLimit(limit = 120, keyPrefix = "support_messages:")
    public ApiResponse<PageResponse<Message>> list(@PathVariable UUID id,
            @RequestHeader(value = "X-Farm-Id", required = false) UUID farm,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.success("SUCCESS", "Support replies", service.messagesMember(farm, id, page, size));
    }
}
