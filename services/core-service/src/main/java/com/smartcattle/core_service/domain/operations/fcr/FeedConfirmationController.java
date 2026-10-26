package com.smartcattle.core_service.domain.operations.fcr;

import com.smartcattle.core_service.common.ApiResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import java.util.UUID;
import static com.smartcattle.core_service.domain.operations.fcr.FeedConfirmationDtos.*;

@RestController @RequiredArgsConstructor
public class FeedConfirmationController {
    private final FeedConfirmationService service;
    @PostMapping("/production-batches/{batchId}/feed-completeness-confirmations")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<Confirmation> confirm(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,
            @PathVariable UUID batchId,@RequestHeader(value="Idempotency-Key",required=false) String key,
            @Valid @RequestBody Request request) {
        return ApiResponse.success("SUCCESS","Feed completeness confirmation recorded",service.confirm(farm,batchId,key,request));
    }
}
