package com.smartcattle.core_service.domain.operations.work;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.SourceType;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.Plan;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.SourceRef;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.RoundView;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.AvailabilityQuery;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.MemberAvailability;
import com.smartcattle.core_service.common.paging.PageResponse;
import java.time.LocalDateTime;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/work-tasks")
@RequiredArgsConstructor
public class WorkTimeController {
    private final WorkTimeService service;
    private final WorkTaskRequestDecoder decoder;
    private final WorkTimeAvailabilityService availability;

    @GetMapping("/execution-rounds/{id}")
    public ApiResponse<RoundView> round(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id) {
        return ApiResponse.success("SUCCESS","Feeding execution round",service.getRound(farm,id));
    }

    @GetMapping("/availability")
    public ApiResponse<PageResponse<MemberAvailability>> available(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,
            @RequestParam LocalDateTime startsAt,@RequestParam LocalDateTime endsAt,@RequestParam LocalDateTime searchUntil,
            @RequestParam(required=false) UUID membershipId,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size,
            @RequestParam(required=false) SourceType editingSourceType,@RequestParam(required=false) UUID editingSourceId) {
        return ApiResponse.success("SUCCESS","Work availability",availability.availability(farm,new AvailabilityQuery(startsAt,endsAt,searchUntil,membershipId,page,size,editingSourceType,editingSourceId)));
    }

    @PostMapping("/execution-rounds")
    public ApiResponse<RoundView> group(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,
            @RequestHeader(value="Idempotency-Key",required=false) String key,@RequestBody JsonNode body) {
        return ApiResponse.success("SUCCESS","Feeding execution round created",service.createRound(farm,key,decoder.round(body)));
    }

    @PostMapping("/execution-rounds/{id}/split")
    public ApiResponse<RoundView> split(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,
            @RequestHeader(value="Idempotency-Key",required=false) String key,@RequestBody JsonNode body) {
        return ApiResponse.success("SUCCESS","Feeding execution round split",service.splitRound(farm,id,key,decoder.split(body)));
    }

    @PatchMapping("/time-plans/{sourceType}/{sourceId}")
    public ApiResponse<Plan> repair(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,
            @PathVariable SourceType sourceType,@PathVariable UUID sourceId,
            @RequestHeader(value="Idempotency-Key",required=false) String key,@RequestBody JsonNode body) {
        return ApiResponse.success("SUCCESS","Work time plan updated",service.repairTiming(farm,new SourceRef(sourceType,sourceId),key,decoder.timing(body)));
    }
}
