package com.smartcattle.core_service.domain.platform.farm;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.paging.PageResponse;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@RequestMapping("/admin/farms")
@PreAuthorize("hasRole('SUPER_ADMIN')")
public class PlatformFarmAuditController {
    private final PlatformFarmAuditService service;

    @GetMapping("/{id}/status-history")
    public ApiResponse<PageResponse<PlatformFarmAuditView>> list(@PathVariable UUID id,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.success("Farm status history retrieved", service.list(id, page, size));
    }
}
