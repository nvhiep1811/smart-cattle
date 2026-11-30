package com.smartcattle.core_service.domain.agent.dialogue;

import com.smartcattle.core_service.domain.business_tool.api.BusinessReadOperations.Result;
import com.smartcattle.core_service.domain.business_tool.api.BusinessReadProjection;
import com.smartcattle.core_service.domain.business_tool.service.BusinessToolOutputPolicy;
import org.junit.jupiter.api.Test;
import org.springframework.context.MessageSource;
import org.springframework.context.support.ResourceBundleMessageSource;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class AgentReadPresentationTest {
    private final MessageSource messages = bundle();
    private final BusinessReadProjection projection = new BusinessToolOutputPolicy(JsonMapper.builder().build());
    private final AgentReadPresentation presentation = new AgentReadPresentation(messages, projection);

    @Test void formatsSingleNamedCattleAndPreservesBusinessTextInBothLocales() {
        var result = new Result("cattle.get", "ignored",
                Map.of("id", UUID.randomUUID().toString(), "code", "BOV-007\n\t",
                        "purchasePrice", 99_999, "note", "secret-note"),
                List.of());

        String vi = presentation.format(result, Locale.forLanguageTag("vi-VN"));
        String en = presentation.format(result, Locale.US);

        assertThat(vi).isEqualTo("Đã tra cứu hồ sơ bò (BOV-007). Vui lòng xem chi tiết trả về.");
        assertThat(en).isEqualTo("Retrieved cattle profile (BOV-007). Please review the returned details.");
        assertThat(vi).doesNotContain("secret-note", "99999");
        assertThat(en).doesNotContain("secret-note", "99999");
    }

    @Test void formatsPagedItemsForEmptyAndNonEmptyResults() {
        var nonEmpty = new Result("cattle.list", "ignored",
                Map.of("items", List.of(
                        Map.of("id", UUID.randomUUID().toString(), "code", "A1"),
                        Map.of("id", UUID.randomUUID().toString(), "code", "A2")),
                        "page", Map.of("totalElements", 15)),
                List.of());
        var empty = new Result("work.list", "ignored",
                Map.of("items", List.of(), "page", Map.of("totalElements", 0)),
                List.of());

        assertThat(presentation.format(nonEmpty, Locale.forLanguageTag("vi")))
                .isEqualTo("Đã tra cứu 2/15 mục danh sách bò. Vui lòng xem chi tiết và giới hạn kết quả trả về.");
        assertThat(presentation.format(nonEmpty, Locale.ENGLISH))
                .isEqualTo("Retrieved 2 of 15 cattle search records. Please review the returned details and result limits.");
        assertThat(presentation.format(empty, Locale.forLanguageTag("vi")))
                .isEqualTo("Không tìm thấy dữ liệu công việc được giao phù hợp với yêu cầu.");
        assertThat(presentation.format(empty, Locale.ENGLISH))
                .isEqualTo("No recorded assigned work tasks items matched this query.");
    }

    @Test void formatsCompositeReportAndMarksTruncation() {
        var normal = new Result("herd.report", "ignored",
                Map.of("totalActiveCattle", 12, "byBarn", List.of(), "byProductionBatch", List.of(),
                        "byBarnTruncated", false),
                List.of());
        var truncated = new Result("herd.report", "ignored",
                Map.of("totalActiveCattle", 12, "byBarn", List.of(), "byProductionBatch", List.of(),
                        "byBarnTruncated", true),
                List.of());

        assertThat(presentation.format(normal, Locale.ENGLISH))
                .isEqualTo("Retrieved herd report. Please review the bounded summary below.");
        assertThat(presentation.format(truncated, Locale.forLanguageTag("vi")))
                .isEqualTo("Đã tổng hợp báo cáo tổng hợp đàn bò. Một phần dữ liệu nhóm đã được giới hạn kích thước.");
    }

    @Test void formatsSingleItemWithoutSafeLabelUsingNeutralTemplate() {
        var feedingLog = new Result("feeding.log.get", "ignored",
                Map.of("id", UUID.randomUUID().toString(), "quantity", 15),
                List.of());

        assertThat(presentation.format(feedingLog, Locale.ENGLISH))
                .isEqualTo("Retrieved feeding log. Please review the returned details.");
    }

    @Test void suggestsConservativeActionsWithinCallerRoleAllowlist() {
        assertThat(presentation.suggestTool("cattle.get", true)).isEqualTo("care_schedule.create");
        assertThat(presentation.suggestTool("cattle.get", false)).isNull();
        assertThat(presentation.suggestTool("cattle.growth", false)).isNull();
        assertThat(presentation.suggestTool("cattle.growth", true)).isEqualTo("growth_record.create");
        assertThat(presentation.suggestTool("work.list", true)).isEqualTo("work_task.create");
        assertThat(presentation.suggestTool("work.list", false)).isNull();
        assertThat(presentation.suggestTool("sale.plan.get", true)).isEqualTo("sale_plan.create");
        assertThat(presentation.suggestTool("sale.plan.get", false)).isNull();
        assertThat(presentation.suggestTool("finance.summary", true)).isNull();
        assertThat(presentation.suggestTool("diagnosis.history", true)).isNull();
        assertThat(presentation.suggestTool("health.record.get", false)).isNull();
    }

    @Test void formatsStockAndFatteningToolsCleanlyWithItemNameLabelInBothLocales() {
        var stockGet = new Result("stock.get", "ignored",
                Map.of("id", UUID.randomUUID().toString(), "itemName", "Cám bò thịt A1", "onHandQuantity", 42),
                List.of());
        var stockList = new Result("stock.list", "ignored",
                Map.of("items", List.of(Map.of("id", UUID.randomUUID().toString(), "itemName", "Cám bò thịt A1")),
                        "page", Map.of("totalElements", 1)),
                List.of());
        var stockLedger = new Result("stock.ledger", "ignored",
                Map.of("items", List.of(), "page", Map.of("totalElements", 0)),
                List.of());
        var fattening = new Result("fattening.summary", "ignored",
                Map.of("batchId", UUID.randomUUID().toString(),
                        "herd", Map.of("windowMemberCount", 5),
                        "fcr", Map.of("fcrStatus", "OK"),
                        "feeding", Map.of("totalFedKg", 120.0),
                        "health", Map.of("observationCount", 1),
                        "financial", Map.of("feedCost", 1000)),
                List.of());

        Locale vi = Locale.forLanguageTag("vi-VN");
        assertThat(presentation.format(stockGet, vi)).contains("Cám bò thịt A1").contains("chi tiết tồn kho vật tư");
        assertThat(presentation.format(stockGet, Locale.ENGLISH)).contains("Cám bò thịt A1").contains("inventory stock item");
        assertThat(presentation.format(stockList, vi)).contains("1/1").contains("danh sách tồn kho vật tư");
        assertThat(presentation.format(stockLedger, Locale.ENGLISH)).contains("stock movement ledger");
        assertThat(presentation.format(fattening, vi)).contains("báo cáo tổng hợp vỗ béo lứa nuôi");
        assertThat(presentation.format(fattening, Locale.ENGLISH)).contains("batch fattening summary");
    }

    private static MessageSource bundle() {
        var source = new ResourceBundleMessageSource();
        source.setBasename("messages");
        source.setDefaultEncoding("UTF-8");
        source.setFallbackToSystemLocale(false);
        return source;
    }
}
