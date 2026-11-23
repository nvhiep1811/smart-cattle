package com.smartcattle.core_service.architecture;

import com.tngtech.archunit.core.domain.Dependency;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import com.smartcattle.core_service.domain.operations.shared.OperationsRepository;
import java.lang.reflect.Modifier;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;

/** Bytecode rules deliberately include method bodies, generic types and flat packages. */
class BackendArchitectureTest {
    private static final String ROOT = "com.smartcattle.core_service.";
    private static final JavaClasses APPLICATION = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("com.smartcattle.core_service");

    @Test void repositoriesCannotDependOnServicesEvenInFlatPackagesOrGenericSignatures() {
        var violations = APPLICATION.stream().filter(c -> c.getPackageName().startsWith(ROOT + "domain."))
                .filter(c -> c.getSimpleName().endsWith("Repository"))
                .flatMap(c -> c.getDirectDependenciesFromSelf().stream())
                .filter(d -> isDomainService(d.getTargetClass())).map(Dependency::getDescription).sorted().toList();
        assertThat(violations).isEmpty();
    }

    @Test void domainServicesDoNotReachJdbcEvenFromTheirMethodBodies() {
        var violations = APPLICATION.stream().filter(BackendArchitectureTest::isDomainService)
                .flatMap(c -> c.getDirectDependenciesFromSelf().stream())
                .filter(d -> d.getTargetClass().getName().startsWith("org.springframework.jdbc."))
                .map(Dependency::getDescription).sorted().toList();
        assertThat(violations).isEmpty();
    }

    @Test void snapshotVisibilityPolicyDoesNotChoosePersistenceTechnology() {
        noClasses().that().haveFullyQualifiedName(ROOT + "domain.agent.advice.AgentAdviceSourcePolicy")
                .should().dependOnClassesThat().resideInAnyPackage("org.springframework.jdbc..")
                .check(APPLICATION);
    }

    @Test void businessPaymentBoundaryDoesNotReachConcreteTransportInMethodBodies() {
        noClasses().that().resideInAnyPackage(ROOT + "domain.subscription..")
                // Existing inbound webhook adapter verifies PayOS envelopes before the provider-neutral ledger.
                // It is not checkout/settlement orchestration; keep the exception to exactly this adapter.
                .and().doNotHaveFullyQualifiedName(ROOT + "domain.subscription.service.PayOsWebhookService")
                .should().dependOnClassesThat().resideInAnyPackage(ROOT + "integration.payment..")
                .check(APPLICATION);
    }

    @Test void operationsAndSyncMustKeepTheirJournalPortBoundary() {
        noClasses().that().resideInAnyPackage(ROOT + "domain.operations..")
                .should().dependOnClassesThat().resideInAnyPackage(ROOT + "domain.sync..")
                .check(APPLICATION);
    }

    @Test void operationsPersistenceCannotExposeGenericColumnMapsToBusinessServices() {
        for (var method : OperationsRepository.class.getDeclaredMethods()) {
            if (!Modifier.isPublic(method.getModifiers())) continue;
            assertThat(List.of(method.getParameterTypes())).as(method.toGenericString())
                    .doesNotContain(Map.class);
            if (!method.getName().equals("audit")) {
                assertThat(List.of(method.getParameterTypes())).as(method.toGenericString())
                        .doesNotContain(OperationsRepository.Table.class);
            }
        }
    }

    @Test void providerParsingAndReceiptMetadataHaveNoBusinessOrNetworkBackEdge() {
        noClasses().that().haveFullyQualifiedName(ROOT + "integration.ai.gateway.SpringAiProviderModels")
                .should().dependOnClassesThat().resideInAnyPackage(ROOT + "domain..")
                .check(APPLICATION);
        assertThat(APPLICATION.stream().filter(type -> type.getPackageName().startsWith(ROOT + "integration.ai.gemini")
                || Set.of("GeminiIntentPlanner", "GeminiActionDraftPlanner", "GeminiAdviceGenerator")
                        .contains(type.getSimpleName())).toList()).isEmpty();
        noClasses().that().haveFullyQualifiedName(ROOT + "common.command.FarmCommandGuard")
                .should().dependOnClassesThat().resideInAnyPackage(ROOT + "integration..", "java.net..", "org.springframework.web.client..")
                .check(APPLICATION);
    }

    @Test void productionAiGatewayKeepsTestEndpointOverridesOutOfItsWiring() {
        String models = ROOT + "integration.ai.gateway.SpringAiProviderModels";
        String registry = ROOT + "integration.ai.gateway.AiProviderModelRegistry";
        var violations = APPLICATION.stream()
                .flatMap(type -> type.getCodeUnitAccessesFromSelf().stream())
                .filter(access -> access.getTarget().getName().equals("<init>"))
                .filter(access -> access.getTarget().getRawParameterTypes().stream()
                        .anyMatch(type -> type.getName().equals(Map.class.getName())))
                .filter(access -> {
                    String owner = access.getTarget().getOwner().getName();
                    String caller = access.getOriginOwner().getName();
                    boolean internalConstructor = access.getOrigin().getName().equals("<init>");
                    return owner.equals(models) && !(internalConstructor && (caller.equals(models) || caller.equals(registry)))
                            || owner.equals(registry) && !(internalConstructor && caller.equals(registry));
                })
                .map(access -> access.getDescription()).sorted().toList();
        assertThat(violations).as("Production callers must use the constructors with fixed provider endpoints").isEmpty();

        noClasses().that().doNotHaveFullyQualifiedName(models)
                .and().haveNameNotMatching(Pattern.quote(models) + "\\$.*")
                .should().dependOnClassesThat().resideInAnyPackage(
                        "com.openai..", "com.anthropic..", "com.google.genai..",
                        "org.springframework.ai.openai..", "org.springframework.ai.anthropic..",
                        "org.springframework.ai.deepseek..", "org.springframework.ai.google.genai..")
                .check(APPLICATION);
    }

    @Test void bytecodeChecksActuallySeeFlatServicesAndErasedGenericDependencies() {
        var fixtures = new ClassFileImporter().importClasses(RepositoryFixture.class, BodyOnlyFixture.class, FlatService.class);
        assertThat(fixtures.get(RepositoryFixture.class).getDirectDependenciesFromSelf())
                .anyMatch(d -> d.getTargetClass().getName().equals(FlatService.class.getName()));
        ArchRule rejectService = noClasses().that().haveFullyQualifiedName(RepositoryFixture.class.getName())
                .should().dependOnClassesThat().haveFullyQualifiedName(FlatService.class.getName());
        assertThat(rejectService.evaluate(fixtures).hasViolation()).isTrue();
        assertThat(fixtures.get(BodyOnlyFixture.class).getDirectDependenciesFromSelf())
                .anyMatch(d -> d.getTargetClass().getName().equals(FlatService.class.getName()));
    }

    @Test void domainCyclesCannotGrowBeyondTheExplicitReviewedCollaborationEdges() {
        var graph = new HashMap<String, Set<String>>();
        for (var type : APPLICATION) {
            String source = domain(type);
            if (source == null) continue;
            for (var dependency : type.getDirectDependenciesFromSelf()) {
                String target = domain(dependency.getTargetClass());
                if (target != null && !source.equals(target)) graph.computeIfAbsent(source, ignored -> new HashSet<>()).add(target);
            }
        }
        // P2-P6 removed both reviewed domain SCCs. Keep the existing leaf identity,
        // but permit no cyclic domain edge now. The explicit common tenant/security
        // kernel remains documented separately; this is not a deployment/HA claim.
        var unreviewed = new HashSet<String>();
        graph.forEach((source, targets) -> targets.forEach(target -> {
            if (reaches(graph, target, source, new HashSet<>())) {
                unreviewed.add(source + " -> " + target);
            }
        }));
        assertThat(unreviewed.stream().sorted().toList()).isEmpty();
    }

    private static String domain(JavaClass type) {
        String prefix = ROOT + "domain.";
        if (!type.getPackageName().startsWith(prefix)) return null;
        return type.getPackageName().substring(prefix.length()).split("\\.")[0];
    }

    private static boolean reaches(Map<String, Set<String>> graph, String current, String goal, Set<String> visited) {
        if (current.equals(goal)) return true;
        if (!visited.add(current)) return false;
        return graph.getOrDefault(current, Set.of()).stream().anyMatch(next -> reaches(graph, next, goal, visited));
    }

    private static boolean isDomainService(JavaClass type) {
        return type.getPackageName().startsWith(ROOT + "domain.")
                && (type.getSimpleName().endsWith("Service") || type.getName().contains(".service."));
    }

    static class RepositoryFixture {
        List<FlatService> values;
    }
    static class BodyOnlyFixture {
        Object bodyOnly() { return new FlatService(); }
    }
    static class FlatService { }
}
