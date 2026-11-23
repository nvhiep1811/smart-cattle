package com.smartcattle.core_service.contract;

import com.smartcattle.core_service.domain.farm.dto.AccountOnboardingDto;
import com.smartcattle.core_service.domain.farm.dto.ExistingWorkerInvitationDtos;
import com.smartcattle.core_service.domain.farm.dto.FarmSetupDto;
import com.smartcattle.core_service.domain.auth.api.AuthMembershipView;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

import static org.assertj.core.api.Assertions.assertThat;

/** Published contracts, not a substitute for actual authorization and concurrency integration tests. */
class AccountOnboardingOpenApiContractTest {
    private static final Path ROOT = Path.of("../..");
    private static final Path DOCS = ROOT.resolve("docs/api");
    private static final String SUPPLEMENT = "openapi-account-farm-onboarding-v1.yaml";

    @Test void rootIndexesAllAccountAndInvitationRoutesWithoutInventingAnonymousMembershipWrites() throws Exception {
        Map<?, ?> corePaths = map(read("openapi-core-v1.yaml"), "paths");
        Map<?, ?> contract = read(SUPPLEMENT), paths = map(contract, "paths");
        assertThat(contract.get("security").toString()).contains("bearerAuth");
        for (String route : List.of("/auth/registrations", "/auth/registrations/verify", "/auth/registrations/resend",
                "/account/onboarding", "/farms/{farmId}/setup", "/farms/{farmId}/worker-invitations",
                "/farms/{farmId}/worker-invitations/{invitationId}", "/account/worker-invitations",
                "/account/worker-invitations/accept", "/account/worker-invitations/{invitationId}/decline")) {
            assertThat(map(corePaths, route).get("$ref")).isEqualTo("./" + SUPPLEMENT + "#/paths/" + route.replace("/", "~1"));
            Map<?, ?> item = map(paths, route);
            for (String method : List.of("get", "post", "patch", "delete")) {
                if (!(item.get(method) instanceof Map<?, ?> operation)) continue;
                if (route.startsWith("/auth/")) assertThat(operation.get("security")).isEqualTo(List.of());
                else assertThat(operation.get("security")).isNotEqualTo(List.of());
            }
        }
    }

    @Test void publishedResponseFieldsMatchTheActualNarrowRecords() throws Exception {
        Map<?, ?> schemas = map(map(read(SUPPLEMENT), "components"), "schemas");
        Map<String, Class<?>> records = Map.of("AccountOnboarding", AccountOnboardingDto.class, "FarmSetup", FarmSetupDto.class,
                "MembershipInvitationIssued", ExistingWorkerInvitationDtos.Issued.class,
                "MembershipInvitationAccepted", ExistingWorkerInvitationDtos.Accepted.class,
                "MembershipInvitationInbox", ExistingWorkerInvitationDtos.Inbox.class,
                "MembershipEmployment", ExistingWorkerInvitationDtos.Employment.class);
        for (var entry : records.entrySet()) {
            Set<String> fields = Arrays.stream(entry.getValue().getRecordComponents()).map(c -> c.getName()).collect(Collectors.toSet());
            assertThat(map(map(schemas, entry.getKey()), "properties").keySet().stream().map(Object::toString).collect(Collectors.toSet()))
                    .as(entry.getKey()).isEqualTo(fields);
        }
        Map<?, ?> issued = map(schemas, "MembershipInvitationIssued");
        assertThat(issued.get("required").toString()).doesNotContain("code");
        assertThat(map(schemas, "MembershipInvitationIssue").get("additionalProperties")).isEqualTo(false);
        assertThat(map(map(schemas, "MembershipInvitationIssue"), "properties").keySet().toString())
                .doesNotContain("targetUserId", "ownerId", "farmRole", "password");
        assertThat(map(schemas, "MembershipInvitationAccept").get("oneOf")).as("exactly one token or code").isNotNull();
        Map<?, ?> coreSchemas = map(map(read("openapi-core-v1.yaml"), "components"), "schemas");
        assertThat(map(map(coreSchemas, "FarmMembershipSummary"), "properties").keySet().stream().map(Object::toString).collect(Collectors.toSet()))
                .isEqualTo(Arrays.stream(AuthMembershipView.class.getRecordComponents()).map(c -> c.getName()).collect(Collectors.toSet()));
    }

    @Test void canonicalSubscriptionSummaryExpressesRestrictedAndPendingStatesWithoutFabricatedPolicy() throws Exception {
        Map<?, ?> schemas = map(map(read("openapi-subscription-entitlements-v1.yaml"), "components"), "schemas");
        Map<?, ?> view = map(schemas, "EntitlementView"), properties = map(view, "properties");
        assertThat(view.get("required").toString()).contains("accessState");
        assertThat(map(properties, "accessState").get("enum")).isEqualTo(List.of("FREE", "PAID", "PENDING_PAYMENT", "READ_ONLY"));
        assertThat(map(properties, "effective").get("type")).isEqualTo(List.of("object", "null"));
        assertThat(map(properties, "aiUsage").get("oneOf")).isNotNull();
    }

    @Test void rolloutFlagsAreOffByDefaultAndForwardedByBothComposeModes() throws Exception {
        String example = Files.readString(ROOT.resolve(".env.example"));
        String application = Files.readString(Path.of("src/main/resources/application.yaml"));
        for (String flag : List.of("ACCOUNT_ONBOARDING_ENABLED", "FARM_EXISTING_WORKER_INVITATIONS_ENABLED")) {
            assertThat(example).contains(flag + "=false");
            assertThat(application).contains("${" + flag + ":false}");
            for (String mode : List.of("dev", "prod")) assertThat(Files.readString(ROOT.resolve(
                    "infrastructure/docker/docker-compose." + mode + ".yml"))).contains(flag + ": ${" + flag + ":-false}");
        }
        String handoff = Files.readString(DOCS.resolve("account-farm-onboarding-handoff.md"));
        assertThat(handoff).contains("FARM_REAUTHENTICATION_REQUIRED", "READ_ONLY", "PENDING_PAYMENT", "CODE", "REGISTRATION",
                "V151", "V158", "24", "90", "OFF", "FE", "MCP");
    }

    private Map<?, ?> read(String file) throws Exception {
        assertThat(DOCS.resolve(file)).as("published contract " + file).isRegularFile();
        return new Yaml().load(Files.readString(DOCS.resolve(file)));
    }
    private Map<?, ?> map(Map<?, ?> parent, String key) {
        assertThat(parent.get(key)).as(key).isInstanceOf(Map.class);
        return (Map<?, ?>) parent.get(key);
    }
}
