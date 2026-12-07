package com.smartcattle.core_service.domain.operations.acceptance;

import com.smartcattle.core_service.common.i18n.Languages;
import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.EvidenceRequest;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.BlockedRequest;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.HandInRequest;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.CowPhotoRequest;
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
    private final ReadingReviewService readings;
    private final ReadingSidePhotoService sides;
    private final WorkerPointsService points;
    private final TaskPhaseService phases;
    private final TaskHistoryService history;
    @GetMapping("/task-types")
    public ApiResponse<Catalog> types(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,
            @RequestHeader(value="Accept-Language",required=false) String language) {
        return ok(service.catalog(farm, Languages.match(language, Languages.SOURCE)));
    }
    @GetMapping("/work-tasks/pending-moves")
    public ApiResponse<List<AcceptanceDtos.PendingMove>> pendingMoves(@RequestHeader(value="X-Farm-Id",required=false) UUID farm) {return ok(service.pendingMoves(farm));}
    @GetMapping("/work-task-specs")
    public ApiResponse<List<Spec>> specs(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@RequestParam List<UUID> taskIds) {return ok(service.specs(farm,taskIds));}
    @GetMapping("/work-task-links")
    public ApiResponse<List<AcceptanceDtos.WorkLink>> links(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@RequestParam List<UUID> taskIds) {return ok(service.links(farm,taskIds));}
    @PutMapping("/work-tasks/{id}/spec")
    public ApiResponse<Spec> put(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,@Valid @RequestBody SpecRequest r) {return ok(service.put(farm,id,r));}
    @PostMapping("/work-tasks/{id}/evidence")
    public ApiResponse<Spec> evidence(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,@Valid @RequestBody EvidenceRequest r) {return ok(service.submit(farm,id,r));}
    /** Each task's phase and lateness at the server's time (owner: any task of the farm; worker: their own). */
    @GetMapping("/work-tasks/phases")
    public ApiResponse<TaskPhaseService.Phases> phases(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,
            @RequestParam(required=false) List<UUID> ids) {return ok(phases.phases(farm,ids));}
    @PostMapping("/work-tasks/{id}/hand-in")
    public ApiResponse<Spec> handIn(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,
            @RequestHeader(value=DoneTime.DEVICE_TIME_HEADER,required=false) String deviceTime,
            @Valid @RequestBody(required=false) HandInRequest r) {
        return ok(reviews.handIn(farm,id,r==null?null:r.note(),r==null?null:r.doneAt(),deviceTime));
    }
    @PostMapping("/work-tasks/{id}/review")
    public ApiResponse<Spec> review(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,@Valid @RequestBody ReviewRequest r) {return ok(reviews.review(farm,id,r));}
    @PostMapping("/work-tasks/{id}/blocked")
    public ApiResponse<Spec> blocked(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,@Valid @RequestBody BlockedRequest r) {return ok(reviews.blocked(farm,id,r));}
    /** Owner: the work's lateness is excused, with why; its late points come back (see WorkerPointsService.excuseLate). */
    @PostMapping("/work-tasks/{id}/late-excuse")
    public ApiResponse<Spec> excuseLate(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,@Valid @RequestBody AcceptanceDtos.LateExcuseRequest r) {return ok(points.excuseLate(farm,id,r));}
    @PostMapping("/work-tasks/{id}/evidence-files")
    public ApiResponse<Spec> bindPhotos(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,
            @RequestHeader(value=DoneTime.DEVICE_TIME_HEADER,required=false) String deviceTime,
            @Valid @RequestBody PhotoRequest r) {return ok(photos.bind(farm,id,r,deviceTime));}
    /** The assignee takes a photo off its step while the work is open (see TaskPhotoService.unbind). */
    @DeleteMapping("/work-tasks/{id}/evidence-files/{attachmentId}")
    public ApiResponse<Spec> unbindPhoto(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,@PathVariable UUID attachmentId) {
        return ok(photos.unbind(farm,id,attachmentId));}
    /** The task's hand-ins and decisions, newest first (owner: any task; worker: work given to or shared with them). */
    @GetMapping("/work-tasks/{id}/history")
    public ApiResponse<List<AcceptanceDtos.HistoryEntry>> history(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,
            @PathVariable UUID id) {return ok(history.history(farm,id));}
    @GetMapping("/work-tasks/{id}/evidence-files")
    public ApiResponse<List<StepPhotos>> photos(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id) {return ok(photos.list(farm,id));}
    @PostMapping("/work-tasks/self-reports") @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<Spec> selfReport(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,
            @RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody SelfReportRequest r) {return ok(selfReports.report(farm,key,r));}
    @PostMapping("/work-tasks/readings") @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<Spec> sendReadings(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,
            @RequestHeader(value="Idempotency-Key",required=false) String key,
            @Valid @RequestBody AcceptanceDtos.ReadingsRequest r) {return ok(readings.submit(farm,key,r));}
    /** A side of the cow photographed for its readings, sent before them (they carry its id). */
    @PostMapping(value="/work-tasks/readings/side-photos",consumes=org.springframework.http.MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @RateLimit(limit=120,keyPrefix="readings_side_photo:",actorScoped=true,limitProperty="app.images.intake-photos-per-minute")
    public ApiResponse<AcceptanceDtos.SidePhoto> sidePhoto(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,
            @RequestHeader(value="Idempotency-Key",required=false) String key,@RequestParam UUID cattleId,@RequestParam String angle,
            @RequestPart("image") org.springframework.web.multipart.MultipartFile image) {return ok(sides.upload(farm,cattleId,angle,image,key));}
    @DeleteMapping("/work-tasks/readings/side-photos/{id}")
    public ApiResponse<Void> dropSidePhoto(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id) {
        sides.remove(farm,id);return ok(null);}
    /** A cow's last full check in its record (accepted readings or its intake), with its skin set. */
    @GetMapping("/cattle/{cattleId}/last-check")
    public ApiResponse<AcceptanceDtos.LastCheck> lastCheck(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,
            @PathVariable UUID cattleId) {return ok(sides.lastCheck(farm,cattleId));}
    @GetMapping("/reading-side-photos/{id}/image")
    @RateLimit(limit=600,keyPrefix="reading_side_image:",actorScoped=true,limitProperty="app.images.intake-reads-per-minute")
    public void sidePhotoImage(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,
            @RequestParam(required=false) Integer w,jakarta.servlet.http.HttpServletResponse response) throws java.io.IOException {
        sides.image(farm,id,w,response);}
    /** Triage before sending (nothing is saved); the field app calls it as readings are typed and photos read. */
    @PostMapping("/work-tasks/readings/triage")
    @RateLimit(limit=60,keyPrefix="readings_triage:",actorScoped=true)
    public ApiResponse<AcceptanceDtos.ReadingsTriageResult> triageReadings(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,
            @Valid @RequestBody AcceptanceDtos.ReadingsRequest r) {return ok(readings.check(farm,r));}
    /** A month of the points book (month: 2026-11): an owner every worker, a worker their own. */
    @GetMapping("/worker-points")
    public ApiResponse<List<AcceptanceDtos.MemberPoints>> points(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,
            @RequestParam String month) {
        java.time.YearMonth m;
        try { m=java.time.YearMonth.parse(month); }
        catch (java.time.format.DateTimeParseException bad) {
            throw new com.smartcattle.core_service.common.exception.AppException(com.smartcattle.core_service.common.exception.ErrorCode.INVALID_INPUT,"month is yyyy-MM");
        }
        return ok(points.month(farm,m));
    }
    @GetMapping("/work-tasks/{id}/readings")
    public ApiResponse<AcceptanceDtos.Readings> readingsOf(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,
            @PathVariable UUID id) {return ok(readings.of(farm,id));}
    @GetMapping("/work-tasks/{id}/targets")
    public ApiResponse<List<Target>> targets(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id) {return ok(targets.list(farm,id));}
    @PutMapping("/work-tasks/{id}/targets")
    public ApiResponse<List<Target>> nameTargets(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,@Valid @RequestBody TargetsRequest r) {return ok(targets.put(farm,id,r.cattleIds()));}
    /** The assignee photographs one cow of Tắm / Cắt móng: the photos are that cow's, and the cow is done. */
    @PostMapping("/work-tasks/{id}/targets/{cattleId}/photos")
    public ApiResponse<Spec> cowPhotos(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,@PathVariable UUID cattleId,
            @RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody CowPhotoRequest r) {return ok(photos.cow(farm,key,id,cattleId,r));}
    @PostMapping("/work-tasks/{id}/targets/{cattleId}")
    public ApiResponse<Spec> recordTarget(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,@PathVariable UUID cattleId,
            @RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody TargetRecord r) {return ok(targets.record(farm,key,id,cattleId,r));}
    @GetMapping("/work-task-reviews")
    public ApiResponse<List<ReviewItem>> queue(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@RequestParam(defaultValue="SUBMITTED") List<String> state,
            @RequestParam(required=false) UUID include) {return ok(reviews.queue(farm,state,include));}
    private static <T> ApiResponse<T> ok(T data) {return ApiResponse.success("SUCCESS","Operation completed successfully",data);}
}
