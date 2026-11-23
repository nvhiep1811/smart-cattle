package com.smartcattle.core_service.domain.reporting.controller;

import com.smartcattle.core_service.domain.reporting.service.FinancialDetailService;

import com.smartcattle.core_service.common.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;
import java.time.LocalDate;
import java.util.UUID;
import static com.smartcattle.core_service.domain.reporting.dto.FinancialDetailDtos.*;

@RestController
@RequestMapping("/reports")
@RequiredArgsConstructor
public class FinancialDetailController {
    private final FinancialDetailService service;

    @GetMapping("/expenses")
    public ApiResponse<Expenses> expenses(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,
            @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {
        return ApiResponse.success("SUCCESS","Operation completed successfully",service.expenses(farm,from,to,page,size));
    }
    @GetMapping("/sales")
    public ApiResponse<Sales> sales(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,
            @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {
        return ApiResponse.success("SUCCESS","Operation completed successfully",service.sales(farm,from,to,page,size));
    }
}
