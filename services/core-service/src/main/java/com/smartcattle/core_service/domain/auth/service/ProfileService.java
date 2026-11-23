package com.smartcattle.core_service.domain.auth.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.auth.dto.UpdateProfileRequest;
import com.smartcattle.core_service.domain.auth.dto.UserDto;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
@RequiredArgsConstructor
public class ProfileService {
    private final UserRepository users;
    private final AuthService auth;
    private final EntityManager entityManager;

    @Transactional
    public UserDto update(UUID authenticatedUserId, UpdateProfileRequest request) {
        if (authenticatedUserId == null) throw new AppException(ErrorCode.UNAUTHORIZED);
        var user = users.findByIdForUpdate(authenticatedUserId)
                .orElseThrow(() -> new AppException(ErrorCode.UNAUTHORIZED));
        // The row is locked; refresh any entity previously loaded for authentication.
        entityManager.refresh(user);
        if (!user.isEnabled()) throw new AppException(ErrorCode.UNAUTHORIZED);
        if (request.displayName() != null) user.setDisplayName(request.displayName());
        if (request.locale() != null) users.saveLocale(user.getId(), request.locale());
        users.flush();
        return auth.toUserDto(user);
    }
}
