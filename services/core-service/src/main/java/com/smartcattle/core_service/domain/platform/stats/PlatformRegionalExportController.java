package com.smartcattle.core_service.domain.platform.stats;

import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import java.io.IOException;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@RequestMapping("/admin/stats/regions")
@PreAuthorize("hasRole('SUPER_ADMIN')")
public class PlatformRegionalExportController {
    private final PlatformRegionalExportService service;

    @GetMapping("/export")
    @RateLimit(limit = 10, durationSeconds = 60, keyPrefix = "platform_regional_export:")
    public ResponseEntity<byte[]> export(@RequestParam MultiValueMap<String, String> query) throws IOException {
        Set<String> allowed = Set.of("scope", "from", "to", "format");
        if (!query.keySet().stream().allMatch(allowed::contains)
                || !query.values().stream().allMatch(values -> values.size() == 1)) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Unknown or repeated export parameter");
        }
        String format = query.getFirst("format");
        if (!"PDF".equals(format) && !"XLSX".equals(format)) {
            throw new AppException(ErrorCode.INVALID_INPUT, "format must be PDF or XLSX");
        }
        String scope = query.getFirst("scope");
        byte[] bytes = service.export(scope, parse(query.getFirst("from")), parse(query.getFirst("to")), format);
        String filename = "smartcattle-platform-regions-" + (scope == null ? "vn" : scope)
                + "." + format.toLowerCase(Locale.ROOT);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(format.equals("PDF") ? "application/pdf"
                        : "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(filename).build().toString())
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header("X-Content-Type-Options", "nosniff")
                .contentLength(bytes.length).body(bytes);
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
