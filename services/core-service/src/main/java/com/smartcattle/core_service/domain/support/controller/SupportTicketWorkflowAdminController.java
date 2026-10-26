package com.smartcattle.core_service.domain.support.controller;

import com.smartcattle.core_service.domain.support.service.SupportTicketWorkflowService;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.Detail;
import com.smartcattle.core_service.domain.support.dto.SupportTicketWorkflowDtos.Assign;
import com.smartcattle.core_service.domain.support.dto.SupportTicketWorkflowDtos.ChangeStatus;
import com.smartcattle.core_service.domain.support.dto.SupportTicketWorkflowDtos.Classification;
import com.smartcattle.core_service.domain.support.dto.SupportTicketWorkflowDtos.Message;
import com.smartcattle.core_service.domain.support.dto.SupportTicketWorkflowDtos.Reply;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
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
@PreAuthorize("hasRole('SUPER_ADMIN')")
@RequestMapping("/admin/support-tickets/{id}")
public class SupportTicketWorkflowAdminController {
    private final SupportTicketWorkflowService service;

    @PostMapping("/messages")
    @ResponseStatus(HttpStatus.CREATED)
    @RateLimit(limit = 30, keyPrefix = "support_admin_reply:")
    public ApiResponse<Message> reply(@PathVariable UUID id,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @Valid @RequestBody Reply request) {
        return ApiResponse.success("SUCCESS", "Support reply recorded", service.replyAdmin(id, key, request));
    }

    @GetMapping("/messages")
    @RateLimit(limit = 120, keyPrefix = "support_admin_messages:")
    public ApiResponse<PageResponse<Message>> list(@PathVariable UUID id,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.success("SUCCESS", "Support replies", service.messagesAdmin(id, page, size));
    }

    @PatchMapping("/status")
    @RateLimit(limit = 30, keyPrefix = "support_status:")
    public ApiResponse<Detail> status(@PathVariable UUID id, @Valid @RequestBody ChangeStatus request) {
        return ApiResponse.success("SUCCESS", "Support ticket status updated", service.changeStatus(id, request));
    }

    @PatchMapping("/assignment")
    @RateLimit(limit = 30, keyPrefix = "support_assignment:")
    public ApiResponse<Detail> assign(@PathVariable UUID id, @Valid @RequestBody Assign request) {
        return ApiResponse.success("SUCCESS", "Support ticket assigned", service.assign(id, request));
    }

    @PatchMapping("/classification")
    @RateLimit(limit = 30, keyPrefix = "support_classification:")
    public ApiResponse<Detail> classify(@PathVariable UUID id, @Valid @RequestBody Classification request) {
        return ApiResponse.success("SUCCESS", "Support ticket classification updated", service.classify(id, request));
    }
}
