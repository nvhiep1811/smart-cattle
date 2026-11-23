package com.smartcattle.core_service.contract;

import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;

class FarmAiOpenApiContractTest {
    @Test void credentialPathsAndLocalReferencesResolveWithoutSecretReadback() throws Exception {
        Path docs = Path.of("../../docs/api");
        Map<?, ?> contract = new Yaml().load(Files.readString(docs.resolve("openapi-ai-credentials-v1.yaml")));
        Map<?, ?> core = new Yaml().load(Files.readString(docs.resolve("openapi-core-v1.yaml")));
        var paths = (Map<?, ?>) contract.get("paths");
        for (String route : List.of("/farms/{farmId}/ai-settings", "/farms/{farmId}/ai-provider-keys/{provider}")) {
            assertThat(paths.containsKey(route)).isTrue();
            var reference = (Map<?, ?>) ((Map<?, ?>) core.get("paths")).get(route);
            assertThat(reference.get("$ref")).isEqualTo("./openapi-ai-credentials-v1.yaml#/paths/" + route.replace("/", "~1"));
        }
        verifyReferences(contract, contract);
        var schemas = (Map<?, ?>) ((Map<?, ?>) contract.get("components")).get("schemas");
        var metadata = (Map<?, ?>) ((Map<?, ?>) schemas.get("Credential")).get("properties");
        assertThat(metadata.keySet().toString()).contains("provider", "revision", "status", "updatedAt")
                .doesNotContain("key", "ciphertext", "wrappingKeyId", "credentialId");
        var put = (Map<?, ?>) ((Map<?, ?>) paths.get("/farms/{farmId}/ai-provider-keys/{provider}")).get("put");
        assertThat(put.get("requestBody").toString()).contains("writeOnly=true", "maxLength=4096");
        assertThat(put.get("description").toString()).contains("HTTPS", "8192");
    }
    private void verifyReferences(Object node, Map<?, ?> root) {
        if (node instanceof Map<?, ?> map) {
            if (map.get("$ref") instanceof String reference && reference.startsWith("#/")) {
                Object target = root;
                for (String part : reference.substring(2).split("/")) {
                    assertThat(target).isInstanceOf(Map.class);
                    target = ((Map<?, ?>) target).get(part.replace("~1", "/").replace("~0", "~"));
                    assertThat(target).as(reference).isNotNull();
                }
            }
            map.values().forEach(value -> verifyReferences(value, root));
        } else if (node instanceof List<?> list) list.forEach(value -> verifyReferences(value, root));
    }
}
