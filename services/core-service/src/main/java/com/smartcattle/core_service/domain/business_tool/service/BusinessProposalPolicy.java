package com.smartcattle.core_service.domain.business_tool.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.business_tool.proposal.ActionPayloadCodec;
import com.smartcattle.core_service.domain.business_tool.execution.BusinessActionRegistry;
import com.smartcattle.core_service.domain.business_tool.api.ValidatedAction;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.OwnerSnapshot;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.RequesterSnapshot;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.Stored;
import com.smartcattle.core_service.domain.business_tool.repository.DelegatedProposalAuthorizationRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Proposal permission is narrower than execution permission; no principal impersonation or domain writes. */
@Service @RequiredArgsConstructor
public class BusinessProposalPolicy {
    private final ActionPayloadCodec input;
    private final BusinessActionRegistry registry;
    private final DelegatedProposalAuthorizationRepository rights;
    private final JsonMapper json;

    public ValidatedAction validateForProposal(RequesterSnapshot requester, String tool, JsonNode arguments) {
        rights.requireCurrent(requester);
        if (arguments == null || !arguments.isObject() || json.writeValueAsBytes(arguments).length > 8192)
            throw new AppException(ErrorCode.INVALID_INPUT, "Proposal arguments exceed their input limits");
        requireBounded(arguments, 0);
        var command = input.parseStored(tool, arguments);
        rights.requireScope(requester, command);
        return registry.validateForProposal(requester, tool, arguments);
    }
    public void requireRequesterScope(Stored stored) {
        rights.requireCurrent(stored.requester());
        rights.requireScope(stored.requester(), stored.proposal().proposedChanges());
    }
    public ValidatedAction validateForExecution(Stored stored, OwnerSnapshot owner) {
        requireRequesterScope(stored);
        rights.requireOwner(stored.proposal().farmId(), owner);
        return registry.validateStored(stored.proposal(), owner.userId());
    }
    private void requireBounded(JsonNode node, int depth) {
        if (depth > 12 || node.isArray() && node.size() > 20)
            throw new AppException(ErrorCode.INVALID_INPUT, "Proposal arguments exceed their input limits");
        if (node.isObject() || node.isArray()) node.forEach(child -> requireBounded(child, depth + 1));
    }
}
