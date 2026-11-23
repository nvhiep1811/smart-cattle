package com.smartcattle.core_service.architecture;

import com.smartcattle.core_service.domain.agent.planning.GeminiIntentDecoder;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

class ProviderReadPolicyBoundaryTest {
    @Test void providerDecoderDoesNotOwnBusinessIdentifierOrTimeWindowValidation() {
        noClasses().should().dependOnClassesThat().resideInAnyPackage("java.time..")
                .orShould().dependOnClassesThat().haveFullyQualifiedName("java.util.UUID")
                .check(new ClassFileImporter().importClasses(GeminiIntentDecoder.class));
    }
}
