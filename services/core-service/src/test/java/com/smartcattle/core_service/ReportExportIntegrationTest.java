package com.smartcattle.core_service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import com.smartcattle.core_service.domain.reporting.export.ReportExportRenderer;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.io.ByteArrayInputStream;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"spring.flyway.default-schema=phase2a4e_export_verify",
        "spring.jpa.properties.hibernate.default_schema=phase2a4e_export_verify",
        "spring.datasource.hikari.schema=phase2a4e_export_verify", "spring.data.redis.database=15"})
@AutoConfigureMockMvc
class ReportExportIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @MockitoSpyBean JdbcTemplate jdbc;
    @MockitoSpyBean ReportExportRenderer renderer;
    record Actor(String token, UUID farm, UUID user) { }

    Actor owner() throws Exception {
        assertThat(jdbc.queryForObject("select current_schema()", String.class)).isEqualTo("phase2a4e_export_verify");
        String n = "export_" + UUID.randomUUID().toString().replace("-", "");
        var response = mvc.perform(post("/onboarding/farms").with(r -> {r.setRemoteAddr(n); return r;})
                .contentType("application/json").content(json.writeValueAsString(Map.of("username", n,
                        "email", n + "@example.test", "password", "StrongPass!123", "farmName", n))))
                .andExpect(status().isCreated()).andReturn().getResponse();
        var d = json.readTree(response.getContentAsString()).path("data");
        return new Actor(d.path("token").asText(), UUID.fromString(d.at("/user/memberships/0/farmId").asText()),
                UUID.fromString(d.at("/user/id").asText()));
    }
    MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder r, Actor a) {
        return r.header("Authorization", "Bearer " + a.token()).header("X-Farm-Id", a.farm())
                .with(request -> {request.setRemoteAddr(a.user().toString()); return request;});
    }
    MockHttpServletResponse export(Actor a, String type, String format, String extra, int expected) throws Exception {
        return mvc.perform(as(get("/reports/" + type + "/export?from=2026-02-01&to=2026-03-01&format=" + format + extra), a))
                .andExpect(status().is(expected)).andReturn().getResponse();
    }
    void expenses(Actor a, int count) {
        jdbc.update("""
                INSERT INTO expense_records(id,farm_id,category,amount,incurred_date,description,created_by,status)
                SELECT gen_random_uuid(),?,'FEED',10,'2026-02-01',?,?,'ACTIVE' FROM generate_series(1,?)
                """, a.farm(), "=SUM(A1:A9) Chi phí thức ăn tiếng Việt", a.user(), count);
    }

    @Test void xlsxIncludesAllPagesUnicodeSafeTextAndApiTotal() throws Exception {
        var a = owner(); expenses(a, 51);
        var response = export(a, "expenses", "xlsx", "", 200);
        assertThat(response.getContentType()).isEqualTo("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        assertThat(response.getHeader("Content-Disposition")).contains("attachment", ".xlsx");
        assertThat(response.getHeader("Cache-Control")).contains("no-store");
        try (var book = new XSSFWorkbook(new ByteArrayInputStream(response.getContentAsByteArray()))) {
            var rows = book.getSheet("Data");
            assertThat(rows.getLastRowNum()).isEqualTo(51);
            assertThat(rows.getRow(1).getCell(4).getCellType()).isEqualTo(CellType.STRING);
            assertThat(rows.getRow(1).getCell(4).getStringCellValue()).contains("=SUM", "tiếng Việt");
            assertThat(rows.getRow(1).getCell(3).getNumericCellValue()).isEqualTo(10);
            var meta = book.getSheet("Metadata");
            boolean found = false;
            for (var row : meta) if (row.getCell(0).getStringCellValue().equals("totalAmount")) {
                assertThat(row.getCell(1).getNumericCellValue()).isEqualTo(510); found = true;
            }
            assertThat(found).isTrue();
        }
        var api = json.readTree(mvc.perform(as(get("/reports/expenses?from=2026-02-01&to=2026-03-01"), a))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("data");
        assertThat(api.path("totalAmount").decimalValue()).isEqualByComparingTo("510");
    }

    @Test void pdfIncludesVietnameseTotalsAndAllRecordsAcrossPages() throws Exception {
        var a = owner(); expenses(a, 51);
        var response = export(a, "expenses", "pdf", "", 200);
        assertThat(response.getContentType()).isEqualTo("application/pdf");
        try (var pdf = Loader.loadPDF(response.getContentAsByteArray())) {
            assertThat(pdf.getNumberOfPages()).isGreaterThan(1);
            String text = new PDFTextStripper().getText(pdf);
            assertThat(text).contains("tiếng Việt", "510", "Record 51");
        }
    }

    @Test void supportsSummarySalesGrowthEmptyExportsWithoutInventedData() throws Exception {
        var a = owner();
        for (String type : List.of("summary", "sales", "growth")) {
            for (String format : List.of("pdf", "xlsx")) {
                var response = export(a, type, format, "", 200);
                if (format.equals("xlsx")) {
                    try (var book = new XSSFWorkbook(new ByteArrayInputStream(response.getContentAsByteArray()))) {
                        assertThat(book.getSheet("Data").getLastRowNum()).isZero();
                    }
                } else try (var pdf = Loader.loadPDF(response.getContentAsByteArray())) {
                    assertThat(new PDFTextStripper().getText(pdf)).contains("SmartCattle", a.farm().toString());
                }
            }
        }
    }

    @Test void rejectsOversizeInsteadOfTruncatingAndEnforcesPermissions() throws Exception {
        var a = owner(); expenses(a, 1001);
        for (String format : List.of("pdf", "xlsx")) {
            var error = export(a, "expenses", format, "", 400);
            assertThat(json.readTree(error.getContentAsString()).path("code").asText()).isEqualTo("INVALID_INPUT");
            assertThat(error.getHeader("Content-Disposition")).isNull();
        }
        var b = owner();
        mvc.perform(get("/reports/summary/export?from=2026-02-01&to=2026-03-01&format=pdf")
                .header("Authorization", "Bearer " + b.token()).header("X-Farm-Id", a.farm()))
                .andExpect(status().isForbidden());
        jdbc.update("update farm_memberships set farm_role='FIELD_WORKER' where farm_id=? and user_id=?", a.farm(), a.user());
        export(a, "summary", "pdf", "", 403);
        mvc.perform(get("/reports/summary/export?from=2026-02-01&to=2026-03-01&format=pdf"))
                .andExpect(status().isUnauthorized());
    }

    @Test void rejectsUnknownOrIgnoredFiltersAndMalformedFormats() throws Exception {
        var a = owner();
        export(a, "unknown", "pdf", "", 400);
        export(a, "summary", "csv", "", 400);
        for (String extra : List.of("&page=1", "&barnId=" + UUID.randomUUID(), "&cattleId=" + UUID.randomUUID(),
                "&from=2026-01-01", "&format=xlsx")) export(a, "expenses", "pdf", extra, 400);
        mvc.perform(as(get("/reports/summary/export?format=pdf"), a)).andExpect(status().isBadRequest());
    }

    @Test @SuppressWarnings("unchecked")
    void snapshotSpansAllPagesAndRenderingDoesNotHoldTransaction() throws Exception {
        var a = owner(); expenses(a, 51);
        var armed = new AtomicBoolean(true);
        var rendered = new AtomicBoolean(false);
        doAnswer(invocation -> {
            Object result = invocation.callRealMethod();
            String sql = invocation.getArgument(0);
            if (sql.contains("count(*) count") && sql.contains("expense_records") && armed.compareAndSet(true, false)) {
                try (var pool = Executors.newSingleThreadExecutor()) {
                    pool.submit(() -> expenses(a, 1)).get(10, TimeUnit.SECONDS);
                }
            }
            return result;
        }).when(jdbc).queryForObject(anyString(), any(RowMapper.class), any(Object[].class));
        doAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            rendered.set(true);
            return invocation.callRealMethod();
        }).when(renderer).render(any(), anyString());
        try {
            var response = export(a, "expenses", "xlsx", "", 200);
            try (var book = new XSSFWorkbook(new ByteArrayInputStream(response.getContentAsByteArray()))) {
                assertThat(book.getSheet("Data").getLastRowNum()).isEqualTo(51);
            }
            assertThat(armed).isFalse();
            assertThat(rendered).isTrue();
            var next = export(a, "expenses", "xlsx", "", 200);
            try (var book = new XSSFWorkbook(new ByteArrayInputStream(next.getContentAsByteArray()))) {
                assertThat(book.getSheet("Data").getLastRowNum()).isEqualTo(52);
            }
        } finally {
            reset(jdbc, renderer);
        }
    }

    JsonNode create(Actor a, String path, Object body) throws Exception {
        return json.readTree(mvc.perform(as(post(path), a).header("Idempotency-Key", UUID.randomUUID())
                .contentType("application/json").content(json.writeValueAsString(body)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("data");
    }

    @Test void exportsActualSaleAndFilteredGrowthValues() throws Exception {
        var a = owner();
        var cattle = create(a, "/cattle", Map.of("code", "EX" + UUID.randomUUID(), "breed", "Brahman", "sex", "MALE",
                "birthDate", "2024-01-01", "source", "Purchased", "entryDate", "2026-01-01", "purchasePrice", 1000,
                "initialWeightKg", 200, "initialHealthStatus", "HEALTHY")).path("id").asText();
        create(a, "/cattle/" + cattle + "/growth-records", Map.of("measuredAt", "2026-02-01T00:00:00", "weightKg", 231));
        var growth = export(a, "growth", "xlsx", "&cattleId=" + cattle, 200);
        try (var book = new XSSFWorkbook(new ByteArrayInputStream(growth.getContentAsByteArray()))) {
            var rows = book.getSheet("Data");
            assertThat(rows.getLastRowNum()).isEqualTo(1);
            assertThat(rows.getRow(1).getCell(1).getStringCellValue()).isEqualTo(cattle);
            assertThat(rows.getRow(1).getCell(3).getNumericCellValue()).isEqualTo(231);
            assertThat(rows.getRow(1).getCell(4).getNumericCellValue()).isEqualTo(1);
        }
        var preview = create(a, "/sale-transactions/preview", Map.of("soldAt", "2026-02-02T00:00:00", "buyerInfo", "Người mua",
                "documentCode", "EXPORT-TEST", "items", List.of(Map.of("cattleId", cattle, "actualWeightKg", 300, "pricePerKg", 10))));
        create(a, "/sale-transactions/confirm", Map.of("previewId", preview.path("id").asText()));
        var sales = export(a, "sales", "xlsx", "", 200);
        try (var book = new XSSFWorkbook(new ByteArrayInputStream(sales.getContentAsByteArray()))) {
            var rows = book.getSheet("Data");
            assertThat(rows.getLastRowNum()).isEqualTo(1);
            assertThat(rows.getRow(1).getCell(2).getStringCellValue()).isEqualTo("Người mua");
            assertThat(rows.getRow(1).getCell(4).getNumericCellValue()).isEqualTo(1);
            assertThat(rows.getRow(1).getCell(5).getNumericCellValue()).isEqualTo(300);
            assertThat(rows.getRow(1).getCell(6).getNumericCellValue()).isEqualTo(3000);
        }
    }
}
