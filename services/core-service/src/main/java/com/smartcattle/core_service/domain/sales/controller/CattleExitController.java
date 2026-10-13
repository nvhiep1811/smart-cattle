package com.smartcattle.core_service.domain.sales.controller;

import com.smartcattle.core_service.domain.sales.service.CattleExitService;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.paging.PageResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import java.util.UUID;
import static com.smartcattle.core_service.domain.sales.dto.CattleExitDtos.*;

@RestController
@RequestMapping("/cattle-exits")
@RequiredArgsConstructor
public class CattleExitController {
    private final CattleExitService service;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<Exit> confirm(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,
            @RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody Request request) {
        return ok(service.confirm(farm,key,request));
    }

    @GetMapping("/{id}")
    public ApiResponse<Exit> get(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id) {
        return ok(service.get(farm,id));
    }

    @GetMapping
    public ApiResponse<PageResponse<Exit>> list(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {
        return ok(service.list(farm,page,size));
    }

    private static <T> ApiResponse<T> ok(T data) {
        return ApiResponse.success("SUCCESS","Operation completed successfully",data);
    }
}
