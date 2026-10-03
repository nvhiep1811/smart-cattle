package com.smartcattle.core_service.domain.auth.controller;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.domain.farm.service.FarmWorkerInvitationService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/auth/worker-invitations")
@RequiredArgsConstructor
public class WorkerInvitationController {
    private final FarmWorkerInvitationService invitations;

    @PostMapping("/accept")
    @RateLimit(limit = 5, durationSeconds = 900)
    public ResponseEntity<ApiResponse<Void>> accept(@Valid @RequestBody AcceptRequest request) {
        invitations.accept(request.token(), request.password());
        return ResponseEntity.ok(ApiResponse.success("WORKER_INVITATION_ACCEPTED",
                "Invitation accepted; you may now sign in", null));
    }

    public record AcceptRequest(@NotBlank String token,
                                @NotBlank @Size(min = 8, max = 72) String password) { }
}
