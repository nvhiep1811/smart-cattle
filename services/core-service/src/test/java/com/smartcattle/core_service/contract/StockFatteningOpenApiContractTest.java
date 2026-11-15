package com.smartcattle.core_service.contract;

import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.domain.operations.stock.StockController;
import com.smartcattle.core_service.domain.reporting.controller.FatteningSummaryController;
import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.yaml.snakeyaml.Yaml;

import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class StockFatteningOpenApiContractTest {

    @Test
    void stockAndFatteningContractsAreIndexedAndDocumentRateLimitsAndWindowWidening() throws Exception {
        Path docs = Path.of("../../docs/api");
        Map<?, ?> core = new Yaml().load(Files.readString(docs.resolve("openapi-core-v1.yaml")));
        Map<?, ?> stock = new Yaml().load(Files.readString(docs.resolve("openapi-stock-v1.yaml")));
        Map<?, ?> reports = new Yaml().load(Files.readString(docs.resolve("openapi-farm-reports-v1.yaml")));

        var corePaths = (Map<?, ?>) core.get("paths");
        var stockPaths = (Map<?, ?>) stock.get("paths");
        var reportPaths = (Map<?, ?>) reports.get("paths");

        List<String> stockRoutes = List.of(
                "/stock-items/activate",
                "/stock-items/{itemKind}/{itemId}/threshold",
                "/stock-items/{itemKind}/{itemId}/receipt",
                "/stock-items/{itemKind}/{itemId}/adjust",
                "/stock-items/{itemKind}/{itemId}/wastage",
                "/stock-items/{itemKind}/{itemId}/physical-return",
                "/stock-items",
                "/stock-items/{itemKind}/{itemId}",
                "/stock-items/{itemKind}/{itemId}/ledger"
        );
        for (String route : stockRoutes) {
            assertThat(stockPaths.containsKey(route)).as("Missing stock route %s", route).isTrue();
            var ref = (Map<?, ?>) corePaths.get(route);
            assertThat(ref).isNotNull();
            assertThat(ref.get("$ref")).isEqualTo("./openapi-stock-v1.yaml#/paths/" + route.replace("/", "~1"));
        }

        String fatteningRoute = "/production-batches/{batchId}/fattening";
        assertThat(reportPaths.containsKey(fatteningRoute)).isTrue();
        var fatteningRef = (Map<?, ?>) corePaths.get(fatteningRoute);
        assertThat(fatteningRef.get("$ref"))
                .isEqualTo("./openapi-farm-reports-v1.yaml#/paths/" + fatteningRoute.replace("/", "~1"));

        String fatteningDesc = ((Map<?, ?>) ((Map<?, ?>) reportPaths.get(fatteningRoute)).get("get"))
                .get("description").toString();
        assertThat(fatteningDesc)
                .contains("financialFromDate")
                .contains("financialToDate")
                .contains("plusDays(1)")
                .contains("event timestamp")
                .contains("@RateLimit");
    }

    @Test
    void stockAndFatteningControllersEnforceRateLimitsOnEveryEndpoint() {
        for (Method m : StockController.class.getDeclaredMethods()) {
            if (isHttpHandler(m)) {
                RateLimit rl = m.getAnnotation(RateLimit.class);
                assertThat(rl).as("Missing @RateLimit on StockController.%s", m.getName()).isNotNull();
                assertThat(rl.actorScoped()).isTrue();
            }
        }
        for (Method m : FatteningSummaryController.class.getDeclaredMethods()) {
            if (isHttpHandler(m)) {
                RateLimit rl = m.getAnnotation(RateLimit.class);
                assertThat(rl).as("Missing @RateLimit on FatteningSummaryController.%s", m.getName()).isNotNull();
                assertThat(rl.actorScoped()).isTrue();
            }
        }
    }

    private static boolean isHttpHandler(Method method) {
        return method.isAnnotationPresent(GetMapping.class)
                || method.isAnnotationPresent(PostMapping.class)
                || method.isAnnotationPresent(PatchMapping.class);
    }
}
