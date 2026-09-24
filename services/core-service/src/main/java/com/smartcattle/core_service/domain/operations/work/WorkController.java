package com.smartcattle.core_service.domain.operations.work;
import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.operations.work.WorkService.WorkTask;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import java.util.UUID;
import jakarta.validation.Valid;
@RestController @RequestMapping("/work-tasks") @RequiredArgsConstructor
public class WorkController {
    private final WorkService service;
    private final MaterializeService materializer;
    @PostMapping("/materialize")
    public ApiResponse<MaterializeDtos.MaterializeResponse> materialize(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,
            @RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody MaterializeDtos.MaterializeRequest r) {
        return ApiResponse.success("SUCCESS","Work tasks materialized",materializer.materialize(farm,key,r));
    }
    @GetMapping public ApiResponse<PageResponse<WorkTask>> list(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {return ApiResponse.success("SUCCESS","Work tasks",service.list(farm,page,size));}
    @GetMapping("/{id}") public ApiResponse<WorkTask> get(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id) {return ApiResponse.success("SUCCESS","Work task",service.get(farm,id));}
}
