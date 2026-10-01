package com.smartcattle.core_service.domain.catalog.controller;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.domain.catalog.dto.BarnOverviewDtos.Overview;
import com.smartcattle.core_service.domain.catalog.service.BarnOverviewService;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class BarnOverviewController {
    private final BarnOverviewService service;

    @GetMapping("/barns/overview")
    public ApiResponse<Overview> overview(@RequestHeader(value = "X-Farm-Id", required = false) UUID farm,
            @RequestParam(defaultValue = "14") int days) {
        return ApiResponse.success("SUCCESS", "Barn overview", service.overview(farm, days));
    }
}
