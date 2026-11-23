package com.smartcattle.core_service.domain.reporting.controller;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.domain.reporting.dto.HistoryDtos.Event;
import com.smartcattle.core_service.domain.reporting.service.HistoryService;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

// Contract: docs/api/openapi-core-v1.yaml (GET /cattle/{id}/log, GET /production-batches/{id}/log). Owners only.
@RestController
@RequiredArgsConstructor
public class HistoryController {
    private final HistoryService service;
    @GetMapping("/cattle/{id}/log")
    public ApiResponse<List<Event>> cow(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id) {return ok(service.cow(farm,id));}
    @GetMapping("/production-batches/{id}/log")
    public ApiResponse<List<Event>> lot(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id) {return ok(service.lot(farm,id));}
    private static <T> ApiResponse<T> ok(T data) {return ApiResponse.success("SUCCESS","Operation completed successfully",data);}
}
