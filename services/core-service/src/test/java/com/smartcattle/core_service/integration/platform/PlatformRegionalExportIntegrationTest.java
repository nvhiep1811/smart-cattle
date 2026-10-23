package com.smartcattle.core_service.integration.platform;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.auth.entity.PlatformRole;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class PlatformRegionalExportIntegrationTest {
    private static final String FROM = "2040-01-01T00:00:00Z";
    private static final String TO = "2040-02-01T00:00:00Z";
    private static final String PATH = "/admin/stats/regions/export";
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired JwtService tokens;

    private User actor(boolean admin) {
        String name = "region_export_" + UUID.randomUUID();
        return users.saveAndFlush(User.builder().username(name).email(name + "@example.test")
                .password("unused-test-hash").platformRole(admin ? PlatformRole.SUPER_ADMIN : null).build());
    }

    private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder request, User actor) {
        return request.header("Authorization", "Bearer " + tokens.generateToken(actor))
                .with(r -> { r.setRemoteAddr(UUID.randomUUID().toString()); return r; });
    }

    private UUID farm(String country, String province, String when) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name,country_code,province_code,created_at) VALUES (?,?,?,?,?)",
                id, "PRIVATE_FARM_" + id, country, province, Timestamp.from(Instant.parse(when)));
        return id;
    }

    private void settlement(User actor, UUID farm, String country, String province, String when,
                            long amount, String state, String currency) {
        UUID order = UUID.randomUUID(), event = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO subscription_orders(id,farm_id,actor_id,idempotency_key,plan_id,plan_version,
                    operation,offer,status,created_at,expires_at)
                VALUES (?,?,?,?,(SELECT id FROM service_plans WHERE is_default),0,'PURCHASE','{}','EXPIRED',
                    '2039-01-01','2039-01-02')
                """, order, farm, actor.getId(), order.toString());
        jdbc.update("""
                INSERT INTO subscription_payment_events(id,provider_channel,event_hash,provider_order_code,
                    payment_link_id,provider_reference,amount,currency,provider_code,provider_success,received_at,state)
                VALUES (?,'export-test',?,1,?,?,?,'VND','00',true,'2039-01-01','APPLIED')
                """, event, event.toString().replace("-", "").repeat(2), event.toString(), event.toString(), amount);
        jdbc.update("""
                INSERT INTO subscription_payment_settlements(id,subscription_order_id,payment_event_id,farm_id,
                    status,expected_amount,paid_amount,currency,created_at,applied_at,country_code_at_apply,province_code_at_apply)
                VALUES (?,?,?,?,?,?,?,?, '2039-01-01',?,?,?)
                """, UUID.randomUUID(), order, event, farm, state, amount, amount, currency,
                Timestamp.from(Instant.parse(when)), country, province);
    }

    @ParameterizedTest
    @CsvSource({"vn,XLSX", "world,XLSX", "vn,PDF", "world,PDF"})
    void matchesRegionalApiFiltersRowsAndSumsWithoutFarmBusinessData(String scope, String format) throws Exception {
        User admin = actor(true);
        JsonNode baseline = json.readTree(mvc.perform(as(get("/admin/stats/regions").param("scope", scope)
                        .param("from", FROM).param("to", TO), admin)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).path("data");
        long baselineRevenue = 0;
        for (JsonNode item : baseline.path("items")) baselineRevenue += item.path("subscriptionRevenueVnd").asLong();
        UUID vn = farm("VN", "15", FROM);
        farm("VN", null, TO);
        UUID foreign = farm("TH", null, FROM);
        farm(null, null, FROM);
        settlement(admin, vn, "VN", "15", FROM, 125000, "APPLIED", "VND");
        settlement(admin, vn, "VN", null, FROM, 75000, "APPLIED", "VND");
        settlement(admin, vn, null, null, FROM, 30000, "APPLIED", "VND");
        settlement(admin, foreign, "TH", null, FROM, 50000, "APPLIED", "VND");
        settlement(admin, vn, "VN", "15", TO, 910001, "APPLIED", "VND");
        settlement(admin, vn, "VN", "15", FROM, 910002, "REJECTED", "VND");
        settlement(admin, vn, "VN", "15", FROM, 910003, "APPLIED", "USD");
        JsonNode data = json.readTree(mvc.perform(as(get("/admin/stats/regions").param("scope", scope)
                        .param("from", FROM).param("to", TO), admin)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).path("data");
        var response = mvc.perform(as(get(PATH).param("scope", scope).param("from", FROM).param("to", TO)
                        .param("format", format), admin)).andExpect(status().isOk()).andReturn().getResponse();
        assertThat(response.getHeader("Content-Disposition")).contains("attachment", "." + format.toLowerCase());
        assertThat(response.getHeader("Cache-Control")).contains("no-store");
        assertThat(response.getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(response.getContentLength()).isEqualTo(response.getContentAsByteArray().length);
        long farms = 0, fresh = 0, revenue = 0;
        for (JsonNode item : data.path("items")) {
            farms += item.path("totalFarms").asLong();
            fresh += item.path("newFarms").asLong();
            revenue += item.path("subscriptionRevenueVnd").asLong();
        }
        assertThat(revenue - baselineRevenue).isEqualTo(scope.equals("vn") ? 200000 : 280000);
        if (format.equals("XLSX")) {
            assertThat(response.getContentType()).isEqualTo("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
            try (var book = new XSSFWorkbook(new ByteArrayInputStream(response.getContentAsByteArray()))) {
                assertThat(metadata(book)).containsEntry("scope", scope).containsEntry("from", FROM).containsEntry("to", TO)
                        .containsEntry("totalFarms", Long.toString(farms)).containsEntry("newFarms", Long.toString(fresh))
                        .containsEntry("subscriptionRevenueVnd", Long.toString(revenue));
                var rows = book.getSheet("Data");
                assertThat(rows.getLastRowNum()).isEqualTo(data.path("items").size());
                int row = 1;
                for (JsonNode item : data.path("items")) {
                    var cells = rows.getRow(row++);
                    assertThat(cells.getCell(0).getStringCellValue()).isEqualTo(item.path("code").asText());
                    assertThat(cells.getCell(1).getStringCellValue()).isEqualTo(item.path("name").asText());
                    assertThat(cells.getCell(2).getNumericCellValue()).isEqualTo(item.path("totalFarms").asLong());
                    assertThat(cells.getCell(3).getNumericCellValue()).isEqualTo(item.path("newFarms").asLong());
                    assertThat(cells.getCell(4).getNumericCellValue()).isEqualTo(item.path("subscriptionRevenueVnd").asLong());
                    assertThat(cells.getLastCellNum()).isEqualTo((short) 5);
                }
            }
        } else {
            assertThat(response.getContentType()).isEqualTo("application/pdf");
            try (var pdf = Loader.loadPDF(response.getContentAsByteArray())) {
                String text = new PDFTextStripper().getText(pdf);
                assertThat(text).contains("scope: " + scope, "from: " + FROM, "to: " + TO,
                        "totalFarms: " + farms, "newFarms: " + fresh, "subscriptionRevenueVnd: " + revenue,
                        "UNKNOWN", "Chưa xác định").doesNotContain("PRIVATE_FARM_", "910001", "910002", "910003");
                for (JsonNode item : data.path("items")) assertThat(text).contains("code: " + item.path("code").asText(),
                        "name: " + item.path("name").asText());
            }
        }
    }

    @Test void enforcesAnonymousOwnerWorkerAndDisabledAdminAccess() throws Exception {
        mvc.perform(get(PATH).param("format", "XLSX")).andExpect(status().isUnauthorized());
        for (String role : List.of("FARM_OWNER", "FIELD_WORKER")) {
            User user = actor(false);
            UUID farm = farm("VN", "15", FROM);
            jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,?)",
                    UUID.randomUUID(), farm, user.getId(), role);
            mvc.perform(as(get(PATH).param("format", "XLSX").header("X-Farm-Id", farm), user))
                    .andExpect(status().isForbidden());
        }
        User disabled = actor(true);
        var request = as(get(PATH).param("format", "PDF"), disabled);
        disabled.setEnabled(false);
        users.saveAndFlush(disabled);
        mvc.perform(request).andExpect(status().isUnauthorized());
    }

    @Test void rejectsMalformedUnsupportedRepeatedAndIgnoredParameters() throws Exception {
        User admin = actor(true);
        for (String query : List.of("", "format=csv", "format=pdf", "format=XLSX&scope=EU",
                "format=XLSX&from=" + FROM, "format=XLSX&from=oops&to=" + TO,
                "format=XLSX&from=" + TO + "&to=" + FROM,
                "format=XLSX&from=" + FROM + "&to=2042-01-01T00:00:00Z",
                "format=XLSX&format=PDF", "format=XLSX&scope=vn&scope=world",
                "format=XLSX&page=1", "format=XLSX&farmId=" + UUID.randomUUID())) {
            MockHttpServletResponse response = mvc.perform(as(get(PATH + "?" + query), admin))
                    .andExpect(status().isBadRequest()).andReturn().getResponse();
            assertThat(json.readTree(response.getContentAsString()).path("code").asText()).isEqualTo("INVALID_INPUT");
            assertThat(response.getHeader("Content-Disposition")).isNull();
        }
    }

    @Test void omittedFiltersUseVietnamAndThirtyDayWindow() throws Exception {
        Instant before = Instant.now();
        var response = mvc.perform(as(get(PATH).param("format", "XLSX"), actor(true)))
                .andExpect(status().isOk()).andReturn().getResponse();
        try (var book = new XSSFWorkbook(new ByteArrayInputStream(response.getContentAsByteArray()))) {
            var meta = metadata(book);
            assertThat(meta).containsEntry("scope", "vn");
            Instant to = Instant.parse(meta.get("to"));
            assertThat(to).isBetween(before, Instant.now());
            assertThat(Instant.parse(meta.get("from"))).isEqualTo(to.minusSeconds(30 * 86400));
        }
    }

    @Test void appliesExistingSlidingWindowRateLimitToExportRoute() throws Exception {
        User admin = actor(true);
        String ip = UUID.randomUUID().toString();
        for (int attempt = 0; attempt < 11; attempt++) {
            var response = mvc.perform(as(get(PATH).param("format", "INVALID"), admin)
                            .with(r -> { r.setRemoteAddr(ip); return r; }))
                    .andExpect(status().is(attempt < 10 ? 400 : 429)).andReturn().getResponse();
            if (attempt == 10) assertThat(json.readTree(response.getContentAsString()).path("code").asText())
                    .isEqualTo("TOO_MANY_REQUESTS");
        }
    }

    static Map<String, String> metadata(XSSFWorkbook book) {
        Map<String, String> result = new LinkedHashMap<>();
        for (var row : book.getSheet("Metadata")) {
            var cell = row.getCell(1);
            String value = cell.getCellType() == CellType.NUMERIC
                    ? BigDecimal.valueOf(cell.getNumericCellValue()).stripTrailingZeros().toPlainString()
                    : cell.getStringCellValue();
            result.put(row.getCell(0).getStringCellValue(), value);
        }
        return result;
    }
}
