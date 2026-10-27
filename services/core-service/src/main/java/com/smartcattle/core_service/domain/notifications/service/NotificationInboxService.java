package com.smartcattle.core_service.domain.notifications.service;

import com.smartcattle.core_service.domain.notifications.dto.NotificationView;

import com.smartcattle.core_service.domain.notifications.repository.NotificationInboxRepository;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.common.tenant.TenantAccessPolicy;
import com.smartcattle.core_service.domain.auth.entity.User;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class NotificationInboxService {
    private final TenantAccessPolicy access;
    private final NotificationInboxRepository repository;
    private final NotificationPresentation presentation;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageResponse<NotificationView> list(UUID farm, boolean unreadOnly, int page, int size) {
        UUID user = authorize(farm);
        PageResponse.validate(page, size);
        var result = repository.list(user, farm, unreadOnly, page, size);
        return new PageResponse<>(result.items().stream().map(presentation::present).toList(), result.page());
    }

    @Transactional
    public NotificationView read(UUID farm, UUID id) {
        return repository.read(authorize(farm), farm, id).map(presentation::present)
                .orElseThrow(() -> new AppException(ErrorCode.NOTIFICATION_NOT_FOUND));
    }

    private UUID authorize(UUID farm) {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof User user) || !user.isEnabled()) {
            throw new AppException(ErrorCode.UNAUTHORIZED);
        }
        if (farm != null) access.require(farm, false);
        return user.getId();
    }
}
