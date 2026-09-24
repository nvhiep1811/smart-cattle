package com.smartcattle.core_service.domain.auth.repository;

import com.smartcattle.core_service.domain.auth.entity.RefreshToken;
import com.smartcattle.core_service.domain.auth.entity.User;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface RefreshTokenRepository extends JpaRepository<RefreshToken, UUID> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<RefreshToken> findByToken(String token);

    @Modifying
    void deleteByUser(User user);

    @Modifying
    void deleteByToken(String token);

    @Modifying
    void deleteByExpiryDateBefore(Instant now);

    @Modifying
    void deleteByRevokedTrue();
}
