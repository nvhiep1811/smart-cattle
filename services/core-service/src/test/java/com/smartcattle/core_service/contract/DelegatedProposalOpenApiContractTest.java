package com.smartcattle.core_service.contract;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

import static org.assertj.core.api.Assertions.assertThat;

class DelegatedProposalOpenApiContractTest {
    private final Path docs = Path.of("../../docs/api").toAbsolutePath().normalize();
    private static final List<String> JSON_PATHS = List.of("/agent/conversations/{id}/delegated-action-drafts",
            "/agent/conversations/{id}/delegated-action-proposals", "/farms/{farmId}/delegated-proposals",
            "/farms/{farmId}/delegated-proposals/{id}", "/farms/{farmId}/delegated-proposals/{id}/withdraw");
    private static final List<String> HUMAN_PATHS = List.of("/approvals/login", "/approvals/logout", "/approvals/delegated/{id}",
            "/approvals/delegated/{id}/approve", "/approvals/delegated/{id}/reject");

    private Map<?, ?> load() throws Exception {
        Path contract = docs.resolve("openapi-delegated-proposals-v1.yaml");
        assertThat(Files.isRegularFile(contract)).as("delegated API contract must exist").isTrue();
        return new Yaml().load(Files.readString(contract));
    }
    @Test void allRoutesResolveFromCoreAndNoJwtApprovalOrExecutionIsPublished() throws Exception {
        var root = load(); var paths = (Map<?, ?>) root.get("paths");
        var core = (Map<?, ?>) new Yaml().load(Files.readString(docs.resolve("openapi-core-v1.yaml")));
        var linked = (Map<?, ?>) core.get("paths");
        for (String path : JSON_PATHS) {
            assertThat(paths.containsKey(path)).as(path).isTrue();
            assertThat(((Map<?, ?>) linked.get(path)).get("$ref"))
                    .isEqualTo("./openapi-delegated-proposals-v1.yaml#/paths/" + path.replace("/", "~1"));
        }
        for (String path : HUMAN_PATHS) assertThat(paths.containsKey(path)).as(path).isTrue();
        assertThat(paths.keySet().stream().map(Object::toString)).noneMatch(path -> path.contains("delegated-proposals/{id}/approve")
                || path.contains("delegated-proposals/{id}/execute") || path.endsWith("/confirm"));
        assertThat(((Map<?, ?>) paths.get("/approvals/delegated/{id}/approve")).containsKey("post")).isTrue();
        var detail = (Map<?, ?>) paths.get("/farms/{farmId}/delegated-proposals/{id}");
        for (String mutation : List.of("post", "patch", "put")) assertThat(detail.containsKey(mutation)).isFalse();
        verifyReferences(root, root);
    }
    @Test void authorityAndAttributionAreResponseOnlyAndListsHaveAMetadataProjection() throws Exception {
        var root = load(); var schemas = (Map<?, ?>) ((Map<?, ?>) root.get("components")).get("schemas");
        var view = (Map<?, ?>) ((Map<?, ?>) schemas.get("DelegatedProposal")).get("properties");
        assertThat(view.keySet().toString()).contains("approvalMode", "requesterId", "recorderId", "resultResourceId", "reportedActualNotPhysicallyVerified")
                .doesNotContain("conversationId", "tokenVersion", "grantId", "purchasePrice", "clientId");
        var metadata = (Map<?, ?>) ((Map<?, ?>) schemas.get("DelegatedProposalMetadata")).get("properties");
        assertThat(metadata.keySet().toString()).doesNotContain("submittedChanges", "resultResourceId", "conversationId");
        var body = (Map<?, ?>) schemas.get("StructuredDelegatedRequest");
        assertThat(body.get("additionalProperties")).isEqualTo(false);
        assertThat(((Map<?, ?>) body.get("properties")).keySet().toString()).contains("toolName", "arguments")
                .doesNotContain("approvalMode", "requesterId", "approverId", "grantId", "role");
    }
    @Test void boundsErrorsAndNativeBrowserIsolationAreExplicit() throws Exception {
        load(); String contract = Files.readString(docs.resolve("openapi-delegated-proposals-v1.yaml"));
        assertThat(contract).contains("maxLength: 2000", "8192", "maximum: 50", "'413'", "'429'", "'409'", "'503'",
                "SMARTCATTLE_MCP_SESSION", "CSRF", "FIELD_WORKER", "FARM_OWNER", "no-referrer", "no-store");
        assertThat(Files.readString(docs.resolve("delegated-proposals-handoff.md")))
                .contains("SELF", "OWNER", "FE/mobile", "reportedActualNotPhysicallyVerified", "CONFIRMED_PENDING_EXECUTION", "mcp.propose");
    }
    private void verifyReferences(Object node, Map<?, ?> root) {
        if (node instanceof Map<?, ?> map) {
            if (map.get("$ref") instanceof String reference && reference.startsWith("#/")) {
                Object target = root;
                for (String part : reference.substring(2).split("/")) {
                    assertThat(target).as(reference).isInstanceOf(Map.class);
                    target = ((Map<?, ?>) target).get(part.replace("~1", "/").replace("~0", "~"));
                    assertThat(target).as(reference).isNotNull();
                }
            }
            map.values().forEach(value -> verifyReferences(value, root));
        } else if (node instanceof List<?> list) list.forEach(value -> verifyReferences(value, root));
    }
    @Test void inferenceDraftKeyUsesTheExistingMonthlyContractWhileStructuredKeyIsUuid() throws Exception {
        var root = load(); var paths = (Map<?, ?>) root.get("paths");
        var draft = (Map<?, ?>) paths.get(JSON_PATHS.getFirst());
        assertThat(draft.get("parameters").toString()).contains("openapi-core-v1.yaml#/components/parameters/AiRequestKey");
        var structured = (Map<?, ?>) paths.get(JSON_PATHS.get(1));
        assertThat(structured.get("parameters").toString()).contains("#/components/parameters/idempotencyKey");
        var core = (Map<?, ?>) new Yaml().load(Files.readString(docs.resolve("openapi-core-v1.yaml")));
        var parameter = (Map<?, ?>) ((Map<?, ?>) ((Map<?, ?>) core.get("components")).get("parameters")).get("AiRequestKey");
        String pattern = ((Map<?, ?>) parameter.get("schema")).get("pattern").toString();
        assertThat("2026-10:11111111-1111-4111-8111-111111111111").matches(pattern);
        assertThat("11111111-1111-4111-8111-111111111111".matches(pattern)).isFalse();
    }
}
