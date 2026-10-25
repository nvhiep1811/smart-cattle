package com.smartcattle.core_service.integration.reporting;

import com.fasterxml.jackson.databind.node.DecimalNode;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.TextNode;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.domain.reporting.export.ReportExportRenderer;
import com.smartcattle.core_service.domain.reporting.export.ReportExportTable;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReportExportRenderingTest {
    private final ReportExportRenderer renderer = new ReportExportRenderer();

    @Test void preservesExactLargeDecimalsNullsAndFormulaLikeText() throws Exception {
        var table = new ReportExportTable("SmartCattle - expenses", Map.of("currency", TextNode.valueOf("VND")),
                List.of("amount", "description", "optional"), List.of(List.of(
                DecimalNode.valueOf(new BigDecimal("1234567890123456.78")), TextNode.valueOf("=HYPERLINK(\"https://example.test\")"), NullNode.instance)));
        try (var book = new XSSFWorkbook(new ByteArrayInputStream(renderer.render(table, "xlsx")))) {
            var row = book.getSheet("Data").getRow(1);
            assertThat(row.getCell(0).getStringCellValue()).isEqualTo("1234567890123456.78");
            assertThat(row.getCell(1).getCellType()).isEqualTo(CellType.STRING);
            assertThat(row.getCell(1).getHyperlink()).isNull();
            assertThat(row.getCell(2).getCellType()).isEqualTo(CellType.BLANK);
        }
    }

    @Test void wrapsLongVietnameseRecordsAndProducesReviewImages() throws Exception {
        String note = "Theo dõi chi phí chăm sóc bò tại trang trại. ".repeat(200);
        var table = new ReportExportTable("SmartCattle - expenses", Map.of("period", TextNode.valueOf("2026-02-01 / 2026-03-01")),
                List.of("description", "amount"), List.of(List.of(TextNode.valueOf(note), DecimalNode.valueOf(new BigDecimal("1250000")))));
        byte[] bytes = renderer.render(table, "pdf");
        Path directory = Path.of("target", "export-review");
        Files.createDirectories(directory);
        Files.write(directory.resolve("expenses.pdf"), bytes);
        try (var document = Loader.loadPDF(bytes)) {
            String extracted = new PDFTextStripper().getText(document);
            assertThat(extracted).contains("chăm sóc bò", "1250000");
            String continuous = extracted.replaceAll("(?m)^SmartCattle.*\\R|^Page \\d+\\R", "")
                    .replaceAll("\\s+", " ");
            assertThat(continuous).contains(note.strip());
            assertThat(document.getNumberOfPages()).isGreaterThan(1);
            var raster = new PDFRenderer(document);
            ImageIO.write(raster.renderImageWithDPI(0, 100), "png", directory.resolve("first-page.png").toFile());
            ImageIO.write(raster.renderImageWithDPI(document.getNumberOfPages() - 1, 100), "png", directory.resolve("last-page.png").toFile());
        }
    }

    @Test void unsupportedPdfGlyphIsExplicitErrorButXlsxPreservesIt() throws Exception {
        var table = new ReportExportTable("SmartCattle", Map.of(), List.of("note"), List.of(List.of(TextNode.valueOf("Bò 🐄"))));
        assertThatThrownBy(() -> renderer.render(table, "pdf")).isInstanceOf(AppException.class);
        try (var book = new XSSFWorkbook(new ByteArrayInputStream(renderer.render(table, "xlsx")))) {
            assertThat(book.getSheet("Data").getRow(1).getCell(0).getStringCellValue()).isEqualTo("Bò 🐄");
        }
    }
}
