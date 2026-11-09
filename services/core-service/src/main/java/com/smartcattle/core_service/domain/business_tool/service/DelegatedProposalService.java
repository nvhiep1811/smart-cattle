package com.smartcattle.core_service.domain.business_tool.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.farm.spi.FarmSubscriptionAccess;
import com.smartcattle.core_service.config.properties.DelegatedProposalProperties;
import com.smartcattle.core_service.domain.business_tool.api.BusinessActionCommand;
import com.smartcattle.core_service.domain.business_tool.proposal.ProposalRepository;
import com.smartcattle.core_service.domain.business_tool.proposal.ProposalExpiredException;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.ApprovalMode;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.CanonicalRequest;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.Decision;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.Filter;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.RequesterSnapshot;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.Stored;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.View;
import com.smartcattle.core_service.domain.business_tool.repository.DelegatedProposalRepository;
import java.util.UUID;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.JsonNode;

/** Shared source-independent proposal creation. No domain executor or provider calls. */
@Service @RequiredArgsConstructor
public class DelegatedProposalService {
    private final DelegatedProposalProperties properties;
    private final DelegatedProposalAuthorization authorization;
    private final DelegatedProposalRepository delegated;
    private final ProposalRepository proposals;
    private final BusinessProposalPolicy policy;
    private final BusinessToolCatalog catalog;
    private final BusinessToolProposalInput input;
    private final JsonMapper json;
    private final DelegatedProposalNotificationPublisher notifications;
    private final SharedProposalLifecycle lifecycle;
    private final FarmSubscriptionAccess farmLifecycle;

    @Transactional
    public View structured(UUID farm, UUID conversation, UUID key, JsonNode body) {
        if (farm == null || body == null || !body.isObject() || !body.propertyNames().equals(Set.of("toolName", "arguments"))
                || !body.path("toolName").isString() || !body.path("arguments").isObject()) throw new AppException(ErrorCode.INVALID_INPUT);
        var requester = authorization.requireAgentRequester(farm, conversation);
        String tool = body.path("toolName").asString();
        var definition = catalog.writeDefinitions().stream().filter(d -> catalog.internalWrite(d.name()).equals(tool)).findFirst()
                .orElseThrow(() -> new AppException(ErrorCode.INVALID_INPUT));
        var envelope = json.createObjectNode().put("idempotencyKey", key.toString()).put("approvalMode", "OWNER");
        envelope.set("arguments", body.path("arguments"));
        var parsed = input.parse(definition, tool, envelope);
        return create(requester, new CanonicalRequest(parsed.key(), tool, parsed.approvalMode(), parsed.command(), parsed.fingerprint()));
    }
    @Transactional(readOnly = true)
    public View find(UUID farm, UUID id) {
        var reader = authorization.requireReader(farm); var requester = delegated.requester(id);
        if (!farm.equals(requester.farmId())) throw new AppException(ErrorCode.RESOURCE_NOT_FOUND);
        if (!reader.owner() && !reader.userId().equals(requester.userId())) throw new AppException(ErrorCode.FORBIDDEN);
        authorization.requireCurrent(requester);
        var stored = delegated.find(farm, id, false); policy.requireRequesterScope(stored);
        return view(stored);
    }
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageResponse<View> list(UUID farm, Filter filter) {
        if (filter == null) throw new AppException(ErrorCode.INVALID_INPUT);
        PageResponse.validate(filter.page(), filter.size());
        if (filter.status() != null && !Set.of("PENDING", "CONFIRMED_PENDING_EXECUTION", "REJECTED", "EXPIRED", "SUCCEEDED").contains(filter.status()))
            throw new AppException(ErrorCode.INVALID_INPUT);
        var reader = authorization.requireReader(farm);
        return delegated.metadata(farm, reader, filter, authorization.readableOrigins(farm), authorization.readableMcpClients());
    }

    /** Creation and Owner-decision gates do not stop a still-authorized requester withdrawing a pending request. */
    @Transactional(noRollbackFor = ProposalExpiredException.class)
    public View withdraw(UUID farm, UUID id) {
        var requester = delegated.requester(id);
        if (!requester.farmId().equals(farm)) throw new AppException(ErrorCode.RESOURCE_NOT_FOUND);
        authorization.requireSubmissionIdentity(requester);
        authorization.lock(requester, null);
        var stored = delegated.find(farm, id, true);
        policy.requireRequesterScope(stored);
        if (stored.decision() == Decision.WITHDRAW && requester.userId().equals(stored.decisionActorId())) return view(stored);
        if (stored.decision() != null || !stored.proposal().confirmationStatus().equals("PENDING"))
            throw new AppException(ErrorCode.CONFLICT, "Only an undecided proposal can be withdrawn");
        lifecycle.reject(stored.proposal(), requester.userId());
        delegated.decide(stored, Decision.WITHDRAW, requester.userId(), null);
        var saved = delegated.find(farm, id, false);
        notifications.decided(saved);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) {
                authorization.requireCurrent(requester); policy.requireRequesterScope(saved); delegated.requireUnexpired(farm, id);
            }
        });
        return view(saved);
    }

    @Transactional
    public View create(RequesterSnapshot requester, CanonicalRequest request) {
        if (!properties.creationEnabled()) throw new AppException(ErrorCode.SERVICE_UNAVAILABLE, "Delegated proposal creation is disabled");
        authorization.requireSubmissionIdentity(requester);
        requireCanonical(request);
        authorization.lock(requester, null);
        var replay = delegated.replay(requester, request.toolName(), request.key());
        if (replay.isPresent()) {
            var stored = replay.get();
            authorization.requireCurrent(stored.requester());
            if (!requester.equals(stored.requester())) throw new AppException(ErrorCode.CONFLICT, "Proposal has a different source binding");
            if (!delegated.fingerprint(stored.proposal().id()).equals(request.fingerprint())) throw new AppException(ErrorCode.CONFLICT);
            policy.requireRequesterScope(stored);
            return view(stored);
        }
        farmLifecycle.requireWriteAdmission(requester.farmId());
        delegated.requireCapacity(requester);
        var action = policy.validateForProposal(requester, request.toolName(), json.valueToTree(request.command().payload()));
        var id = proposals.createDelegated(requester, request.toolName(), action, request.key(), request.fingerprint(), properties.ttl());
        delegated.bind(id, requester, request.key(), request.fingerprint());
        var saved = delegated.find(requester.farmId(), id, false);
        notifications.created(saved);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) {
                authorization.requireCurrent(requester);
                policy.requireRequesterScope(saved);
            }
        });
        return view(saved);
    }
    private void requireCanonical(CanonicalRequest request) {
        if (request == null || request.key() == null || request.mode() != ApprovalMode.OWNER || request.command() == null)
            throw new AppException(ErrorCode.INVALID_INPUT);
        var definition = catalog.writeDefinitions().stream()
                .filter(d -> catalog.internalWrite(d.name()).equals(request.toolName())).findFirst()
                .orElseThrow(() -> new AppException(ErrorCode.INVALID_INPUT));
        var envelope = json.createObjectNode().put("idempotencyKey", request.key().toString()).put("approvalMode", "OWNER");
        envelope.set("arguments", json.valueToTree(request.command().payload()));
        var canonical = input.parse(definition, request.toolName(), envelope);
        if (!canonical.command().equals(request.command()) || !canonical.fingerprint().equals(request.fingerprint()))
            throw new AppException(ErrorCode.INVALID_INPUT, "Proposal request is not canonical");
    }
    public View view(Stored stored) {
        var row = stored.proposal();
        String status = "PENDING".equals(row.confirmationStatus()) && row.expired() ? "EXPIRED" : row.confirmationStatus();
        String execution = "CONFIRMED_PENDING_EXECUTION".equals(status) && "NOT_EXECUTED".equals(row.executionStatus()) && row.expired()
                ? "EXPIRED" : row.executionStatus();
        boolean succeeded = "SUCCEEDED".equals(row.executionStatus());
        boolean actual = row.proposedChanges() instanceof BusinessActionCommand.CareRecord
                || row.proposedChanges() instanceof BusinessActionCommand.FeedingLog
                || row.proposedChanges() instanceof BusinessActionCommand.VaccinationRecord;
        return new View(row.id(), row.farmId(), row.toolName(), ApprovalMode.OWNER, status, execution, stored.decision(), row.expiresAt(),
                "/api/v1/approvals/delegated/" + row.id(), json.valueToTree(row.proposedChanges().payload()), row.createdBy(),
                succeeded && stored.approver() != null ? stored.approver().userId() : null, row.resultResourceId(), actual);
    }
}
