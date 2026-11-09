package com.smartcattle.core_service.domain.farm.controller;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.farm.dto.ExistingWorkerInvitationDtos.*;
import com.smartcattle.core_service.domain.farm.service.ExistingWorkerInvitationService;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController @RequiredArgsConstructor
@ConditionalOnProperty(prefix = "app.farm", name = "existing-worker-invitations-enabled", havingValue = "true")
public class ExistingWorkerInvitationController {
    private final ExistingWorkerInvitationService invitations;

    @PostMapping("/farms/{farmId}/worker-invitations")
    @RateLimit(limit = 10, durationSeconds = 900, actorScoped = true, keyPrefix = "rate_limit:membership-invite:")
    public ResponseEntity<ApiResponse<Issued>> issue(@PathVariable UUID farmId,
            @RequestHeader("X-Farm-Id") UUID selected, @RequestHeader("Idempotency-Key") String key, @Valid @RequestBody Issue request) {
        selector(farmId, selected);
        return ResponseEntity.accepted().body(ApiResponse.success("WORKER_INVITATION_SENT", "Invitation request recorded",
                invitations.issue(farmId, key, request)));
    }

    @GetMapping("/account/worker-invitations")
    @RateLimit(limit = 60, durationSeconds = 60, actorScoped = true, keyPrefix = "rate_limit:membership-inbox:")
    public ApiResponse<List<Inbox>> inbox() {
        return ApiResponse.success("SUCCESS", "Pending invitations retrieved", invitations.inbox());
    }

    @PostMapping("/account/worker-invitations/accept")
    @RateLimit(limit = 10, durationSeconds = 900, actorScoped = true, keyPrefix = "rate_limit:membership-accept:")
    public ApiResponse<Accepted> accept(@Valid @RequestBody Accept request) {
        return ApiResponse.success("SUCCESS", "Farm invitation accepted", invitations.accept(request));
    }

    @DeleteMapping("/farms/{farmId}/worker-invitations/{invitationId}")
    @RateLimit(limit = 30, durationSeconds = 60, actorScoped = true, keyPrefix = "rate_limit:membership-revoke:")
    public ApiResponse<Void> revoke(@PathVariable UUID farmId, @PathVariable UUID invitationId,
            @RequestHeader("X-Farm-Id") UUID selected) {
        selector(farmId, selected);
        invitations.revoke(farmId, invitationId);
        return ApiResponse.success("SUCCESS", "Invitation request revoked", null);
    }

    @PostMapping("/account/worker-invitations/{invitationId}/decline")
    @RateLimit(limit = 30, durationSeconds = 60, actorScoped = true, keyPrefix = "rate_limit:membership-decline:")
    public ApiResponse<Void> decline(@PathVariable UUID invitationId) {
        invitations.decline(invitationId);
        return ApiResponse.success("SUCCESS", "Invitation declined", null);
    }

    private void selector(UUID farm, UUID selected) {
        if (!farm.equals(selected)) throw new AppException(ErrorCode.INVALID_INPUT);
    }
}
