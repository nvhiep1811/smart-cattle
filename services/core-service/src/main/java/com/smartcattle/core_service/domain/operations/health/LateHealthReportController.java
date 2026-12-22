package com.smartcattle.core_service.domain.operations.health;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.domain.attachment.api.AttachmentDtos.FileSummary;
import com.smartcattle.core_service.domain.operations.health.LateHealthReports.*;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
@RequestMapping("/late-health-reports")
public class LateHealthReportController {
    private final LateHealthReportService service;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<Receipt> submit(@RequestHeader("X-Farm-Id") UUID farm,
                                       @RequestHeader("Idempotency-Key") String key,
                                       @Valid @RequestBody Submission body) {
        return ApiResponse.success("SUCCESS", "Saved for review only", service.submit(farm, key, body));
    }

    @GetMapping
    public ApiResponse<List<Item>> list(@RequestHeader("X-Farm-Id") UUID farm,
                                         @RequestParam(defaultValue="false") boolean reviewed,
                                         @RequestParam(defaultValue="0") int page) {
        return ApiResponse.success("SUCCESS", "Reports retrieved", service.list(farm, reviewed, page));
    }

    @PostMapping("/{id}/photos")
    public ApiResponse<List<FileSummary>> bind(@RequestHeader("X-Farm-Id") UUID farm, @PathVariable UUID id,
                                                @Valid @RequestBody HealthDtos.PhotoBindRequest body) {
        return ApiResponse.success("SUCCESS", "Photos bound", service.bind(farm, id, body.attachmentIds()));
    }

    @GetMapping("/{id}/photos")
    public ApiResponse<List<FileSummary>> photos(@RequestHeader("X-Farm-Id") UUID farm, @PathVariable UUID id) {
        return ApiResponse.success("SUCCESS", "Photos retrieved", service.photos(farm, id));
    }

    @PostMapping("/{id}/review")
    public ApiResponse<Receipt> review(@RequestHeader("X-Farm-Id") UUID farm, @PathVariable UUID id,
                                       @RequestHeader("Idempotency-Key") String key, @Valid @RequestBody Review body) {
        return ApiResponse.success("SUCCESS", "Review recorded", service.review(farm, id, key, body));
    }
}
