package com.smartcattle.core_service.domain.cattle.controller;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.domain.cattle.dto.CattleSlotDtos.SlotAssignment;
import com.smartcattle.core_service.domain.cattle.dto.CattleSlotDtos.SlotRequest;
import com.smartcattle.core_service.domain.cattle.service.CattleSlotService;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class CattleSlotController {
    private final CattleSlotService service;

    @PutMapping("/cattle/{id}/slot")
    public ApiResponse<SlotAssignment> change(@RequestHeader(value = "X-Farm-Id", required = false) UUID farm, @PathVariable UUID id,
            @RequestHeader(value = "Idempotency-Key", required = false) String key, @Valid @RequestBody SlotRequest r) {
        return ApiResponse.success("SUCCESS", "Slot changed", service.change(farm, id, key, r));
    }
}
