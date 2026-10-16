package com.smartcattle.core_service.domain.communication.controller;

import com.smartcattle.core_service.domain.communication.service.FarmChatService;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.communication.dto.FarmChatDtos.Conversation;
import com.smartcattle.core_service.domain.communication.dto.FarmChatDtos.CreateConversationRequest;
import com.smartcattle.core_service.domain.communication.dto.FarmChatDtos.Member;
import com.smartcattle.core_service.domain.communication.dto.FarmChatDtos.Message;
import com.smartcattle.core_service.domain.communication.dto.FarmChatDtos.MessageRequest;
import jakarta.validation.Valid;
import java.util.List;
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
@RequestMapping("/farm-chat/conversations")
public class FarmChatController {
    private final FarmChatService service;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @RateLimit(limit = 10, keyPrefix = "farm_chat_create:")
    public ApiResponse<Conversation> create(
            @RequestHeader(value = "X-Farm-Id", required = false) UUID farm,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @Valid @RequestBody CreateConversationRequest request) {
        return ApiResponse.success("SUCCESS", "Farm chat conversation created", service.create(farm, key, request));
    }

    @GetMapping
    @RateLimit(limit = 120, keyPrefix = "farm_chat_read:")
    public ApiResponse<PageResponse<Conversation>> list(
            @RequestHeader(value = "X-Farm-Id", required = false) UUID farm,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.success("SUCCESS", "Farm chat conversations", service.list(farm, page, size));
    }

    @GetMapping("/{id}")
    @RateLimit(limit = 120, keyPrefix = "farm_chat_read:")
    public ApiResponse<Conversation> get(
            @RequestHeader(value = "X-Farm-Id", required = false) UUID farm,
            @PathVariable UUID id) {
        return ApiResponse.success("SUCCESS", "Farm chat conversation", service.get(farm, id));
    }

    @GetMapping("/{id}/members")
    @RateLimit(limit = 120, keyPrefix = "farm_chat_read:")
    public ApiResponse<List<Member>> members(
            @RequestHeader(value = "X-Farm-Id", required = false) UUID farm,
            @PathVariable UUID id) {
        return ApiResponse.success("SUCCESS", "Farm chat members", service.members(farm, id));
    }

    @PostMapping("/{id}/messages")
    @ResponseStatus(HttpStatus.CREATED)
    @RateLimit(limit = 60, keyPrefix = "farm_chat_message:")
    public ApiResponse<Message> send(
            @RequestHeader(value = "X-Farm-Id", required = false) UUID farm,
            @PathVariable UUID id,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @Valid @RequestBody MessageRequest request) {
        return ApiResponse.success("SUCCESS", "Farm chat message recorded", service.send(farm, id, key, request));
    }

    @GetMapping("/{id}/messages")
    @RateLimit(limit = 120, keyPrefix = "farm_chat_read:")
    public ApiResponse<PageResponse<Message>> messages(
            @RequestHeader(value = "X-Farm-Id", required = false) UUID farm,
            @PathVariable UUID id,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.success("SUCCESS", "Farm chat messages", service.messages(farm, id, page, size));
    }
}
