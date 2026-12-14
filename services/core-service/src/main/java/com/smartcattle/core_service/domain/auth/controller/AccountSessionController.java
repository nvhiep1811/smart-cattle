package com.smartcattle.core_service.domain.auth.controller;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.auth.dto.AccountSessionDto;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.service.AccountSessionService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** "Phiên đăng nhập": the caller's own signed-in devices, for owners, workers and the Super Admin alike. */
@RestController
@RequestMapping("/auth/sessions")
@RequiredArgsConstructor
@PreAuthorize("isAuthenticated()")
public class AccountSessionController {
    private final AccountSessionService sessions;

    @GetMapping
    @RateLimit(limit = 30, durationSeconds = 60, actorScoped = true, keyPrefix = "rate_limit:sessions-list:")
    public ResponseEntity<ApiResponse<List<AccountSessionDto>>> list(@AuthenticationPrincipal User currentUser) {
        return ok(ErrorCode.SESSION_LIST_SUCCESS, sessions.list(require(currentUser)));
    }

    @DeleteMapping("/{sessionId}")
    @RateLimit(limit = 10, durationSeconds = 60, actorScoped = true, keyPrefix = "rate_limit:sessions-revoke:")
    public ResponseEntity<ApiResponse<Void>> revoke(
            @AuthenticationPrincipal User currentUser, @PathVariable UUID sessionId) {
        sessions.revoke(require(currentUser), sessionId);
        return ok(ErrorCode.SESSION_REVOKE_SUCCESS, null);
    }

    @PostMapping("/revoke-others")
    @RateLimit(limit = 5, durationSeconds = 60, actorScoped = true, keyPrefix = "rate_limit:sessions-revoke:")
    public ResponseEntity<ApiResponse<Map<String, Integer>>> revokeOthers(@AuthenticationPrincipal User currentUser) {
        int revoked = sessions.revokeOthers(require(currentUser));
        return ok(ErrorCode.SESSION_REVOKE_SUCCESS, Map.of("revoked", revoked));
    }

    private static <T> ResponseEntity<ApiResponse<T>> ok(ErrorCode code, T data) {
        return ResponseEntity.ok(ApiResponse.success(code.getCode(), code.getDefaultMessage(), data));
    }

    private static User require(User currentUser) {
        if (currentUser == null) throw new AppException(ErrorCode.UNAUTHORIZED);
        return currentUser;
    }
}
