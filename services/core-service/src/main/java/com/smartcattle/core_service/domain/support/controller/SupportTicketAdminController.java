package com.smartcattle.core_service.domain.support.controller;

import com.smartcattle.core_service.domain.support.service.SupportTicketAdminService;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.Detail;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.Status;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.Summary;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.AdminFilter;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.CloseReason;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.Event;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.Stats;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@PreAuthorize("hasRole('SUPER_ADMIN')")
@RequestMapping("/admin/support-tickets")
public class SupportTicketAdminController {
    private final SupportTicketAdminService service;

    @GetMapping
    @RateLimit(limit = 120, keyPrefix = "support_admin_read:")
    public ApiResponse<PageResponse<Summary>> list(@RequestParam(required = false) UUID farmId,
            @RequestParam(required = false) Status status,
            @RequestParam(required = false) CloseReason closeReason,
            @RequestParam(required = false) Instant closedFrom,
            @RequestParam(required = false) Instant closedTo,
            @RequestParam(required = false) String q,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.success("SUCCESS", "Support tickets", service.list(
                new AdminFilter(farmId, status, closeReason, closedFrom, closedTo, q), page, size));
    }

    @GetMapping("/stats")
    @RateLimit(limit = 60, keyPrefix = "support_admin_stats:")
    public ApiResponse<Stats> stats(@RequestParam(required = false) UUID farmId,
            @RequestParam(required = false) Instant closedFrom,
            @RequestParam(required = false) Instant closedTo) {
        return ApiResponse.success("SUCCESS", "Support ticket stats", service.stats(farmId, closedFrom, closedTo));
    }

    @GetMapping("/{id}/events")
    @RateLimit(limit = 120, keyPrefix = "support_admin_read:")
    public ApiResponse<List<Event>> events(@PathVariable UUID id) {
        return ApiResponse.success("SUCCESS", "Support ticket events", service.events(id));
    }

    @GetMapping("/{id}")
    @RateLimit(limit = 120, keyPrefix = "support_admin_read:")
    public ApiResponse<Detail> get(@PathVariable UUID id) {
        return ApiResponse.success("SUCCESS", "Support ticket", service.get(id));
    }
}
