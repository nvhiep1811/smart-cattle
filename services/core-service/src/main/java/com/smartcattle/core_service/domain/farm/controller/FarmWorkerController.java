package com.smartcattle.core_service.domain.farm.controller;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.farm.dto.FarmWorkerDtos.ActivationCode;
import com.smartcattle.core_service.domain.farm.dto.FarmWorkerDtos.PasswordResetCode;
import com.smartcattle.core_service.domain.farm.dto.FarmWorkerDtos.CreateRequest;
import com.smartcattle.core_service.domain.farm.dto.FarmWorkerDtos.OffboardRequest;
import com.smartcattle.core_service.domain.farm.dto.FarmWorkerDtos.ProfileRequest;
import com.smartcattle.core_service.domain.farm.dto.FarmWorkerDtos.StatusRequest;
import com.smartcattle.core_service.domain.farm.dto.FarmWorkerDtos.Summary;
import com.smartcattle.core_service.domain.farm.dto.FarmWorkerDtos.SyncHistory;
import com.smartcattle.core_service.domain.farm.dto.FarmWorkerDtos.VersionRequest;
import com.smartcattle.core_service.domain.farm.dto.FarmWorkerDtos.WorkerView;
import com.smartcattle.core_service.domain.farm.service.FarmWorkerService;
import com.smartcattle.core_service.domain.farm.service.FarmWorkerInvitationService;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/farms/{farmId}/workers")
@RequiredArgsConstructor
public class FarmWorkerController {
    private final FarmWorkerService workers;
    private final FarmWorkerInvitationService invitations;

    @GetMapping
    public ApiResponse<PageResponse<WorkerView>> list(@PathVariable UUID farmId,
            @RequestHeader("X-Farm-Id") UUID selectedFarm,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        checkSelector(farmId, selectedFarm);
        return ApiResponse.success("SUCCESS", "Workers retrieved", workers.list(farmId, page, size));
    }

    @GetMapping("/{membershipId}")
    public ApiResponse<WorkerView> get(@PathVariable UUID farmId, @PathVariable UUID membershipId,
            @RequestHeader("X-Farm-Id") UUID selectedFarm) {
        checkSelector(farmId, selectedFarm);
        return ApiResponse.success("SUCCESS", "Worker retrieved", workers.get(farmId, membershipId));
    }

    @PostMapping
    @RateLimit(limit = 10, durationSeconds = 60)
    public ResponseEntity<ApiResponse<WorkerView>> create(@PathVariable UUID farmId,
            @RequestHeader("X-Farm-Id") UUID selectedFarm, @Valid @RequestBody CreateRequest request) {
        checkSelector(farmId, selectedFarm);
        return ResponseEntity.status(HttpStatus.CREATED).body(
                ApiResponse.success("SUCCESS", "Worker created", workers.create(farmId, request)));
    }

    @PostMapping("/{membershipId}/invitation")
    @RateLimit(limit = 3, durationSeconds = 900)
    public ApiResponse<Void> resendInvitation(@PathVariable UUID farmId, @PathVariable UUID membershipId,
            @RequestHeader("X-Farm-Id") UUID selectedFarm) {
        checkSelector(farmId, selectedFarm);
        invitations.resend(farmId, membershipId);
        return ApiResponse.success("WORKER_INVITATION_SENT", "Worker invitation queued", null);
    }

    @PatchMapping("/{membershipId}/status")
    public ApiResponse<WorkerView> changeStatus(@PathVariable UUID farmId, @PathVariable UUID membershipId,
            @RequestHeader("X-Farm-Id") UUID selectedFarm, @Valid @RequestBody StatusRequest request) {
        checkSelector(farmId, selectedFarm);
        return ApiResponse.success("SUCCESS", "Worker status updated",
                workers.changeStatus(farmId, membershipId, request));
    }

    @GetMapping("/{membershipId}/summary")
    public ApiResponse<Summary> summary(@PathVariable UUID farmId, @PathVariable UUID membershipId,
            @RequestHeader("X-Farm-Id") UUID selectedFarm) {
        checkSelector(farmId, selectedFarm);
        return ApiResponse.success("SUCCESS", "Worker summary retrieved", workers.summary(farmId, membershipId));
    }

    @GetMapping("/{membershipId}/sync-history")
    @RateLimit(limit = 60, durationSeconds = 60, actorScoped = true, keyPrefix = "worker_sync_history:")
    public ApiResponse<SyncHistory> syncHistory(@PathVariable UUID farmId, @PathVariable UUID membershipId,
            @RequestHeader("X-Farm-Id") UUID selectedFarm,
            @RequestParam(defaultValue = "30") int limit) {
        checkSelector(farmId, selectedFarm);
        return ApiResponse.success("SUCCESS", "Worker sync history retrieved",
                workers.syncHistory(farmId, membershipId, limit));
    }

    @PatchMapping("/{membershipId}/profile")
    @RateLimit(limit = 30, durationSeconds = 60, actorScoped = true, keyPrefix = "worker_profile:")
    public ApiResponse<WorkerView> updateProfile(@PathVariable UUID farmId, @PathVariable UUID membershipId,
            @RequestHeader("X-Farm-Id") UUID selectedFarm, @Valid @RequestBody ProfileRequest request) {
        checkSelector(farmId, selectedFarm);
        return ApiResponse.success("SUCCESS", "Worker profile updated",
                workers.updateProfile(farmId, membershipId, request));
    }

    /** Replaces any pending link or code; the code is returned once and only its hash is kept. */
    @PostMapping("/{membershipId}/activation-code")
    @RateLimit(limit = 5, durationSeconds = 900)
    public ApiResponse<ActivationCode> activationCode(@PathVariable UUID farmId, @PathVariable UUID membershipId,
            @RequestHeader("X-Farm-Id") UUID selectedFarm) {
        checkSelector(farmId, selectedFarm);
        return ApiResponse.success("WORKER_ACTIVATION_CODE_ISSUED", "Activation code issued",
                workers.activationCode(farmId, membershipId));
    }

    /** A one-time code for an activated, single-farm worker to set a new password in the field app (24 h). */
    @PostMapping("/{membershipId}/password-reset-code")
    @RateLimit(limit = 5, durationSeconds = 900)
    public ApiResponse<PasswordResetCode> passwordResetCode(@PathVariable UUID farmId, @PathVariable UUID membershipId,
            @RequestHeader("X-Farm-Id") UUID selectedFarm) {
        checkSelector(farmId, selectedFarm);
        return ApiResponse.success("WORKER_PASSWORD_RESET_CODE_ISSUED", "Password reset code issued",
                workers.passwordResetCode(farmId, membershipId));
    }

    @PostMapping("/{membershipId}/sign-out")
    public ApiResponse<Void> signOut(@PathVariable UUID farmId, @PathVariable UUID membershipId,
            @RequestHeader("X-Farm-Id") UUID selectedFarm) {
        checkSelector(farmId, selectedFarm);
        workers.signOut(farmId, membershipId);
        return ApiResponse.success("WORKER_SIGNED_OUT", "Worker signed out of this farm", null);
    }

    @PostMapping("/{membershipId}/offboard")
    public ApiResponse<WorkerView> offboard(@PathVariable UUID farmId, @PathVariable UUID membershipId,
            @RequestHeader("X-Farm-Id") UUID selectedFarm, @Valid @RequestBody OffboardRequest request) {
        checkSelector(farmId, selectedFarm);
        return ApiResponse.success("SUCCESS", "Worker offboarded", workers.offboard(farmId, membershipId, request));
    }

    @PostMapping("/{membershipId}/rehire")
    public ApiResponse<WorkerView> rehire(@PathVariable UUID farmId, @PathVariable UUID membershipId,
            @RequestHeader("X-Farm-Id") UUID selectedFarm, @Valid @RequestBody VersionRequest request) {
        checkSelector(farmId, selectedFarm);
        return ApiResponse.success("SUCCESS", "Worker rehired", workers.rehire(farmId, membershipId, request));
    }

    private void checkSelector(UUID farmId, UUID selectedFarm) {
        if (!farmId.equals(selectedFarm)) throw new AppException(ErrorCode.INVALID_INPUT);
    }
}
