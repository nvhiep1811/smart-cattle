package com.smartcattle.core_service.domain.auth.repository;

import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.entity.UserCredential;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface UserCredentialRepository extends JpaRepository<UserCredential, UUID> {
    List<UserCredential> findByUser(User user);
    Optional<UserCredential> findByCredentialId(String credentialId);
    List<UserCredential> findByDeviceId(String deviceId);
    void deleteByDeviceId(String deviceId);
    boolean existsByUser(User user);
}
