package com.smartcattle.core_service.integration.reporting;

import com.fasterxml.jackson.databind.node.DecimalNode;
import com.fasterxml.jackson.databind.node.TextNode;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.domain.reporting.export.ReportExportRenderer;
import com.smartcattle.core_service.domain.reporting.export.ReportExportTable;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReportExportNumericLimitsTest {
    private final ReportExportRenderer renderer = new ReportExportRenderer();

    @Test void preservesUnderflowAndOverflowAsExactText() throws Exception {
        var table = new ReportExportTable("SmartCattle", Map.of(), List.of("amount"),
                List.of(List.of(DecimalNode.valueOf(new BigDecimal("1E-400"))),
                        List.of(DecimalNode.valueOf(new BigDecimal("1E+400")))));
        try (var book = new XSSFWorkbook(new ByteArrayInputStream(renderer.render(table, "xlsx")))) {
            assertThat(new BigDecimal(book.getSheet("Data").getRow(1).getCell(0).getStringCellValue()))
                    .isEqualByComparingTo("1E-400");
            assertThat(new BigDecimal(book.getSheet("Data").getRow(2).getCell(0).getStringCellValue()))
                    .isEqualByComparingTo("1E+400");
        }
    }

    @Test void rejectsExcessiveDecimalExpansionBeforeRendering() {
        var table = new ReportExportTable("SmartCattle", Map.of(), List.of("amount"),
                List.of(List.of(DecimalNode.valueOf(new BigDecimal("1E+100000")))));
        assertThatThrownBy(() -> renderer.render(table, "pdf")).isInstanceOf(AppException.class);
    }

    @Test void rejectsExcessiveAggregateContentBeforeRendering() {
        var table = new ReportExportTable("SmartCattle", Map.of(), List.of("note"),
                Collections.nCopies(40, List.of(TextNode.valueOf("a".repeat(30000)))));
        assertThatThrownBy(() -> renderer.render(table, "pdf")).isInstanceOf(AppException.class);
    }
}
