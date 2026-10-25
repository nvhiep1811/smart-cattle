package com.smartcattle.core_service.integration.platform;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.platform.stats.PlatformRegionalExportRenderer;
import com.smartcattle.core_service.domain.platform.stats.PlatformRegionalExportService;
import com.smartcattle.core_service.domain.platform.stats.PlatformStatsService;
import com.smartcattle.core_service.domain.platform.stats.RegionalStatsResponse;
import com.smartcattle.core_service.domain.reporting.export.ReportExportRenderer;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PlatformRegionalExportCapacityTest {
    @Test void excessConcurrentRequestsAreRejectedAndFailedQueriesReleaseCapacity() throws Exception {
        var stats = mock(PlatformStatsService.class); // Substitute the slow database boundary only.
        var service = new PlatformRegionalExportService(stats,
                new PlatformRegionalExportRenderer(new ReportExportRenderer()));
        var from = Instant.parse("2040-01-01T00:00:00Z");
        var to = Instant.parse("2040-02-01T00:00:00Z");
        var entered = new CountDownLatch(2);
        var release = new CountDownLatch(1);
        var calls = new AtomicInteger();
        when(stats.get("vn", from, to)).thenAnswer(invocation -> {
            if (calls.incrementAndGet() <= 2) {
                entered.countDown();
                if (!release.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Test barrier timed out");
                throw new AppException(ErrorCode.SERVICE_UNAVAILABLE);
            }
            return new RegionalStatsResponse(from, to, List.of());
        });
        var executor = Executors.newFixedThreadPool(2);
        try {
            var first = executor.submit(() -> service.export("vn", from, to, "XLSX"));
            var second = executor.submit(() -> service.export("vn", from, to, "XLSX"));
            assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
            assertThatThrownBy(() -> service.export("vn", from, to, "XLSX"))
                    .isInstanceOfSatisfying(AppException.class,
                            ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.TOO_MANY_REQUESTS));
            release.countDown();
            for (var result : List.of(first, second)) {
                assertThatThrownBy(() -> result.get(10, TimeUnit.SECONDS))
                        .isInstanceOf(ExecutionException.class).hasCauseInstanceOf(AppException.class);
            }
            try (var workbook = new XSSFWorkbook(new ByteArrayInputStream(service.export("vn", from, to, "XLSX")))) {
                assertThat(workbook.getSheet("Data").getLastRowNum()).isZero();
            }
        } finally {
            release.countDown();
            executor.shutdownNow();
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }
    }
}
