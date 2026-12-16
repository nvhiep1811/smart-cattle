package com.smartcattle.core_service.domain.agent.dialogue;

import com.smartcattle.core_service.domain.agent.dialogue.AgentRelativeTimeParser.DateMention;
import com.smartcattle.core_service.domain.agent.dialogue.AgentRelativeTimeParser.DateTimeMention;
import com.smartcattle.core_service.domain.agent.dialogue.AgentRelativeTimeParser.ParsedTurnTime;
import com.smartcattle.core_service.domain.agent.dialogue.AgentRelativeTimeParser.TimeMention;
import com.smartcattle.core_service.domain.agent.planning.AgentDraftPromptContext;
import com.smartcattle.core_service.domain.agent.planning.AgentDraftPromptContext.EntityHint;
import com.smartcattle.core_service.domain.catalog.api.CatalogLookup;
import com.smartcattle.core_service.domain.cattle.api.CattleCodeLookup;
import com.smartcattle.core_service.domain.farm.api.FarmAssigneeLookup;
import com.smartcattle.core_service.domain.operations.api.FeedTypeLookup;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Immutable, farm/actor/conversation-scoped multi-turn drafting context captured before external model I/O.
 * Preserves per-turn OperationsClock anchors across midnight and server restarts without exposing user PII.
 */
record AgentDraftContext(
        UUID farmId,
        UUID actorId,
        UUID conversationId,
        boolean owner,
        boolean delegated,
        LocalDateTime anchorNow,
        ZoneId anchorZone,
        long expectedContextVersion,
        int expectedMessageCount,
        String priorStatus,
        List<TurnEntry> activeTurns,
        List<TurnEntry> recentHistory,
        String currentText,
        List<CattleCodeLookup.Candidate> cattleCandidates,
        List<CatalogLookup.NamedCandidate> barnCandidates,
        List<CatalogLookup.NamedCandidate> batchCandidates,
        List<FeedTypeLookup.Candidate> feedCandidates,
        List<FarmAssigneeLookup.Candidate> assigneeCandidates,
        UUID revisableProposalId) {

    AgentDraftContext {
        currentText = AgentInputNormalizer.normalize(currentText);
    }

    AgentDraftContext(UUID farmId, UUID actorId, UUID conversationId, boolean owner, boolean delegated,
                      LocalDateTime anchorNow, ZoneId anchorZone, long expectedContextVersion,
                      int expectedMessageCount, String priorStatus, List<TurnEntry> activeTurns,
                      List<TurnEntry> recentHistory, String currentText,
                      List<CattleCodeLookup.Candidate> cattleCandidates, List<CatalogLookup.NamedCandidate> barnCandidates,
                      List<CatalogLookup.NamedCandidate> batchCandidates, List<FeedTypeLookup.Candidate> feedCandidates,
                      List<FarmAssigneeLookup.Candidate> assigneeCandidates) {
        this(farmId, actorId, conversationId, owner, delegated, anchorNow, anchorZone, expectedContextVersion,
                expectedMessageCount, priorStatus, activeTurns, recentHistory, currentText, cattleCandidates,
                barnCandidates, batchCandidates, feedCandidates, assigneeCandidates, null);
    }

    static final int MAX_CONTEXT_TURNS = 4;

    private static final Pattern CORRECTION_CUE = Pattern.compile(
            "(?<![\\p{L}\\p{N}_])(?:không\\s*,|không\\s+phải|đổi\\s+(?:sang|thành|lại)|thay\\s+(?:bằng|sang)|sửa\\s+(?:thành|lại)|chuyển\\s+sang|"
                    + "no\\s*,|instead|change\\s+to|replace\\s+with|rather\\s+than|actually)(?![\\p{L}\\p{N}_])",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    // Edits to a field of a pending proposal ("đổi hạn chót sang 9:00"); only consulted right after a proposal.
    private static final Pattern REVISION_CUE = Pattern.compile(
            "(?<![\\p{L}\\p{N}_])(?:(?:đổi|sửa|thay|chuyển)\\s+(?:[\\p{L}\\p{N}:]+\\s+){0,4}?(?:sang|thành|lại|bằng)"
                    + "|change\\s+(?:[\\p{L}\\p{N}:]+\\s+){0,4}?to)(?![\\p{L}\\p{N}_])",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern WORK_FINISH_CORRECTION = Pattern.compile(
            "^(?:(?:à|không|no|actually),\\s*)?(?:(?:đổi|sửa)\\s+(?:giờ\\s+)?kết\\s+thúc"
                    + "(?:\\s+dự\\s+kiến)?\\s+(?:sang|thành)|change\\s+(?:the\\s+)?"
                    + "(?:planned\\s+)?(?:end|finish)(?:\\s+time)?\\s+to)\\s+(.+?)\\s*[.!]?$",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    // A free-wording edit of only the planned finish: an edit word, the finish label and one time, nothing else temporal.
    private static final Pattern LOOSE_FINISH_EDIT = Pattern.compile(
            "(?iu)(?<![\\p{L}\\p{N}_])(?:đổi|sửa|thay|lại)(?![\\p{L}\\p{N}_]).*?(?:dự\\s+kiến\\s+(?:làm\\s+)?xong|kết\\s+thúc(?:\\s+dự\\s+kiến)?|giờ\\s+xong)\\s*(?:là|thành|sang|lúc)?\\s*(\\d{1,2}(?::\\d{2}|\\s*(?:giờ|h|g)(?:\\s*\\d{1,2})?)(?:\\s*(?:sáng|trưa|chiều|tối|đêm))?)");
    private static final Pattern CATTLE_PRONOUN = Pattern.compile(
            "(?<![\\p{L}\\p{N}_])(?:nó|con\\s+bò\\s+(?:đó|này|ấy|kia)|con\\s+(?:đó|này|ấy|kia)|that\\s+(?:cow|animal|calf|bull)|this\\s+(?:cow|animal)|it)(?![\\p{L}\\p{N}_])",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern CANCEL_INTENT = Pattern.compile(
            "(?<![\\p{L}\\p{N}_])(?:thôi\\s+(?:không|đừng)|đừng\\s+(?:tạo|ghi|lên\\s+lịch|chuyển)|hủy\\s+bỏ|không\\s+cần\\s+nữa|"
                    + "do\\s+not\\s+(?:create|schedule|record|move)|don't\\s+(?:create|schedule|record|move)|never\\s*mind|cancel\\s+that)(?![\\p{L}\\p{N}_])",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern OPEN_DRAFT_STOP = Pattern.compile(
            "(?iu)(?:thôi(?:(?:\\s*,\\s*|\\s+)không\\s+giao\\s+việc(?:\\s+đó)?\\s+nữa)?|stop)\\s*[.!]*");

    record TurnEntry(String text, LocalDateTime anchorAt, String anchorZone, WorkRevision work) {
        TurnEntry(String text, LocalDateTime anchorAt, String anchorZone) {
            this(text, anchorAt, anchorZone, null);
        }

        TurnEntry {
            text = AgentInputNormalizer.normalize(text);
        }
    }

    static AgentDraftContext singleTurn(String text, LocalDateTime anchorNow, ZoneId zone) {
        return new AgentDraftContext(null, null, null, true, false, anchorNow, zone, 0L, 0,
                "COMPLETED", List.of(), List.of(), text,
                List.of(), List.of(), List.of(), List.of(), List.of());
    }

    List<TurnEntry> timelineTurns() {
        List<TurnEntry> result = new ArrayList<>(activeTurns.size() + 1);
        result.addAll(activeTurns);
        result.add(new TurnEntry(currentText, anchorNow, anchorZone.getId()));
        return List.copyOf(result);
    }

    String combinedEvidenceText() {
        if (activeTurns.isEmpty()) return currentText == null ? "" : currentText;
        StringBuilder sb = new StringBuilder();
        for (TurnEntry turn : activeTurns) {
            if (turn.text() != null && !turn.text().isBlank()) {
                if (!sb.isEmpty()) sb.append('\n');
                sb.append(turn.text());
            }
        }
        if (currentText != null && !currentText.isBlank()) {
            if (!sb.isEmpty()) sb.append('\n');
            sb.append(currentText);
        }
        return sb.toString();
    }

    boolean isActionCancelled() {
        return currentText != null && (CANCEL_INTENT.matcher(currentText).find()
                || ("OPEN".equals(priorStatus) && revisableProposalId == null && isMultiTurn()
                && OPEN_DRAFT_STOP.matcher(currentText.strip()).matches()));
    }

    String stripResolvedDatesAndTimes() {
        StringBuilder sb = new StringBuilder();
        for (TurnEntry turn : timelineTurns()) {
            if (turn.text() == null || turn.text().isBlank()) continue;
            if (!sb.isEmpty()) sb.append('\n');
            sb.append(AgentRelativeTimeParser.stripDateTimeMentions(turn.text(), turn.anchorAt()));
        }
        return sb.toString();
    }

    static boolean hasRevisionCue(String text) {
        return text != null && REVISION_CUE.matcher(text).find();
    }

    /** True when this turn is an explicit edit of {@link #revisableProposalId()}, the proposal drafted just before it. */
    boolean isProposalRevision() {
        return revisableProposalId != null;
    }

    WorkRevision revision() {
        return isProposalRevision() && owner && !delegated && !activeTurns.isEmpty()
                ? activeTurns.getFirst().work() : null;
    }

    static boolean hasCorrectionCue(String text) {
        return text != null && CORRECTION_CUE.matcher(text).find();
    }

    boolean isMultiTurn() {
        return !activeTurns.isEmpty();
    }

    /**
     * Resolves active cattle focus across active turns, corrections, negations and unique pronouns.
     */
    CattleResolution resolveCattleFocus() {
        if (cattleCandidates.size() > 1000) {
            return CattleResolution.ambiguousResult();
        }
        List<TurnEntry> timeline = timelineTurns();
        Set<String> activeCodes = new LinkedHashSet<>();
        Set<String> negatedCodes = new LinkedHashSet<>();
        boolean ambiguous = false;

        for (TurnEntry turn : timeline) {
            String t = turn.text();
            if (t == null || t.isBlank()) continue;
            List<String> positive = new ArrayList<>();
            List<String> negated = new ArrayList<>();
            for (CattleCodeLookup.Candidate c : cattleCandidates) {
                if (mentionsCandidate(t, c.code())) {
                    if (isNegatedInTurn(t, c.code())) negated.add(c.code());
                    else positive.add(c.code());
                }
            }
            negatedCodes.addAll(negated);
            activeCodes.removeAll(negated);
            if (!positive.isEmpty()) {
                boolean hasCorrection = CORRECTION_CUE.matcher(t).find() || !negated.isEmpty();
                if (activeCodes.isEmpty() || hasCorrection) {
                    activeCodes.clear();
                    activeCodes.addAll(positive);
                    ambiguous = positive.size() > 1;
                } else if (activeCodes.size() > 1 && positive.size() == 1 && activeCodes.contains(positive.getFirst())) {
                    // Narrowing response to a prior multi-cattle clarification question.
                    activeCodes.clear();
                    activeCodes.addAll(positive);
                    ambiguous = false;
                } else if (!activeCodes.equals(new LinkedHashSet<>(positive))) {
                    ambiguous = true;
                    activeCodes.addAll(positive);
                }
            }
        }

        if (activeCodes.isEmpty() && currentText != null && CATTLE_PRONOUN.matcher(currentText).find()) {
            // Anaphora fallback inspects the most recent completed turns if no open clarification locked cattle.
            List<String> priorSet = new ArrayList<>();
            for (int i = recentHistory.size() - 1; i >= 0; i--) {
                String pt = recentHistory.get(i).text();
                if (pt == null) continue;
                List<String> found = cattleCandidates.stream()
                        .map(CattleCodeLookup.Candidate::code)
                        .filter(code -> !negatedCodes.contains(code) && mentionsCandidate(pt, code) && !isNegatedInTurn(pt, code))
                        .distinct().toList();
                if (!found.isEmpty()) {
                    priorSet = found;
                    break;
                }
            }
            if (priorSet.size() == 1) {
                activeCodes.add(priorSet.getFirst());
            } else {
                ambiguous = true;
            }
        }

        if (ambiguous || activeCodes.size() > 1) {
            return CattleResolution.ambiguousResult();
        }
        if (activeCodes.isEmpty()) {
            return CattleResolution.none();
        }
        String chosen = activeCodes.iterator().next();
        UUID id = cattleCandidates.stream().filter(c -> c.code().equals(chosen))
                .map(CattleCodeLookup.Candidate::id).findFirst().orElse(null);
        return new CattleResolution(chosen, id, false);
    }

    record CattleResolution(String code, UUID id, boolean ambiguous) {
        static CattleResolution none() { return new CattleResolution(null, null, false); }
        static CattleResolution ambiguousResult() { return new CattleResolution(null, null, true); }
    }

    ResolvedTimeline resolveTemporalTimeline() {
        return resolveTemporalTimeline(false);
    }

    ResolvedTimeline resolveWorkTemporalTimeline() {
        return resolveTemporalTimeline(true);
    }

    private ResolvedTimeline resolveTemporalTimeline(boolean workDraft) {
        List<TurnEntry> timeline = timelineTurns();
        List<DateMention> dates = new ArrayList<>();
        List<TimeMention> times = new ArrayList<>();
        List<DateTimeMention> dateTimes = new ArrayList<>();
        Set<String> dayParts = new LinkedHashSet<>();
        boolean ambiguous = false;
        boolean contradiction = false;
        boolean unresolvedFinishEdit = false;

        for (TurnEntry turn : timeline) {
            if (workDraft && turn.text() != null) {
                Matcher finishEdit = WORK_FINISH_CORRECTION.matcher(turn.text().strip());
                Matcher looseEdit = LOOSE_FINISH_EDIT.matcher(turn.text());
                boolean loose = !finishEdit.matches() && looseEdit.find()
                        && !AgentRelativeTimeParser.parse(turn.text().replace(looseEdit.group(1), " "), turn.anchorAt()).hasAnyTime();
                if (finishEdit.matches() || loose) {
                    String editValue = loose ? looseEdit.group(1) : finishEdit.group(1);
                    // A single field edit must not clear the start and deadline as a full correction would.
                    unresolvedFinishEdit |= ambiguous || contradiction
                            || !(dateTimes.isEmpty() && loose
                                    ? replaceFinishTime(editValue, turn.anchorAt(), times)
                                    : replaceWorkFinish(editValue, turn.anchorAt(), dates, times, dateTimes));
                    continue;
                }
            }
            String temporalText = turn.text();
            // A standalone fraction is only a date when answering a missing date for an existing clock.
            if (dates.isEmpty() && !times.isEmpty() && temporalText != null
                    && temporalText.strip().matches("\\d{1,2}/\\d{1,2}[.!]?")) {
                temporalText = "ngày " + temporalText.strip();
            }
            ParsedTurnTime parsed = AgentRelativeTimeParser.parse(temporalText, turn.anchorAt());
            boolean hasCorrection = turn.text() != null && CORRECTION_CUE.matcher(turn.text()).find();
            // Rebind a standalone start reply, never a labelled finish/deadline or an unrelated command.
            if (!hasCorrection && !times.isEmpty() && parsed.dates().size() == 1 && parsed.times().size() == 1
                    && !parsed.ambiguous() && !parsed.contradiction() && isStartReply(temporalText, parsed)) {
                boolean pastStart = dates.size() == 1 && turn.anchorAt() != null
                        && !dates.getFirst().date().atTime(times.getFirst().time()).isAfter(turn.anchorAt());
                hasCorrection = ambiguous || contradiction || pastStart || (!workDraft && times.size() > 1)
                        || (dates.isEmpty() && times.size() == 1);
            }
            if (hasCorrection && !parsed.ambiguous()) {
                ambiguous = false;
            }
            if (parsed.ambiguous()) {
                ambiguous = true;
            } else if (ambiguous && (parsed.hasAnyDate() || parsed.hasAnyTime())) {
                // Prior vague date/time expression was clarified by a concrete later turn.
                ambiguous = false;
            }
            if (parsed.contradiction()) {
                contradiction = true;
            } else if (hasCorrection) {
                contradiction = false;
            }

            if (!parsed.dateTimes().isEmpty()) {
                if (hasCorrection) {
                    dateTimes.clear();
                    dates.clear();
                    times.clear();
                }
                dateTimes.addAll(parsed.dateTimes());
                dates.addAll(parsed.dates());
                times.addAll(parsed.times());
            } else {
                if (parsed.hasAnyDate()) {
                    if (hasCorrection) {
                        dates.clear();
                        dateTimes.clear();
                    }
                    dates.addAll(parsed.dates());
                }
                if (parsed.hasAnyTime()) {
                    if (hasCorrection) {
                        times.clear();
                        dateTimes.clear();
                    }
                    times.addAll(parsed.times());
                }
            }
            if (hasCorrection && parsed.hasAnyTime()) {
                dayParts.clear();
            }
            dayParts.addAll(parsed.dayParts());
        }

        // Cross-turn day-part contradiction (e.g., Turn 1 "chiều mai" + Turn 2 "08:30" or Turn 1 "sáng mai" + Turn 2 "20:00 tối").
        if (AgentRelativeTimeParser.hasDayPartTimeConflict(dayParts, times)) {
            contradiction = true;
        }
        return new ResolvedTimeline(List.copyOf(dates), List.copyOf(times), List.copyOf(dateTimes),
                ambiguous || contradiction || unresolvedFinishEdit, isMultiTurn());
    }

    private static boolean isStartReply(String text, ParsedTurnTime parsed) {
        var date = parsed.dates().getFirst();
        var time = parsed.times().getFirst();
        var rest = new StringBuilder(text);
        for (int i = date.start(); i < date.end(); i++) rest.setCharAt(i, ' ');
        for (int i = time.start(); i < time.end(); i++) rest.setCharAt(i, ' ');
        return rest.toString().strip().matches("(?iu)(?:(?:ngày|on|lúc|at|nhé|,)\\s*)*[.!]?");
    }

    /** Dates and clock times were stated apart ("ngày mai ... bắt đầu 5h, xong 6h"): swap only the one finish time. */
    private static boolean replaceFinishTime(String value, LocalDateTime anchor, List<TimeMention> times) {
        int index = -1;
        for (int i = 0; i < times.size(); i++) {
            if (!times.get(i).finishCue()) continue;
            if (index != -1) return false;
            index = i;
        }
        if (index == -1) return false;
        ParsedTurnTime edit = AgentRelativeTimeParser.parse(value, anchor);
        if (edit.ambiguous() || edit.contradiction() || edit.times().size() != 1 || !edit.dates().isEmpty()) return false;
        TimeMention clock = edit.times().getFirst();
        times.set(index, new TimeMention(clock.time(), clock.start(), clock.end(), clock.hasSeconds(),
                clock.dayPart(), true, false, clock.prefixWindow(), clock.raw()));
        return true;
    }

    /** Replace only a uniquely grounded explicit finish in an already paired timeline. */
    private static boolean replaceWorkFinish(String value, LocalDateTime anchor,
                                             List<DateMention> dates, List<TimeMention> times,
                                             List<DateTimeMention> dateTimes) {
        if (dates.size() != dateTimes.size() || times.size() != dateTimes.size()) return false;
        int index = -1;
        for (int i = 0; i < dateTimes.size(); i++) {
            if (!dateTimes.get(i).finishCue()) continue;
            if (index != -1) return false;
            index = i;
        }
        if (index == -1) return false;

        ParsedTurnTime edit = AgentRelativeTimeParser.parse(value, anchor);
        if (edit.ambiguous() || edit.contradiction() || edit.times().size() != 1) return false;
        TimeMention clock = edit.times().getFirst();
        if (clock.start() != 0 || clock.end() != value.length()) return false;

        LocalDateTime previous = dateTimes.get(index).dateTime();
        LocalDateTime replacement;
        if (edit.dateTimes().size() == 1 && edit.dates().size() == 1) {
            replacement = edit.dateTimes().getFirst().dateTime();
            dates.set(index, edit.dates().getFirst());
        } else if (edit.dateTimes().isEmpty() && edit.dates().isEmpty()) {
            replacement = LocalDateTime.of(previous.toLocalDate(), clock.time());
        } else {
            return false;
        }
        times.set(index, new TimeMention(clock.time(), clock.start(), clock.end(), clock.hasSeconds(),
                clock.dayPart(), true, false, clock.prefixWindow(), clock.raw()));
        dateTimes.set(index, new DateTimeMention(replacement, clock.start(), clock.end(),
                !edit.dateTimes().isEmpty(), true, false, clock.prefixWindow()));
        return true;
    }

    record ResolvedTimeline(
            List<DateMention> dates,
            List<TimeMention> times,
            List<DateTimeMention> dateTimes,
            boolean ambiguousOrContradictory,
            boolean multiTurn) {

        Set<LocalDate> distinctDates() {
            Set<LocalDate> set = new LinkedHashSet<>();
            dates.forEach(d -> set.add(d.date()));
            dateTimes.forEach(dt -> set.add(dt.dateTime().toLocalDate()));
            return set;
        }

        Set<LocalTime> distinctTimes() {
            Set<LocalTime> set = new LinkedHashSet<>();
            times.forEach(t -> set.add(t.time()));
            dateTimes.forEach(dt -> set.add(dt.dateTime().toLocalTime()));
            return set;
        }

        /**
         * Resolves concrete date-time combinations when dates and times are supplied in the same or separate turns
         * (e.g. Turn 1 "ngày mai" + Turn 2 "08:00" or "ngày mai 08:00 đến 10:00").
         */
        List<LocalDateTime> resolvedDateTimes() {
            if (!dateTimes.isEmpty() && dates.size() == dateTimes.size() && times.size() == dateTimes.size()) {
                return dateTimes.stream().map(DateTimeMention::dateTime).toList();
            }
            Set<LocalDate> uniqDates = distinctDates();
            if (uniqDates.size() == 1 && !times.isEmpty() && (multiTurn || dates.size() <= times.size())) {
                LocalDate singleDate = uniqDates.iterator().next();
                return times.stream().map(tm -> LocalDateTime.of(singleDate, tm.time())).toList();
            }
            return List.of();
        }

        boolean isGroundedFinish(LocalDateTime finish) {
            if (finish == null) return false;
            for (DateTimeMention dt : dateTimes) {
                if (dt.dateTime().equals(finish) && (dt.finishCue() || dt.rangeCue())) return true;
            }
            Set<LocalDate> uniqDates = distinctDates();
            if (uniqDates.size() == 1) {
                LocalDate singleDate = uniqDates.iterator().next();
                if (!singleDate.equals(finish.toLocalDate())) return false;
                for (TimeMention tm : times) {
                    if (tm.time().equals(finish.toLocalTime()) && (tm.finishCue() || tm.rangeCue())) return true;
                }
            }
            return false;
        }
    }

    boolean supportsEntityUuid(String rawId) {
        if (rawId == null || rawId.isBlank()) return false;
        UUID parsed;
        try { parsed = UUID.fromString(rawId.trim()); }
        catch (IllegalArgumentException invalid) { return false; }

        String combined = combinedEvidenceText();
        if (combined.toLowerCase(Locale.ROOT).contains(parsed.toString().toLowerCase(Locale.ROOT))) {
            return true;
        }
        CattleResolution cattleFocus = resolveCattleFocus();
        if (!cattleFocus.ambiguous() && cattleFocus.id() != null) {
            if (parsed.equals(cattleFocus.id())) return true;
        } else {
            for (CattleCodeLookup.Candidate c : cattleCandidates) {
                if (parsed.equals(c.id()) && mentionsCandidate(combined, c.code()) && !isNegatedInCombined(c.code())) {
                    return true;
                }
            }
        }
        if (barnCandidates.stream().anyMatch(b -> parsed.equals(b.id()))) return true;
        if (batchCandidates.stream().anyMatch(b -> parsed.equals(b.id()))) return true;
        if (feedCandidates.stream().anyMatch(f -> parsed.equals(f.id()))) return true;
        if (owner && assigneeCandidates.stream().anyMatch(a -> parsed.equals(a.membershipId()))) return true;
        return false;
    }

    /** Restricts single-cattle targets so ambiguous multi-cattle contexts force clarification instead of guessing. */
    boolean supportsSingleCattleUuid(String rawId) {
        if (rawId == null || rawId.isBlank()) return false;
        UUID parsed;
        try {
            parsed = UUID.fromString(rawId.trim());
        } catch (IllegalArgumentException invalid) {
            return false;
        }
        CattleResolution cattleFocus = resolveCattleFocus();
        if (cattleFocus.ambiguous()) {
            return false;
        }
        if (cattleFocus.id() != null) {
            return parsed.equals(cattleFocus.id());
        }
        String lowerCombined = combinedEvidenceText().toLowerCase(Locale.ROOT);
        if (!lowerCombined.contains(parsed.toString().toLowerCase(Locale.ROOT))) {
            return false;
        }
        if (cattleCandidates.isEmpty()) {
            return true;
        }
        if (cattleCandidates.stream().noneMatch(c -> parsed.equals(c.id()))) {
            return false;
        }
        long explicitCattleUuidMentions = cattleCandidates.stream()
                .map(CattleCodeLookup.Candidate::id)
                .distinct()
                .filter(id -> lowerCombined.contains(id.toString().toLowerCase(Locale.ROOT)))
                .count();
        return explicitCattleUuidMentions == 1;
    }

    AgentDraftPromptContext toPromptContext() {
        List<String> prior = new ArrayList<>();
        List<TurnEntry> sourceTurns = activeTurns.isEmpty() ? recentHistory : activeTurns;
        for (TurnEntry entry : sourceTurns) {
            if (entry.text() != null && !entry.text().isBlank() && !AgentPromptPrivacyPolicy.containsSensitiveData(entry.text())) {
                prior.add(entry.text());
            }
        }
        List<String> dateHints = new ArrayList<>();
        ResolvedTimeline timeline = resolveTemporalTimeline();
        if (!timeline.ambiguousOrContradictory()) {
            for (LocalDate d : timeline.distinctDates()) {
                dateHints.add(d.toString());
            }
            for (LocalTime t : timeline.distinctTimes()) {
                dateHints.add(t.toString());
            }
        }
        Map<String, EntityHint> hints = new LinkedHashMap<>();
        CattleResolution cattleFocus = resolveCattleFocus();
        if (!cattleFocus.ambiguous() && cattleFocus.id() != null) {
            hints.put("CATTLE:" + cattleFocus.id(), new EntityHint("CATTLE", cattleFocus.code(), cattleFocus.id().toString()));
        } else {
            String activeEvidence = combinedEvidenceText();
            for (CattleCodeLookup.Candidate c : cattleCandidates.stream().limit(10).toList()) {
                if (mentionsCandidate(activeEvidence, c.code()) && !isNegatedInCombined(c.code())) {
                    hints.put("CATTLE:" + c.id(), new EntityHint("CATTLE", c.code(), c.id().toString()));
                }
            }
        }
        barnCandidates.stream().limit(3).forEach(b -> hints.putIfAbsent("BARN:" + b.id(), new EntityHint("BARN", b.name(), b.id().toString())));
        batchCandidates.stream().limit(3).forEach(b -> hints.putIfAbsent("BATCH:" + b.id(), new EntityHint("BATCH", b.name(), b.id().toString())));
        feedCandidates.stream().limit(3).forEach(f -> hints.putIfAbsent("FEED:" + f.id(), new EntityHint("FEED", f.name(), f.id().toString())));
        // Security boundary: assignees are strictly Owner-only and never carry emails or user IDs.
        if (owner) {
            assigneeCandidates.stream().limit(3).filter(a -> a.label() != null && !a.label().contains("@"))
                    .forEach(a -> hints.putIfAbsent("ASSIGNEE:" + a.membershipId(),
                            new EntityHint("ASSIGNEE", a.label(), a.membershipId().toString())));
        }
        return new AgentDraftPromptContext(prior, dateHints, List.copyOf(hints.values()), !activeTurns.isEmpty());
    }

    private boolean isNegatedInCombined(String token) {
        for (TurnEntry turn : timelineTurns()) {
            if (turn.text() != null && isNegatedInTurn(turn.text(), token)) return true;
        }
        return false;
    }

    static boolean mentionsCandidate(String text, String token) {
        if (text == null || token == null || token.isBlank()) return false;
        Pattern p = Pattern.compile("(?<![\\p{L}\\p{N}_])" + Pattern.quote(token) + "(?![\\p{L}\\p{N}_])",
                Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
        return p.matcher(text).find();
    }

    private static boolean isNegatedInTurn(String text, String token) {
        Pattern p = Pattern.compile(
                "(?iu)(?:không\\s+phải|không\\s+chọn|đừng\\s+(?:dùng|chọn)|bỏ\\s+qua|trừ|not|except|don't\\s+use)\\s+(?:con\\s+|bò\\s+)?"
                        + Pattern.quote(token) + "(?![\\p{L}\\p{N}_])");
        Matcher m = p.matcher(text);
        return m.find();
    }
}
