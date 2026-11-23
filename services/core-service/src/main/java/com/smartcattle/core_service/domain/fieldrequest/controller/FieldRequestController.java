package com.smartcattle.core_service.domain.fieldrequest.controller;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.fieldrequest.dto.FieldRequestDtos.AssignRequest;
import com.smartcattle.core_service.domain.fieldrequest.dto.FieldRequestDtos.CreateRequest;
import com.smartcattle.core_service.domain.fieldrequest.dto.FieldRequestDtos.CloseRequest;
import com.smartcattle.core_service.domain.fieldrequest.dto.FieldRequestDtos.FieldRequestView;
import com.smartcattle.core_service.domain.fieldrequest.dto.FieldRequestDtos.Filter;
import com.smartcattle.core_service.domain.fieldrequest.dto.FieldRequestDtos.NoteRequest;
import com.smartcattle.core_service.domain.fieldrequest.dto.FieldRequestDtos.RecordRequest;
import com.smartcattle.core_service.domain.fieldrequest.dto.FieldRequestDtos.RejectRequest;
import com.smartcattle.core_service.domain.fieldrequest.dto.FieldRequestDtos.Status;
import com.smartcattle.core_service.domain.fieldrequest.dto.FieldRequestDtos.Type;
import com.smartcattle.core_service.domain.fieldrequest.dto.FieldRequestDtos.VersionRequest;
import com.smartcattle.core_service.domain.fieldrequest.service.FieldRequestService;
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

import java.util.UUID;

@RestController
@RequiredArgsConstructor
@RequestMapping("/field-requests")
public class FieldRequestController {
    private final FieldRequestService service;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @RateLimit(limit = 30, keyPrefix = "field_request_create:")
    public ApiResponse<FieldRequestView> create(@RequestHeader(value = "X-Farm-Id", required = false) UUID farm,
            @RequestHeader(value = "Idempotency-Key", required = false) String key, @RequestBody CreateRequest request) {
        return ApiResponse.success("SUCCESS", "Field request sent", service.create(farm, key, request));
    }

    @GetMapping
    public ApiResponse<PageResponse<FieldRequestView>> list(@RequestHeader(value = "X-Farm-Id", required = false) UUID farm,
            @RequestParam(required = false) Status status, @RequestParam(required = false) Type type,
            @RequestParam(defaultValue = "false") boolean mine,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.success("SUCCESS", "Field requests", service.list(farm, new Filter(status, type, mine), page, size));
    }

    @GetMapping("/{id}")
    public ApiResponse<FieldRequestView> get(@RequestHeader(value = "X-Farm-Id", required = false) UUID farm, @PathVariable UUID id) {
        return ApiResponse.success("SUCCESS", "Field request", service.get(farm, id));
    }

    @PostMapping("/{id}/assign")
    public ApiResponse<FieldRequestView> assign(@RequestHeader(value = "X-Farm-Id", required = false) UUID farm, @PathVariable UUID id,
            @RequestHeader(value = "Idempotency-Key", required = false) String key, @RequestBody AssignRequest request) {
        return ApiResponse.success("SUCCESS", "Field request assigned", service.assign(farm, id, key, request));
    }

    @PostMapping("/{id}/record")
    public ApiResponse<FieldRequestView> record(@RequestHeader(value = "X-Farm-Id", required = false) UUID farm, @PathVariable UUID id,
            @RequestHeader(value = "Idempotency-Key", required = false) String key, @RequestBody RecordRequest request) {
        return ApiResponse.success("SUCCESS", "Field request recorded", service.record(farm, id, key, request));
    }

    @PostMapping("/{id}/order")
    public ApiResponse<FieldRequestView> order(@RequestHeader(value = "X-Farm-Id", required = false) UUID farm, @PathVariable UUID id,
            @RequestHeader(value = "Idempotency-Key", required = false) String key, @RequestBody NoteRequest request) {
        return ApiResponse.success("SUCCESS", "Supply request acknowledged", service.order(farm, id, key, request));
    }

    @PostMapping("/{id}/reject")
    public ApiResponse<FieldRequestView> reject(@RequestHeader(value = "X-Farm-Id", required = false) UUID farm, @PathVariable UUID id,
            @RequestHeader(value = "Idempotency-Key", required = false) String key, @RequestBody RejectRequest request) {
        return ApiResponse.success("SUCCESS", "Field request rejected", service.reject(farm, id, key, request));
    }

    @PostMapping("/{id}/close")
    @RateLimit(limit = 30, keyPrefix = "field_request_close:")
    public ApiResponse<FieldRequestView> close(@RequestHeader(value = "X-Farm-Id", required = false) UUID farm, @PathVariable UUID id,
            @RequestHeader(value = "Idempotency-Key", required = false) String key, @RequestBody CloseRequest request) {
        return ApiResponse.success("SUCCESS", "Field request closed", service.close(farm, id, key, request));
    }

    @PostMapping("/{id}/cancel")
    public ApiResponse<FieldRequestView> cancel(@RequestHeader(value = "X-Farm-Id", required = false) UUID farm, @PathVariable UUID id,
            @RequestHeader(value = "Idempotency-Key", required = false) String key, @RequestBody VersionRequest request) {
        return ApiResponse.success("SUCCESS", "Field request cancelled", service.cancel(farm, id, key, request));
    }
}
