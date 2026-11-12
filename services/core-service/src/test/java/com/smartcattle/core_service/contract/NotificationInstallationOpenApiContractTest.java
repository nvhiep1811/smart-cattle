package com.smartcattle.core_service.contract;

import com.smartcattle.core_service.domain.notifications.installation.NotificationInstallationDtos;
import com.smartcattle.core_service.domain.notifications.api.NotificationEvent;
import com.smartcattle.core_service.domain.notifications.event.NotificationDestination;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;
import static org.assertj.core.api.Assertions.assertThat;

class NotificationInstallationOpenApiContractTest {
    private static final Path DOCS = Path.of("../../docs/api");
    private static final String FILE = "openapi-notification-delivery-v1.yaml";
    @Test void allOperationsAreIndexedAndRequireApplicationBearerAuthentication() throws Exception {
        var contract = read(FILE); var paths = map(contract, "paths"); var root = map(read("openapi-core-v1.yaml"), "paths");
        assertThat(contract.get("security").toString()).contains("bearerAuth");
        for (String path : List.of("/notification-installations/{id}", "/notification-installations/{id}/secret-rotations")) {
            assertThat(map(root, path).get("$ref")).isEqualTo("./" + FILE + "#/paths/" + path.replace("/", "~1"));
            for (String verb : path.endsWith("secret-rotations") ? List.of("post") : List.of("get", "put", "delete")) {
                var operation = map(map(paths, path), verb);
                assertThat(operation.get("security")).isNotEqualTo(List.of());
                assertThat(map(operation, "responses").keySet().stream().map(Object::toString).toList()).contains("200", "401", "429", "503");
            }
        }
    }
    @Test void requestAndResponseSchemasMatchActualRecordsAndMetadataCannotExposeSecrets() throws Exception {
        var schemas = map(map(read(FILE), "components"), "schemas");
        for (var entry : Map.of("Register", NotificationInstallationDtos.Register.class, "Registered", NotificationInstallationDtos.Registered.class,
                "Installation", NotificationInstallationDtos.Installation.class, "Rotate", NotificationInstallationDtos.Rotate.class,
                "Revoke", NotificationInstallationDtos.Revoke.class).entrySet()) {
            assertThat(map(map(schemas, entry.getKey()), "properties").keySet().stream().map(Object::toString).collect(Collectors.toSet()))
                    .isEqualTo(Arrays.stream(entry.getValue().getRecordComponents()).map(c -> c.getName()).collect(Collectors.toSet()));
        }
        assertThat(map(map(schemas, "Installation"), "properties").keySet().stream().map(Object::toString).toList())
                .doesNotContain("installationSecret", "pushToken", "fingerprint", "ciphertext", "userId");
    }
    @Test void canonicalTapContractIsIndexedAndEveryEventMapsToAnAllowlistedDestination() throws Exception {
        String path = "/notifications/events/{id}/destination";
        var contract = read(FILE); var root = map(read("openapi-core-v1.yaml"), "paths");
        assertThat(map(root, path).get("$ref")).isEqualTo("./" + FILE + "#/paths/" + path.replace("/", "~1"));
        assertThat(map(map(map(contract, "paths"), path), "get").get("operationId")).isEqualTo("resolveNotificationEventDestination");
        var properties = map(map(map(map(contract, "components"), "schemas"), "Destination"), "properties");
        assertThat(properties.keySet().stream().map(Object::toString).collect(Collectors.toSet()))
                .isEqualTo(Arrays.stream(NotificationDestination.class.getRecordComponents()).map(c -> c.getName()).collect(Collectors.toSet()));
        assertThat(map(properties, "destination").get("enum"))
                .isEqualTo(Arrays.stream(NotificationDestination.Kind.values()).map(Enum::name).toList());
        for (var code : NotificationEvent.Code.values()) assertThat(NotificationDestination.Kind.valueOf(code.resourceType())).isNotNull();
    }
    private Map<?, ?> read(String file) throws Exception { return new Yaml().load(Files.readString(DOCS.resolve(file))); }
    private Map<?, ?> map(Map<?, ?> source, String key) { assertThat(source.get(key)).isInstanceOf(Map.class); return (Map<?, ?>) source.get(key); }
}
