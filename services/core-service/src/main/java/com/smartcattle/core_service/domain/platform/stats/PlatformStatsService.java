package com.smartcattle.core_service.domain.platform.stats;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import java.time.Duration;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@PreAuthorize("hasRole('SUPER_ADMIN')")
public class PlatformStatsService {
    private static final Duration DEFAULT_WINDOW = Duration.ofDays(30);
    private static final Duration MAX_WINDOW = Duration.ofDays(366);
    private final PlatformStatsRepository repository;

    @Transactional(readOnly = true)
    public RegionalStatsResponse get(String scope, Instant from, Instant to) {
        if (scope == null) scope = "vn";
        if (!"vn".equals(scope) && !"world".equals(scope)) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Unknown regional statistics scope");
        }
        if (from == null && to == null) {
            to = Instant.now();
            from = to.minus(DEFAULT_WINDOW);
        } else if (from == null || to == null || !from.isBefore(to)
                || Duration.between(from, to).compareTo(MAX_WINDOW) > 0) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Invalid regional statistics window");
        }
        return new RegionalStatsResponse(from, to, repository.regions(scope, from, to));
    }
}
