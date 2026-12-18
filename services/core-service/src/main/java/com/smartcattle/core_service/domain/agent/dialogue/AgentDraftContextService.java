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
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Captures immutable, tenant-authorized drafting context snapshots and persists turn state atomically. */
@Service
@RequiredArgsConstructor
class AgentDraftContextService {
    private static final Pattern START_LABEL = Pattern.compile("(?iu)\\b(?:bắt\\s+đầu|start)\\b");
    private static final Pattern DUE_LABEL = Pattern.compile("(?iu)\\b(?:hạn|deadline|due)\\b");
    private static final Pattern SELECTED_ASSIGNEE = Pattern.compile(
            "(?iu)\\bthành\\s+viên\\s+([0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12})\\b");
    private static final Pattern BARE_CLOCK = Pattern.compile(
            "(?iu)(?:(?:lúc|at)\\s+)?([01]?\\d|2[0-3]):([0-5]\\d)[.!]?");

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
        var base = owner && !delegated && loaded.proposalId() != null && !loaded.activeTurns().isEmpty()
                ? loaded.activeTurns().getFirst().work() : null;
        boolean revision = loaded.proposalId() != null && !delegated
                && (base != null ? base.accepts(currentText) : AgentDraftContext.hasRevisionCue(currentText));
        List<TurnEntry> activeTurns = "OPEN".equals(loaded.status()) && (loaded.proposalId() == null || revision)
                ? loaded.activeTurns() : List.of();
        List<FarmAssigneeLookup.Candidate> freshAssignees = owner && !delegated && !activeTurns.isEmpty()
                && loaded.proposalId() == null && standaloneWork(currentText, anchorNow)
                ? currentWorkAssignees(farmId, currentText) : List.of();
        boolean startsNewWork = freshAssignees.size() == 1;
        if (startsNewWork) activeTurns = List.of();
        List<TurnEntry> recentHistory = loaded.recentHistory();
        if (revision && base != null) {
            var changed = base.apply(currentText, anchorNow, name -> {
                var candidates = currentWorkAssignees(farmId, name);
                return candidates.size() == 1 ? candidates.getFirst().membershipId() : null;
            });
            activeTurns = List.of(new TurnEntry("", anchorNow, zone.getId(), changed));
            currentText = changed.evidence();
        } else if (owner && !delegated && loaded.proposalId() == null
                && activeTurns.stream().anyMatch(t -> WorkDraftChecks.isAssignment(t.text()))) {
            var prior = new AgentDraftContext(farmId, actorId, conversationId, true, false, anchorNow, zone,
                    loaded.version(), loaded.messageCount(), "OPEN", activeTurns, List.of(), "",
                    List.of(), List.of(), List.of(), List.of(), List.of());
            currentText = WorkDraftChecks.deadlineReply(prior, currentText);
        }
        if (owner && !delegated && loaded.proposalId() == null && loaded.awaitsWorkFinish()
                && activeTurns.size() == 1) {
            TurnEntry open = activeTurns.getFirst();
            String bound = finishReply(open, currentText, anchorNow);
            if (bound != null && currentWorkAssignees(farmId, open.text()).size() == 1) currentText = bound;
        }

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
                ? (startsNewWork ? freshAssignees : safeList(assignees.matchingActiveAssignees(farmId, activeEvidence)))
                : List.of();

        return new AgentDraftContext(
                farmId, actorId, conversationId, owner, delegated,
                anchorNow, zone, loaded.version(), loaded.messageCount(),
                loaded.status(), canonicalTurns(activeTurns, farmCodes),
                startsNewWork ? List.of() : canonicalTurns(recentHistory, farmCodes),
                AgentCattleCodeVariants.canonicalize(currentText, farmCodes),
                cattle, barns, batches, feeds, farmAssignees, revision ? loaded.proposalId() : null);
    }

    /** shortcut: only a same-day, single-clock reply to an explicit finish question; ask for a date on longer spans. */
    private static String finishReply(TurnEntry open, String text, LocalDateTime now) {
        if (text == null || open.text() == null
                || !START_LABEL.matcher(open.text()).find() || !DUE_LABEL.matcher(open.text()).find()) return null;
        var clock = BARE_CLOCK.matcher(text.strip());
        if (!clock.matches()) return null;
        var parsed = AgentDraftContext.singleTurn(open.text(), open.anchorAt(), ZoneId.of(open.anchorZone()))
                .resolveWorkTemporalTimeline();
        var window = parsed.resolvedDateTimes().stream().distinct().sorted().toList();
        if (parsed.ambiguousOrContradictory() || window.size() != 2 || window.stream().anyMatch(parsed::isGroundedFinish)) {
            return null;
        }
        var start = window.getFirst();
        var due = window.getLast();
        var finish = start.toLocalDate().atTime(LocalTime.of(Integer.parseInt(clock.group(1)), Integer.parseInt(clock.group(2))));
        if (!start.isAfter(now) || !start.toLocalDate().equals(due.toLocalDate())
                || !finish.isAfter(start) || finish.isAfter(due)) return null;
        return "dự kiến xong lúc " + finish.toLocalTime();
    }

    private List<FarmAssigneeLookup.Candidate> currentWorkAssignees(UUID farmId, String text) {
        var named = safeList(assignees.matchingActiveAssignees(farmId, text));
        var selected = SELECTED_ASSIGNEE.matcher(text);
        if (!selected.find()) return named;
        UUID id = UUID.fromString(selected.group(1));
        if (selected.find() || named.stream().anyMatch(candidate -> !id.equals(candidate.membershipId()))) return List.of();
        return assignees.displayActiveAssignee(farmId, id)
                .map(label -> List.of(new FarmAssigneeLookup.Candidate(id, label))).orElseGet(List::of);
    }

    /** Do not drop an open clarification for a fragment, edit or ambiguous timeline. */
    private static boolean standaloneWork(String text, LocalDateTime anchorNow) {
        String normalized = AgentInputNormalizer.normalize(text);
        if (normalized == null || !WorkDraftChecks.isAssignment(normalized)
                || AgentDraftContext.hasRevisionCue(normalized)) return false;
        var parsed = AgentRelativeTimeParser.parse(normalized, anchorNow);
        if (parsed.ambiguous() || parsed.contradiction()) return false;
        if (parsed.times().size() == 2 && parsed.times().getLast().rangeCue()) return true;
        if (parsed.hasAnyDate() && parsed.hasAnyTime() && WorkDraftChecks.minutes(normalized) != null) return true;
        return parsed.hasAnyDate() && START_LABEL.matcher(normalized).find() && DUE_LABEL.matcher(normalized).find()
                && parsed.times().size() == 3 && parsed.times().stream().anyMatch(t -> t.finishCue());
    }

    private static List<TurnEntry> canonicalTurns(List<TurnEntry> turns, List<String> farmCodes) {
        if (turns == null || turns.isEmpty() || farmCodes.isEmpty()) return turns;
        return turns.stream().map(t -> new TurnEntry(
                AgentCattleCodeVariants.canonicalize(t.text(), farmCodes), t.anchorAt(), t.anchorZone(), t.work())).toList();
    }

    /** Executed inside the persistence lock after conversation & quota validation. */
    void recordOutcome(AgentDraftContext context, Kind outcomeKind, int savedMessageDelta) {
        recordOutcome(context, outcomeKind, savedMessageDelta, null, false);
    }

    /** {@code proposalId}: the proposal this turn created; the next turn may replace it with an explicit edit. */
    void recordOutcome(AgentDraftContext context, Kind outcomeKind, int savedMessageDelta, UUID proposalId,
                       boolean awaitsWorkFinish) {
        recordOutcome(context, outcomeKind, savedMessageDelta, proposalId, awaitsWorkFinish, null);
    }

    void recordOutcome(AgentDraftContext context, Kind outcomeKind, int savedMessageDelta, UUID proposalId,
                       boolean awaitsWorkFinish, WorkRevision validated) {
        if (context == null || context.conversationId() == null) return;
        TurnEntry current = new TurnEntry(clip(context.currentText()), context.anchorNow(), context.anchorZone().getId());
        List<TurnEntry> nextRecent = appendBounded(context.recentHistory(), current);
        boolean proposed = outcomeKind == Kind.PROPOSAL && !context.delegated() && proposalId != null;
        boolean keepOpen = outcomeKind == Kind.CLARIFICATION || proposed;
        List<TurnEntry> nextActive = keepOpen ? appendBounded(context.activeTurns(), current) : List.of();
        boolean editing = outcomeKind == Kind.CLARIFICATION && context.revision() != null;
        if ((proposed || editing) && validated != null && validated.task().busyUntil() != null) {
            nextActive = List.of(new TurnEntry(clip(validated.evidence()), current.anchorAt(), current.anchorZone(), validated));
        } else if (editing || outcomeKind == Kind.CLARIFICATION && WorkDraftChecks.deadlineProblem(context) != null) {
            nextActive = context.activeTurns();
        }
        String nextStatus = keepOpen ? "OPEN" : "COMPLETED";
        repository.verifyAndSave(
                context.farmId(), context.actorId(), context.conversationId(),
                context.expectedContextVersion(), context.expectedMessageCount(),
                savedMessageDelta, nextStatus, new StoredState(nextActive, nextRecent,
                        proposed ? proposalId : editing ? context.revisableProposalId() : null,
                        outcomeKind == Kind.CLARIFICATION && awaitsWorkFinish ? Boolean.TRUE : null));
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
