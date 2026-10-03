package com.smartcattle.core_service.domain.catalog.controller;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.domain.catalog.dto.BarnSlotDtos.BarnSlots;
import com.smartcattle.core_service.domain.catalog.dto.BarnSlotDtos.SlotAssignment;
import com.smartcattle.core_service.domain.catalog.dto.BarnSlotDtos.SlotRequest;
import com.smartcattle.core_service.domain.catalog.service.BarnSlotService;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class BarnSlotController {
    private final BarnSlotService service;

    @GetMapping("/barns/{id}/slots")
    public ApiResponse<BarnSlots> slots(@RequestHeader(value = "X-Farm-Id", required = false) UUID farm, @PathVariable UUID id) {
        return ApiResponse.success("SUCCESS", "Barn slots", service.slots(farm, id));
    }

    @PutMapping("/cattle/{id}/slot")
    public ApiResponse<SlotAssignment> change(@RequestHeader(value = "X-Farm-Id", required = false) UUID farm, @PathVariable UUID id,
            @RequestHeader(value = "Idempotency-Key", required = false) String key, @Valid @RequestBody SlotRequest r) {
        return ApiResponse.success("SUCCESS", "Slot changed", service.change(farm, id, key, r));
    }
}
