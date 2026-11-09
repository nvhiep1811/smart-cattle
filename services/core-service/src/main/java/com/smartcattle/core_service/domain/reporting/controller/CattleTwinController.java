package com.smartcattle.core_service.domain.reporting.controller;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.domain.reporting.dto.CattleTwinDtos.CattleTwin;
import com.smartcattle.core_service.domain.reporting.service.CattleTwinService;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The cow's digital twin page, for owners and field workers of the farm. */
@RestController
@RequestMapping("/cattle")
@RequiredArgsConstructor
public class CattleTwinController {
    private final CattleTwinService service;

    @GetMapping("/{id}/twin")
    public ApiResponse<CattleTwin> twin(@RequestHeader(value = "X-Farm-Id", required = false) UUID farm,
                                        @PathVariable UUID id) {
        return ApiResponse.success("SUCCESS", "Cattle twin", service.twin(farm, id));
    }
}
