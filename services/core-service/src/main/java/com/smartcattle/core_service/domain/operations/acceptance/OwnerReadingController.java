package com.smartcattle.core_service.domain.operations.acceptance;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.domain.operations.acceptance.OwnerReadingDtos.OwnerReadingRequest;
import com.smartcattle.core_service.domain.operations.acceptance.OwnerReadingDtos.OwnerReadingResult;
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

/** Đợt 1c (5.8): Owner self-recorded readings for any active cow (weight, temperature, condition — no photos). */
@RestController
@RequiredArgsConstructor
public class OwnerReadingController {
    private final OwnerReadingService readings;

    @PostMapping("/cattle/{cattleId}/owner-readings")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<OwnerReadingResult> record(
            @RequestHeader(value = "X-Farm-Id", required = false) UUID farm,
            @PathVariable UUID cattleId,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @Valid @RequestBody OwnerReadingRequest body) {
        return ApiResponse.success("SUCCESS", "Owner readings recorded", readings.record(farm, cattleId, key, body));
    }
}
