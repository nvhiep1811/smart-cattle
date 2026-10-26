package com.smartcattle.core_service.architecture;

import com.smartcattle.core_service.domain.business_tool.service.DelegatedProposalAuthorization;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

/** Source authority must be supplied by its owner, never by a protocol token in shared code. */
class ProposalOriginBoundaryTest {
    @Test void sharedAuthorizationDoesNotDependOnAgentOrMcpImplementationsAndConfiguration() {
        noClasses().should().dependOnClassesThat().resideInAnyPackage(
                "com.smartcattle.core_service.domain.agent..",
                "com.smartcattle.core_service.domain.mcp..",
                "com.smartcattle.core_service.integration.mcp..")
                .check(new ClassFileImporter().importClasses(DelegatedProposalAuthorization.class));
    }
}
