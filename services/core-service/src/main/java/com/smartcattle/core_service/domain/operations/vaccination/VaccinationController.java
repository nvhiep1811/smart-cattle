package com.smartcattle.core_service.domain.operations.vaccination;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationDtos.*;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import java.util.UUID;

@RestController @RequiredArgsConstructor
public class VaccinationController {
    private final VaccinationService service;
    @PostMapping("/vaccination-schedules") @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<VaccinationSchedule> createSchedule(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody ScheduleRequest r) {return ok(service.createSchedule(farm,key,r));}
    @PatchMapping("/vaccination-schedules/{id}")
    public ApiResponse<VaccinationSchedule> patchSchedule(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,@RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody SchedulePatch r) {return ok(service.patchSchedule(farm,id,key,r));}
    @GetMapping("/vaccination-schedules")
    public ApiResponse<PageResponse<VaccinationSchedule>> schedules(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {return ok(service.schedules(farm,page,size));}
    @GetMapping("/vaccination-schedules/{id}")
    public ApiResponse<VaccinationSchedule> schedule(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id) {return ok(service.getSchedule(farm,id));}
    @GetMapping("/vaccination-schedules/{id}/targets")
    public ApiResponse<PageResponse<VaccinationTarget>> targets(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {return ok(service.targets(farm,id,page,size));}
    @PatchMapping("/vaccination-schedules/{id}/targets/{targetId}")
    public ApiResponse<VaccinationTarget> patchTarget(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,@PathVariable UUID targetId,@RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody TargetPatch r) {return ok(service.patchTarget(farm,id,targetId,key,r));}
    @PostMapping("/vaccination-records") @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<VaccinationRecord> createRecord(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody RecordRequest r) {return ok(service.createRecord(farm,key,r));}
    @GetMapping("/vaccination-records")
    public ApiResponse<PageResponse<VaccinationRecord>> records(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {return ok(service.records(farm,page,size));}
    @GetMapping("/vaccination-records/{id}")
    public ApiResponse<VaccinationRecord> record(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id) {return ok(service.getRecord(farm,id));}
    private static <T> ApiResponse<T> ok(T data) {return ApiResponse.success("SUCCESS","Operation completed successfully",data);}
}
