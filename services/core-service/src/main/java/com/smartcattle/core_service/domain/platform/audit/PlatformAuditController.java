package com.smartcattle.core_service.domain.platform.audit;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.paging.PageResponse;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@RequestMapping("/admin/audit-logs")
@PreAuthorize("hasRole('SUPER_ADMIN')")
public class PlatformAuditController {
    private final PlatformAuditService service;

    @GetMapping
    public ApiResponse<PageResponse<PlatformAuditView>> list(
            @RequestParam(required = false) String source,
            @RequestParam(required = false) UUID targetId,
            @RequestParam(required = false) UUID actorId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.success("Platform audit logs retrieved", service.list(source, targetId, actorId, page, size));
    }
}
