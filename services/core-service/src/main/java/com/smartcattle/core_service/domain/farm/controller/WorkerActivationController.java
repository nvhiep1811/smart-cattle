package com.smartcattle.core_service.domain.farm.controller;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.domain.farm.dto.FarmWorkerDtos.ActivationAcceptRequest;
import com.smartcattle.core_service.domain.farm.dto.FarmWorkerDtos.ActivationPreview;
import com.smartcattle.core_service.domain.farm.dto.FarmWorkerDtos.ActivationPreviewRequest;
import com.smartcattle.core_service.domain.farm.service.FarmWorkerInvitationService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Public: a field worker activates with the code (or QR) the farm owner handed over. */
@RestController
@RequestMapping("/auth/worker-activations")
@RequiredArgsConstructor
public class WorkerActivationController {
    private final FarmWorkerInvitationService invitations;

    @PostMapping("/preview")
    @RateLimit(limit = 10, durationSeconds = 900)
    public ApiResponse<ActivationPreview> preview(@Valid @RequestBody ActivationPreviewRequest request) {
        return ApiResponse.success("SUCCESS", "Activation code is valid", invitations.preview(request.code()));
    }

    @PostMapping("/accept")
    @RateLimit(limit = 5, durationSeconds = 900)
    public ApiResponse<Void> accept(@Valid @RequestBody ActivationAcceptRequest request) {
        invitations.acceptCode(request.code(), request.password());
        return ApiResponse.success("WORKER_ACTIVATED", "Account activated; you may now sign in", null);
    }
}
