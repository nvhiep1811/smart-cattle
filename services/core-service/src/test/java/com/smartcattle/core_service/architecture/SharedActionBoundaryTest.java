package com.smartcattle.core_service.architecture;

import com.smartcattle.core_service.domain.business_tool.execution.BusinessActionRegistry;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

class SharedActionBoundaryTest {
    @Test void sharedExecutionDoesNotDependOnAgentPromptsOrProtocolAdapters() {
        noClasses().should().dependOnClassesThat().resideInAnyPackage(
                "com.smartcattle.core_service.domain.agent..",
                "com.smartcattle.core_service.domain.mcp..")
                .check(new ClassFileImporter().importClasses(BusinessActionRegistry.class));
    }
}
