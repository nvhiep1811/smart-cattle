package com.smartcattle.core_service.domain.notifications.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalTime;
import java.util.Set;

public record NotificationPreferences(
        @NotNull @Size(max = 4) Set<@NotNull Type> enabledTypes,
        @NotNull @Size(max = 3) Set<@NotNull Channel> channels,
        @NotNull Boolean quietHoursEnabled,
        LocalTime quietHoursStart,
        LocalTime quietHoursEnd,
        @NotBlank @Size(max = 80) String timeZone) {
    public enum Type { SCHEDULE, HEALTH, WORK, SYSTEM }
    public enum Channel { IN_APP, PUSH, EMAIL }
}
