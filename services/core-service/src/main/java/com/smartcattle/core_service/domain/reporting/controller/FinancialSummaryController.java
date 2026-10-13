package com.smartcattle.core_service.domain.reporting.controller;

import com.smartcattle.core_service.domain.reporting.service.FinancialSummaryService;

import com.smartcattle.core_service.common.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;
import java.time.LocalDate;
import java.util.UUID;
import static com.smartcattle.core_service.domain.reporting.dto.FinancialSummaryDtos.*;

@RestController
@RequestMapping("/reports")
@RequiredArgsConstructor
public class FinancialSummaryController {
    private final FinancialSummaryService service;

    @GetMapping("/summary")
    public ApiResponse<Summary> summary(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,
            @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate to) {
        return ApiResponse.success("SUCCESS","Operation completed successfully",service.summary(farm,from,to));
    }
}
