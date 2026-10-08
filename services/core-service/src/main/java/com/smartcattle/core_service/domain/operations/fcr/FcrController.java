package com.smartcattle.core_service.domain.operations.fcr;

import com.smartcattle.core_service.common.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import java.time.LocalDateTime;
import java.util.UUID;

@RestController @RequiredArgsConstructor
public class FcrController {
    private final FcrService service;
    @GetMapping("/production-batches/{batchId}/fcr")
    public ApiResponse<FcrPolicy.Result> get(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,
            @PathVariable UUID batchId,@RequestParam LocalDateTime from,@RequestParam LocalDateTime to) {
        return ApiResponse.success("SUCCESS","FCR assessment completed",service.evaluateOperational(farm,batchId,from,to));
    }
}
