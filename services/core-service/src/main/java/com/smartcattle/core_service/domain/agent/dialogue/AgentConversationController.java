package com.smartcattle.core_service.domain.agent.dialogue;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.common.i18n.UiLocale;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.ConversationSummary;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.Conversation;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.Message;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.MessageRequest;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.ConversationTitleRequest;
import jakarta.validation.Valid;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequiredArgsConstructor
@RequestMapping("/agent/conversations")
public class AgentConversationController {
    private final AgentConversationService service;
    private final AgentConversationPresentation presentation;

    @PatchMapping("/{id}/title")
    @RateLimit(limit = 20, keyPrefix = "agent_conversation_title:", actorScoped = true)
    public ApiResponse<ConversationSummary> rename(
            @RequestHeader(value = "X-Farm-Id", required = false) UUID farmId,
            @PathVariable UUID id, @Valid @RequestBody ConversationTitleRequest request) {
        return ApiResponse.success("SUCCESS", "Agent conversation renamed", service.rename(farmId, id, request));
    }

    @GetMapping
    @RateLimit(limit = 60, keyPrefix = "agent_conversation_list:")
    public ApiResponse<PageResponse<ConversationSummary>> list(
            @RequestHeader(value = "X-Farm-Id", required = false) UUID farmId,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size,
            HttpServletRequest request) {
        return ApiResponse.success("SUCCESS", "Agent conversations", presentation.present(service.list(farmId, page, size), request));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @RateLimit(limit = 10, keyPrefix = "agent_conversation_create:")
    public ApiResponse<Conversation> create(@RequestHeader(value = "X-Farm-Id", required = false) UUID farmId,
                                            HttpServletRequest request) {
        return ApiResponse.success("SUCCESS", "Agent conversation created", presentation.present(service.create(farmId), request));
    }

    @GetMapping("/{id}")
    @RateLimit(limit = 60, keyPrefix = "agent_conversation_read:")
    public ApiResponse<Conversation> get(@RequestHeader(value = "X-Farm-Id", required = false) UUID farmId,
                                          @PathVariable UUID id, HttpServletRequest request) {
        var locale = UiLocale.from(request);
        return ApiResponse.success("SUCCESS", "Agent conversation",
                presentation.present(service.get(farmId, id, locale), locale));
    }

    @GetMapping("/{id}/messages")
    @RateLimit(limit = 60, keyPrefix = "agent_conversation_history:", actorScoped = true)
    public ApiResponse<PageResponse<Message>> messages(
            @RequestHeader(value = "X-Farm-Id", required = false) UUID farmId,
            @PathVariable UUID id, @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size, HttpServletRequest request) {
        var locale = UiLocale.from(request);
        PageResponse<Message> history = service.messages(farmId, id, page, size, locale);
        return ApiResponse.success("SUCCESS", "Agent message history", new PageResponse<>(
                history.items().stream().map(presentation::present).toList(), history.page()));
    }

    @PostMapping("/{id}/messages")
    @ResponseStatus(HttpStatus.CREATED)
    @RateLimit(limit = 20, keyPrefix = "agent_conversation_message:", actorScoped = true)
    public ApiResponse<Message> send(@RequestHeader(value = "X-Farm-Id", required = false) UUID farmId,
                                     @PathVariable UUID id, @Valid @RequestBody MessageRequest request,
                                     @RequestHeader("Idempotency-Key") String requestKey,
                                     HttpServletRequest httpRequest) {
        return ApiResponse.success("SUCCESS", "Agent response",
                presentation.present(service.send(farmId, id, request, requestKey, UiLocale.from(httpRequest))));
    }
}
