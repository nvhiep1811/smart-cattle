package com.smartcattle.core_service.domain.operations.intake;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.ReadingsTriageResult;
import com.smartcattle.core_service.domain.operations.intake.IntakeOrderDtos.CattleIntake;
import com.smartcattle.core_service.domain.operations.intake.IntakeOrderDtos.CreateRequest;
import com.smartcattle.core_service.domain.operations.intake.IntakeOrderDtos.Line;
import com.smartcattle.core_service.domain.operations.intake.IntakeOrderDtos.LineRecord;
import com.smartcattle.core_service.domain.operations.intake.IntakeOrderDtos.Order;
import com.smartcattle.core_service.domain.operations.intake.IntakeOrderDtos.Place;
import com.smartcattle.core_service.domain.operations.intake.IntakeOrderDtos.Scan;
import com.smartcattle.core_service.domain.operations.intake.IntakeOrderDtos.SelfIntakeRequest;
import com.smartcattle.core_service.domain.operations.intake.IntakeOrderDtos.SelfIntakeResult;
import com.smartcattle.core_service.domain.operations.intake.IntakeOrderDtos.TagChoice;
import com.smartcattle.core_service.domain.operations.intake.IntakeOrderDtos.TriageRequest;
import com.smartcattle.core_service.domain.operations.shared.SkinSet;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.io.IOException;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequiredArgsConstructor
public class IntakeOrderController {
    private final IntakeOrderService intakes;
    private final SelfIntakeService selfIntakes;
    private final IntakeLineService lines;

    @PostMapping("/intake-orders") @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<Order> create(@RequestHeader(value = "X-Farm-Id", required = false) UUID farm,
            @RequestHeader(value = "Idempotency-Key", required = false) String key, @Valid @RequestBody CreateRequest r) {
        return ApiResponse.success("SUCCESS", "Intake given", intakes.create(farm, key, r));
    }

    @PostMapping("/intake-orders/self") @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<SelfIntakeResult> selfEnter(@RequestHeader(value = "X-Farm-Id", required = false) UUID farm,
            @RequestHeader(value = "Idempotency-Key", required = false) String key, @Valid @RequestBody SelfIntakeRequest r) {
        return ApiResponse.success("SUCCESS", "Cows entered", selfIntakes.enter(farm, key, r));
    }

    @GetMapping("/work-tasks/{id}/intake")
    public ApiResponse<Order> forTask(@RequestHeader(value = "X-Farm-Id", required = false) UUID farm, @PathVariable UUID id) {
        return ApiResponse.success("SUCCESS", "Intake", intakes.forTask(farm, id));
    }

    @PutMapping("/work-tasks/{id}/intake/lines/{position}")
    public ApiResponse<Line> record(@RequestHeader(value = "X-Farm-Id", required = false) UUID farm, @PathVariable UUID id,
            @PathVariable int position, @Valid @RequestBody LineRecord r) {
        return ApiResponse.success("SUCCESS", "Cow recorded", lines.record(farm, id, position, r));
    }

    @PostMapping("/work-tasks/{id}/intake/lines/{position}/triage")
    public ApiResponse<ReadingsTriageResult> triage(@RequestHeader(value = "X-Farm-Id", required = false) UUID farm,
            @PathVariable UUID id, @PathVariable int position, @Valid @RequestBody TriageRequest r) {
        return ApiResponse.success("SUCCESS", "Signs of illness seen", lines.judge(farm, id, position, r));
    }

    @PutMapping("/work-tasks/{id}/intake/lines/{position}/tag")
    public ApiResponse<Line> tag(@RequestHeader(value = "X-Farm-Id", required = false) UUID farm, @PathVariable UUID id,
            @PathVariable int position, @Valid @RequestBody TagChoice r) {
        return ApiResponse.success("SUCCESS", "Tag set", lines.tag(farm, id, position, r));
    }

    @PostMapping(value = "/work-tasks/{id}/intake/lines/{position}/photos", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @RateLimit(limit = 120, keyPrefix = "intake_photo:", actorScoped = true, limitProperty = "app.images.intake-photos-per-minute")
    public ApiResponse<Scan> photo(@RequestHeader(value = "X-Farm-Id", required = false) UUID farm, @PathVariable UUID id,
            @PathVariable int position, @RequestPart("image") MultipartFile image, @RequestParam("angle") String angle,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        return ApiResponse.success("SUCCESS", "Skin photo kept", lines.photo(farm, id, position, image, angle, key));
    }

    @PostMapping(value = "/work-tasks/{id}/intake/lines/{position}/scans", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @RateLimit(limit = 30, keyPrefix = "intake_scan:", actorScoped = true)
    public ApiResponse<Scan> scan(@RequestHeader(value = "X-Farm-Id", required = false) UUID farm, @PathVariable UUID id,
            @PathVariable int position, @RequestPart("image") MultipartFile image,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        return ApiResponse.success("SUCCESS", "Skin scanned", lines.scan(farm, id, position, image, key));
    }

    /** Where on the cow a close-up the AI suspects was taken: a side photo and a spot on it (x, y from 0 to 1). */
    @PutMapping("/work-tasks/{id}/intake/lines/{position}/scans/{scanId}/place")
    public ApiResponse<Scan> place(@RequestHeader(value = "X-Farm-Id", required = false) UUID farm, @PathVariable UUID id,
            @PathVariable int position, @PathVariable UUID scanId, @Valid @RequestBody Place r) {
        return ApiResponse.success("SUCCESS", "Close-up placed", lines.place(farm, id, position, scanId, SkinSet.pin(r.side(), r.pinX(), r.pinY())));
    }

    @DeleteMapping("/work-tasks/{id}/intake/lines/{position}/scans/{scanId}")
    public ApiResponse<Void> unscan(@RequestHeader(value = "X-Farm-Id", required = false) UUID farm, @PathVariable UUID id,
            @PathVariable int position, @PathVariable UUID scanId) {
        lines.unscan(farm, id, position, scanId);
        return ApiResponse.success("SUCCESS", "Scan removed", null);
    }

    @GetMapping("/intake-scans/{id}/image")
    @RateLimit(limit = 600, keyPrefix = "intake_scan_image:", actorScoped = true,
            limitProperty = "app.images.intake-reads-per-minute")
    public void image(@RequestHeader(value = "X-Farm-Id", required = false) UUID farm, @PathVariable UUID id,
            @RequestParam(required = false) Integer w, HttpServletResponse response) throws IOException {
        lines.image(farm, id, w, response);
    }

    @GetMapping("/cattle/{id}/intake-record")
    public ApiResponse<CattleIntake> forCattle(@RequestHeader(value = "X-Farm-Id", required = false) UUID farm, @PathVariable UUID id) {
        return ApiResponse.success("SUCCESS", "Intake record", lines.forCattle(farm, id));
    }
}
