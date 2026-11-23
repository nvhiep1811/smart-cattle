package com.smartcattle.core_service.domain.cattle.controller;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.domain.cattle.dto.EarTagDtos.AddRequest;
import com.smartcattle.core_service.domain.cattle.dto.EarTagDtos.Added;
import com.smartcattle.core_service.domain.cattle.dto.EarTagDtos.FellRequest;
import com.smartcattle.core_service.domain.cattle.dto.EarTagDtos.LostRequest;
import com.smartcattle.core_service.domain.cattle.dto.EarTagDtos.Stock;
import com.smartcattle.core_service.domain.cattle.dto.EarTagDtos.Tag;
import com.smartcattle.core_service.domain.cattle.service.EarTagService;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/** Kho thẻ tai: GET for the farm's people, writes for its owner. */
@RestController
@RequiredArgsConstructor
public class EarTagController {
    private final EarTagService tags;

    @GetMapping("/ear-tags")
    public ApiResponse<Stock> list(@RequestHeader(value = "X-Farm-Id", required = false) UUID farm,
            @RequestParam(required = false) String status) {
        return ApiResponse.success("SUCCESS", "Ear tags", tags.list(farm, status));
    }

    @PostMapping("/ear-tags")
    public ApiResponse<Added> add(@RequestHeader(value = "X-Farm-Id", required = false) UUID farm, @Valid @RequestBody AddRequest r) {
        return ApiResponse.success("SUCCESS", "Ear tags added", tags.add(farm, r));
    }

    @PostMapping("/ear-tags/{id}/lost")
    public ApiResponse<Tag> lost(@RequestHeader(value = "X-Farm-Id", required = false) UUID farm, @PathVariable UUID id,
            @Valid @RequestBody LostRequest r) {
        return ApiResponse.success("SUCCESS", "Ear tag written off", tags.lose(farm, id, r.note()));
    }

    @PostMapping("/ear-tags/{id}/fell")
    public ApiResponse<Tag> fell(@RequestHeader(value = "X-Farm-Id", required = false) UUID farm, @PathVariable UUID id,
            @Valid @RequestBody FellRequest r) {
        return ApiResponse.success("SUCCESS", "Ear tag to be put back", tags.fell(farm, id, r.note()));
    }

    @PostMapping("/ear-tags/{id}/retagged")
    public ApiResponse<Tag> retagged(@RequestHeader(value = "X-Farm-Id", required = false) UUID farm, @PathVariable UUID id) {
        return ApiResponse.success("SUCCESS", "Ear tag put back", tags.retagged(farm, id));
    }
}
