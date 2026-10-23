package com.smartcattle.core_service.architecture;

import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos;
import com.smartcattle.core_service.domain.mcp.service.McpProposalService;
import com.smartcattle.core_service.domain.mcp.service.McpProposalRequester;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

class SharedProposalApiBoundaryTest {
    @Test void delegatedPublicValuesDoNotExposeSourceOrPersistenceImplementationTypes() {
        noClasses().should().dependOnClassesThat().resideInAnyPackage(
                "com.smartcattle.core_service.domain.agent..",
                "com.smartcattle.core_service.domain.mcp..",
                "com.smartcattle.core_service.domain.business_tool.proposal..",
                "com.smartcattle.core_service.domain.business_tool.execution..")
                .check(new ClassFileImporter().importClasses(DelegatedProposalDtos.class,
                        DelegatedProposalDtos.Stored.class, DelegatedProposalDtos.DraftResponse.class));
    }

    @Test void mcpProposalAdapterCannotReachProposalRepositories() {
        noClasses().should().dependOnClassesThat().haveNameMatching(
                "com\\.smartcattle\\.core_service\\.domain\\.business_tool\\..*Repository")
                .check(new ClassFileImporter().importClasses(McpProposalService.class, McpProposalRequester.class));
    }
}
