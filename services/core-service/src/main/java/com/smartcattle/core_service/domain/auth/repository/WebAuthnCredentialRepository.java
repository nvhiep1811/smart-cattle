package com.smartcattle.core_service.domain.auth.repository;

import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.entity.WebAuthnCredential;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface WebAuthnCredentialRepository extends JpaRepository<WebAuthnCredential, UUID> {
    List<WebAuthnCredential> findByUser(User user);
    Optional<WebAuthnCredential> findByCredentialId(String credentialId);
    List<WebAuthnCredential> findByDeviceId(String deviceId);
    void deleteByDeviceId(String deviceId);
    boolean existsByUser(User user);
}
