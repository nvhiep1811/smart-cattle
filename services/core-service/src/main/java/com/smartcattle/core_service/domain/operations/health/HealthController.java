package com.smartcattle.core_service.domain.operations.health;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.operations.health.HealthDtos.*;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import java.util.UUID;
import static com.smartcattle.core_service.domain.operations.shared.OperationsRepository.Table.*;

@RestController @RequiredArgsConstructor
public class HealthController {
    private final HealthService service;
    @PostMapping("/medications") @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<Medication> createMedication(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody MedicationRequest r) {return ok(service.createMedication(farm,key,r));}
    @PatchMapping("/medications/{id}")
    public ApiResponse<Medication> patchMedication(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,@RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody MedicationPatch r) {return ok(service.patchMedication(farm,id,key,r));}
    @GetMapping("/medications")
    public ApiResponse<PageResponse<Medication>> medications(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {return ok(service.list(farm,page,size,MEDICATION,Medication.class));}
    @GetMapping("/medications/{id}")
    public ApiResponse<Medication> medication(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id) {return ok(service.get(farm,id,MEDICATION,Medication.class));}
    @PostMapping("/health-records") @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<HealthRecord> createHealth(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody HealthRequest r) {return ok(service.createHealth(farm,key,r));}
    @GetMapping("/health-records")
    public ApiResponse<PageResponse<HealthRecord>> healthRecords(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {return ok(service.list(farm,page,size,HEALTH_RECORD,HealthRecord.class));}
    @GetMapping("/health-records/{id}")
    public ApiResponse<HealthRecord> healthRecord(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id) {return ok(service.get(farm,id,HEALTH_RECORD,HealthRecord.class));}
    @PostMapping("/treatment-records") @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<TreatmentRecord> createTreatment(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody TreatmentRequest r) {return ok(service.createTreatment(farm,key,r));}
    @GetMapping("/treatment-records")
    public ApiResponse<PageResponse<TreatmentRecord>> treatments(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {return ok(service.list(farm,page,size,TREATMENT_RECORD,TreatmentRecord.class));}
    @GetMapping("/treatment-records/{id}")
    public ApiResponse<TreatmentRecord> treatment(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id) {return ok(service.get(farm,id,TREATMENT_RECORD,TreatmentRecord.class));}
    private static <T> ApiResponse<T> ok(T data) {return ApiResponse.success("SUCCESS","Operation completed successfully",data);}
}
