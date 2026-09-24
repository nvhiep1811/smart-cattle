package com.smartcattle.core_service.domain.farm.controller;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.farm.dto.FarmDto;
import com.smartcattle.core_service.domain.farm.service.FarmListingService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
public class FarmListingController {
    private final FarmListingService service;
    @GetMapping("/farms")
    public ApiResponse<PageResponse<FarmDto>> list(@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {
        return ApiResponse.success("SUCCESS","Permitted farms retrieved",service.list(page,size));
    }
}
