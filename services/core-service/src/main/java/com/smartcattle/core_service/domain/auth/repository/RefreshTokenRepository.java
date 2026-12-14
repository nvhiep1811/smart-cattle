package com.smartcattle.core_service.domain.auth.repository;

import com.smartcattle.core_service.domain.auth.entity.RefreshToken;
import com.smartcattle.core_service.domain.auth.entity.User;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface RefreshTokenRepository extends JpaRepository<RefreshToken, UUID> {
    @Query("select refreshToken.user.id from RefreshToken refreshToken where refreshToken.token = :token")
    Optional<UUID> findUserIdByToken(@Param("token") String token);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<RefreshToken> findByToken(String token);

    @Modifying
    void deleteByUser(User user);

    /** The caller's live sessions: one live row per family after rotation. */
    List<RefreshToken> findTop50ByUser_IdAndRevokedFalseAndExpiryDateAfterOrderByCreatedAtDesc(UUID userId, Instant now);

    boolean existsByUser_IdAndFamilyIdAndRevokedFalseAndExpiryDateAfter(UUID userId, UUID familyId, Instant now);

    @Modifying
    void deleteByToken(String token);

    @Modifying
    void deleteByExpiryDateBefore(Instant now);

    /** Called under AuthService's USER lock; rotation of a single token must never call this. */
    default int revokeActiveFamily(UUID familyId) {
        recordRevokedOrigins(familyId);
        return markFamilyRevoked(familyId);
    }

    @Modifying(flushAutomatically = true)
    @Query(value = """
            INSERT INTO revoked_authentication_origins(user_id,token_version,authentication_generation)
            SELECT DISTINCT user_id,token_version,authentication_generation FROM refresh_tokens WHERE family_id=:familyId
            ON CONFLICT DO NOTHING
            """, nativeQuery = true)
    int recordRevokedOrigins(@Param("familyId") UUID familyId);

    @Modifying
    @Query("update RefreshToken token set token.revoked = true where token.familyId = :familyId and token.revoked = false")
    int markFamilyRevoked(@Param("familyId") UUID familyId);
}
