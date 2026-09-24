package com.smartcattle.core_service.domain.reporting.export;

import com.smartcattle.core_service.common.annotation.RateLimit;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.UUID;

@RestController
@RequestMapping("/reports")
@RequiredArgsConstructor
public class ReportExportController {
    private final ReportExportService service;

    @GetMapping("/{reportType}/export")
    @RateLimit(limit = 10, durationSeconds = 60, keyPrefix = "report_export:")
    public ResponseEntity<byte[]> export(@PathVariable String reportType,
            @RequestHeader(value = "X-Farm-Id", required = false) UUID farm,
            @RequestParam MultiValueMap<String, String> query) throws IOException {
        ReportExportRequest request = ReportExportRequest.parse(reportType, farm, query);
        byte[] bytes = service.export(request);
        String filename = "smartcattle-" + request.type() + "-" + request.from() + "-" + request.to() + "." + request.format();
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(request.format().equals("pdf") ? "application/pdf"
                        : "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(filename).build().toString())
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header("X-Content-Type-Options", "nosniff")
                .contentLength(bytes.length).body(bytes);
    }
}
