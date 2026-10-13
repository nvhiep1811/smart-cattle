package com.smartcattle.core_service.domain.notifications.service;

import com.smartcattle.core_service.domain.notifications.repository.NotificationPreferenceRepository;
import com.smartcattle.core_service.domain.notifications.dto.NotificationPreferences;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.tenant.TenantAccessPolicy;
import com.smartcattle.core_service.domain.notifications.dto.NotificationPreferences.Channel;
import com.smartcattle.core_service.domain.notifications.dto.NotificationPreferences.Type;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.ZoneId;
import java.util.EnumSet;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class NotificationPreferenceService {
    private final TenantAccessPolicy access;
    private final NotificationPreferenceRepository repository;

    @Transactional(readOnly = true)
    public NotificationPreferences get(UUID farm) {
        UUID membership = membership(farm);
        return repository.find(membership).orElseGet(() -> new NotificationPreferences(
                EnumSet.allOf(Type.class), EnumSet.of(Channel.IN_APP), false, null, null, "Asia/Ho_Chi_Minh"));
    }

    @Transactional
    public NotificationPreferences replace(UUID farm, NotificationPreferences preferences) {
        UUID membership = membership(farm);
        if (!ZoneId.getAvailableZoneIds().contains(preferences.timeZone())) {
            throw new AppException(ErrorCode.INVALID_INPUT, "A valid IANA time zone is required");
        }
        var start = preferences.quietHoursStart();
        var end = preferences.quietHoursEnd();
        if (preferences.quietHoursEnabled()
                ? start == null || end == null || start.equals(end)
                : start != null || end != null) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Quiet hours require distinct start/end when enabled, otherwise null");
        }
        repository.replace(membership, preferences);
        return repository.find(membership).orElseThrow();
    }

    private UUID membership(UUID farm) {
        if (farm == null) throw new AppException(ErrorCode.INVALID_INPUT, "X-Farm-Id is required");
        return access.require(farm, false).getId();
    }
}
