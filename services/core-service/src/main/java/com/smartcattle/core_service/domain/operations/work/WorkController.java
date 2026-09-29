package com.smartcattle.core_service.domain.operations.work;
import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.operations.work.WorkService.WorkTask;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import java.util.UUID;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import tools.jackson.databind.JsonNode;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.Filter;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.Status;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.SourceType;
import java.time.LocalDateTime;
@RestController @RequestMapping("/work-tasks") @RequiredArgsConstructor
public class WorkController {
    private final WorkService service;
    private final MaterializeService materializer;
    private final WorkTaskLifecycleService lifecycle;
    private final WorkTaskRequestDecoder decoder;
    @PostMapping
    public ResponseEntity<ApiResponse<WorkTask>> create(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,
            @RequestHeader(value="Idempotency-Key",required=false) String key,@RequestBody JsonNode body) {
        return ResponseEntity.status(201).body(ApiResponse.success("SUCCESS","Work task created",lifecycle.create(farm,key,decoder.create(body))));
    }
    @PatchMapping("/{id}")
    public ApiResponse<WorkTask> patch(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,
            @RequestHeader(value="Idempotency-Key",required=false) String key,@RequestBody JsonNode body) {
        return ApiResponse.success("SUCCESS","Work task updated",lifecycle.patch(farm,id,key,decoder.patch(body)));
    }
    @PostMapping("/{id}/start")
    public ApiResponse<WorkTask> start(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,
            @RequestHeader(value="Idempotency-Key",required=false) String key,@RequestBody JsonNode body) {
        return ApiResponse.success("SUCCESS","Work task started",lifecycle.start(farm,id,key,decoder.start(body)));
    }
    @PatchMapping("/{id}/progress")
    public ApiResponse<WorkTask> progress(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,
            @RequestHeader(value="Idempotency-Key",required=false) String key,@RequestBody JsonNode body) {
        return ApiResponse.success("SUCCESS","Work task progress updated",lifecycle.progress(farm,id,key,decoder.progress(body)));
    }
    @PostMapping("/{id}/complete")
    public ApiResponse<WorkTask> complete(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,
            @RequestHeader(value="Idempotency-Key",required=false) String key,@RequestBody JsonNode body) {
        return ApiResponse.success("SUCCESS","Work task completed",lifecycle.complete(farm,id,key,decoder.complete(body)));
    }
    @PostMapping("/{id}/cancel")
    public ApiResponse<WorkTask> cancel(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,
            @RequestHeader(value="Idempotency-Key",required=false) String key,@RequestBody JsonNode body) {
        return ApiResponse.success("SUCCESS","Work task cancelled",lifecycle.cancel(farm,id,key,decoder.cancel(body)));
    }
    @PostMapping("/materialize")
    public ApiResponse<MaterializeDtos.MaterializeResponse> materialize(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,
            @RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody MaterializeDtos.MaterializeRequest r) {
        return ApiResponse.success("SUCCESS","Work tasks materialized",materializer.materialize(farm,key,r));
    }
    @GetMapping public ApiResponse<PageResponse<WorkTask>> list(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size,
            @RequestParam(required=false) Status status,@RequestParam(required=false) SourceType sourceType,
            @RequestParam(required=false) UUID assignedMembershipId,@RequestParam(required=false) LocalDateTime from,
            @RequestParam(required=false) LocalDateTime to) {
        return ApiResponse.success("SUCCESS","Work tasks",service.list(farm,page,size,new Filter(status,sourceType,assignedMembershipId,from,to)));
    }
    @GetMapping("/{id}") public ApiResponse<WorkTask> get(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id) {return ApiResponse.success("SUCCESS","Work task",service.get(farm,id));}
}
