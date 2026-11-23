package com.smartcattle.core_service.domain.platform.stats;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@RequestMapping("/admin/stats")
@PreAuthorize("hasRole('SUPER_ADMIN')")
public class PlatformStatsController {
    private final PlatformStatsService service;
    private final PlatformOverviewService overview;

    @GetMapping("/overview")
    public ApiResponse<PlatformOverviewView> overview(@RequestParam(required = false) String from,
                                                     @RequestParam(required = false) String to) {
        return ApiResponse.success("Platform overview retrieved", overview.get(date(from), date(to)));
    }

    private LocalDate date(String value) {
        if (value == null) return null;
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException exception) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Expected ISO-8601 date");
        }
    }

    @GetMapping("/regions")
    public ApiResponse<RegionalStatsResponse> regions(@RequestParam(required = false) String scope,
                                                      @RequestParam(required = false) String from,
                                                      @RequestParam(required = false) String to) {
        return ApiResponse.success("Regional statistics retrieved", service.get(scope, parse(from), parse(to)));
    }

    private Instant parse(String value) {
        if (value == null) return null;
        try {
            return Instant.parse(value);
        } catch (DateTimeParseException exception) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Expected ISO-8601 timestamp");
        }
    }
}
