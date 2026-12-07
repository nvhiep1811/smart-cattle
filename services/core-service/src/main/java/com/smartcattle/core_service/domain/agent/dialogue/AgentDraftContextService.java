package com.smartcattle.core_service.domain.agent.dialogue;

import com.smartcattle.core_service.domain.agent.dialogue.AgentDraftContext.TurnEntry;
import com.smartcattle.core_service.domain.agent.dialogue.AgentDraftContextRepository.LoadedContext;
import com.smartcattle.core_service.domain.agent.dialogue.AgentDraftContextRepository.StoredState;
import com.smartcattle.core_service.domain.business_tool.api.ProposalDrafts.Kind;
import com.smartcattle.core_service.domain.catalog.api.CatalogLookup;
import com.smartcattle.core_service.domain.cattle.api.CattleCodeLookup;
import com.smartcattle.core_service.domain.farm.api.FarmAssigneeLookup;
import com.smartcattle.core_service.domain.operations.api.FeedTypeLookup;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Captures immutable, tenant-authorized drafting context snapshots and persists turn state atomically. */
@Service
@RequiredArgsConstructor
class AgentDraftContextService {
    private final AgentDraftContextRepository repository;
    private final OperationsClock clock;
    private final CattleCodeLookup cattleCodes;
    private final CatalogLookup catalogs;
    private final FeedTypeLookup feedTypes;
    private final FarmAssigneeLookup assignees;

    @Transactional(readOnly = true)
    AgentDraftContext capture(UUID farmId, UUID actorId, UUID conversationId,
                              boolean owner, boolean delegated, String currentText) {
        ZoneId zone = clock.clock().getZone();
        LocalDateTime anchorNow = clock.now();
        LoadedContext loaded = repository.load(farmId, actorId, conversationId, zone);
        // After a proposal the context stays open only for an explicit edit, so a new request never inherits it.
        boolean revision = loaded.proposalId() != null && !delegated && AgentDraftContext.hasRevisionCue(currentText);
        List<TurnEntry> activeTurns = "OPEN".equals(loaded.status()) && (loaded.proposalId() == null || revision)
                ? loaded.activeTurns() : List.of();
        List<TurnEntry> recentHistory = loaded.recentHistory();

        String cattleEvidence = combineEvidence(activeTurns, recentHistory, currentText);
        String activeEvidence = combineEvidence(activeTurns, List.of(), currentText);
        // Loose spellings of a tag ("bo 002", "BO-2") are added to the lookup text and then rewritten to the real code.
        List<CattleCodeLookup.Candidate> cattle = safeList(cattleCodes.candidates(farmId,
                cattleEvidence + " " + AgentCattleCodeVariants.variants(cattleEvidence)));
        List<String> farmCodes = cattle.stream().map(CattleCodeLookup.Candidate::code).toList();
        List<CatalogLookup.NamedCandidate> barns = safeList(catalogs.matchingActiveBarns(farmId, activeEvidence));
        List<CatalogLookup.NamedCandidate> batches = safeList(catalogs.matchingActiveBatches(farmId, activeEvidence));
        List<FeedTypeLookup.Candidate> feeds = safeList(feedTypes.matchingActiveFeedTypes(farmId, activeEvidence));
        // Security boundary: Workers must NEVER gain access to a member/user directory.
        List<FarmAssigneeLookup.Candidate> farmAssignees = owner
                ? safeList(assignees.matchingActiveAssignees(farmId, activeEvidence))
                : List.of();

        return new AgentDraftContext(
                farmId, actorId, conversationId, owner, delegated,
                anchorNow, zone, loaded.version(), loaded.messageCount(),
                loaded.status(), canonicalTurns(activeTurns, farmCodes), canonicalTurns(recentHistory, farmCodes),
                AgentCattleCodeVariants.canonicalize(currentText, farmCodes),
                cattle, barns, batches, feeds, farmAssignees, revision ? loaded.proposalId() : null);
    }

    private static List<TurnEntry> canonicalTurns(List<TurnEntry> turns, List<String> farmCodes) {
        if (turns == null || turns.isEmpty() || farmCodes.isEmpty()) return turns;
        return turns.stream().map(t -> new TurnEntry(
                AgentCattleCodeVariants.canonicalize(t.text(), farmCodes), t.anchorAt(), t.anchorZone())).toList();
    }

    /** Executed inside the persistence lock after conversation & quota validation. */
    void recordOutcome(AgentDraftContext context, Kind outcomeKind, int savedMessageDelta) {
        recordOutcome(context, outcomeKind, savedMessageDelta, null);
    }

    /** {@code proposalId}: the proposal this turn created; the next turn may replace it with an explicit edit. */
    void recordOutcome(AgentDraftContext context, Kind outcomeKind, int savedMessageDelta, UUID proposalId) {
        if (context == null || context.conversationId() == null) return;
        TurnEntry current = new TurnEntry(clip(context.currentText()), context.anchorNow(), context.anchorZone().getId());
        List<TurnEntry> nextRecent = appendBounded(context.recentHistory(), current);
        boolean proposed = outcomeKind == Kind.PROPOSAL && !context.delegated() && proposalId != null;
        boolean keepOpen = outcomeKind == Kind.CLARIFICATION || proposed;
        List<TurnEntry> nextActive = keepOpen ? appendBounded(context.activeTurns(), current) : List.of();
        String nextStatus = keepOpen ? "OPEN" : "COMPLETED";
        repository.verifyAndSave(
                context.farmId(), context.actorId(), context.conversationId(),
                context.expectedContextVersion(), context.expectedMessageCount(),
                savedMessageDelta, nextStatus, new StoredState(nextActive, nextRecent, proposed ? proposalId : null));
    }

    private static List<TurnEntry> appendBounded(List<TurnEntry> existing, TurnEntry next) {
        List<TurnEntry> result = new ArrayList<>(existing.size() + 1);
        result.addAll(existing);
        result.add(next);
        int excess = result.size() - AgentDraftContext.MAX_CONTEXT_TURNS;
        if (excess > 0) {
            result = new ArrayList<>(result.subList(excess, result.size()));
        }
        return List.copyOf(result);
    }

    private static String combineEvidence(List<TurnEntry> activeTurns, List<TurnEntry> recentHistory, String currentText) {
        StringBuilder sb = new StringBuilder();
        for (TurnEntry t : activeTurns) {
            appendPart(sb, t.text());
        }
        for (TurnEntry t : recentHistory) {
            appendPart(sb, t.text());
        }
        appendPart(sb, currentText);
        if (sb.length() > 4000) {
            return sb.substring(sb.length() - 4000);
        }
        return sb.toString();
    }

    private static void appendPart(StringBuilder sb, String part) {
        if (part == null || part.isBlank() || AgentPromptPrivacyPolicy.containsSensitiveData(part)) return;
        if (!sb.isEmpty()) sb.append('\n');
        sb.append(part);
    }

    private static String clip(String text) {
        if (text == null) return "";
        return text.length() <= 300 ? text : text.substring(0, 300);
    }

    private static <T> List<T> safeList(List<T> items) {
        return items == null ? List.of() : items;
    }
}
