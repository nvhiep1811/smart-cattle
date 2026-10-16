package com.smartcattle.core_service.domain.support.controller;

import com.smartcattle.core_service.domain.support.service.SupportConversationService;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.support.dto.SupportConversationDtos.Content;
import com.smartcattle.core_service.domain.support.dto.SupportConversationDtos.CreateContent;
import com.smartcattle.core_service.domain.support.dto.SupportConversationDtos.Conversation;
import com.smartcattle.core_service.domain.support.dto.SupportConversationDtos.Message;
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
@RequestMapping("/support-conversations")
public class SupportConversationController {
    private final SupportConversationService service;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @RateLimit(limit = 10, keyPrefix = "support_conversation_create:")
    public ApiResponse<Conversation> create(
            @RequestHeader(value = "X-Farm-Id", required = false) UUID farm,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @Valid @RequestBody CreateContent request) {
        return ApiResponse.success("SUCCESS", "Support conversation created", service.create(farm, key, request));
    }

    @GetMapping
    @RateLimit(limit = 120, keyPrefix = "support_conversation_read:")
    public ApiResponse<PageResponse<Conversation>> list(
            @RequestHeader(value = "X-Farm-Id", required = false) UUID farm,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.success("SUCCESS", "Support conversations", service.list(farm, page, size));
    }

    @GetMapping("/{id}")
    @RateLimit(limit = 120, keyPrefix = "support_conversation_read:")
    public ApiResponse<Conversation> get(
            @RequestHeader(value = "X-Farm-Id", required = false) UUID farm,
            @PathVariable UUID id) {
        return ApiResponse.success("SUCCESS", "Support conversation", service.get(farm, id));
    }

    @PostMapping("/{id}/messages")
    @ResponseStatus(HttpStatus.CREATED)
    @RateLimit(limit = 30, keyPrefix = "support_conversation_message:")
    public ApiResponse<Message> send(
            @PathVariable UUID id,
            @RequestHeader(value = "X-Farm-Id", required = false) UUID farm,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @Valid @RequestBody Content request) {
        return ApiResponse.success("SUCCESS", "Support message recorded", service.send(farm, id, key, request));
    }

    @GetMapping("/{id}/messages")
    @RateLimit(limit = 120, keyPrefix = "support_conversation_messages:")
    public ApiResponse<PageResponse<Message>> messages(
            @PathVariable UUID id,
            @RequestHeader(value = "X-Farm-Id", required = false) UUID farm,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.success("SUCCESS", "Support messages", service.messages(farm, id, page, size));
    }
}
