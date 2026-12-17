package com.smartcattle.core_service.contract;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

import static org.assertj.core.api.Assertions.assertThat;

class OpenApiInventoryTest {
    private static final Path DOCS = Path.of("../../docs/api");
    private static final String CORE = "openapi-core-v1.yaml";

    @Test void everyDomainPathIsPublishedFromItsSource() throws Exception {
        var index = paths(CORE);
        try (var files = Files.list(DOCS)) {
            for (Path file : files.toList()) {
                String name = file.getFileName().toString();
                if (!name.matches("openapi-.*\\.(ya?ml|json)") || name.equals(CORE)) continue;
                var domain = paths(name);
                for (Object route : domain.keySet()) {
                    // Cross-index links are not new definitions (finance -> FCR, multi-farm -> core).
                    if (((Map<?, ?>) domain.get(route)).containsKey("$ref")) continue;
                    String pointer = route.toString().replace("~", "~0").replace("/", "~1");
                    assertThat(index.get(route)).as("%s: %s", name, route)
                            .isEqualTo(Map.of("$ref", "./" + name + "#/paths/" + pointer));
                }
            }
        }
    }

    @Test void accountSessionsAndStockReceiptAreDocumented() throws Exception {
        var core = paths(CORE);
        assertThat(methods(core, "/auth/sessions")).contains("get");
        assertThat(methods(core, "/auth/sessions/{sessionId}")).contains("delete");
        assertThat(methods(core, "/auth/sessions/revoke-others")).contains("post");
        var tasks = paths("openapi-task-acceptance-v1.yaml");
        assertThat(methods(tasks, "/work-tasks/{id}/stock-receipt")).contains("get", "put");
    }

    private static Set<String> methods(Map<?, ?> paths, String route) {
        assertThat(paths.get(route)).as(route).isInstanceOf(Map.class);
        return ((Map<?, ?>) paths.get(route)).keySet().stream().map(Object::toString)
                .collect(Collectors.toSet());
    }

    private static Map<?, ?> paths(String name) throws Exception {
        Map<?, ?> doc = new Yaml().load(Files.readString(DOCS.resolve(name)));
        return (Map<?, ?>) doc.get("paths");
    }
}
