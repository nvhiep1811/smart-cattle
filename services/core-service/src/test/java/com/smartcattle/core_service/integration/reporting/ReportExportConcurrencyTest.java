package com.smartcattle.core_service.integration.reporting;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.domain.reporting.export.ReportExportReader;
import com.smartcattle.core_service.domain.reporting.export.ReportExportRenderer;
import com.smartcattle.core_service.domain.reporting.export.ReportExportRequest;
import com.smartcattle.core_service.domain.reporting.export.ReportExportService;
import com.smartcattle.core_service.domain.reporting.export.ReportExportTable;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;

class ReportExportConcurrencyTest {
    @Test void boundsConcurrentRenderingAndReleasesCapacityAfterFailure() throws Exception {
        var reader = mock(ReportExportReader.class);
        var renderer = mock(ReportExportRenderer.class);
        var service = new ReportExportService(reader, renderer);
        var request = new ReportExportRequest("summary", "pdf", UUID.randomUUID(),
                LocalDate.of(2026, 2, 1), LocalDate.of(2026, 3, 1), null);
        when(reader.read(any())).thenReturn(new ReportExportTable("SmartCattle", Map.of(), List.of("field"), List.of()));
        var entered = new CountDownLatch(2);
        var release = new CountDownLatch(1);
        // Only the slow renderer is controlled; the service admission/release logic is real.
        when(renderer.render(any(), anyString())).thenAnswer(invocation -> {
            entered.countDown();
            if (!release.await(10, TimeUnit.SECONDS)) throw new IOException("Test renderer timed out");
            throw new IOException("Simulated output failure");
        });
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> service.export(request));
            var second = executor.submit(() -> service.export(request));
            try {
                assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
                assertThatThrownBy(() -> service.export(request)).isInstanceOf(AppException.class)
                        .hasMessageContaining("capacity");
            } finally {
                release.countDown();
            }
            assertThatThrownBy(() -> first.get(10, TimeUnit.SECONDS)).hasCauseInstanceOf(IOException.class);
            assertThatThrownBy(() -> second.get(10, TimeUnit.SECONDS)).hasCauseInstanceOf(IOException.class);
        }
        doReturn(new byte[]{1, 2, 3}).when(renderer).render(any(), anyString());
        assertThat(service.export(request)).containsExactly(1, 2, 3);
    }
}
