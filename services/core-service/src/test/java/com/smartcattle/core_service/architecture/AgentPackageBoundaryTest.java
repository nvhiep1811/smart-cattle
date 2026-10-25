package com.smartcattle.core_service.architecture;

import com.smartcattle.core_service.domain.agent.dialogue.AgentActionDraftService;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;

class AgentPackageBoundaryTest {
    @Test void exportedValuesCannotReachDialogueAdviceOrProviderImplementations() {
        noClasses().that().resideInAnyPackage("com.smartcattle.core_service.domain.agent.api..")
                .should().dependOnClassesThat().resideInAnyPackage(
                        "com.smartcattle.core_service.domain.agent.dialogue..",
                        "com.smartcattle.core_service.domain.agent.advice..",
                        "com.smartcattle.core_service.domain.agent.planning..")
                .check(new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                        .importPackages("com.smartcattle.core_service.domain.agent"));
    }

    @Test void admissionProofRemainsUnconstructibleOutsideItsOwner() {
        var admission = Arrays.stream(AgentActionDraftService.class.getDeclaredClasses())
                .filter(type -> type.getSimpleName().equals("Admission")).findFirst().orElseThrow();
        assertThat(Modifier.isPublic(admission.getModifiers())).isFalse();
        assertThat(admission.getDeclaredConstructors()).isNotEmpty()
                .allMatch(constructor -> Modifier.isPrivate(constructor.getModifiers()));
    }

    @Test void MovingHelpersDoesNotPromotePackagePrivateImplementationTypes() {
        var classes = new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages("com.smartcattle.core_service.domain.agent");
        for (String type : new String[] {"planning.AgentModelPrompts", "dialogue.AgentPromptPrivacyPolicy", "dialogue.AgentUsageFailures"})
            assertThat(classes.get("com.smartcattle.core_service.domain.agent." + type).getModifiers())
                    .as(type).doesNotContain(JavaModifier.PUBLIC, JavaModifier.PROTECTED);
    }
}
