package com.smartcattle.core_service.domain.operations.care;
import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.operations.care.CareDtos.*;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import java.util.UUID;
import static com.smartcattle.core_service.domain.operations.shared.OperationsRepository.Table.*;
@RestController @RequiredArgsConstructor
public class CareController {
    private final CareService service;
    @PostMapping("/care-schedules") @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<CareSchedule> createSchedule(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody ScheduleRequest r) {return ok(service.createSchedule(farm,key,r));}
    @PatchMapping("/care-schedules/{id}")
    public ApiResponse<CareSchedule> patchSchedule(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,@RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody SchedulePatch r) {return ok(service.patchSchedule(farm,id,key,r));}
    @GetMapping("/care-schedules")
    public ApiResponse<PageResponse<CareSchedule>> schedules(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {return ok(service.list(farm,page,size,CARE_SCHEDULE,CareSchedule.class));}
    @GetMapping("/care-schedules/{id}")
    public ApiResponse<CareSchedule> schedule(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id) {return ok(service.get(farm,id,CARE_SCHEDULE,CareSchedule.class));}
    @PostMapping("/care-records") @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<CareRecord> createRecord(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody RecordRequest r) {return ok(service.createRecord(farm,key,r));}
    @GetMapping("/care-records")
    public ApiResponse<PageResponse<CareRecord>> records(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {return ok(service.list(farm,page,size,CARE_RECORD,CareRecord.class));}
    @GetMapping("/care-records/{id}")
    public ApiResponse<CareRecord> record(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id) {return ok(service.get(farm,id,CARE_RECORD,CareRecord.class));}
    private static <T> ApiResponse<T> ok(T data) {return ApiResponse.success("SUCCESS","Operation completed successfully",data);}
}
