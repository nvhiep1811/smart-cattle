package com.smartcattle.core_service.domain.reporting.export;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.concurrent.Semaphore;

@Service
@RequiredArgsConstructor
public class ReportExportService {
    private final ReportExportReader reader;
    private final ReportExportRenderer renderer;
    private final Semaphore slots = new Semaphore(2);

    public byte[] export(ReportExportRequest request) throws IOException {
        if (!slots.tryAcquire()) throw new AppException(ErrorCode.TOO_MANY_REQUESTS, "Export capacity is busy; retry later");
        try {
            ReportExportTable snapshot = reader.read(request);
            return renderer.render(snapshot, request.format());
        } finally {
            slots.release();
        }
    }
}
