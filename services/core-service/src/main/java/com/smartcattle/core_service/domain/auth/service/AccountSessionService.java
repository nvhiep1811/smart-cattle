package com.smartcattle.core_service.domain.auth.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.auth.api.AuthenticatedSessionOrigins;
import com.smartcattle.core_service.domain.auth.dto.AccountSessionDto;
import com.smartcattle.core_service.domain.auth.entity.RefreshToken;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.RefreshTokenRepository;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * The caller's own signed-in devices. A session is one refresh family; the request's own session is the family
 * whose authentication generation matches the access token. Only ever reads and revokes the caller's rows:
 * another account's session id is indistinguishable from an unknown one (404).
 */
@Service
@RequiredArgsConstructor
public class AccountSessionService {
    private final RefreshTokenRepository refreshTokens;
    private final UserRepository users;
    private final AuthenticatedSessionOrigins origins;

    @Transactional(readOnly = true)
    public List<AccountSessionDto> list(User user) {
        long current = origins.current().generation();
        return live(user.getId()).stream().map(token -> new AccountSessionDto(
                token.getFamilyId(),
                token.getUserAgent(),
                token.getIpPrefix(),
                token.getSignedInAt() != null ? token.getSignedInAt() : token.getCreatedAt(),
                token.getCreatedAt(),
                token.getAuthenticationGeneration() == current)).toList();
    }

    @Transactional
    public void revoke(User user, UUID sessionId) {
        lock(user);
        if (sessionId == null || !refreshTokens.existsByUser_IdAndFamilyIdAndRevokedFalseAndExpiryDateAfter(
                user.getId(), sessionId, Instant.now())) {
            throw new AppException(ErrorCode.SESSION_NOT_FOUND);
        }
        refreshTokens.revokeActiveFamily(sessionId);
    }

    /** Signs out every other device; the one making the request stays signed in. */
    @Transactional
    public int revokeOthers(User user) {
        long current = origins.current().generation();
        lock(user);
        int revoked = 0;
        for (RefreshToken token : live(user.getId())) {
            if (token.getAuthenticationGeneration() == current) continue;
            refreshTokens.revokeActiveFamily(token.getFamilyId());
            revoked++;
        }
        return revoked;
    }

    private List<RefreshToken> live(UUID userId) {
        return refreshTokens.findTop50ByUser_IdAndRevokedFalseAndExpiryDateAfterOrderByCreatedAtDesc(userId, Instant.now());
    }

    // revokeActiveFamily must run under the account's row lock, as AuthService does for logout and rotation.
    private void lock(User user) {
        users.findByIdForUpdate(user.getId()).orElseThrow(() -> new AppException(ErrorCode.UNAUTHORIZED));
    }
}
