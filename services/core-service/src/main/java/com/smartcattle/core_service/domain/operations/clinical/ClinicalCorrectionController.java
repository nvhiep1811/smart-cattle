package com.smartcattle.core_service.domain.operations.clinical;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.operations.care.CareDtos.CareRecord;
import com.smartcattle.core_service.domain.operations.clinical.ClinicalRecordDtos.*;
import com.smartcattle.core_service.domain.operations.health.HealthDtos.HealthRecord;
import com.smartcattle.core_service.domain.operations.health.HealthDtos.TreatmentRecord;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationDtos.VaccinationRecord;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class ClinicalCorrectionController {
    private final ClinicalCorrectionService service;

    @PostMapping("/care-records/{id}/corrections")
    @RateLimit(limit=30,keyPrefix="clinical_correction:",actorScoped=true)
    public ApiResponse<CareRecord> care(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,
            @PathVariable UUID id,@RequestHeader("Idempotency-Key") String key,@Valid @RequestBody CareCorrection request) {
        return ApiResponse.success("Clinical record corrected",service.care(farm,id,key,request));
    }
    @PostMapping("/health-records/{id}/corrections")
    @RateLimit(limit=30,keyPrefix="clinical_correction:",actorScoped=true)
    public ApiResponse<HealthRecord> health(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,
            @PathVariable UUID id,@RequestHeader("Idempotency-Key") String key,@Valid @RequestBody HealthCorrection request) {
        return ApiResponse.success("Clinical record corrected",service.health(farm,id,key,request));
    }
    @PostMapping("/treatment-records/{id}/corrections")
    @RateLimit(limit=30,keyPrefix="clinical_correction:",actorScoped=true)
    public ApiResponse<TreatmentRecord> treatment(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,
            @PathVariable UUID id,@RequestHeader("Idempotency-Key") String key,@Valid @RequestBody TreatmentCorrection request) {
        return ApiResponse.success("Clinical record corrected",service.treatment(farm,id,key,request));
    }
    @PostMapping("/vaccination-records/{id}/corrections")
    @RateLimit(limit=30,keyPrefix="clinical_correction:",actorScoped=true)
    public ApiResponse<VaccinationRecord> vaccination(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,
            @PathVariable UUID id,@RequestHeader("Idempotency-Key") String key,@Valid @RequestBody VaccinationCorrection request) {
        return ApiResponse.success("Clinical record corrected",service.vaccination(farm,id,key,request));
    }

    @PostMapping("/{collection:care-records|health-records|treatment-records|vaccination-records}/{id}/void")
    @RateLimit(limit=30,keyPrefix="clinical_void:",actorScoped=true)
    public ApiResponse<VoidResult> voidRecord(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,
            @PathVariable String collection,@PathVariable UUID id,@RequestHeader("Idempotency-Key") String key,
            @Valid @RequestBody VoidRequest request) {
        return ApiResponse.success("Clinical record voided",service.voidRecord(farm,ClinicalRecordKind.fromCollection(collection),id,key,request));
    }
    @GetMapping("/{collection:care-records|health-records|vaccination-records}/{id}/corrections")
    @RateLimit(limit=60,keyPrefix="clinical_history:",actorScoped=true)
    public ApiResponse<PageResponse<Change>> history(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,
            @PathVariable String collection,@PathVariable UUID id,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {
        return ApiResponse.success("Clinical history retrieved",service.changes(farm,ClinicalRecordKind.fromCollection(collection),id,page,size));
    }
}
