package com.smartcattle.core_service.domain.business_tool;

import com.smartcattle.core_service.domain.business_tool.dto.BusinessToolDtos.Definition;
import com.smartcattle.core_service.domain.business_tool.service.BusinessToolCatalog;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class McpCatalogDescriptorTest {
    private final BusinessToolCatalog catalog = new BusinessToolCatalog(JsonMapper.builder().build());

    @Test
    void proposalDescriptionsDistinguishPlansFromRecordedActualsAndRequireHumanApproval() {
        var descriptors = catalog.writeDefinitions();
        assertThat(descriptors).hasSize(10);
        assertThat(descriptors.stream().map(Definition::description).toList()).doesNotHaveDuplicates();
        assertThat(descriptors).allSatisfy(tool -> assertThat(tool.description()).contains("human approval"));
        assertThat(description("feeding_schedule.propose_create")).contains("plan", "feedTypeId");
        assertThat(description("feeding_log.propose_create")).contains("actual", "feedTypeId");
        assertThat(description("vaccination_record.propose_create")).contains("reported", "not verify");
    }

    @Test
    void listDescriptionsDescribeActualSelectorsAndResourceTypes() {
        for (String tool : List.of("care.schedule.list", "feeding.schedule.list")) {
            assertThat(catalog.read(tool).description()).contains("from and to", "WORK_TASK", "work_get");
        }
        assertThat(catalog.read("stock.list").description()).contains("search", "item name").doesNotContain("or kind");
    }

    private String description(String name) {
        return catalog.writeDefinitions().stream().filter(tool -> tool.name().equals(name))
                .findFirst().orElseThrow().description();
    }
}
