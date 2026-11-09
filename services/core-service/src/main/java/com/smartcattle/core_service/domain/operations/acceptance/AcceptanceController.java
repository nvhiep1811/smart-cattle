package com.smartcattle.core_service.domain.operations.acceptance;

import com.smartcattle.core_service.common.i18n.Languages;
import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.EvidenceRequest;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.BlockedRequest;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.HandInRequest;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.PhotoRequest;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.StepPhotos;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.ReviewItem;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.ReviewRequest;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.SelfReportRequest;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.Spec;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.SpecRequest;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.Target;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.TargetRecord;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.TargetsRequest;
import com.smartcattle.core_service.domain.operations.acceptance.TaskTaxonomy.Catalog;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController @RequiredArgsConstructor
public class AcceptanceController {
    private final AcceptanceService service;
    private final TaskReviewService reviews;
    private final TaskPhotoService photos;
    private final SelfReportService selfReports;
    private final TaskTargetService targets;
    @GetMapping("/task-types")
    public ApiResponse<Catalog> types(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,
            @RequestHeader(value="Accept-Language",required=false) String language) {
        return ok(service.catalog(farm, Languages.match(language, Languages.SOURCE)));
    }
    @GetMapping("/work-task-specs")
    public ApiResponse<List<Spec>> specs(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@RequestParam List<UUID> taskIds) {return ok(service.specs(farm,taskIds));}
    @PutMapping("/work-tasks/{id}/spec")
    public ApiResponse<Spec> put(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,@Valid @RequestBody SpecRequest r) {return ok(service.put(farm,id,r));}
    @PostMapping("/work-tasks/{id}/evidence")
    public ApiResponse<Spec> evidence(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,@Valid @RequestBody EvidenceRequest r) {return ok(service.submit(farm,id,r));}
    @PostMapping("/work-tasks/{id}/hand-in")
    public ApiResponse<Spec> handIn(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,
            @Valid @RequestBody(required=false) HandInRequest r) {return ok(reviews.handIn(farm,id,r==null?null:r.note()));}
    @PostMapping("/work-tasks/{id}/review")
    public ApiResponse<Spec> review(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,@Valid @RequestBody ReviewRequest r) {return ok(reviews.review(farm,id,r));}
    @PostMapping("/work-tasks/{id}/blocked")
    public ApiResponse<Spec> blocked(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,@Valid @RequestBody BlockedRequest r) {return ok(reviews.blocked(farm,id,r));}
    @PostMapping("/work-tasks/{id}/evidence-files")
    public ApiResponse<Spec> bindPhotos(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,@Valid @RequestBody PhotoRequest r) {return ok(photos.bind(farm,id,r));}
    @GetMapping("/work-tasks/{id}/evidence-files")
    public ApiResponse<List<StepPhotos>> photos(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id) {return ok(photos.list(farm,id));}
    @PostMapping("/work-tasks/self-reports") @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<Spec> selfReport(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,
            @RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody SelfReportRequest r) {return ok(selfReports.report(farm,key,r));}
    @GetMapping("/work-tasks/{id}/targets")
    public ApiResponse<List<Target>> targets(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id) {return ok(targets.list(farm,id));}
    @PutMapping("/work-tasks/{id}/targets")
    public ApiResponse<List<Target>> nameTargets(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,@Valid @RequestBody TargetsRequest r) {return ok(targets.put(farm,id,r.cattleIds()));}
    @PostMapping("/work-tasks/{id}/targets/{cattleId}")
    public ApiResponse<Spec> recordTarget(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,@PathVariable UUID cattleId,
            @RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody TargetRecord r) {return ok(targets.record(farm,key,id,cattleId,r));}
    @GetMapping("/work-task-reviews")
    public ApiResponse<List<ReviewItem>> queue(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@RequestParam(defaultValue="SUBMITTED") List<String> state) {return ok(reviews.queue(farm,state));}
    private static <T> ApiResponse<T> ok(T data) {return ApiResponse.success("SUCCESS","Operation completed successfully",data);}
}
