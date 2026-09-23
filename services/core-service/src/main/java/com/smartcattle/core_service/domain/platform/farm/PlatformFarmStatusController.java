package com.smartcattle.core_service.domain.platform.farm;

import com.smartcattle.core_service.common.ApiResponse;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@RequestMapping("/admin/farms")
@PreAuthorize("hasRole('SUPER_ADMIN')")
public class PlatformFarmStatusController {
    private final PlatformFarmStatusService service;

    @PatchMapping("/{id}/status")
    public ApiResponse<PlatformFarmView> change(@PathVariable UUID id,
                                               @Valid @RequestBody ChangeFarmStatusRequest request) {
        return ApiResponse.success("Farm status updated", service.change(id, request));
    }
}
