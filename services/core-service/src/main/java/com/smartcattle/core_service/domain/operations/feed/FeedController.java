package com.smartcattle.core_service.domain.operations.feed;
import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.*;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import java.util.UUID;
@RestController @RequiredArgsConstructor
public class FeedController {
    private final FeedService service;
    @PostMapping("/feed-types") @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<FeedType> createType(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody TypeRequest r) {return ok(service.createType(farm,key,r));}
    @PatchMapping("/feed-types/{id}")
    public ApiResponse<FeedType> patchType(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,@RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody TypePatch r) {return ok(service.patchType(farm,id,key,r));}
    @PostMapping("/feed-types/{id}/reprice-logs")
    @RateLimit(limit=15,keyPrefix="feed_reprice_logs:",actorScoped=true)
    public ApiResponse<RepriceLogsResponse> repriceLogs(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,@RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody RepriceLogsRequest r) {return ok(service.repriceLogs(farm,id,key,r));}
    @GetMapping("/feed-types")
    public ApiResponse<PageResponse<FeedType>> types(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {return ok(service.types(farm,page,size));}
    @GetMapping("/feed-types/{id}")
    public ApiResponse<FeedType> type(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id) {return ok(service.getType(farm,id));}
    @PostMapping("/feeding-schedules") @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<FeedSchedule> createSchedule(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody ScheduleRequest r) {return ok(service.createSchedule(farm,key,r));}
    @PatchMapping("/feeding-schedules/{id}")
    public ApiResponse<FeedSchedule> patchSchedule(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,@RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody SchedulePatch r) {return ok(service.patchSchedule(farm,id,key,r));}
    @GetMapping("/feeding-schedules")
    public ApiResponse<PageResponse<FeedSchedule>> schedules(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {return ok(service.schedules(farm,page,size));}
    @GetMapping("/feeding-schedules/{id}")
    public ApiResponse<FeedSchedule> schedule(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id) {return ok(service.getSchedule(farm,id));}
    @PostMapping("/daily-feed-logs") @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<FeedLog> createLog(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody LogRequest r) {return ok(service.createLog(farm,key,r));}
    @PostMapping("/daily-feed-logs/{id}/void")
    public ApiResponse<FeedLog> voidLog(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,@RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody VoidRequest r) {return ok(service.voidLog(farm,id,key,r));}
    @PostMapping("/daily-feed-logs/{id}/replace") @ResponseStatus(HttpStatus.CREATED)
    @RateLimit(limit=30,keyPrefix="feed_log_replace:")
    public ApiResponse<FeedLog> replaceLog(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,@RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody ReplaceRequest r) {return ok(service.replaceLog(farm,id,key,r));}
    @GetMapping("/daily-feed-logs")
    public ApiResponse<PageResponse<FeedLog>> logs(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {return ok(service.logs(farm,page,size));}
    @GetMapping("/daily-feed-logs/{id}")
    public ApiResponse<FeedLog> log(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id) {return ok(service.getLog(farm,id));}
    private static <T> ApiResponse<T> ok(T data) {return ApiResponse.success("SUCCESS","Operation completed successfully",data);}
}
