package com.smartcattle.core_service.config;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

import static org.assertj.core.api.Assertions.assertThat;

class EmailDeploymentConfigurationTest {
    private static final Path ROOT = Path.of("../..").toAbsolutePath().normalize();
    private static final Path API = ROOT.resolve("docs/api");

    @Test void emailRelatedOpenApiPathsResolveAndDescribeCurrentContracts() throws IOException {
        Map<?, ?> core = document(API.resolve("openapi-core-v1.yaml"));
        Map<?, ?> workers = document(API.resolve("openapi-farm-workers-v1.yaml"));
        document(API.resolve("openapi-subscription-orders-v1.yaml"));
        document(API.resolve("openapi-support-v1.yaml"));
        Map<?, ?> paths = map(core.get("paths"));
        for (Object entry : paths.values()) {
            Map<?, ?> path = map(entry);
            if (path.containsKey("$ref")) resolve(API.resolve("openapi-core-v1.yaml"), (String) path.get("$ref"));
        }
        Map<?, ?> onboarding = map(map(paths.get("/onboarding/farms")).get("post"));
        assertThat(map(onboarding.get("responses")).containsKey("202")).isTrue();
        assertThat(map(onboarding.get("responses")).containsKey("201")).isFalse();
        for (String path : List.of("/auth/email/verification/preview", "/auth/email/verification/confirm", "/auth/email/verification/resend",
                "/auth/worker-invitations/accept", "/farms/{farmId}/workers/{membershipId}/invitation")) {
            assertThat(paths.containsKey(path)).as("Documented path %s", path).isTrue();
        }
        for (String path : List.of("/auth/email/verification/preview", "/auth/email/verification/confirm", "/auth/email/verification/resend")) {
            Map<?, ?> responses = map(map(map(paths.get(path)).get("post")).get("responses"));
            assertThat(responses.containsKey("413")).as("Body limit for %s", path).isTrue();
            assertThat(responses.containsKey("429")).as("Rate limit for %s", path).isTrue();
            resolve(API.resolve("openapi-core-v1.yaml"),
                    "openapi-core-v1.yaml" + map(responses.get("413")).get("$ref"));
        }
        Map<?, ?> invitation = map(map(map(workers.get("paths"))
                .get("/auth/worker-invitations/accept")).get("post"));
        Map<?, ?> invitationResponses = map(invitation.get("responses"));
        assertThat(invitationResponses.containsKey("413")).isTrue();
        assertThat(invitationResponses.containsKey("429")).isTrue();
        resolve(API.resolve("openapi-farm-workers-v1.yaml"),
                (String) map(invitationResponses.get("413")).get("$ref"));
        Map<?, ?> workerCreate = map(map(map(workers.get("paths")).get("/farms/{farmId}/workers")).get("post"));
        Map<?, ?> workerSchema = map(map(map(workerCreate.get("requestBody")).get("content")).get("application/json"));
        // V91: email is optional (phone login, code activation); the owner still never sets a password.
        List<?> parts = (List<?>) map(workerSchema.get("schema")).get("allOf");
        Map<?, ?> schema = map(parts.get(1));
        assertThat(schema.containsKey("required")).isFalse();
        List<Object> fields = List.copyOf(map(schema.get("properties")).keySet());
        assertThat(fields).contains("username", "email", "activation").doesNotContain("password");
        for (String activation : List.of("/auth/worker-activations/preview", "/auth/worker-activations/accept")) {
            Map<?, ?> responses = map(map(map(map(workers.get("paths")).get(activation)).get("post")).get("responses"));
            assertThat(responses.containsKey("429")).isTrue();
        }
        Map<?, ?> user = map(map(map(core.get("components")).get("schemas")).get("User"));
        Map<?, ?> userProperties = map(user.get("properties"));
        assertThat(userProperties.containsKey("mustChangePassword")).isFalse();
        assertThat(userProperties.containsKey("role")).isFalse();
        assertThat(userProperties.containsKey("platformRole")).isTrue();
        assertThat(userProperties.containsKey("memberships")).isTrue();
        assertThat(Files.readString(API.resolve("openapi-core-v1.yaml")))
                .doesNotContain("PASSWORD_CHANGE_REQUIRED", "AUTH_REGISTER_SUCCESS");
    }

    @Test void composeMapsEmailConfigurationWithoutHardcodedSecrets() throws IOException {
        for (String file : List.of("docker-compose.dev.yml", "docker-compose.prod.yml")) {
            String compose = Files.readString(ROOT.resolve("infrastructure/docker").resolve(file));
            for (String variable : List.of("EMAIL_PROVIDER", "SUPPORT_EMAIL_TO", "APP_PUBLIC_WEB_ORIGIN",
                    "EMAIL_OUTBOX_DELIVERY_ENABLED", "EMAIL_OUTBOX_ENCRYPTION_KEY",
                    "EMAIL_OUTBOX_EXPIRY_SCAN_DELAY", "EMAIL_SUBSCRIPTION_REMINDER_SCAN_DELAY")) {
                assertThat(compose).contains(variable + ": ${" + variable);
            }
            assertThat(compose).doesNotContain("EMAIL_OUTBOX_ENCRYPTION_KEY: AAAAAAAAAA");
            assertThat(compose).doesNotContain("R2_ACCOUNT_ID:", "R2_PUBLIC_DOMAIN:");
        }
    }

    private Map<?, ?> document(Path file) throws IOException {
        try (InputStream input = Files.newInputStream(file)) {
            return map(new Yaml().load(input));
        }
    }

    private void resolve(Path referringFile, String ref) throws IOException {
        String[] parts = ref.split("#", 2);
        Object current = document(referringFile.getParent().resolve(parts[0]).normalize());
        if (parts.length == 1) return;
        for (String pointer : parts[1].split("/")) {
            if (pointer.isEmpty()) continue;
            current = map(current).get(pointer.replace("~1", "/").replace("~0", "~"));
            assertThat(current).as("Resolvable OpenAPI reference %s", ref).isNotNull();
        }
    }

    private Map<?, ?> map(Object value) {
        assertThat(value).isInstanceOf(Map.class);
        return (Map<?, ?>) value;
    }
}
