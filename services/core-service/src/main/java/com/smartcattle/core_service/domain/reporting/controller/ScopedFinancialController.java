package com.smartcattle.core_service.domain.reporting.controller;

import com.smartcattle.core_service.domain.reporting.service.ScopedFinancialService;

import com.smartcattle.core_service.common.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;
import java.time.LocalDate;
import java.util.UUID;
import static com.smartcattle.core_service.domain.reporting.dto.ScopedFinancialDtos.*;

@RestController
@RequestMapping("/reports")
@RequiredArgsConstructor
public class ScopedFinancialController {
    private final ScopedFinancialService service;
    @GetMapping("/cattle/{id}/financial")
    public ApiResponse<Report> cattle(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,
            @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate to) {
        return ok(service.report(farm,Scope.CATTLE,id,from,to));
    }
    @GetMapping("/production-batches/{id}/financial")
    public ApiResponse<Report> batch(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,
            @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate to) {
        return ok(service.report(farm,Scope.PRODUCTION_BATCH,id,from,to));
    }
    private static <T> ApiResponse<T> ok(T data) {return ApiResponse.success("SUCCESS","Operation completed successfully",data);}
}
