package com.smartcattle.core_service.integration.platform;

import com.smartcattle.core_service.domain.platform.stats.RegionalStatsResponse;
import com.smartcattle.core_service.domain.platform.stats.PlatformRegionalExportRenderer;
import com.smartcattle.core_service.domain.reporting.export.ReportExportRenderer;
import java.io.ByteArrayInputStream;
import java.time.Instant;
import java.util.List;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PlatformRegionalExportRenderingTest {
    private static final Instant FROM = Instant.parse("2040-01-01T00:00:00Z");
    private static final Instant TO = Instant.parse("2040-02-01T00:00:00Z");

    private byte[] render(RegionalStatsResponse data, String format) throws Exception {
        return new PlatformRegionalExportRenderer(new ReportExportRenderer()).render("vn", data, format);
    }

    @Test void xlsxPreservesUnicodeUnknownNumericSumsAndFormulaLikeNames() throws Exception {
        var data = new RegionalStatsResponse(FROM, TO, List.of(
                new RegionalStatsResponse.Item("15", "Lào Cai", 3, 2, 125000),
                new RegionalStatsResponse.Item("UNKNOWN", "=SUM(A1:A2)", 4, 1, 75000)));
        try (var book = new XSSFWorkbook(new ByteArrayInputStream(render(data, "XLSX")))) {
            var rows = book.getSheet("Data");
            assertThat(rows.getLastRowNum()).isEqualTo(2);
            assertThat(rows.getRow(1).getCell(1).getStringCellValue()).isEqualTo("Lào Cai");
            assertThat(rows.getRow(2).getCell(0).getStringCellValue()).isEqualTo("UNKNOWN");
            assertThat(rows.getRow(2).getCell(1).getCellType()).isEqualTo(CellType.STRING);
            assertThat(rows.getRow(2).getCell(1).getStringCellValue()).isEqualTo("=SUM(A1:A2)");
            assertThat(rows.getRow(1).getCell(4).getNumericCellValue()).isEqualTo(125000);
            assertThat(PlatformRegionalExportIntegrationTest.metadata(book)).containsEntry("totalFarms", "7")
                    .containsEntry("newFarms", "3").containsEntry("subscriptionRevenueVnd", "200000")
                    .containsEntry("scope", "vn").containsEntry("from", FROM.toString()).containsEntry("to", TO.toString());
        }
    }

    @Test void pdfPreservesVietnameseUnknownAndExactSumsBeyondLongRange() throws Exception {
        var data = new RegionalStatsResponse(FROM, TO, List.of(
                new RegionalStatsResponse.Item("15", "Lào Cai", 3, 2, Long.MAX_VALUE),
                new RegionalStatsResponse.Item("UNKNOWN", "Chưa xác định", 4, 1, Long.MAX_VALUE)));
        try (var pdf = Loader.loadPDF(render(data, "PDF"))) {
            assertThat(new PDFTextStripper().getText(pdf)).contains("Lào Cai", "UNKNOWN", "Chưa xác định",
                    "totalFarms: 7", "newFarms: 3", "subscriptionRevenueVnd: 18446744073709551614");
        }
        try (var book = new XSSFWorkbook(new ByteArrayInputStream(render(data, "XLSX")))) {
            assertThat(PlatformRegionalExportIntegrationTest.metadata(book))
                    .containsEntry("subscriptionRevenueVnd", "18446744073709551614");
            assertThat(book.getSheet("Data").getRow(1).getCell(4).getStringCellValue())
                    .isEqualTo("9223372036854775807");
        }
    }

    @Test void emptySnapshotProducesZeroSummaryAndNoInventedUnknownRow() throws Exception {
        var empty = new RegionalStatsResponse(FROM, TO, List.of());
        try (var book = new XSSFWorkbook(new ByteArrayInputStream(render(empty, "XLSX")))) {
            assertThat(book.getSheet("Data").getLastRowNum()).isZero();
            assertThat(PlatformRegionalExportIntegrationTest.metadata(book)).containsEntry("recordCount", "0")
                    .containsEntry("totalFarms", "0").containsEntry("newFarms", "0")
                    .containsEntry("subscriptionRevenueVnd", "0");
        }
        try (var pdf = Loader.loadPDF(render(empty, "PDF"))) {
            assertThat(new PDFTextStripper().getText(pdf)).contains("recordCount: 0", "subscriptionRevenueVnd: 0")
                    .doesNotContain("Record 1", "UNKNOWN");
        }
    }
}
