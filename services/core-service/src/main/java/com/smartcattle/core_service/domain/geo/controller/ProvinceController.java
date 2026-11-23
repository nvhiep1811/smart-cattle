package com.smartcattle.core_service.domain.geo.controller;

import com.smartcattle.core_service.domain.geo.dto.ProvinceDto;
import com.smartcattle.core_service.domain.geo.service.ProvinceService;

import com.smartcattle.core_service.common.ApiResponse;
import java.time.Duration;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class ProvinceController {
    private final ProvinceService service;

    @GetMapping("/provinces")
    public ResponseEntity<ApiResponse<List<ProvinceDto>>> list() {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(Duration.ofDays(1)).cachePublic())
                .body(ApiResponse.success("Provinces retrieved", service.list()));
    }
}
