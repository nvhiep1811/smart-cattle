package com.smartcattle.core_service.domain.operations.fcr;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.domain.operations.fcr.FcrCloseDtos.Close;
import com.smartcattle.core_service.domain.operations.fcr.FcrCloseDtos.CloseRequest;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class FcrCloseController {
    private final FcrCloseService service;

    /** Owner: close the lot's FCR period [from, to) (again: supersedes the earlier close). */
    @PostMapping("/production-batches/{batchId}/fcr-closes")
    @ResponseStatus(HttpStatus.CREATED)
    @RateLimit(limit = 20, keyPrefix = "fcr_close:", actorScoped = true)
    public ApiResponse<Close> close(@RequestHeader(value = "X-Farm-Id", required = false) UUID farm,
                                    @PathVariable UUID batchId,
                                    @RequestHeader(value = "Idempotency-Key", required = false) String key,
                                    @Valid @RequestBody CloseRequest request) {
        return ApiResponse.success("SUCCESS", "FCR period closed", service.close(farm, batchId, key, request));
    }
}
