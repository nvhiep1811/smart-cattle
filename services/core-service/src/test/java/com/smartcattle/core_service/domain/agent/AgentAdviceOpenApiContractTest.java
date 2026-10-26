package com.smartcattle.core_service.domain.agent;

import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;
import com.smartcattle.core_service.domain.agent.api.AgentAdviceDtos.AdviceData;
import com.smartcattle.core_service.domain.agent.api.AgentAdviceDtos.ContextStatus;
import tools.jackson.databind.json.JsonMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class AgentAdviceOpenApiContractTest {
    @Test void agentAndCoreYamlParseAndInternalReferencesResolve() throws Exception {
        for (String file : List.of("openapi-agent-v1.yaml", "openapi-core-v1.yaml")) {
            try (var input = Files.newInputStream(Path.of("../../docs/api/" + file))) {
                Map<String, Object> root = new Yaml().load(input);
                verifyRefs(root, root);
            }
        }
    }
    @Test void snapshotSchemaPreservesBoundsAndLegacyNullAlternative() throws Exception {
        try (var input = Files.newInputStream(Path.of("../../docs/api/openapi-agent-v1.yaml"))) {
            Map<?, ?> root = new Yaml().load(input);
            Map<?, ?> schemas = (Map<?, ?>) ((Map<?, ?>) root.get("components")).get("schemas");
            Map<?, ?> advice = (Map<?, ?>) schemas.get("AgentAdviceData");
            assertThat((List<?>) advice.get("required")).hasSize(8);
            Map<?, ?> properties = (Map<?, ?>) advice.get("properties");
            assertThat(((Map<?, ?>) properties.get("facts")).get("maxItems")).isEqualTo(30);
            assertThat(((Map<?, ?>) properties.get("limitations")).get("maxItems")).isEqualTo(10);
            Map<?, ?> message = (Map<?, ?>) schemas.get("Message");
            assertThat(message.get("allOf").toString()).contains("ADVICE", "AgentAdviceData", "type=null");
        }
    }
    private void verifyRefs(Object node, Map<?, ?> root) {
        if (node instanceof Map<?, ?> map) {
            if (map.get("$ref") instanceof String ref && ref.startsWith("#/")) {
                Object target = root;
                for (String part : ref.substring(2).split("/")) {
                    assertThat(target).as(ref).isInstanceOf(Map.class);
                    target = ((Map<?, ?>) target).get(part.replace("~1", "/").replace("~0", "~"));
                    assertThat(target).as(ref).isNotNull();
                }
            }
            map.values().forEach(value -> verifyRefs(value, root));
        } else if (node instanceof List<?> list) list.forEach(value -> verifyRefs(value, root));
    }

    @Test void adviceOperationDocumentsStructuredModesAndUsableExamples() throws Exception {
        try (var input = Files.newInputStream(Path.of("../../docs/api/openapi-agent-v1.yaml"))) {
            Map<?, ?> root = new Yaml().load(input);
            Map<?, ?> paths = (Map<?, ?>) root.get("paths");
            Map<?, ?> post = (Map<?, ?>) ((Map<?, ?>) paths.get("/agent/conversations/{id}/messages")).get("post");
            assertThat(post.get("description").toString()).contains("GENERATED", "FALLBACK", "403")
                    .doesNotContain("non-READ replies have null toolName/data");
            assertThat(post.get("parameters").toString()).contains("Accept-Language");
            Map<?, ?> schemas = (Map<?, ?>) ((Map<?, ?>) root.get("components")).get("schemas");
            List<?> examples = (List<?>) ((Map<?, ?>) schemas.get("AgentAdviceData")).get("examples");
            assertThat(examples).hasSize(3);
            var mapper = JsonMapper.builder().build();
            for (Object example : examples) {
                AdviceData data = mapper.convertValue(example, AdviceData.class);
                assertThat(data.generation()).isNotNull();
                assertThat(data.locale()).isIn("vi", "en");
                assertThat(data.limitations()).contains("REFERENCE_ONLY");
                assertThat(data.facts()).hasSizeLessThanOrEqualTo(30);
                if (data.contextStatus() == ContextStatus.GENERAL) {
                    assertThat(data.contextTool()).isNull(); assertThat(data.groundedAt()).isNull();
                    assertThat(data.facts()).isEmpty();
                } else {
                    assertThat(data.contextTool()).isNotBlank(); assertThat(data.groundedAt()).isNotNull();
                    if (data.contextStatus() == ContextStatus.NO_DATA) assertThat(data.facts()).isEmpty();
                    else assertThat(data.facts()).isNotEmpty();
                }
            }
        }
    }
}
