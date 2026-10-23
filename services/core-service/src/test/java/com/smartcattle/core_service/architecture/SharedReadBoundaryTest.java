package com.smartcattle.core_service.architecture;

import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

class SharedReadBoundaryTest {
    @Test void sharedReadDispatchDoesNotBorrowAgentOrProtocolTypes() {
        noClasses().should().dependOnClassesThat().resideInAnyPackage(
                "com.smartcattle.core_service.domain.agent..",
                "com.smartcattle.core_service.domain.mcp..",
                "com.smartcattle.core_service.integration.ai.gateway..",
                "com.smartcattle.core_service.integration.ai.gemini..",
                "com.smartcattle.core_service.integration.mcp..")
                .check(new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                        .importPackages("com.smartcattle.core_service.domain.business_tool"));
    }

    @Test void mcpDoesNotDependOnAgentEvenThroughMethodBodiesOrGenericResults() {
        noClasses().should().dependOnClassesThat().resideInAnyPackage("com.smartcattle.core_service.domain.agent..")
                .check(new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                        .importPackages("com.smartcattle.core_service.domain.mcp", "com.smartcattle.core_service.integration.mcp"));
    }
}
