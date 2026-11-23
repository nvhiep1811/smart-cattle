package com.smartcattle.core_service.domain.reporting.controller;

import com.smartcattle.core_service.domain.reporting.service.HerdReportService;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.domain.reporting.dto.HerdReportDtos.Report;
import lombok.RequiredArgsConstructor;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/reports")
@RequiredArgsConstructor
public class HerdReportController {
    private final HerdReportService service;

    @GetMapping("/herd")
    public ApiResponse<Report> report(
            @RequestHeader(value = "X-Farm-Id", required = false) UUID farm,
            @RequestParam MultiValueMap<String, String> query) {
        ReportQueryParser.requireNoParameters(query);
        return ApiResponse.success("SUCCESS", "Operation completed successfully", service.report(farm));
    }
}
