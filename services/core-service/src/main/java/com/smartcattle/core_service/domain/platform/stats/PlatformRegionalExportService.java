package com.smartcattle.core_service.domain.platform.stats;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import java.io.IOException;
import java.time.Instant;
import java.util.concurrent.Semaphore;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
@PreAuthorize("hasRole('SUPER_ADMIN')")
public class PlatformRegionalExportService {
    private final PlatformStatsService stats;
    private final PlatformRegionalExportRenderer renderer;
    private final Semaphore slots = new Semaphore(2);

    public byte[] export(String scope, Instant from, Instant to, String format) throws IOException {
        if (!slots.tryAcquire()) throw new AppException(ErrorCode.TOO_MANY_REQUESTS, "Export capacity is busy; retry later");
        try {
            // The existing service owns all scope/window/SQL semantics; render after its transaction returns.
            RegionalStatsResponse snapshot = stats.get(scope, from, to);
            return renderer.render(scope, snapshot, format);
        } finally {
            slots.release();
        }
    }
}
