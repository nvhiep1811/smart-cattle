package com.smartcattle.core_service.domain.mcp.service;


import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.farm.spi.FarmSubscriptionAccess;
import com.smartcattle.core_service.domain.business_tool.proposal.ProposalExpiredException;
import com.smartcattle.core_service.domain.business_tool.api.ProposalDrafts;
import com.smartcattle.core_service.domain.business_tool.api.BusinessActionCommand;
import com.smartcattle.core_service.domain.business_tool.api.SourceProposalSnapshot;
import com.smartcattle.core_service.domain.business_tool.api.ProposalSnapshot;
import com.smartcattle.core_service.domain.business_tool.api.BusinessActionPayloads.ExecutionResult;
import com.smartcattle.core_service.domain.business_tool.api.BusinessActionPayloads.TargetResource;
import com.smartcattle.core_service.domain.business_tool.execution.BusinessActionRegistry;
import com.smartcattle.core_service.domain.business_tool.api.CattleActionPayloads;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.api.AuthenticatedSessionOrigins;
import com.smartcattle.core_service.domain.auth.api.AuthenticationOrigin;
import com.smartcattle.core_service.domain.farm.api.MembershipSessionAccess;
import com.smartcattle.core_service.domain.business_tool.dto.BusinessToolDtos.Context;
import com.smartcattle.core_service.domain.business_tool.dto.BusinessToolDtos.Definition;
import com.smartcattle.core_service.domain.business_tool.service.BusinessToolCatalog;
import com.smartcattle.core_service.domain.business_tool.service.BusinessToolProposalInput;
import com.smartcattle.core_service.domain.business_tool.api.HumanProposalDecisions;
import com.smartcattle.core_service.domain.business_tool.service.DelegatedProposalAuthorization;
import com.smartcattle.core_service.domain.business_tool.service.DelegatedProposalService;
import com.smartcattle.core_service.domain.business_tool.service.BusinessProposalPolicy;
import com.smartcattle.core_service.domain.business_tool.service.HumanApprovalSessionPolicy;
import com.smartcattle.core_service.domain.business_tool.api.DelegatedProposalLookup;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.ApprovalMode;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.CanonicalRequest;
import com.smartcattle.core_service.common.tenant.TenantContext;
import com.smartcattle.core_service.common.tenant.TenantAccessPolicy;
import com.smartcattle.core_service.domain.mcp.dto.McpGrantDtos.VerifiedToken;
import com.smartcattle.core_service.domain.mcp.dto.McpProposalDtos.Page;
import com.smartcattle.core_service.domain.mcp.dto.McpProposalDtos.Response;
import com.smartcattle.core_service.domain.mcp.repository.McpProposalAuthorizationRepository;
import com.smartcattle.core_service.domain.mcp.repository.McpProposalFeedUnitRepository;
import com.smartcattle.core_service.domain.operations.api.FeedTypeLookup;
import com.smartcattle.core_service.integration.mcp.McpAccessProperties;
import com.smartcattle.core_service.integration.mcp.McpProposalProperties;
import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Source adapter only. State transitions, domain validation/execution and success fencing are shared with Agent. */
@Service @RequiredArgsConstructor
@ConditionalOnProperty(name = "app.mcp.enabled", havingValue = "true")
public class McpProposalService {
    private final AuthenticatedSessionOrigins sessionOrigins;
    private final MembershipSessionAccess membershipSessions;
    private final FarmSubscriptionAccess farmLifecycle;
    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() { };
    private final BusinessToolCatalog catalog;
    private final BusinessToolProposalInput input;
    private final BusinessActionRegistry registry;
    private final HumanProposalDecisions lifecycle;
    private final ProposalDrafts proposals;
    private final McpGrantAccessService access;
    private final McpProposalAuthorizationRepository rights;
    private final McpBrowserSessionPolicy browser;
    private final McpClientRegistry clients;
    private final McpAccessProperties accessProperties;
    private final McpProposalProperties properties;
    private final UserRepository users;
    private final EntityManager entities;
    private final JsonMapper json;
    private final DelegatedProposalAuthorization delegationAuthority;
    private final McpProposalRequester requesterAuthority;
    private final DelegatedProposalService delegations;
    private final DelegatedProposalLookup delegated;
    private final BusinessProposalPolicy delegatedPolicy;
    private final HumanApprovalSessionPolicy humanSessions;
    private final TenantContext tenant;
    private final McpApprovalPresentation presentation;
    private final TenantAccessPolicy tenantAccess;
    private final FeedTypeLookup feedTypes;
    private final McpProposalFeedUnitRepository feedUnits;

    @Transactional
    public Response propose(VerifiedToken binding, String tool, JsonNode body) {
        properties.requireAvailable();
        var authorized = access.authorize(binding);
        Context context = authorized.context();
        Definition definition = definition(tool);
        String command = catalog.internalWrite(tool);
        var parsed = input.parse(definition, command, body);
        if (parsed.approvalMode() == ApprovalMode.OWNER) {
            var requester = requesterAuthority.require(binding);
            delegationAuthority.lock(requester, null);
            if (delegated.mcpMode(context, command, parsed.key()).filter(mode -> mode != ApprovalMode.OWNER).isPresent())
                throw new AppException(ErrorCode.CONFLICT);
            var view = delegations.create(requester,
                    new CanonicalRequest(parsed.key(), command, parsed.approvalMode(), parsed.command(), parsed.fingerprint()));
            return delegatedResponse(context, view.proposalId());
        }
        rights.lock(context, binding.grantId());
        entities.clear(); // Initial token/membership checks may have filled JPA's first-level cache before the wait.
        requireCurrent(context, binding.grantId(), binding.userTokenVersion(), definition.ownerOnly());
        if (delegated.mcpMode(context, command, parsed.key()).filter(mode -> mode != ApprovalMode.SELF).isPresent())
            throw new AppException(ErrorCode.CONFLICT);
        var replay = proposals.findMcpReplay(context, command, parsed.key());
        if (replay.isPresent()) {
            var stored = replay.get();
            requireCurrent(context, stored.grantId(), binding.userTokenVersion(), definition.ownerOnly());
            if (!stored.fingerprint().equals(parsed.fingerprint())) throw new AppException(ErrorCode.CONFLICT);
            return response(stored.proposal());
        }
        farmLifecycle.requireWriteAdmission(context.farmId());
        return domain(context, authorized.authenticationOrigin(), () -> {
            JsonNode payload = json.valueToTree(parsed.command().payload());
            var action = registry.validateStored(context.farmId(), context.actorId(), command, payload);
            UUID feedId = feedTypeId(action.command());
            String feedUnit = feedId == null ? null : currentFeedUnit(context.farmId(), feedId);
            if (feedId != null && feedUnit == null) throw feedUnitConflict();
            var saved = proposals.createMcp(context, binding.grantId(), command, action, parsed.key(), parsed.fingerprint());
            if (feedUnit != null) feedUnits.capture(context.farmId(), saved.proposal().id(), feedUnit);
            requireCurrent(context, saved.grantId(), binding.userTokenVersion(), definition.ownerOnly());
            fence(() -> requireCurrent(context, saved.grantId(), binding.userTokenVersion(), definition.ownerOnly()));
            return response(saved.proposal());
        });
    }
    @Transactional(readOnly = true)
    public Response status(VerifiedToken binding, JsonNode body) {
        properties.requireAvailable();
        Context context = access.authorize(binding).context();
        if (!context.scopes().contains("mcp.propose")) throw new AppException(ErrorCode.FORBIDDEN);
        UUID id = input.statusId(body);
        if (delegated.mcpId(context, id).isPresent()) return delegatedResponse(context, id);
        var stored = proposals.findMcpOwned(context, id);
        requireCurrent(context, stored.grantId(), binding.userTokenVersion(), ownerOnly(stored.proposal()));
        return response(stored.proposal());
    }
    /** No state transition or write. Validators may lock existing eligibility rows, so the transaction is not DB READ ONLY. */
    @Transactional
    public Page page(Authentication authentication, UUID id, Locale locale) {
        var bound = human(authentication, id, true);
        var row = bound.stored().proposal();
        return domain(bound.context(), bound.origin(), () -> {
            var result = response(row);
            boolean live = !row.expired() && ("PENDING".equals(row.confirmationStatus())
                    || "CONFIRMED_PENDING_EXECUTION".equals(row.confirmationStatus()) && "NOT_EXECUTED".equals(row.executionStatus()));
            UUID feedId = feedTypeId(row.proposedChanges());
            String capturedUnit = feedId == null ? null : feedUnits.find(row.farmId(), row.id()).orElse(null);
            boolean reviewRequired = live && feedId != null
                    && (capturedUnit == null || !capturedUnit.equals(currentFeedUnit(row.farmId(), feedId)));
            if (live && !reviewRequired) registry.validateStored(row, bound.context().actorId());
            Map<String, Object> changes = CattleActionPayloads.supports(row.toolName())
                    ? CattleActionPayloads.preview(row.proposedChanges(), row.executionBasis())
                    : json.convertValue(row.proposedChanges().payload(), MAP);
            return new Page(result, row.createdBy(), row.farmId(), bound.stored().clientId(), changes,
                    live && !reviewRequired, live && "PENDING".equals(row.confirmationStatus()),
                    presentation.title(row.toolName(), locale), presentation.deadline(result.expiresAt(), locale),
                    tenantAccess.require(row.farmId(), false).getFarm().getName(), reviewRequired,
                    presentation.rows(row.farmId(), changes, ownerOnly(row), capturedUnit, locale));
        });
    }
    @Transactional(noRollbackFor = ProposalExpiredException.class)
    public void confirm(Authentication authentication, UUID id) {
        var bound = human(authentication, id, true);
        domain(bound.context(), bound.origin(), () -> {
            var proposal = bound.stored().proposal();
            lifecycle.confirm(proposal, bound.context().actorId(), () -> {
                requireCurrent(bound);
                requireCapturedFeedUnit(proposal);
            });
            return null;
        });
    }
    @Transactional(noRollbackFor = ProposalExpiredException.class)
    public void reject(Authentication authentication, UUID id) {
        var bound = human(authentication, id, true);
        lifecycle.reject(bound.stored().proposal(), bound.context().actorId());
    }
    @Transactional
    public void execute(Authentication authentication, UUID id) {
        var bound = human(authentication, id, true);
        domain(bound.context(), bound.origin(), () -> {
            var proposal = bound.stored().proposal();
            lifecycle.execute(proposal, bound.context().actorId(), () -> {
                requireCurrent(bound);
                requireCapturedFeedUnit(proposal);
            }, () -> requireCurrent(bound));
            return null;
        });
    }
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void audit(Authentication authentication, UUID id, ErrorCode code, boolean expiry) {
        var bound = human(authentication, id, true);
        if (expiry) lifecycle.recordExpiry(bound.stored().proposal(), bound.context().actorId());
        else lifecycle.recordFailure(bound.stored().proposal(), bound.context().actorId(), code);
    }
    private static UUID feedTypeId(BusinessActionCommand command) {
        return switch (command) {
            case BusinessActionCommand.FeedingSchedule feeding -> feeding.payload().feedTypeId();
            case BusinessActionCommand.FeedingLog feeding -> feeding.payload().feedTypeId();
            default -> null;
        };
    }
    private String currentFeedUnit(UUID farm, UUID feedId) {
        return feedTypes.display(farm, feedId).map(FeedTypeLookup.Display::unit)
                .filter(unit -> !unit.isBlank()).orElse(null);
    }
    private void requireCapturedFeedUnit(ProposalSnapshot proposal) {
        UUID feedId = feedTypeId(proposal.proposedChanges());
        if (feedId == null) return;
        // human() holds the same farm lock as FeedService.patchType through commit.
        var expected = feedUnits.find(proposal.farmId(), proposal.id()).orElseThrow(McpProposalService::feedUnitConflict);
        if (!expected.equals(currentFeedUnit(proposal.farmId(), feedId))) throw feedUnitConflict();
    }
    private static AppException feedUnitConflict() {
        return new AppException(ErrorCode.CONFLICT, "The feed unit changed or was not captured; create a new proposal");
    }
    private record Bound(Context context, SourceProposalSnapshot stored, long version,
                         AuthenticationOrigin origin) { }
    private Bound human(Authentication authentication, UUID id, boolean lock) {
        properties.requireAvailable();
        var actor = browser.require(authentication);
        var stored = proposals.findMcpForCreator(actor.getId(), id);
        humanSessions.requireFarm(authentication, stored.proposal().farmId());
        var context = new Context(actor.getId(), stored.proposal().farmId(), stored.clientId(), Set.of("mcp.propose"));
        long version = actor.getTokenVersion();
        if (lock) {
            rights.lock(context, stored.grantId()); entities.clear();
            requireCurrent(context, stored.grantId(), version, ownerOnly(stored.proposal()));
            humanSessions.requireFarm(authentication, context.farmId());
            stored = proposals.lockMcpOwned(context, id);
        }
        var bound = new Bound(context, stored, version, sessionOrigins.from(authentication)); requireCurrent(bound); return bound;
    }
    private void requireCurrent(Bound bound) {
        membershipSessions.require(bound.context().farmId(), bound.origin());
        requireCurrent(bound.context(), bound.stored().grantId(), bound.version(), ownerOnly(bound.stored().proposal()));
    }
    private void requireCurrent(Context context, UUID grant, long version, boolean owner) {
        properties.requireAvailable();
        if (!context.scopes().contains("mcp.propose") || !accessProperties.allowedFarms().contains(context.farmId())
                || !clients.isRegistered(context.clientId()) || !clients.permittedScopes(context.clientId()).contains("mcp.propose"))
            throw new AppException(ErrorCode.FORBIDDEN);
        rights.require(context, grant, version, owner);
    }
    private Definition definition(String name) {
        return catalog.writeDefinitions().stream().filter(tool -> tool.name().equals(name)).findFirst()
                .orElseThrow(() -> new AppException(ErrorCode.INVALID_INPUT));
    }
    private boolean ownerOnly(ProposalSnapshot row) { return definition(catalog.externalWrite(row.toolName())).ownerOnly(); }
    private <T> T domain(Context context, AuthenticationOrigin origin, Supplier<T> action) {
        var previous = SecurityContextHolder.getContext();
        UUID previousFarm = tenant.getFarmId(), previousMembership = tenant.getMembershipId();
        var previousRole = tenant.getRole();
        try {
            var security = SecurityContextHolder.createEmptyContext();
            var authentication = UsernamePasswordAuthenticationToken.authenticated(
                    users.findById(context.actorId()).orElseThrow(() -> new AppException(ErrorCode.UNAUTHORIZED)), null, List.of());
            authentication.setDetails(origin);
            security.setAuthentication(authentication);
            SecurityContextHolder.setContext(security); return action.get();
        } finally {
            tenant.select(previousFarm, previousMembership, previousRole);
            SecurityContextHolder.setContext(previous);
        }
    }
    private void fence(Runnable policy) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) { policy.run(); }
        });
    }
    private Response response(ProposalSnapshot row) {
        return response(row, properties.approvalBaseUrl() + "/" + row.id());
    }
    private Response delegatedResponse(Context context, UUID id) {
        if (delegated.mcpId(context, id).isEmpty()) throw new AppException(ErrorCode.RESOURCE_NOT_FOUND);
        var requester = delegated.requester(id);
        delegationAuthority.requireSubmissionIdentity(requester);
        var stored = delegated.find(context.farmId(), id, false);
        delegatedPolicy.requireRequesterScope(stored);
        var view = delegations.view(stored);
        var projected = response(stored.proposal(), humanSessions.origin().resolve(view.approvalUrl()).toString());
        return new Response(projected.proposalId(), projected.toolName(), projected.status(), projected.executionStatus(),
                projected.approvalUrl(), projected.expiresAt(), projected.executed(), projected.preview(), projected.result(),
                "OWNER", view.reportedActualNotPhysicallyVerified());
    }
    private Response response(ProposalSnapshot row, String approvalUrl) {
        String status = "PENDING".equals(row.confirmationStatus()) && row.expired() ? "EXPIRED" : row.confirmationStatus();
        String execution = "CONFIRMED_PENDING_EXECUTION".equals(status) && "NOT_EXECUTED".equals(row.executionStatus()) && row.expired()
                ? "EXPIRED" : row.executionStatus();
        boolean executed = "SUCCEEDED".equals(row.executionStatus());
        var result = executed ? new ExecutionResult(row.toolName().substring(0, row.toolName().indexOf('.')).toUpperCase(Locale.ROOT),
                row.resultResourceId(), row.executedAt()) : null;
        return new Response(row.id(), row.toolName(), status, execution, approvalUrl, row.expiresAt(), executed,
                new TargetResource(row.targetKind(), row.targetId()), result);
    }
}
