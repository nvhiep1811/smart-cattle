package com.smartcattle.core_service.domain.auth.repository;

import com.smartcattle.core_service.domain.auth.entity.User;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface UserRepository extends JpaRepository<User, UUID> {
    /** Account state and family revocation must come from the same database snapshot. */
    @Query(value = """
            SELECT u.* FROM users u
            WHERE u.id=:userId AND u.authentication_generation>=:generation
              AND NOT EXISTS (
                  SELECT 1 FROM revoked_authentication_origins r
                  WHERE r.user_id=u.id AND r.token_version=u.token_version
                    AND r.authentication_generation=:generation)
            """, nativeQuery = true)
    Optional<User> findForAccessToken(@Param("userId") UUID userId, @Param("generation") long generation);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where u.id = :userId")
    Optional<User> findByIdForUpdate(@Param("userId") UUID userId);

    Optional<User> findByUsername(String username);
    Optional<User> findByEmail(String email);

    // users.locale (V150) stays out of the User entity: entity mappings are validated against every schema the
    // app boots on, including older ones migration tests pin; these queries touch it only when it is used.

    /** The language the account with this (lower-case) address picked, without loading the account. */
    @Query(value = "select locale from users where email = :email and locale is not null", nativeQuery = true)
    Optional<String> findLocaleByEmail(@Param("email") String email);

    /** The language this account picked in the apps ("vi" or "en"), if any. */
    @Query(value = "select locale from users where id = :id and locale is not null", nativeQuery = true)
    Optional<String> findLocale(@Param("id") UUID id);

    @Modifying
    @Query(value = "update users set locale = :locale where id = :id", nativeQuery = true)
    int saveLocale(@Param("id") UUID id, @Param("locale") String locale);
    Optional<User> findByUsernameOrEmail(String username, String email);
    boolean existsByUsername(String username);
    boolean existsByEmail(String email);
}
