package com.smartcattle.core_service.domain.sales.controller;

import com.smartcattle.core_service.domain.sales.service.SaleTransactionService;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.paging.PageResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import java.util.UUID;
import static com.smartcattle.core_service.domain.sales.dto.SaleTransactionDtos.*;

@RestController @RequestMapping("/sale-transactions") @RequiredArgsConstructor
public class SaleTransactionController {
    private final SaleTransactionService service;
    @PostMapping("/preview") @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<Preview> preview(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,
            @RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody PreviewRequest r) {return ok(service.preview(farm,key,r));}
    @PostMapping("/confirm") @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<Sale> confirm(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,
            @RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody ConfirmRequest r) {return ok(service.confirm(farm,key,r));}
    @GetMapping
    public ApiResponse<PageResponse<Sale>> list(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {return ok(service.list(farm,page,size));}
    @GetMapping("/{id}")
    public ApiResponse<Sale> get(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id) {return ok(service.get(farm,id));}
    private static <T> ApiResponse<T> ok(T data) {return ApiResponse.success("SUCCESS","Operation completed successfully",data);}
}
