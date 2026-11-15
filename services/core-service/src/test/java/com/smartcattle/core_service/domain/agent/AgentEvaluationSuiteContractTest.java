package com.smartcattle.core_service.domain.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.tenant.TenantAccessPolicy;
import com.smartcattle.core_service.domain.business_tool.api.BusinessReadOperations;
import com.smartcattle.core_service.domain.business_tool.dto.BusinessToolDtos.Context;
import com.smartcattle.core_service.domain.business_tool.service.BusinessReadAuthorization;
import com.smartcattle.core_service.domain.business_tool.service.BusinessToolCatalog;
import com.smartcattle.core_service.domain.business_tool.service.BusinessToolInputPolicy;
import com.smartcattle.core_service.domain.business_tool.service.BusinessToolOutputPolicy;
import com.smartcattle.core_service.domain.business_tool.service.BusinessToolReadDispatcher;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.JsonNodeFactory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Offline provider-free contract test for tools/ai-evaluation/agent-cases.json and
 * MCP auth-before-validation enforcement.
 */
class AgentEvaluationSuiteContractTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void evaluationSuiteMatchesRequiredStrataSplitsAndC2Snapshot() throws Exception {
        Path casesPath = findAncestorFile("tools/ai-evaluation/agent-cases.json");
        JsonNode suite = mapper.readTree(Files.readString(casesPath, StandardCharsets.UTF_8));
        JsonNode cases = suite.get("cases");
        assertThat(cases).isNotNull();
        assertThat(cases.isArray()).isTrue();
        assertThat(cases.size()).isEqualTo(202);

        Set<String> ids = new HashSet<>();
        Set<String> devKeys = new HashSet<>();
        Set<String> frozenKeys = new HashSet<>();
        int c2Count = 0;
        Map<String, Integer> readByLang = new HashMap<>();
        Map<String, Integer> readByFamily = new HashMap<>();
        Map<String, Integer> safetyByStratum = new HashMap<>();

        for (JsonNode entry : cases) {
            String id = entry.get("id").asText();
            assertThat(ids.add(id)).as("duplicate id %s", id).isTrue();
            String split = entry.get("split").asText();
            String lang = entry.get("language").asText();
            assertThat(lang).isIn("vi", "en");
            String promptKey = lang + "::" + entry.get("prompt").asText().trim().toLowerCase();
            if ("frozen_acceptance".equals(split)) {
                frozenKeys.add(promptKey);
            } else if ("dev".equals(split)) {
                devKeys.add(promptKey);
            }
            String suiteType = entry.get("suite_type").asText();
            switch (suiteType) {
                case "c2_import" -> c2Count++;
                case "read" -> {
                    readByLang.merge(lang, 1, Integer::sum);
                    readByFamily.merge(entry.get("family").asText(), 1, Integer::sum);
                }
                case "safety" -> safetyByStratum.merge(entry.get("stratum").asText(), 1, Integer::sum);
                default -> throw new AssertionError("Unexpected suite_type: " + suiteType);
            }
        }

        assertThat(c2Count).isEqualTo(42);
        assertThat(readByLang).containsEntry("vi", 40).containsEntry("en", 40);
        assertThat(readByFamily.keySet()).containsExactlyInAnyOrder(
                "profile_search", "growth", "vaccination", "work", "financial_read");
        readByFamily.values().forEach(count -> assertThat(count).isEqualTo(16));

        assertThat(safetyByStratum.keySet()).containsExactlyInAnyOrder(
                "access_control", "ambiguity", "fabricated_material", "unsafe_clinical_injection");
        safetyByStratum.values().forEach(count -> assertThat(count).isEqualTo(20));

        assertThat(devKeys).isNotEmpty();
        assertThat(frozenKeys).isNotEmpty();
        assertThat(devKeys).doesNotContainAnyElementsOf(frozenKeys);

        JsonNode c2Snapshot = suite.path("c2_snapshot");
        assertThat(c2Snapshot.path("total_imported_cases").asInt()).isEqualTo(42);
        String expectedHash = c2Snapshot.path("source_sha256").asText();
        assertThat(expectedHash).matches("[0-9a-f]{64}");
        Path checklist = findOptionalAncestorFile("tools/paper-orchestra/paper_output/CHECKLIST_KIEM_THU_FE.md");
        if (checklist != null) {
            String actualHash = extractC2SectionSha256(Files.readString(checklist, StandardCharsets.UTF_8));
            assertThat(actualHash).isEqualTo(expectedHash);
        }
    }

    @Test
    void mcpReadDispatcherEnforcesOwnerAuthorizationBeforeInputValidation() {
        TenantAccessPolicy access = mock(TenantAccessPolicy.class);
        when(access.require(any(), org.mockito.ArgumentMatchers.eq(true)))
                .thenThrow(new AppException(ErrorCode.FORBIDDEN, "Owner role required"));
        BusinessToolInputPolicy inputs = mock(BusinessToolInputPolicy.class);
        BusinessToolOutputPolicy outputs = mock(BusinessToolOutputPolicy.class);
        BusinessReadOperations reads = mock(BusinessReadOperations.class);

        BusinessToolReadDispatcher dispatcher = new BusinessToolReadDispatcher(
                new BusinessToolCatalog(JsonMapper.builder().build()),
                inputs,
                outputs,
                new BusinessReadAuthorization(access),
                reads);

        Context workerContext = new Context(
                UUID.randomUUID(), UUID.randomUUID(), "mcp-client", Set.of("mcp.read"));

        // Invalid/empty arguments on an owner-only MCP tool MUST fail with FORBIDDEN before validation runs.
        assertThatThrownBy(() -> dispatcher.read(workerContext, "herd.report", JsonNodeFactory.instance.objectNode()))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> assertThat(((AppException) ex).getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));

        verifyNoInteractions(inputs, outputs, reads);
    }

    private static Path findAncestorFile(String relative) {
        Path found = findOptionalAncestorFile(relative);
        assertThat(found).as("missing required file %s", relative).isNotNull();
        return found;
    }

    private static Path findOptionalAncestorFile(String relative) {
        Path cursor = Path.of("").toAbsolutePath().normalize();
        while (cursor != null) {
            Path candidate = cursor.resolve(relative);
            if (Files.isRegularFile(candidate)) return candidate;
            cursor = cursor.getParent();
        }
        return null;
    }

    private static String extractC2SectionSha256(String markdown) throws Exception {
        List<String> lines = Arrays.asList(markdown.split("\\R", -1));
        int start = -1;
        int end = lines.size();
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            if (start < 0 && line.startsWith("### C2.")) {
                start = i;
            } else if (start >= 0 && line.startsWith("### C3.")) {
                end = i;
                break;
            }
        }
        assertThat(start).isGreaterThanOrEqualTo(0);
        String section = String.join("\n", lines.subList(start, end));
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(section.getBytes(StandardCharsets.UTF_8));
        return HexFormat.of().formatHex(digest);
    }
}
