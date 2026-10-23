package com.smartcattle.core_service.domain.business_tool;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.business_tool.proposal.ActionPayloadCodec;
import com.smartcattle.core_service.domain.business_tool.execution.BusinessActionRegistry;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.Origin;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.RequesterSnapshot;
import com.smartcattle.core_service.domain.business_tool.repository.DelegatedProposalAuthorizationRepository;
import com.smartcattle.core_service.domain.business_tool.service.BusinessProposalPolicy;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class BusinessProposalPolicyTest {
    private final JsonMapper json = JsonMapper.builder().findAndAddModules().build();
    private final ActionPayloadCodec input = new ActionPayloadCodec(json);
    private final BusinessActionRegistry registry = mock(BusinessActionRegistry.class);
    private final DelegatedProposalAuthorizationRepository rights = mock(DelegatedProposalAuthorizationRepository.class);
    private final BusinessProposalPolicy policy = new BusinessProposalPolicy(input, registry, rights, json);
    private final RequesterSnapshot requester = new RequesterSnapshot(Origin.INTERNAL_AGENT, UUID.randomUUID(), UUID.randomUUID(),
            UUID.randomUUID(), 0, 0, UUID.randomUUID(), null, null);

    @Test void boundsAreAppliedBeforeAnyDomainPreflight() {
        var large = json.createObjectNode().put("note", "x".repeat(8193));
        assertThatThrownBy(() -> policy.validateForProposal(requester, "care_record.create", large)).isInstanceOf(AppException.class);
        var largeArray = json.createObjectNode();
        var items = largeArray.putArray("items");
        for (int i = 0; i < 21; i++) items.addObject().put("cattleId", UUID.randomUUID().toString());
        assertThatThrownBy(() -> policy.validateForProposal(requester, "sale_plan.create", largeArray)).isInstanceOf(AppException.class);
        verifyNoInteractions(registry);
    }
    @Test void forgedActorPerformerAndReviewFieldsNeverReachDomainValidation() {
        for (String field : new String[] {"userId", "createdBy", "performerId", "executionSessionId", "reviewerId", "evidenceIds", "approvalMode"}) {
            var args = json.createObjectNode().put(field, UUID.randomUUID().toString());
            assertThatThrownBy(() -> policy.validateForProposal(requester, "vaccination_record.create", args)).isInstanceOf(AppException.class);
        }
        verifyNoInteractions(registry);
    }
    @Test void revokedRequesterStopsBeforeTargetInspection() {
        doThrow(new AppException(ErrorCode.FORBIDDEN)).when(rights).requireCurrent(any());
        assertThatThrownBy(() -> policy.validateForProposal(requester, "care_record.create", json.createObjectNode())).isInstanceOf(AppException.class);
        verifyNoInteractions(registry);
    }
    @Test void salePreviewUsesOnlyUserSuppliedPriceNeverAutofillsPrivateDomainCosts() {
        var args = json.createObjectNode();
        args.putArray("items").addObject().put("cattleId", UUID.randomUUID().toString()).put("expectedPricePerKg", 12345);
        var command = input.parseStored("sale_plan.create", args);
        policy.validateForProposal(requester, "sale_plan.create", args);
        verify(rights).requireScope(requester, command);
        verify(registry).validateForProposal(requester, "sale_plan.create", args);
    }
}
