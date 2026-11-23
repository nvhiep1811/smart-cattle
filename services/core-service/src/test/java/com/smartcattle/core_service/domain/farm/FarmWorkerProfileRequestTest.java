package com.smartcattle.core_service.domain.farm;

import com.smartcattle.core_service.domain.farm.dto.FarmWorkerDtos.ProfileRequest;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.ObjectMapper;
import org.yaml.snakeyaml.Yaml;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FarmWorkerProfileRequestTest {
    private final ObjectMapper json = new ObjectMapper();
    @Test void acceptsNormalizedNameAndExplicitNullWithLongVersion() throws Exception {
        var set = json.readValue("{\"farmDisplayName\":\"  Local name  \",\"expectedVersion\":9223372036854775807}", ProfileRequest.class);
        assertThat(set.farmDisplayName()).isEqualTo("Local name");
        assertThat(set.expectedVersion()).isEqualTo(Long.MAX_VALUE);
        var reset = json.readValue("{\"expectedVersion\":0,\"farmDisplayName\":null}", ProfileRequest.class);
        assertThat(reset.farmDisplayName()).isNull();
    }

    static Stream<String> invalidBodies() {
        return Stream.of("{}", "null", "[]", "{\"expectedVersion\":0}", "{\"farmDisplayName\":null}",
                "{\"farmDisplayName\":null,\"expectedVersion\":0,\"role\":\"FARM_OWNER\"}",
                "{\"farmDisplayName\":\"x\",\"farmDisplayName\":null,\"expectedVersion\":0}",
                "{\"farmDisplayName\":null,\"expectedVersion\":0,\"expectedVersion\":1}",
                "{\"farmDisplayName\":{},\"expectedVersion\":0}",
                "{\"farmDisplayName\":true,\"expectedVersion\":0}",
                "{\"farmDisplayName\":1,\"expectedVersion\":0}",
                "{\"farmDisplayName\":\"  \",\"expectedVersion\":0}",
                "{\"farmDisplayName\":\"x\\ny\",\"expectedVersion\":0}",
                "{\"farmDisplayName\":\"" + "x".repeat(151) + "\",\"expectedVersion\":0}",
                "{\"farmDisplayName\":null,\"expectedVersion\":null}",
                "{\"farmDisplayName\":null,\"expectedVersion\":true}",
                "{\"farmDisplayName\":null,\"expectedVersion\":\"0\"}",
                "{\"farmDisplayName\":null,\"expectedVersion\":0.0}",
                "{\"farmDisplayName\":null,\"expectedVersion\":-1}",
                "{\"farmDisplayName\":null,\"expectedVersion\":9223372036854775808}");
    }

    @ParameterizedTest @MethodSource("invalidBodies")
    void rejectsMissingDuplicateUnknownOrCoercedFields(String body) throws Exception {
        assertThatThrownBy(() -> json.readValue(body, ProfileRequest.class)).isInstanceOf(RuntimeException.class);
    }

    @Test void contractExamplesBindToStrictProductionRequestAndRootExportsTheRoute() throws Exception {
        String route = "/farms/{farmId}/workers/{membershipId}/profile";
        try (var input = Files.newInputStream(Path.of("../../docs/api/openapi-farm-workers-v1.yaml"))) {
            Map<?, ?> root = new Yaml().load(input);
            Map<?, ?> operation = (Map<?, ?>) ((Map<?, ?>) ((Map<?, ?>) root.get("paths")).get(route)).get("patch");
            Map<?, ?> body = (Map<?, ?>) ((Map<?, ?>) ((Map<?, ?>) operation.get("requestBody")).get("content")).get("application/json");
            Map<?, ?> examples = (Map<?, ?>) body.get("examples");
            for (String example : List.of("set", "clear")) {
                Object value = ((Map<?, ?>) examples.get(example)).get("value");
                var decoded = json.readValue(json.writeValueAsString(value), ProfileRequest.class);
                assertThat(decoded.expectedVersion()).isEqualTo(example.equals("set") ? 3L : 4L);
                assertThat(decoded.farmDisplayName()).isEqualTo(example.equals("set") ? "Nguyễn Văn A" : null);
            }
            Map<?, ?> schemas = (Map<?, ?>) ((Map<?, ?>) root.get("components")).get("schemas");
            Map<?, ?> request = (Map<?, ?>) schemas.get("WorkerProfileRequest");
            assertThat(request.get("additionalProperties")).isEqualTo(false);
            assertThat(request.get("required")).isEqualTo(List.of("farmDisplayName", "expectedVersion"));
            Map<?, ?> properties = (Map<?, ?>) ((Map<?, ?>) schemas.get("Worker")).get("properties");
            assertThat(properties.containsKey("displayName")).isTrue();
            assertThat(properties.containsKey("farmDisplayName")).isTrue();
        }
        try (var input = Files.newInputStream(Path.of("../../docs/api/openapi-core-v1.yaml"))) {
            Map<?, ?> root = new Yaml().load(input);
            assertThat(((Map<?, ?>) root.get("paths")).get(route)).isEqualTo(Map.of("$ref",
                    "./openapi-farm-workers-v1.yaml#/paths/~1farms~1{farmId}~1workers~1{membershipId}~1profile"));
        }
    }
}
