package com.smartcattle.core_service.contract;

import com.smartcattle.core_service.domain.operations.clinical.ClinicalRecordDtos;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import static org.assertj.core.api.Assertions.assertThat;

/** Context-free consumer shape checks; HTTP authorization and transactions have real integration tests. */
class ClinicalLifecycleOpenApiContractTest {
    private static final Path DOCS = Path.of("../../docs/api");

    @Test void allClinicalCommandsAndHistoryPathsAreReachableFromRoot() throws Exception {
        var root = object(read("openapi-core-v1.yaml").get("paths"));
        var paths = object(read("openapi-clinical-records-v1.yaml").get("paths"));
        assertThat(paths).hasSize(9);
        Set<String> operationIds = new HashSet<>();
        for (String collection : List.of("care-records", "health-records", "treatment-records", "vaccination-records")) {
            for (String action : List.of("corrections", "void")) {
                String path = "/" + collection + "/{id}/" + action;
                assertThat(object(root.get(path)).get("$ref").toString()).contains("openapi-clinical-records-v1.yaml#/paths/");
                var item = object(paths.get(path));
                assertThat(item.get("parameters")).isInstanceOf(List.class);
                var post = object(item.get("post"));
                assertThat(operationIds.add(post.get("operationId").toString())).isTrue();
                assertThat(object(post.get("responses")).keySet()).containsAll(List.of("200", "400", "401", "403", "404", "409", "413", "429"));
                if (action.equals("corrections")) {
                    var get = object(item.get("get"));
                    assertThat(operationIds.add(get.get("operationId").toString())).isTrue();
                    assertThat(get.get("parameters")).as("Page and size on every history route").isInstanceOf(List.class);
                }
            }
        }
        assertThat(paths).containsKey("/treatment-records/{id}/complete");
    }

    @Test void mutableValueSchemasMatchTypedRequestAllowlist() throws Exception {
        var schemas = object(object(read("openapi-clinical-records-v1.yaml").get("components")).get("schemas"));
        Map<String,Class<?>> values = Map.of("CareCorrection", ClinicalRecordDtos.CareValues.class,
                "HealthCorrection", ClinicalRecordDtos.HealthValues.class, "TreatmentCorrection", ClinicalRecordDtos.TreatmentValues.class,
                "VaccinationCorrection", ClinicalRecordDtos.VaccinationValues.class);
        for (var entry : values.entrySet()) {
            var pieces = (List<?>) object(schemas.get(entry.getKey())).get("allOf");
            var properties = object(object(object(object(pieces.get(1)).get("properties")).get("values")).get("properties"));
            Set<String> expected = Arrays.stream(entry.getValue().getRecordComponents()).map(c -> c.getName()).collect(Collectors.toSet());
            assertThat(properties.keySet().stream().map(Object::toString).collect(Collectors.toSet())).isEqualTo(expected);
            assertThat(properties).doesNotContainKeys("farmId", "cattleId", "scheduleId", "medicationId", "createdBy", "startedAt", "vaccinatedAt");
        }
    }

    @Test void everyActualReadSchemaCarriesStatusVersionAndUtcUpdateMetadata() throws Exception {
        for (var source : Map.of("CareRecord", "openapi-operations-v1.json", "HealthRecord", "openapi-health-v1.json",
                "TreatmentRecord", "openapi-health-v1.json", "VaccinationRecord", "openapi-health-v1.json").entrySet()) {
            var schemas = object(object(read(source.getValue()).get("components")).get("schemas"));
            var properties = object(object(schemas.get(source.getKey())).get("properties"));
            assertThat(object(properties.get("recordStatus")).get("enum")).isEqualTo(List.of("ACTIVE", "VOIDED"));
            assertThat(object(properties.get("recordVersion")).get("type")).isEqualTo("integer");
            assertThat(object(properties.get("updatedAt")).get("format")).isEqualTo("date-time");
        }
    }

    private Map<String,Object> read(String file) throws Exception {
        var options = new LoaderOptions();
        options.setAllowDuplicateKeys(false);
        return new Yaml(new SafeConstructor(options)).load(Files.readString(DOCS.resolve(file)));
    }
    @SuppressWarnings("unchecked")
    private Map<String,Object> object(Object value) { return (Map<String,Object>) value; }
}
