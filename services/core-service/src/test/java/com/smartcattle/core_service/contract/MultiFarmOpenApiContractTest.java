package com.smartcattle.core_service.contract;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

import static org.assertj.core.api.Assertions.assertThat;

class MultiFarmOpenApiContractTest {
    private static final Path ROOT = Path.of("../..");
    private static final Path DOCS = ROOT.resolve("docs/api");

    @Test void creationAndExistingListingHaveResolvableReferencesAndDistinctContracts() throws Exception {
        Map<?, ?> core = read(DOCS.resolve("openapi-core-v1.yaml"));
        Map<?, ?> supplement = read(DOCS.resolve("openapi-multi-farm-v1.yaml"));
        Map<?, ?> farms = (Map<?, ?>) ((Map<?, ?>) core.get("paths")).get("/farms");
        assertThat(farms.containsKey("get")).isTrue();
        var post = (Map<?, ?>) farms.get("post");
        assertThat(post.get("operationId")).isEqualTo("createFarmForAccount");
        var parameters = (List<?>) post.get("parameters");
        assertThat(parameters.stream().map(Map.class::cast).filter(p -> "X-Farm-Id".equals(p.get("name")))
                .findFirst().orElseThrow().get("required")).isEqualTo(false);
        assertThat(parameters.stream().map(Map.class::cast).filter(p -> "Idempotency-Key".equals(p.get("name")))
                .findFirst().orElseThrow().get("required")).isEqualTo(true);
        assertThat(((Map<?, ?>) post.get("responses")).keySet().toString())
                .contains("201", "400", "401", "403", "409", "413", "429", "503");
        verifyReferences(post, core);
        verifyReferences(supplement, supplement);
        var schemas = (Map<?, ?>) ((Map<?, ?>) supplement.get("components")).get("schemas");
        var request = (Map<?, ?>) schemas.get("CreateAdditionalFarm");
        assertThat(request.get("additionalProperties")).isEqualTo(false);
        assertThat(((Map<?, ?>) request.get("properties")).keySet().toString())
                .contains("name", "address", "countryCode", "provinceCode")
                .doesNotContain("activationMode", "owner", "plan");
        assertThat(post.get("description").toString()).contains("limit in the current account plan", "starts ACTIVE");
    }

    @Test void deploymentDefaultsKeepAccountOnboardingAndFarmCreationOptIn() throws Exception {
        String example = Files.readString(ROOT.resolve(".env.example"));
        assertThat(example).contains("FARM_CREATION_ENABLED=false", "ACCOUNT_ONBOARDING_ENABLED=false")
                .doesNotContain("FARM_CREATION_MAX_OWNED_FARMS");
        String application = Files.readString(Path.of("src/main/resources/application.yaml"));
        assertThat(application).contains("${FARM_CREATION_ENABLED:false}", "${ACCOUNT_ONBOARDING_ENABLED:false}")
                .doesNotContain("FARM_CREATION_MAX_OWNED_FARMS");
        for (String mode : List.of("dev", "prod")) {
            String compose = Files.readString(ROOT.resolve("infrastructure/docker/docker-compose." + mode + ".yml"));
            assertThat(compose).contains("FARM_CREATION_ENABLED: ${FARM_CREATION_ENABLED:-false}",
                    "ACCOUNT_ONBOARDING_ENABLED: ${ACCOUNT_ONBOARDING_ENABLED:-false}")
                    .doesNotContain("FARM_CREATION_MAX_OWNED_FARMS");
            read(ROOT.resolve("infrastructure/docker/docker-compose." + mode + ".yml"));
        }
    }

    private Map<?, ?> read(Path file) throws Exception { return new Yaml().load(Files.readString(file)); }

    private void verifyReferences(Object node, Map<?, ?> root) throws Exception {
        if (node instanceof Map<?, ?> map) {
            if (map.get("$ref") instanceof String reference) {
                String[] parts = reference.split("#", 2);
                Object target = parts[0].isEmpty() ? root : read(DOCS.resolve(parts[0]));
                for (String part : parts[1].substring(1).split("/")) {
                    assertThat(target).isInstanceOf(Map.class);
                    target = ((Map<?, ?>) target).get(part.replace("~1", "/").replace("~0", "~"));
                    assertThat(target).as(reference).isNotNull();
                }
            }
            for (Object value : map.values()) verifyReferences(value, root);
        } else if (node instanceof List<?> list) {
            for (Object value : list) verifyReferences(value, root);
        }
    }
}
