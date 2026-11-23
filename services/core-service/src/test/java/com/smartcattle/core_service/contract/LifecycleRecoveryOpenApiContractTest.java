package com.smartcattle.core_service.contract;

import com.smartcattle.core_service.domain.fieldrequest.controller.FieldRequestController;
import com.smartcattle.core_service.domain.fieldrequest.dto.FieldRequestDtos.CloseRequest;
import com.smartcattle.core_service.domain.fieldrequest.dto.FieldRequestDtos.FieldRequestView;
import com.smartcattle.core_service.domain.operations.feed.FeedController;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.FeedLog;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.ReplaceRequest;
import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/** Consumer route/input/output contracts; real authorization, replay and transactions have HTTP/DB tests. */
class LifecycleRecoveryOpenApiContractTest {
    private static final Path DOCS = Path.of("../../docs/api");

    @Test void publishedCommandsBindToRealPostHandlersAndTheirTypedBodies() throws Exception {
        var field = read("openapi-field-requests-v1.yaml");
        var close = FieldRequestController.class.getMethod("close", UUID.class, UUID.class, String.class, CloseRequest.class);
        String closePath = FieldRequestController.class.getAnnotation(RequestMapping.class).value()[0]
                + close.getAnnotation(PostMapping.class).value()[0];
        assertThat(closePath).isEqualTo("/field-requests/{id}/close");
        checkOperation(field, closePath, "CloseRequest", "200");
        assertThat(field.get("security")).isEqualTo(List.of(Map.of("bearerAuth", List.of())));

        var core = read("openapi-core-v1.yaml");
        var replace = FeedController.class.getMethod("replaceLog", UUID.class, UUID.class, String.class, ReplaceRequest.class);
        String replacePath = replace.getAnnotation(PostMapping.class).value()[0];
        assertThat(replacePath).isEqualTo("/daily-feed-logs/{id}/replace");
        assertThat(replace.getAnnotation(ResponseStatus.class).value().value()).isEqualTo(201);
        checkOperation(core, replacePath, "ReplaceRequest", "201");
        assertThat(core.get("security")).isEqualTo(List.of(Map.of("bearerAuth", List.of())));
        var operation = object(object(object(core.get("paths")).get(replacePath)).get("post"));
        var response = object(object(operation.get("responses")).get("201"));
        var envelope = object(object(object(response.get("content")).get("application/json")).get("schema"));
        var pieces = (List<?>) envelope.get("allOf");
        assertThat(object(object(object(pieces.get(1)).get("properties")).get("data")).get("$ref"))
                .isEqualTo("#/components/schemas/FeedLog");
    }

    @Test void commandSchemasMatchInputRecordsWithoutClientControlledSourceIdentity() throws Exception {
        var close = schema(read("openapi-field-requests-v1.yaml"), "CloseRequest");
        assertThat(names(object(close.get("properties")))).isEqualTo(recordFields(CloseRequest.class));
        assertThat(close.get("required")).isEqualTo(List.of("expectedVersion", "reason"));
        assertThat(object(object(close.get("properties")).get("reason")).get("maxLength")).isEqualTo(500);

        var replace = schema(read("openapi-core-v1.yaml"), "ReplaceRequest");
        assertThat(names(object(replace.get("properties")))).isEqualTo(recordFields(ReplaceRequest.class));
        assertThat(replace.get("required")).isEqualTo(List.of("actualQuantity", "fedAt", "reason"));
        assertThat(object(object(replace.get("properties")).get("actualQuantity")).get("exclusiveMinimum")).isEqualTo(0);
        assertThat(object(object(replace.get("properties")).get("reason")).get("maxLength")).isEqualTo(1000);
        assertThat(names(object(replace.get("properties")))).doesNotContain(
                "farmId", "scheduleId", "occurrenceAt", "predecessorId", "feedTypeId", "unitPrice");
    }

    @Test void additiveResponsesMatchRecordsAndRetainEveryLegacyResponseProperty() throws Exception {
        var field = schema(read("openapi-field-requests-v1.yaml"), "FieldRequest");
        Set<String> legacyRequest = Set.of("id", "farmId", "type", "status", "urgency", "reason", "requestedBy",
                "requesterMembershipId", "requesterName", "cattle", "toBarnId", "toBarnName", "alreadyMovedAt",
                "supplyName", "supplyQuantity", "supplyUnit", "decision", "decisionNote", "decidedBy", "decidedAt",
                "workTaskId", "recordedMovedAt", "createdAt", "updatedAt", "version");
        assertThat(names(object(field.get("properties")))).isEqualTo(recordFields(FieldRequestView.class))
                .containsAll(legacyRequest).contains("closeReason", "closedBy", "closedAt");
        assertThat(((List<?>) field.get("required")).stream().map(Object::toString).toList())
                .doesNotContain("closeReason", "closedBy", "closedAt");

        var feed = schema(read("openapi-core-v1.yaml"), "FeedLog");
        Set<String> legacyFeed = names(object(schema(read("openapi-operations-v1.json"), "FeedLog").get("properties")));
        assertThat(names(object(feed.get("properties")))).isEqualTo(recordFields(FeedLog.class))
                .containsAll(legacyFeed).contains("predecessorId", "replacementReason");
        assertThat(((List<?>) feed.get("required")).stream().map(Object::toString).toList())
                .doesNotContain("predecessorId", "replacementReason");
        assertThat(object(object(feed.get("properties")).get("status")).get("enum"))
                .isEqualTo(List.of("ACTIVE", "VOIDED"));
    }

    private void checkOperation(Map<?, ?> spec, String route, String body, String success) {
        var operation = object(object(object(spec.get("paths")).get(route)).get("post"));
        assertThat(names(object(operation.get("responses")))).contains(success, "400", "401", "403", "404", "409", "429");
        var request = object(operation.get("requestBody"));
        assertThat(request.get("required")).isEqualTo(true);
        assertThat(object(object(object(request.get("content")).get("application/json")).get("schema")).get("$ref"))
                .isEqualTo("#/components/schemas/" + body);
        List<?> parameters = (List<?>) operation.get("parameters");
        assertThat(parameters.stream().map(this::object).map(p -> String.valueOf(p.get("$ref"))).toList())
                .contains("#/components/parameters/FarmContext", "#/components/parameters/IdempotencyKey");
    }

    private Map<?, ?> read(String file) throws Exception {
        var options = new LoaderOptions(); options.setAllowDuplicateKeys(false);
        return new Yaml(new SafeConstructor(options)).load(Files.readString(DOCS.resolve(file)));
    }
    private Map<?, ?> schema(Map<?, ?> spec, String name) { return object(object(object(spec.get("components")).get("schemas")).get(name)); }
    private Map<?, ?> object(Object value) { assertThat(value).isInstanceOf(Map.class); return (Map<?, ?>) value; }
    private Set<String> names(Map<?, ?> map) { return map.keySet().stream().map(Object::toString).collect(Collectors.toSet()); }
    private Set<String> recordFields(Class<?> type) { return Arrays.stream(type.getRecordComponents()).map(c -> c.getName()).collect(Collectors.toSet()); }
}
