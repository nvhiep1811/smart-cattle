package com.smartcattle.core_service.integration.operations.vaccination;

import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VaccinationEvidenceDtos;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.config.YamlMapFactoryBean;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.FileSystemResource;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import static org.assertj.core.api.Assertions.assertThat;

/** Compare the published file with runtime-registered MVC operations and every V DTO field. */
@SpringBootTest
class VaccinationVerificationContractIntegrationTest {
    private static final Path DOCS = Path.of("../../docs/api").toAbsolutePath().normalize();
    @Autowired @Qualifier("requestMappingHandlerMapping") RequestMappingHandlerMapping mappings;
    private static final Set<String> VERBS = Set.of("get", "post", "put", "delete", "patch", "head", "options");

    @Test void everyRuntimeVerificationOperationIsIndexedExactlyOnce() {
        var paths = map(document("openapi-vaccination-verification-v1.yaml").get("paths"));
        Set<String> documented = new HashSet<>();
        paths.forEach((path, item) -> map(item).keySet().stream().filter(VERBS::contains)
                .forEach(verb -> documented.add(verb.toUpperCase() + " " + path)));
        Set<String> runtime = new HashSet<>();
        mappings.getHandlerMethods().forEach((mapping, handler) -> {
            if (!handler.getBeanType().getPackageName().equals("com.smartcattle.core_service.domain.operations.vaccination.verification")) return;
            for (String path : mapping.getPatternValues()) for (var verb : mapping.getMethodsCondition().getMethods())
                runtime.add(verb.name() + " " + path);
        });
        assertThat(documented).hasSize(23).containsExactlyInAnyOrderElementsOf(runtime);
        var index = map(document("openapi-core-v1.yaml").get("paths"));
        paths.keySet().forEach(path -> assertThat(map(index.get(path)).get("$ref"))
                .isEqualTo("./openapi-vaccination-verification-v1.yaml#/paths/" + path.replace("~", "~0").replace("/", "~1")));
    }

    @Test void dtoFieldsAndEnumsMatchThePublishedSchemas() {
        var schemas = map(map(document("openapi-vaccination-verification-v1.yaml").get("components")).get("schemas"));
        var aliases = Map.of("SessionView", "Session", "OpenSession", "VersionCommand", "Submit", "VersionCommand",
                "LotView", "Lot", "SampleView", "Sample", "CohortRecordView", "CohortRecord", "ReviewerView", "Reviewer",
                "Declare", "DeclareEvidence", "EvidenceView", "Evidence");
        for (Class<?> container : new Class<?>[]{VerificationDtos.class, VaccinationEvidenceDtos.class}) {
            for (Class<?> dto : container.getDeclaredClasses()) {
                if (!dto.isRecord()) continue;
                String name = aliases.getOrDefault(dto.getSimpleName(), dto.getSimpleName());
                var properties = map(map(schemas.get(name)).get("properties"));
                Set<String> fields = new HashSet<>();
                Arrays.stream(dto.getRecordComponents()).forEach(field -> {
                    fields.add(field.getName());
                    if (field.getType().isEnum()) {
                        Set<String> constants = new HashSet<>();
                        Arrays.stream(field.getType().getEnumConstants()).forEach(value -> constants.add(value.toString()));
                        Object enumValues = map(properties.get(field.getName())).get("enum");
                        assertThat(enumValues).as(name + "." + field.getName()).isInstanceOf(Iterable.class);
                        Set<String> published = new HashSet<>();
                        ((Iterable<?>) enumValues).forEach(value -> { if (value != null) published.add(value.toString()); });
                        assertThat(published).containsExactlyInAnyOrderElementsOf(constants);
                    }
                });
                assertThat(properties.keySet()).as(name).containsExactlyInAnyOrderElementsOf(fields);
            }
        }
    }

    @Test void allLocalAndCrossFileReferencesResolve() {
        var spec = document("openapi-vaccination-verification-v1.yaml");
        references(spec, spec);
    }

    private void references(Object node, Map<String, Object> root) {
        if (node instanceof Map<?, ?> values) {
            if (values.get("$ref") instanceof String reference) {
                String[] parts = reference.split("#", 2);
                Object target = parts[0].isEmpty() ? root : document(parts[0]);
                for (String token : parts[1].substring(1).split("/"))
                    target = map(target).get(token.replace("~1", "/").replace("~0", "~"));
                assertThat(target).as(reference).isNotNull();
            }
            values.values().forEach(child -> references(child, root));
        } else if (node instanceof Iterable<?> values) values.forEach(child -> references(child, root));
    }
    private Map<String, Object> document(String name) {
        var loader = new YamlMapFactoryBean();
        loader.setResources(new FileSystemResource(DOCS.resolve(name)));
        return loader.getObject();
    }
    @SuppressWarnings("unchecked")
    private Map<String, Object> map(Object value) {
        assertThat(value).isInstanceOf(Map.class);
        return (Map<String, Object>) value;
    }
}
