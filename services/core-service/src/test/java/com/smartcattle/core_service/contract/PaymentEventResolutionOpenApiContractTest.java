package com.smartcattle.core_service.contract;

import com.smartcattle.core_service.domain.subscription.resolution.PaymentEventResolutionDtos;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import static org.assertj.core.api.Assertions.assertThat;

class PaymentEventResolutionOpenApiContractTest {
    private static final Path DOCS = Path.of("../../docs/api");
    private static final String FILE = "openapi-payment-event-resolution-v1.yaml";

    @Test void operatorRoutesAreDiscoverableThroughTheCoreContract() throws Exception {
        var paths = object(read(FILE).get("paths"));
        var index = object(read("openapi-core-v1.yaml").get("paths"));
        assertThat(paths).hasSize(2);
        for (var route : paths.keySet()) {
            assertThat(index).containsKey(route);
            assertThat(object(index.get(route)).get("$ref"))
                    .isEqualTo("./" + FILE + "#/paths/" + route.toString().replace("/", "~1"));
        }
        assertThat(Files.readString(DOCS.resolve("README.md"))).contains(FILE, "payment-event-resolution-handoff.md");
    }

    @Test void resolutionSchemasMatchTheNarrowTypedContracts() throws Exception {
        var spec = read(FILE);
        assertThat(spec.get("security").toString()).contains("bearerAuth");
        var schemas = object(object(spec.get("components")).get("schemas"));
        for (var binding : Map.of("Command", PaymentEventResolutionDtos.Command.class,
                "Receipt", PaymentEventResolutionDtos.Receipt.class, "Case", PaymentEventResolutionDtos.Case.class).entrySet()) {
            var fields = object(object(schemas.get(binding.getKey())).get("properties")).keySet().stream()
                    .map(Object::toString).collect(Collectors.toSet());
            Set<String> components = Arrays.stream(binding.getValue().getRecordComponents())
                    .map(component -> component.getName()).collect(Collectors.toSet());
            assertThat(fields).as(binding.getKey()).isEqualTo(components);
        }
    }

    private Map<Object, Object> read(String file) throws Exception {
        var options = new LoaderOptions();
        options.setAllowDuplicateKeys(false);
        return new Yaml(new SafeConstructor(options)).load(Files.readString(DOCS.resolve(file)));
    }

    @SuppressWarnings("unchecked")
    private Map<Object, Object> object(Object value) {
        assertThat(value).isInstanceOf(Map.class);
        return (Map<Object, Object>) value;
    }
}
