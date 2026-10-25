package com.smartcattle.core_service.domain.attachment.web;

import com.smartcattle.core_service.domain.attachment.internal.AttachmentReadinessService;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.attachment.internal.AttachmentReadinessService.Report;
import com.smartcattle.core_service.domain.attachment.internal.AttachmentReadinessService.State;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@RequestMapping("/admin/attachments/readiness")
@PreAuthorize("hasRole('SUPER_ADMIN')")
public class AttachmentReadinessController {
    private final AttachmentReadinessService service;

    @GetMapping
    @RateLimit(limit = 6, durationSeconds = 60, actorScoped = true)
    public ResponseEntity<ApiResponse<Report>> get() {
        Report report = service.snapshot();
        boolean healthy = report.state() == State.DISABLED || report.state() == State.DEPENDENCIES_READY;
        ApiResponse<Report> response = healthy
                ? ApiResponse.success("Attachment dependency checks retrieved; bucket privacy needs operator verification", report)
                : new ApiResponse<>(false, ErrorCode.SERVICE_UNAVAILABLE.getCode(),
                        "Attachment dependency checks unavailable", report);
        return ResponseEntity.status(healthy ? 200 : 503).cacheControl(CacheControl.noStore()).body(response);
    }
}
