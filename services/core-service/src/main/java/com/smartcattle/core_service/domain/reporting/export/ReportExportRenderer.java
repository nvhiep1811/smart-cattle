package com.smartcattle.core_service.domain.reporting.export;

import com.fasterxml.jackson.databind.JsonNode;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.text.Normalizer;

/** Renders detached report values without holding a database transaction. */
@Component
public class ReportExportRenderer {
    public byte[] render(ReportExportTable table, String format) throws IOException {
        long characters = table.title().length();
        for (var entry : table.metadata().entrySet()) characters += entry.getKey().length() + text(entry.getValue()).length();
        for (var row : table.rows()) {
            for (JsonNode value : row) characters += text(value).length();
            if (characters > 1_000_000) throw new AppException(ErrorCode.INVALID_INPUT, "Export content exceeds limit; narrow the period or filter");
        }
        if (characters > 1_000_000) throw new AppException(ErrorCode.INVALID_INPUT, "Export content exceeds limit; narrow the period or filter");
        return switch (format) {
            case "pdf" -> pdf(table);
            case "xlsx" -> xlsx(table);
            default -> throw new AppException(ErrorCode.INVALID_INPUT, "Unsupported export format");
        };
    }

    private byte[] xlsx(ReportExportTable table) throws IOException {
        try (var book = new XSSFWorkbook(); var output = new ByteArrayOutputStream()) {
            CellStyle body = book.createCellStyle();
            body.setWrapText(true);
            body.setDataFormat(book.createDataFormat().getFormat("0.###############"));
            CellStyle header = book.createCellStyle();
            var font = book.createFont();
            font.setBold(true);
            header.setFont(font);
            header.setFillForegroundColor(IndexedColors.LIGHT_GREEN.getIndex());
            header.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            Sheet metadata = book.createSheet("Metadata");
            int index = 0;
            for (var entry : table.metadata().entrySet()) {
                var row = metadata.createRow(index++);
                row.createCell(0).setCellValue(entry.getKey());
                row.getCell(0).setCellStyle(header);
                writeCell(row.createCell(1), entry.getValue(), body);
                row.setHeightInPoints(Math.min(409, 15 * Math.max(1, (text(entry.getValue()).length() + 69) / 70)));
            }
            metadata.setColumnWidth(0, 32 * 256);
            metadata.setColumnWidth(1, 75 * 256);
            Sheet data = book.createSheet("Data");
            var headings = data.createRow(0);
            for (int col = 0; col < table.columns().size(); col++) {
                var cell = headings.createCell(col);
                cell.setCellValue(table.columns().get(col));
                cell.setCellStyle(header);
                data.setColumnWidth(col, 40 * 256);
            }
            index = 1;
            for (var values : table.rows()) {
                var row = data.createRow(index++);
                int lines = 1;
                for (int col = 0; col < values.size(); col++) {
                    writeCell(row.createCell(col), values.get(col), body);
                    lines = Math.max(lines, (text(values.get(col)).length() + 34) / 35);
                }
                row.setHeightInPoints(Math.min(409, lines * 15));
            }
            data.createFreezePane(0, 1);
            data.setAutoFilter(new CellRangeAddress(0, table.rows().size(), 0, table.columns().size() - 1));
            book.write(output);
            return output.toByteArray();
        }
    }

    private void writeCell(Cell cell, JsonNode value, CellStyle style) {
        cell.setCellStyle(style);
        if (value.isNull() || value.isMissingNode()) return;
        if (value.isNumber() && excelNumber(value.decimalValue())) {
            cell.setCellValue(value.doubleValue());
        } else {
            String content = text(value);
            if (content.length() > 32767) throw new AppException(ErrorCode.INVALID_INPUT, "Text exceeds XLSX cell limit");
            // Explicit string cells: user text is never interpreted as an Excel formula.
            cell.setCellValue(content);
        }
    }

    private static String text(JsonNode value) {
        if (value.isNull() || value.isMissingNode()) return "";
        if (value.isNumber()) {
            BigDecimal number = value.decimalValue();
            long length = Math.max((long) number.precision(), Math.max((long) number.scale() + 2,
                    (long) number.precision() - number.scale())) + 2;
            if (length > 32767) throw new AppException(ErrorCode.INVALID_INPUT, "Number exceeds export text limit");
            return number.toPlainString();
        }
        String result = value.asText();
        if (result.length() > 32767) throw new AppException(ErrorCode.INVALID_INPUT, "Text exceeds export cell limit");
        return result;
    }

    private static boolean excelNumber(BigDecimal number) {
        double converted = number.doubleValue();
        return number.precision() <= 15 && Double.isFinite(converted)
                && (number.signum() == 0 || Math.abs(converted) >= Double.MIN_NORMAL)
                && BigDecimal.valueOf(converted).compareTo(number) == 0;
    }

    private byte[] pdf(ReportExportTable table) throws IOException {
        try (var document = new PDDocument(); var output = new ByteArrayOutputStream();
             var fontInput = new ClassPathResource("fonts/NotoSans-Regular.ttf").getInputStream()) {
            var font = PDType0Font.load(document, fontInput, true);
            try (var writer = new PdfWriter(document, font, table.title())) {
                for (var entry : table.metadata().entrySet()) writer.line(entry.getKey() + ": " + text(entry.getValue()));
                int index = 0;
                for (var values : table.rows()) {
                    writer.line("");
                    writer.line("Record " + ++index);
                    for (int col = 0; col < values.size(); col++) {
                        writer.line(table.columns().get(col) + ": " + text(values.get(col)));
                    }
                }
            }
            document.save(output);
            return output.toByteArray();
        } catch (IllegalArgumentException ex) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Report contains characters unsupported by the PDF font; use XLSX");
        }
    }

    private static final class PdfWriter implements AutoCloseable {
        private final PDDocument document;
        private final PDType0Font font;
        private final String title;
        private PDPageContentStream stream;
        private float y;

        private PdfWriter(PDDocument document, PDType0Font font, String title) throws IOException {
            this.document = document;
            this.font = font;
            this.title = title;
            newPage();
        }

        private void newPage() throws IOException {
            if (document.getNumberOfPages() >= 400) throw new AppException(ErrorCode.INVALID_INPUT, "PDF exceeds 400 pages; narrow the period or filter");
            if (stream != null) stream.close();
            var page = new PDPage(PDRectangle.A4);
            document.addPage(page);
            stream = new PDPageContentStream(document, page);
            draw(title, 800, 14);
            draw("Page " + document.getNumberOfPages(), 28, 9);
            y = 773;
        }

        private void draw(String value, float position, float size) throws IOException {
            stream.beginText();
            stream.setFont(font, size);
            stream.newLineAtOffset(40, position);
            stream.showText(value);
            stream.endText();
        }

        private void line(String value) throws IOException {
            String normalized = Normalizer.normalize(value, Normalizer.Form.NFC).replaceAll("[\\p{Cc}\\p{Cf}]", " ");
            StringBuilder part = new StringBuilder();
            float width = 0;
            for (int offset = 0; offset < normalized.length();) {
                int codepoint = normalized.codePointAt(offset);
                String character = new String(Character.toChars(codepoint));
                float next = font.getStringWidth(character) * 9 / 1000;
                while (width + next > PDRectangle.A4.getWidth() - 80 && !part.isEmpty()) {
                    int breakAt = part.lastIndexOf(" ");
                    if (breakAt > 0) {
                        flush(part.substring(0, breakAt));
                        part.delete(0, breakAt + 1);
                        width = font.getStringWidth(part.toString()) * 9 / 1000;
                    } else {
                        // A single identifier longer than the printable width must still fit.
                        flush(part.toString());
                        part.setLength(0);
                        width = 0;
                    }
                }
                part.append(character);
                width += next;
                offset += Character.charCount(codepoint);
            }
            flush(part.toString());
        }

        private void flush(String line) throws IOException {
            if (y < 50) newPage();
            draw(line, y, 9);
            y -= 13;
        }

        @Override public void close() throws IOException {
            if (stream != null) stream.close();
        }
    }
}
