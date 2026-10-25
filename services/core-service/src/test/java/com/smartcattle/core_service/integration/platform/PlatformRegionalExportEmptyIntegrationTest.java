package com.smartcattle.core_service.integration.platform;

import com.smartcattle.core_service.domain.auth.entity.PlatformRole;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import com.smartcattle.core_service.domain.platform.stats.PlatformStatsService;
import com.smartcattle.core_service.domain.platform.stats.RegionalStatsResponse;
import java.io.ByteArrayInputStream;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Only the empty upstream snapshot is stubbed; HTTP security and file rendering are real.
 * Nonempty filter/revenue parity is exercised against PostgreSQL in the companion test. */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class PlatformRegionalExportEmptyIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired JwtService tokens;
    @MockitoBean PlatformStatsService stats;

    @Test
    void emptySummaryIsDownloadableInBothFormatsWithoutFabricatedBuckets() throws Exception {
        String name = "empty_export_" + UUID.randomUUID();
        User admin = users.saveAndFlush(User.builder().username(name).email(name + "@example.test")
                .password("unused-test-hash").platformRole(PlatformRole.SUPER_ADMIN).build());
        Instant from = Instant.parse("2040-01-01T00:00:00Z"), to = Instant.parse("2040-02-01T00:00:00Z");
        when(stats.get("vn", from, to)).thenReturn(new RegionalStatsResponse(from, to, List.of()));
        for (String format : List.of("PDF", "XLSX")) {
            byte[] bytes = mvc.perform(get("/admin/stats/regions/export").param("scope", "vn")
                            .header("Authorization", "Bearer " + tokens.generateToken(admin))
                            .param("from", from.toString()).param("to", to.toString()).param("format", format)
                            .with(r -> { r.setRemoteAddr(UUID.randomUUID().toString()); return r; }))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
            if (format.equals("PDF")) {
                try (var pdf = Loader.loadPDF(bytes)) {
                    assertThat(new PDFTextStripper().getText(pdf)).contains("recordCount: 0", "totalFarms: 0",
                            "newFarms: 0", "subscriptionRevenueVnd: 0").doesNotContain("UNKNOWN", "Record 1");
                }
            } else {
                try (var book = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
                    assertThat(book.getSheet("Data").getLastRowNum()).isZero();
                    assertThat(PlatformRegionalExportIntegrationTest.metadata(book)).containsEntry("recordCount", "0")
                            .containsEntry("totalFarms", "0").containsEntry("newFarms", "0")
                            .containsEntry("subscriptionRevenueVnd", "0");
                }
            }
        }
    }
}
