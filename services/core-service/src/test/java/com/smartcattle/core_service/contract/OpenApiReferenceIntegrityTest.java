package com.smartcattle.core_service.contract;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import static org.assertj.core.api.Assertions.assertThat;

/** Resolve the shipped contract graph, not a string-presence assertion; no remote URLs are fetched. */
class OpenApiReferenceIntegrityTest {
    private static final Path DOCS = Path.of("../../docs/api").toAbsolutePath().normalize();
    private final Map<Path, Map<?, ?>> parsed = new HashMap<>();

    @Test void rootAndAllReachableDomainContractsHaveUniqueKeysAndResolvableReferences() throws Exception {
        Queue<Path> pending = new ArrayDeque<>();
        Set<Path> visited = new HashSet<>();
        pending.add(DOCS.resolve("openapi-core-v1.yaml"));
        while (!pending.isEmpty()) {
            Path file = pending.remove();
            if (visited.add(file)) check(read(file), file, pending);
        }
        assertThat(visited).contains(DOCS.resolve("openapi-payment-recovery-v1.yaml"));
    }

    private Map<?,?> read(Path file) throws Exception {
        Map<?, ?> document = parsed.get(file);
        if (document != null) return document;
        assertThat(file.startsWith(DOCS)).as("Contract reference must stay inside docs/api: %s",file).isTrue();
        var options = new LoaderOptions();
        options.setAllowDuplicateKeys(false);
        document = new Yaml(new SafeConstructor(options)).load(Files.readString(file));
        parsed.put(file, document);
        return document;
    }

    private void check(Object node,Path file,Queue<Path> pending) throws Exception {
        if (node instanceof Map<?,?> map) {
            if (map.get("$ref") instanceof String reference) {
                String[] parts = reference.split("#",2);
                Path targetFile = parts[0].isEmpty() ? file : file.getParent().resolve(parts[0]).normalize();
                Object target = read(targetFile);
                pending.add(targetFile);
                if (parts.length>1 && !parts[1].isEmpty()) {
                    assertThat(parts[1]).as(reference).startsWith("/");
                    for (String part:parts[1].substring(1).split("/")) {
                        assertThat(target).as(file+" -> "+reference).isInstanceOf(Map.class);
                        target=((Map<?,?>)target).get(part.replace("~1","/").replace("~0","~"));
                        assertThat(target).as(file+" -> "+reference).isNotNull();
                    }
                }
            }
            for (Object value:map.values()) check(value,file,pending);
        } else if (node instanceof List<?> list) {
            for (Object value:list) check(value,file,pending);
        }
    }
}
