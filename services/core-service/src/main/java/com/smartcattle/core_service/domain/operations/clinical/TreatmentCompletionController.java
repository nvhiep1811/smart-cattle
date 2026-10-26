package com.smartcattle.core_service.domain.operations.clinical;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.operations.clinical.ClinicalRecordDtos.Change;
import com.smartcattle.core_service.domain.operations.clinical.ClinicalRecordDtos.CompleteTreatment;
import com.smartcattle.core_service.domain.operations.health.HealthDtos.TreatmentRecord;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@RequestMapping("/treatment-records/{id}")
public class TreatmentCompletionController {
    private final TreatmentCompletionService service;

    @PostMapping("/complete")
    @RateLimit(limit=30, keyPrefix="clinical_complete:", actorScoped=true)
    public ApiResponse<TreatmentRecord> complete(@RequestHeader(value="X-Farm-Id", required=false) UUID farm,
            @PathVariable UUID id, @RequestHeader("Idempotency-Key") String key,
            @Valid @RequestBody CompleteTreatment request) {
        return ApiResponse.success("Treatment completed", service.complete(farm, id, key, request));
    }

    @GetMapping("/corrections")
    @RateLimit(limit=60, keyPrefix="clinical_history:", actorScoped=true)
    public ApiResponse<PageResponse<Change>> changes(@RequestHeader(value="X-Farm-Id", required=false) UUID farm,
            @PathVariable UUID id, @RequestParam(defaultValue="0") int page, @RequestParam(defaultValue="20") int size) {
        return ApiResponse.success("Clinical history retrieved", service.changes(farm, id, page, size));
    }
}
