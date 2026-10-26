package com.smartcattle.core_service.domain.reporting.controller;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.domain.reporting.dto.BarnSlotDtos.BarnSlots;
import com.smartcattle.core_service.domain.reporting.service.BarnSlotReadService;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class BarnSlotController {
    private final BarnSlotReadService service;

    @GetMapping("/barns/{id}/slots")
    public ApiResponse<BarnSlots> slots(@RequestHeader(value = "X-Farm-Id", required = false) UUID farm, @PathVariable UUID id) {
        return ApiResponse.success("SUCCESS", "Barn slots", service.slots(farm, id));
    }
}
