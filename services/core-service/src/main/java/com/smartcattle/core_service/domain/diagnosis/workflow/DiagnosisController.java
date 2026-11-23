package com.smartcattle.core_service.domain.diagnosis.workflow;

import com.smartcattle.core_service.domain.diagnosis.image.DiagnosisImageDownloadService;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisLesionDtos;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.common.paging.PageResponse;
import lombok.RequiredArgsConstructor;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;

import java.util.UUID;

import static com.smartcattle.core_service.domain.diagnosis.api.DiagnosisDtos.*;

@RestController
@RequestMapping("/diagnoses")
@RequiredArgsConstructor
public class DiagnosisController {
    private final DiagnosisService service;
    private final DiagnosisImageDownloadService images;
    private final DiagnosisMediaService media;

    @GetMapping("/{id}/image")
    @RateLimit(limit=300,keyPrefix="diagnosis_image:",actorScoped=true,limitProperty="app.images.diagnosis-reads-per-minute")
    public void image(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,
                      @RequestParam(defaultValue="false") boolean download,@RequestParam(required=false) Integer w,
                      HttpServletResponse response) throws IOException {
        if(w!=null && !download) images.thumbnail(farm,id,w,response);
        else images.download(farm,id,download,response);
    }

    @PostMapping(value = "/preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @RateLimit(limit = 10, keyPrefix = "diagnosis_preview:", actorScoped = true,
        limitProperty = "app.ai.usage.vision-requests-per-minute")
    public ApiResponse<PreviewResponse> preview(
        @RequestHeader(value = "X-Farm-Id", required = false) UUID farm,
        @RequestParam UUID cattleId,
        @RequestPart("image") MultipartFile image,
        @RequestPart(value = "note", required = false) String note,
        @RequestHeader("Idempotency-Key") String requestKey) {
        return ok(service.preview(farm, cattleId, image, note, requestKey));
    }

    @PostMapping("/{id}/save")
    public ApiResponse<DiagnosisRecordResponse> save(
        @RequestHeader(value = "X-Farm-Id", required = false) UUID farm,
        @PathVariable UUID id) {
        return ok(service.save(farm, id));
    }

    @GetMapping
    public ApiResponse<PageResponse<DiagnosisRecordResponse>> history(
        @RequestHeader(value = "X-Farm-Id", required = false) UUID farm,
        @RequestParam(required = false) UUID cattleId,
        @RequestParam(defaultValue = "0") int page,
        @RequestParam(defaultValue = "20") int size) {
        return ok(service.history(farm, cattleId, page, size));
    }

    /** Where on the animal the scan was taken: tapped on the cow's side view in the field app. */
    @PutMapping("/{id}/location")
    public ApiResponse<DiagnosisLesionDtos.LocatedScan> locate(
        @RequestHeader(value = "X-Farm-Id", required = false) UUID farm,
        @PathVariable UUID id,
        @Valid @RequestBody DiagnosisLesionDtos.LocationRequest request) {
        return ok(media.locate(farm, id, request));
    }

    private static <T> ApiResponse<T> ok(T data) {
        return ApiResponse.success("SUCCESS", "Operation completed successfully", data);
    }
}
