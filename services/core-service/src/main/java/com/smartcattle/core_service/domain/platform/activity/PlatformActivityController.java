package com.smartcattle.core_service.domain.platform.activity;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.platform.activity.PlatformActivityViews.AccountActivityDay;
import com.smartcattle.core_service.domain.platform.activity.PlatformActivityViews.ActivityStats;
import com.smartcattle.core_service.domain.platform.activity.PlatformActivityViews.FarmUsage;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Account activity, platform use and one farm's use, for the Super Admin console. */
@RestController
@RequiredArgsConstructor
@RequestMapping("/admin")
@PreAuthorize("hasRole('SUPER_ADMIN')")
public class PlatformActivityController {
    private final PlatformActivityService service;

    @GetMapping("/users/{id}/activity")
    @RateLimit(limit = 120, durationSeconds = 60, keyPrefix = "platform_account_activity:", actorScoped = true)
    public ApiResponse<List<AccountActivityDay>> account(@PathVariable UUID id,
                                                         @RequestParam(defaultValue = "140") int days) {
        return ApiResponse.success("Account activity retrieved", service.account(id, days));
    }

    @GetMapping("/stats/activity")
    @RateLimit(limit = 60, durationSeconds = 60, keyPrefix = "platform_activity_stats:", actorScoped = true)
    public ApiResponse<ActivityStats> stats(@RequestParam String from, @RequestParam String to) {
        return ApiResponse.success("Platform activity retrieved", service.stats(date(from), date(to)));
    }

    @GetMapping("/farms/{id}/usage")
    @RateLimit(limit = 120, durationSeconds = 60, keyPrefix = "platform_farm_usage:", actorScoped = true)
    public ApiResponse<FarmUsage> farm(@PathVariable UUID id) {
        return ApiResponse.success("Farm usage retrieved", service.farm(id));
    }

    private static LocalDate date(String value) {
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException | NullPointerException exception) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Expected ISO-8601 date");
        }
    }
}
