package com.smartcattle.core_service.contract;

import com.smartcattle.core_service.domain.subscription.dto.SubscriptionOrderDto;
import com.smartcattle.core_service.domain.subscription.upgrade.UpgradeApplicationDto;
import com.smartcattle.core_service.domain.subscription.upgrade.UpgradeQuoteDto;
import com.smartcattle.core_service.domain.subscription.upgrade.PaidUpgradeResolutionDtos;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

import static org.assertj.core.api.Assertions.assertThat;

class SubscriptionUpgradeOpenApiContractTest {
    private static final Path DOCS = Path.of("../../docs/api");
    private static final String FILE = "openapi-subscription-upgrades-v1.yaml";
    private static final String BASE = "/farms/{farmId}/subscription/upgrade-quotes";

    @Test void upgradeOperationsAreIndexedAndRetainApplicationAuthentication() throws Exception {
        Map<?,?> contract = read(FILE), paths = map(contract,"paths"), root = map(read("openapi-core-v1.yaml"),"paths");
        assertThat(contract.get("security").toString()).contains("bearerAuth");
        for (String path : List.of(BASE,BASE+"/{quoteId}",BASE+"/{quoteId}/accept",BASE+"/{quoteId}/checkout",BASE+"/{quoteId}/application")) {
            assertThat(map(root,path).get("$ref")).isEqualTo("./"+FILE+"#/paths/"+path.replace("/","~1"));
            Map<?,?> operation = map(map(paths,path),path.endsWith("/{quoteId}")||path.endsWith("/application")?"get":"post");
            assertThat(operation.get("security")).isNotEqualTo(List.of());
            assertThat(map(operation,"responses").keySet().stream().map(Object::toString).collect(Collectors.toSet()))
                    .containsAll(List.of("200","401","403","409","429"));
        }
    }

    @Test void publicSchemasMatchActualNarrowRecordFields() throws Exception {
        Map<?,?> schemas = map(map(read(FILE),"components"),"schemas");
        for (var entry : Map.of("UpgradeQuote",UpgradeQuoteDto.class,"SourceCredit",UpgradeQuoteDto.SourceCredit.class,
                "UpgradeApplication",UpgradeApplicationDto.class).entrySet()) {
            assertThat(map(map(schemas,entry.getKey()),"properties").keySet().stream().map(Object::toString).collect(Collectors.toSet()))
                    .isEqualTo(Arrays.stream(entry.getValue().getRecordComponents()).map(component -> component.getName()).collect(Collectors.toSet()));
        }
        Map<?,?> request = map(map(schemas,"QuoteRequest"),"properties");
        assertThat(request.keySet().stream().map(Object::toString).collect(Collectors.toSet())).containsExactlyInAnyOrder("targetPlanId","expectedPlanVersion");
        assertThat(map(map(map(schemas,"UpgradeApplication"),"properties"),"fundingKind").get("enum")).isEqualTo(List.of("CREDIT","CASH"));
        List<?> creditShape=(List<?>)map(schemas,"CreditApplication").get("allOf");
        assertThat(map(map((Map<?,?>)creditShape.get(1),"properties"),"cashPaidVnd").get("const")).isEqualTo(0);
    }

    @Test void oldOrderRequestRemainsThreeOperationsButResponsesDescribeCreditAppliedHistory() throws Exception {
        Map<?,?> orders = read("openapi-subscription-orders-v1.yaml");
        Map<?,?> schema = map(map(map(orders,"components"),"schemas"),"Order"), properties = map(schema,"properties");
        assertThat(properties.keySet().stream().map(Object::toString).collect(Collectors.toSet()))
                .isEqualTo(Arrays.stream(SubscriptionOrderDto.class.getRecordComponents()).map(component -> component.getName()).collect(Collectors.toSet()));
        assertThat(map(properties,"operation").get("enum").toString()).contains("UPGRADE");
        assertThat(map(properties,"status").get("enum").toString()).contains("CREDIT_APPLIED");
        assertThat(map(properties,"status").get("enum").toString()).contains("PAYMENT_RESOLVED");
        Map<?,?> operation = map(map(map(orders,"paths"),"/farms/{farmId}/subscription/orders"),"post");
        Map<?,?> requestSchema = map(map(map(map(operation,"requestBody"),"content"),"application/json"),"schema");
        assertThat(map(map(requestSchema,"properties"),"operation").get("enum")).isEqualTo(List.of("PURCHASE","RENEW","CHANGE"));
    }

    @Test void paidResolutionContractsExposeOnlyCurrentRoleOperationsAndNoClientAmounts() throws Exception {
        String file = "openapi-paid-upgrade-resolution-v1.yaml";
        var contract = read(file);
        var root = map(read("openapi-core-v1.yaml"), "paths");
        var paths = map(contract, "paths");
        assertThat(contract.get("security").toString()).contains("bearerAuth");
        String owner = "/farms/{farmId}/subscription/orders/{orderId}/payment-resolution";
        String admin = "/admin/payments/resolutions";
        for (String path : List.of(owner, admin, admin + "/{farmId}/{orderId}/confirm",
                admin + "/{farmId}/{orderId}/refund-record")) {
            assertThat(map(root, path).get("$ref")).isEqualTo("./" + file + "#/paths/" + path.replace("/", "~1"));
            var route = map(paths, path);
            for (String method : List.of("get", "post")) {
                if (!route.containsKey(method)) continue;
                var operation = map(route, method);
                assertThat(operation.get("security")).isNotEqualTo(List.of());
                assertThat(map(operation, "responses").keySet().stream().map(Object::toString).toList())
                        .contains("200", "401", "403", "429");
                if ("post".equals(method)) {
                    assertThat(map(operation, "responses").containsKey("413")).isTrue();
                    assertThat(operation.get("parameters").toString()).contains("IdempotencyKey");
                }
            }
        }
        var schemas = map(map(contract, "components"), "schemas");
        for (var entry : Map.of("Choose", PaidUpgradeResolutionDtos.Choose.class,
                "Confirm", PaidUpgradeResolutionDtos.Confirm.class, "RecordRefund", PaidUpgradeResolutionDtos.RecordRefund.class,
                "View", PaidUpgradeResolutionDtos.View.class, "OutcomeReceipt", PaidUpgradeResolutionDtos.OutcomeReceipt.class,
                "ChoiceReceipt", PaidUpgradeResolutionDtos.ChoiceReceipt.class).entrySet()) {
            assertThat(map(map(schemas, entry.getKey()), "properties").keySet().stream().map(Object::toString).collect(Collectors.toSet()))
                    .isEqualTo(Arrays.stream(entry.getValue().getRecordComponents()).map(component -> component.getName()).collect(Collectors.toSet()));
        }
        for (String input : List.of("Choose", "Confirm", "RecordRefund")) {
            assertThat(map(map(schemas, input), "properties").keySet().stream().map(Object::toString).toList())
                    .doesNotContain("amount", "paidAmountVnd", "providerReference", "farmId");
        }
    }

    private Map<?,?> read(String file) throws Exception {
        assertThat(DOCS.resolve(file)).isRegularFile();
        return new Yaml().load(Files.readString(DOCS.resolve(file)));
    }
    private Map<?,?> map(Map<?,?> parent,String key) {
        assertThat(parent.get(key)).as(key).isInstanceOf(Map.class);
        return (Map<?,?>)parent.get(key);
    }
}
