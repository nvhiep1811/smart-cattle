package com.smartcattle.core_service.contract;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

import static org.assertj.core.api.Assertions.assertThat;

class PaymentHistoryOpenApiContractTest {
    private static final Path DOCS = Path.of("../../docs/api");
    private static final String FILE = "openapi-payment-history-v1.yaml";
    private static final String ROUTE = "/farms/{farmId}/subscription/payments";

    @Test void historyIsIndexedAuthenticatedReadOnlyAndDocumentsAllFilters() throws Exception {
        var spec = read(FILE);
        assertThat(spec.get("security").toString()).contains("bearerAuth");
        assertThat(map(map(read("openapi-core-v1.yaml"), "paths"), ROUTE).get("$ref"))
                .isEqualTo("./" + FILE + "#/paths/" + ROUTE.replace("/", "~1"));
        var route = map(map(spec, "paths"), ROUTE);
        assertThat(route.keySet().stream().map(Object::toString).toList()).containsExactly("get");
        var operation = map(route, "get");
        assertThat(map(operation, "responses").keySet().stream().map(Object::toString).toList())
                .contains("200", "400", "401", "403", "429", "503");
        assertThat(((List<?>) operation.get("parameters")).stream().map(p -> ((Map<?, ?>) p).get("name").toString()).toList())
                .containsExactly("farmId", "X-Farm-Id", "page", "size", "from", "to", "status", "kind");
    }

    @Test void historySchemaMatchesNarrowDtoWithoutProviderOrInternalPayloads() throws Exception {
        var schemas = map(map(read(FILE), "components"), "schemas");
        var properties = map(map(schemas, "PaymentHistoryEntry"), "properties");
        // String lookup lets main compile and run RED before production classes are added.
        var dto = Class.forName("com.smartcattle.core_service.domain.subscription.dto.PaymentHistoryDto");
        assertThat(properties.keySet().stream().map(Object::toString).collect(Collectors.toSet()))
                .isEqualTo(Arrays.stream(dto.getRecordComponents()).map(c -> c.getName()).collect(Collectors.toSet()));
        for (String type : List.of("Kind", "Status")) {
            var actual = Class.forName(dto.getName() + "$" + type);
            assertThat((List<?>) map(schemas, type).get("enum"))
                    .isEqualTo(Arrays.stream(actual.getEnumConstants()).map(Object::toString).toList());
        }
        assertThat(properties.keySet().stream().map(Object::toString).toList()).doesNotContain(
                "eventHash", "providerReference", "rejectionReason", "lastError", "providerLink", "rawPayload", "totalCash");
    }

    private Map<?, ?> read(String file) throws Exception {
        return new Yaml().load(Files.readString(DOCS.resolve(file)));
    }
    private Map<?, ?> map(Map<?, ?> parent, String key) { return (Map<?, ?>) parent.get(key); }
}
