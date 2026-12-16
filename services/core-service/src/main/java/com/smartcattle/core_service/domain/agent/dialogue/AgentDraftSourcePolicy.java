package com.smartcattle.core_service.domain.agent.dialogue;

import com.smartcattle.core_service.domain.agent.planning.AgentActionDraftChoice;
import com.smartcattle.core_service.domain.agent.planning.AgentActionDraftChoice.MissingField;

import com.smartcattle.core_service.domain.business_tool.api.CattleActionPayloads;

import com.fasterxml.jackson.databind.JsonNode;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.catalog.api.CatalogLookup.NamedCandidate;
import com.smartcattle.core_service.domain.operations.care.CareDtos.Priority;
import com.smartcattle.core_service.domain.operations.api.FeedTypeLookup;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.DateTimeException;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import com.smartcattle.core_service.domain.agent.dialogue.AgentDraftContext.CattleResolution;
import com.smartcattle.core_service.domain.agent.dialogue.AgentDraftContext.ResolvedTimeline;
import com.smartcattle.core_service.domain.agent.dialogue.AgentDraftContext.TurnEntry;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
@RequiredArgsConstructor
public class AgentDraftSourcePolicy {
    private static final Pattern ISO = Pattern.compile("(?<![0-9])([0-9]{4}-[0-9]{2}-[0-9]{2})[ T]([0-9]{2}:[0-9]{2})(?![0-9])");
    private static final Pattern VIETNAMESE = Pattern.compile("(?<![0-9])([0-9]{2}/[0-9]{2}/[0-9]{4})\\s+(?:lúc\\s+)?([0-9]{2}:[0-9]{2})(?![0-9])", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern ISO_DATE = Pattern.compile("(?<![A-Za-z0-9])[0-9]{4}-[0-9]{2}-[0-9]{2}(?![A-Za-z0-9])");
    private static final Pattern VIETNAMESE_DATE = Pattern.compile("(?<![0-9])[0-9]{2}/[0-9]{2}/[0-9]{4}(?![0-9])");
    private static final Pattern CLINICAL = Pattern.compile(
            "kê đơn|liều|thuốc|tiêm thuốc|tiêm phòng|vắc[ -]?xin|chẩn đoán|điều trị|"
                    + "prescrib|dosage|medication|treatment|diagnos|vaccin|immuniz",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern BARN_WIDE = Pattern.compile(
            "cả chuồng|toàn chuồng|toàn bộ bò|mọi con bò|all cows|whole barn|entire barn",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern OTHER_MUTATION = Pattern.compile(
            "xóa|xoá|hủy|huỷ|bán|xuất bán|phân công|giao việc|chuyển chuồng|"
                    + "\\b(?:delete|remove|sell|assign|transfer|cancel)\\b",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern ROUTINE = Pattern.compile(
            "chăm sóc(?:\\s+(?:vệ sinh|kiểm tra))?|vệ sinh(?:\\s+chuồng)?|kiểm tra chuồng|"
                    + "\\bclean(?:\\s+barn)?\\b|\\binspect(?:\\s+barn)?\\b|\\bcare\\b",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern UNSAFE_WORK_ACTION = Pattern.compile(
            "thanh toán|trả tiền|xóa|xoá|điều trị|kê đơn|"
                    + "\\b(?:payment|charge|refund|delete|prescrib|treatment)\\b",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Set<String> WORK_TASK_FIELDS = Set.of("title", "description", "scheduledAt",
            "dueAt", "priority", "assignedMembershipId", "busyUntil");
    private static final Set<String> FEEDING_FIELDS = Set.of("barnId", "productionBatchId", "feedTypeId",
            "plannedQuantity", "scheduledTime", "startDate", "endDate", "frequency", "assignedMembershipId", "durationMinutes");
    private static final Set<String> VACCINATION_FIELDS = Set.of("targetScope", "cattleIds", "vaccineName",
            "preventedDisease", "plannedDosage", "scheduledDate", "assignedMembershipId", "scheduledTime", "durationMinutes");
    private static final Set<String> SALE_PLAN_FIELDS = Set.of("name", "expectedSaleDate",
            "selectionCriteria", "note", "items");
    private static final Set<String> SALE_ITEM_FIELDS = Set.of("cattleId", "expectedWeightKg",
            "expectedPricePerKg", "preparationStatus", "note");
    private static final Set<String> CARE_RECORD_FIELDS = Set.of("barnId", "cattleId", "scheduleId",
            "performedAt", "content", "result", "note");
    private static final Set<String> FEEDING_LOG_FIELDS = Set.of("barnId", "productionBatchId",
            "feedTypeId", "scheduleId", "occurrenceAt", "actualQuantity", "fedAt", "note");
    private static final Set<String> VACCINATION_RECORD_FIELDS = Set.of("cattleId", "scheduleId",
            "targetId", "vaccineName", "dosage", "vaccinatedAt", "vaccineLot", "reaction", "note");
    private static final Pattern CARE_RECORD_INTENT = Pattern.compile(
            "ghi nhận chăm sóc|ghi nhận đã (?:chăm sóc|tắm|chải lông|vệ sinh|kiểm tra|cắt móng)|care record",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern FEEDING_LOG_INTENT = Pattern.compile("ghi nhận cho ăn|feeding log",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern VACCINATION_RECORD_INTENT = Pattern.compile(
            "ghi nhận (?:đã )?tiêm(?:\\s+(?:phòng|vắc xin|vaccine))?|vaccination record",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern SALE_INTENT = Pattern.compile("xuất bán|kế hoạch bán|sale plan|sell plan",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern NO_CATTLE_YET = Pattern.compile("chưa chọn bò|chưa có bò|no cattle yet",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern READY_INTENT = Pattern.compile("sẵn sàng|ready",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern UUID_TEXT = Pattern.compile("(?i)[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}");
    private static final Pattern TIME_TEXT = Pattern.compile("(?<![0-9])[0-9]{2}:[0-9]{2}(?![0-9])");
    private static final Pattern NUMBER_TEXT = Pattern.compile("(?<![A-Za-z0-9])\\d+(?:[.,]\\d+)?(?![A-Za-z0-9])");
    private static final Pattern WEIGHT_KG = Pattern.compile("(?iu)(?<![\\p{L}\\p{N}.,+\\-−])([+-]?[0-9]+(?:[.,][0-9]+)?)\\s*(?:kg|ký|kí)(?![\\p{L}\\p{N}])");
    private static final Pattern DURATION_TEXT = Pattern.compile("(?iu)(?<![\\p{L}\\p{N}.,])([0-9]{1,4})\\s*[-‑]?\\s*(?:phút|minutes?|mins?)(?![\\p{L}\\p{N}])");
    private static final Pattern FEED_AMOUNT = Pattern.compile("(?<![\\p{L}\\p{N}.,+\\-−])([+\\-−]?\\d+(?:[.,]\\d+)?)(?![\\d.,])");
    private static final Pattern FEEDING_INTENT = Pattern.compile("cho ăn|\\bfeed(?:ing)?\\b",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern ONCE_INTENT = Pattern.compile(
            "một lần|1 lần|một bữa|1 bữa|một lượt|1 lượt|\\bonce\\b|\\bone\\h+(?:\\d{1,4}\\h*[-‑]\\h*minute\\h+)?feeding\\b",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern DAILY_INTENT = Pattern.compile("hằng ngày|hàng ngày|mỗi ngày|\\bdaily\\b",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern VACCINATION_INTENT = Pattern.compile("tiêm phòng|vắc[ -]?xin|\\bvaccin(?:e|ation)\\b",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern URGENT_PRIORITY = Pattern.compile("khẩn cấp|\\burgent\\b", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern HIGH_PRIORITY = Pattern.compile("ưu tiên cao|\\bhigh priority\\b", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern LOW_PRIORITY = Pattern.compile("ưu tiên thấp|\\blow priority\\b", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private final OperationsClock clock;

    public ValidatedDraft validate(String userText, AgentActionDraftChoice.Propose choice) {
        return validate(userText, choice, AgentDraftContext.singleTurn(userText, clock.now(), clock.clock().getZone()));
    }

    ValidatedDraft validate(String userText, AgentActionDraftChoice.Propose choice, AgentDraftContext context) {
        if (userText == null || userText.isBlank() || userText.length() > 2000 || choice == null
                || choice.cattleCode() == null || choice.cattleCode().isBlank()
                || choice.cattleCode().length() > 80 || choice.taskContent() == null
                || choice.taskContent().isBlank() || choice.taskContent().strip().length() > 2000
                || choice.taskContent().indexOf('\0') >= 0 || choice.scheduledAt() == null
                || context == null) throw invalid();
        if (context.isActionCancelled()) throw unsupported();
        String evidence = context.combinedEvidenceText();
        if (evidence.isBlank() || evidence.length() > 8000) throw invalid();
        // The model often copies an unaccented task name; read it the way the user's own text is read.
        String modelTask = AgentInputNormalizer.normalize(choice.taskContent());
        if (CLINICAL.matcher(evidence).find() || CLINICAL.matcher(modelTask).find()
                || BARN_WIDE.matcher(evidence).find()
                || OTHER_MUTATION.matcher(evidence).find() || OTHER_MUTATION.matcher(modelTask).find()
                || !ROUTINE.matcher(modelTask).find()) throw unsupported();
        String taskContent = resolveRoutineTask(context);
        if (!context.cattleCandidates().isEmpty()) {
            CattleResolution focus = context.resolveCattleFocus();
            if (focus.ambiguous()) throw invalid();
            if (focus.code() != null) {
                if (!focus.code().equals(choice.cattleCode())) throw invalid();
            } else {
                verifyCattleCodeInEvidence(evidence, choice.cattleCode());
            }
        } else {
            verifyCattleCodeInEvidence(evidence, choice.cattleCode());
        }

        try {
            ResolvedTimeline timeline = context.resolveTemporalTimeline();
            if (timeline.ambiguousOrContradictory()) throw invalid();
            List<LocalDateTime> resolved = timeline.resolvedDateTimes();
            Set<LocalDateTime> uniqueResolved = new java.util.LinkedHashSet<>(resolved);
            if ((!context.isMultiTurn() && resolved.size() != 1) || uniqueResolved.size() != 1) throw invalid();
            LocalDateTime fromModel = LocalDateTime.parse(choice.scheduledAt(), DateTimeFormatter.ISO_LOCAL_DATE_TIME);
            if (!uniqueResolved.iterator().next().equals(fromModel) || !fromModel.isAfter(context.anchorNow())) throw invalid();
            if (choice.priority() != null) Priority.valueOf(choice.priority().toUpperCase(Locale.ROOT));
            Priority priority = resolveSourcePriority(context);
            String safeTask = taskContent.substring(0, 1).toUpperCase(Locale.ROOT) + taskContent.substring(1);
            resolveGroundedDuration(context, choice.durationMinutes());
            return new ValidatedDraft(choice.cattleCode(), safeTask, fromModel, priority, choice.durationMinutes());
        } catch (DateTimeException | IllegalArgumentException exception) {
            throw invalid();
        }
    }

    public ValidatedTypedDraft validateTyped(String userText, AgentActionDraftChoice.ProposeTyped choice) {
        return validateTyped(userText, choice, AgentDraftContext.singleTurn(userText, clock.now(), clock.clock().getZone()));
    }

    ValidatedTypedDraft validateTyped(String userText, AgentActionDraftChoice.ProposeTyped choice, AgentDraftContext context) {
        if (choice == null || context == null) throw unsupported();
        if (userText == null || userText.isBlank() || userText.length() > 2000
                || userText.indexOf('\0') >= 0 || choice.candidate() == null
                || !choice.candidate().isObject()) throw invalid();
        if (context.isActionCancelled()) throw unsupported();
        String evidence = context.combinedEvidenceText();
        if (evidence.isBlank() || evidence.length() > 8000 || evidence.indexOf('\0') >= 0) throw invalid();
        if ("feeding_schedule.create".equals(choice.toolName())) return validateFeeding(evidence, choice, context);
        if ("vaccination_schedule.create".equals(choice.toolName())) return validateVaccination(evidence, choice, context);
        if ("sale_plan.create".equals(choice.toolName())) return validateSalePlan(evidence, choice, context);
        if ("care_record.create".equals(choice.toolName())) return validateCareRecord(evidence, choice, context);
        if ("feeding_log.create".equals(choice.toolName())) return validateFeedingLog(evidence, choice, context);
        if ("vaccination_record.create".equals(choice.toolName())) return validateVaccinationRecord(evidence, choice, context);
        if (CattleActionPayloads.supports(choice.toolName())) return validateCattleActual(evidence, choice, context);
        if (!"work_task.create".equals(choice.toolName())) throw unsupported();
        if (UNSAFE_WORK_ACTION.matcher(evidence).find()) throw unsupported();
        JsonNode candidate = choice.candidate();
        candidate.fieldNames().forEachRemaining(field -> {
            if (!WORK_TASK_FIELDS.contains(field)) throw invalid();
        });
        String title = typedText(candidate, "title", 150, true);
        String description = typedText(candidate, "description", 2000, false);
        String assigned = typedText(candidate, "assignedMembershipId", 36, true);
        String startText = typedText(candidate, "scheduledAt", 40, true);
        String dueText = typedText(candidate, "dueAt", 40, true);
        String busyText = typedText(candidate, "busyUntil", 40, false);
        String priorityText = typedText(candidate, "priority", 16, true);
        // Accent-insensitive: the model restores accents that a fast typist left out of the title.
        if (!fold(evidence).contains(fold(title))
                || description != null && !fold(evidence).contains(fold(description))) throw invalid();
        if (!context.owner()) throw new AppException(ErrorCode.FORBIDDEN, "Owner role required");
        try {
            if (!WorkDraftChecks.matchesAssignee(context, assigned)) throw invalid();
            LocalDateTime start = LocalDateTime.parse(startText);
            LocalDateTime due = LocalDateTime.parse(dueText);
            if (!start.isAfter(context.anchorNow()) || due.isBefore(start)
                    || Priority.valueOf(priorityText) != resolveSourcePriority(context)) throw invalid();
            ResolvedTimeline timeline = context.resolveWorkTemporalTimeline();
            if (timeline.ambiguousOrContradictory()) throw invalid();
            List<LocalDateTime> dates = timeline.resolvedDateTimes();
            Set<LocalDateTime> uniqueDates = new java.util.LinkedHashSet<>(dates);
            Integer minutes = WorkDraftChecks.minutes(evidence);
            if (minutes != null) {
                resolveGroundedDuration(context, minutes);
                if (busyText == null || !WorkDraftChecks.matchesDuration(timeline, start, due,
                        LocalDateTime.parse(busyText), minutes)) throw invalid();
                return new ValidatedTypedDraft(choice.toolName(), candidate.deepCopy());
            }
            if (uniqueDates.size() <= 2 && uniqueDates.contains(start) && uniqueDates.contains(due)
                    && uniqueDates.stream().noneMatch(timeline::isGroundedFinish)) {
                throw missing(MissingField.BUSY_UNTIL);
            }
            if (busyText == null) throw invalid();
            LocalDateTime busy = LocalDateTime.parse(busyText);
            if (!busy.isAfter(start) || due.isBefore(busy)
                    || Duration.between(start, busy).compareTo(Duration.ofDays(1)) > 0) throw invalid();
            // A range grounds the planned finish, not permission to also use it as the deadline.
            if (busy.equals(due) && (!WorkDraftChecks.explicitDeadline(timeline, due)
                    || dates.stream().filter(due::equals).count() < 2)) throw invalid();
            int expectedCount = busy.equals(due) ? 2 : 3;
            if ((!context.isMultiTurn() && dates.size() > 3) || uniqueDates.size() != expectedCount || !uniqueDates.contains(start)
                    || !uniqueDates.contains(due) || !uniqueDates.contains(busy) || !timeline.isGroundedFinish(busy)) {
                throw invalid();
            }
            return new ValidatedTypedDraft(choice.toolName(), candidate.deepCopy());
        } catch (DateTimeException | IllegalArgumentException exception) {
            throw invalid();
        }
    }

    private static String fold(String value) {
        return java.text.Normalizer.normalize(value.toLowerCase(Locale.ROOT).replace('đ', 'd'), java.text.Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "");
    }

    private ValidatedTypedDraft validateCattleActual(String text, AgentActionDraftChoice.ProposeTyped choice, AgentDraftContext context) {
        boolean movement = "cattle_movement.create".equals(choice.toolName());
        Pattern intent = Pattern.compile(movement ? "(?:chuyển|dời) (?:chuồng|bò|con)|(?:chuyển|dời|đưa)\\s+(?:con\\s+|bò\\s+)?[A-Za-z]{1,6}-\\d+|(?:chuyển|dời|đưa)\\s+(?:\\S+\\s+){0,3}(?:sang|qua)\\s+chuồng|điều chuyển|\\b(?:move|transfer)\\b"
                : "ghi (?:nhận )?cân|cân nặng|\\bcân\\s+(?:con|bò|BO-)|[A-Za-z]{1,6}-\\d+\\s+cân\\b|\\b(?:record weight|weigh(?:ed|ing)?)\\b", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
        if (!intent.matcher(text).find() || CLINICAL.matcher(text).find()
                || UNSAFE_WORK_ACTION.matcher(text).find()
                || Pattern.compile("bán|xuất bán|\\b(?:sell|sale|feeding|vaccination)\\b", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE).matcher(text).find()) throw unsupported();
        if (movement && !context.owner()) throw new AppException(ErrorCode.FORBIDDEN, "Owner role required");
        JsonNode candidate = choice.candidate();
        Set<String> fields = movement ? Set.of("cattleId", "toBarnId", "movedAt", "reason")
                : Set.of("cattleId", "measuredAt", "weightKg", "note");
        candidate.fieldNames().forEachRemaining(field -> { if (!fields.contains(field)) throw invalid(); });
        try {
            Set<UUID> requested = new HashSet<>();
            String cattle = typedText(candidate, "cattleId", 36, true);
            if (!context.supportsSingleCattleUuid(cattle)) throw invalid();
            requested.add(UUID.fromString(cattle));
            if (movement) {
                String barn = typedText(candidate, "toBarnId", 36, true);
                String reason = typedText(candidate, "reason", 1000, true);
                if (!context.supportsEntityUuid(barn) || !requested.add(UUID.fromString(barn)) || !sourcePhrase(text, reason)) throw invalid();
            } else {
                if (!candidate.path("weightKg").isNumber()) throw invalid();
                BigDecimal weight = candidate.path("weightKg").decimalValue();
                if (resolveGroundedDecimal(context, WEIGHT_KG, false, false, false, false).compareTo(weight) != 0) throw invalid();
                String note = typedText(candidate, "note", 1000, false);
                if (note != null && !sourcePhrase(text, note)) throw invalid();
            }
            verifyGroundedEntityIds(context, requested);
            LocalDateTime at = LocalDateTime.parse(typedText(candidate, movement ? "movedAt" : "measuredAt", 40, true));
            ResolvedTimeline timeline = context.resolveTemporalTimeline();
            if (timeline.ambiguousOrContradictory()) throw invalid();
            List<LocalDateTime> dates = timeline.resolvedDateTimes();
            if (dates.size() != 1 || !dates.getFirst().equals(at) || at.isAfter(context.anchorNow())) throw invalid();
            return new ValidatedTypedDraft(choice.toolName(), candidate.deepCopy());
        } catch (DateTimeException | IllegalArgumentException invalidValue) { throw invalid(); }
    }

    private ValidatedTypedDraft validateFeeding(String userText, AgentActionDraftChoice.ProposeTyped choice, AgentDraftContext context) {
        if (UNSAFE_WORK_ACTION.matcher(userText).find()) throw unsupported();
        if (!context.owner()) throw new AppException(ErrorCode.FORBIDDEN, "Owner role required");
        JsonNode candidate = choice.candidate();
        resolveGroundedDuration(context, typedDuration(candidate));
        candidate.fieldNames().forEachRemaining(field -> {
            if (!FEEDING_FIELDS.contains(field)) throw invalid();
        });
        String barn = typedText(candidate, "barnId", 36, false);
        String batch = typedText(candidate, "productionBatchId", 36, false);
        String feed = typedText(candidate, "feedTypeId", 36, true);
        String assignee = typedText(candidate, "assignedMembershipId", 36, false);
        String startText = typedText(candidate, "startDate", 10, true);
        String endText = typedText(candidate, "endDate", 10, true);
        String timeText = typedText(candidate, "scheduledTime", 8, true);
        String frequency = typedText(candidate, "frequency", 8, true);
        JsonNode quantityNode = candidate.get("plannedQuantity");
        if ((barn == null) == (batch == null) || quantityNode == null || !quantityNode.isNumber()) throw invalid();
        try {
            Set<UUID> requested = new HashSet<>();
            String scope = barn == null ? batch : barn;
            var namedTargets = barn == null ? context.batchCandidates() : context.barnCandidates();
            if (!FEEDING_INTENT.matcher(userText).find()
                    && namedTargets.stream().noneMatch(target -> target.id().toString().equals(scope)
                    && hasNaturalFeedingIntent(userText, target.name()))) throw unsupported();
            if (!context.supportsEntityUuid(scope) || !context.supportsEntityUuid(feed)
                    || assignee != null && !context.supportsEntityUuid(assignee)) throw invalid();
            FeedingEvidence feeding = feedingEvidence(context, barn, batch, feed);
            requested.add(UUID.fromString(scope));
            requested.add(UUID.fromString(feed));
            if (assignee != null) requested.add(UUID.fromString(assignee));
            verifyGroundedEntityIds(context, requested);
            LocalDate start = LocalDate.parse(startText);
            LocalDate end = LocalDate.parse(endText);
            LocalTime time = LocalTime.parse(timeText);
            if (!start.atTime(time).isAfter(context.anchorNow()) || end.isBefore(start)) throw invalid();
            boolean once = "ONCE".equals(frequency);
            boolean daily = "DAILY".equals(frequency);
            if (!once && !daily || once && !start.equals(end)
                    || once && !ONCE_INTENT.matcher(userText).find()
                    || daily && !DAILY_INTENT.matcher(userText).find()) throw missing(MissingField.FEEDING_FREQUENCY);
            ResolvedTimeline timeline = context.resolveTemporalTimeline();
            if (timeline.ambiguousOrContradictory()) throw missing(MissingField.SCHEDULED_AT);
            List<LocalDateTime> timestampEvidence = timeline.resolvedDateTimes();
            if (timestampEvidence.size() != 1 || !timestampEvidence.getFirst().equals(start.atTime(time))) throw invalid();
            Set<LocalDate> dateEvidence = timeline.distinctDates();
            int expectedDates = once ? 1 : (start.equals(end) ? 1 : 2);
            if (dateEvidence.size() != expectedDates || !dateEvidence.contains(start)
                    || !dateEvidence.contains(end) || (daily && start.equals(end) && timeline.dates().size() != 2)) throw invalid();
            BigDecimal quantity = quantityNode.decimalValue();
            if (quantity.signum() <= 0 || quantity.precision() > 12) throw invalid();
            validateFeedingQuantity(context, feeding, quantity, true, once);
            return new ValidatedTypedDraft(choice.toolName(), candidate.deepCopy());
        } catch (DateTimeException | IllegalArgumentException exception) {
            throw invalid();
        }
    }

    private static boolean hasNaturalFeedingIntent(String evidence, String name) {
        return Pattern.compile("(?iu)\\bcho\\h+" + Pattern.quote(name)
                + "\\h+ăn(?![\\p{L}\\p{N}])").matcher(evidence).find();
    }

    private FeedingEvidence feedingEvidence(AgentDraftContext context, String barn, String batch, String feedId) {
        // The legacy pure validator has no farm catalog; the runtime draft path always captures a farm context.
        if (context.farmId() == null) return null;
        String evidence = context.combinedEvidenceText();
        String targetId = barn == null ? batch : barn;
        List<NamedCandidate> targets = barn == null ? context.batchCandidates() : context.barnCandidates();
        List<NamedCandidate> named = targets.stream().filter(t -> namePattern(t.name()).matcher(evidence).find()).toList();
        boolean explicitTarget = extractUuids(evidence).contains(UUID.fromString(targetId));
        if (!explicitTarget && (named.size() != 1 || !named.getFirst().id().toString().equals(targetId))) {
            throw missing(MissingField.FEEDING_TARGET);
        }
        List<FeedTypeLookup.Candidate> feedMatches = context.feedCandidates().stream()
                .filter(t -> namePattern(t.name()).matcher(evidence).find()).toList();
        boolean explicitFeed = extractUuids(evidence).contains(UUID.fromString(feedId));
        var feed = context.feedCandidates().stream().filter(t -> t.id().toString().equals(feedId)).findFirst()
                .orElseThrow(() -> missing(MissingField.FEED_TYPE));
        if (!explicitFeed && (feedMatches.size() != 1 || !feedMatches.getFirst().id().equals(feed.id()))) {
            throw missing(MissingField.FEED_TYPE);
        }
        if (feed.unit() == null || feed.unit().isBlank()) throw missing(MissingField.FEED_QUANTITY_UNIT);
        return new FeedingEvidence(explicitTarget ? null : named.getFirst().name(), feed.name(), feed.unit().trim());
    }

    private void validateFeedingQuantity(AgentDraftContext context, FeedingEvidence feeding, BigDecimal quantity,
                                         boolean stripDuration, boolean stripOnce) {
        if (feeding == null) {
            if (resolveGroundedDecimal(context, NUMBER_TEXT, true, stripDuration, stripOnce, true)
                    .compareTo(quantity) != 0) throw invalid();
            return;
        }
        // "ký" and "kí" are the everyday Vietnamese words for kilograms.
        String unitText = "kg".equalsIgnoreCase(feeding.unit()) ? "(?:kg|ký|kí)" : Pattern.quote(feeding.unit());
        Pattern unit = Pattern.compile("(?iu)\\h*" + unitText + "(?![\\p{L}\\p{N}_/])");
        BigDecimal resolved = null;
        for (TurnEntry turn : context.timelineTurns()) {
            String raw = turn.text();
            if (raw == null || raw.isBlank()) continue;
            String amounts = namePattern(feeding.feedName()).matcher(raw).replaceAll(" ");
            if (feeding.targetName() != null) amounts = namePattern(feeding.targetName()).matcher(amounts).replaceAll(" ");
            amounts = stripNumericNoise(amounts, turn.anchorAt(), stripDuration, stripOnce);
            Matcher number = FEED_AMOUNT.matcher(amounts);
            if (!number.find()) continue;
            if (!unit.matcher(amounts).region(number.end(), amounts.length()).lookingAt()) {
                throw missing(MissingField.FEED_QUANTITY_UNIT);
            }
            BigDecimal found = new BigDecimal(number.group(1).replace(',', '.').replace('−', '-'));
            if (number.find() || found.signum() <= 0 || resolved != null && resolved.compareTo(found) != 0
                    && !AgentDraftContext.hasCorrectionCue(raw)) throw missing(MissingField.FEED_QUANTITY_UNIT);
            resolved = found;
        }
        if (resolved == null || resolved.compareTo(quantity) != 0) throw missing(MissingField.FEED_QUANTITY_UNIT);
    }

    private static Pattern namePattern(String label) {
        return Pattern.compile("(?iu)(?<![\\p{L}\\p{N}_])" + Pattern.quote(label.trim()) + "(?![\\p{L}\\p{N}_])");
    }

    private record FeedingEvidence(String targetName, String feedName, String unit) { }

    private ValidatedTypedDraft validateVaccination(String userText, AgentActionDraftChoice.ProposeTyped choice, AgentDraftContext context) {
        if (UNSAFE_WORK_ACTION.matcher(userText).find() || !VACCINATION_INTENT.matcher(userText).find()) throw unsupported();
        if (!context.owner()) throw new AppException(ErrorCode.FORBIDDEN, "Owner role required");
        JsonNode candidate = choice.candidate();
        resolveGroundedDuration(context, typedDuration(candidate));
        candidate.fieldNames().forEachRemaining(field -> {
            if (!VACCINATION_FIELDS.contains(field)) throw invalid();
        });
        String scope = typedText(candidate, "targetScope", 6, true);
        String vaccine = typedText(candidate, "vaccineName", 150, true);
        String disease = typedText(candidate, "preventedDisease", 200, true);
        String dose = typedText(candidate, "plannedDosage", 500, true);
        String dateText = typedText(candidate, "scheduledDate", 10, true);
        String timeText = typedText(candidate, "scheduledTime", 8, true);
        String assignee = typedText(candidate, "assignedMembershipId", 36, false);
        JsonNode cattle = candidate.get("cattleIds");
        if (!"CATTLE".equals(scope) || cattle == null || !cattle.isArray()
                || cattle.isEmpty() || cattle.size() > 20 || candidate.has("barnId")) throw invalid();
        try {
            LocalDate date = LocalDate.parse(dateText);
            LocalDateTime scheduled = date.atTime(LocalTime.parse(timeText));
            ResolvedTimeline timeline = context.resolveTemporalTimeline();
            if (timeline.ambiguousOrContradictory()) throw invalid();
            List<LocalDateTime> timestamps = timeline.resolvedDateTimes();
            if (timestamps.size() != 1 || !timestamps.getFirst().equals(scheduled)
                    || !scheduled.isAfter(context.anchorNow())) throw invalid();
            Set<LocalDate> dates = timeline.distinctDates();
            if (!date.isAfter(context.anchorNow().toLocalDate()) || dates.size() != 1 || !dates.contains(date)
                    || !sourcePhrase(userText, vaccine) || !sourcePhrase(userText, disease)
                    || !sourcePhrase(userText, dose)) throw invalid();
            Set<UUID> requested = new HashSet<>();
            for (JsonNode id : cattle) {
                if (!id.isTextual() || !context.supportsEntityUuid(id.textValue())
                        || !requested.add(UUID.fromString(id.textValue()))) throw invalid();
            }
            if (assignee != null && (!context.supportsEntityUuid(assignee)
                    || !requested.add(UUID.fromString(assignee)))) throw invalid();
            verifyGroundedEntityIds(context, requested);
            return new ValidatedTypedDraft(choice.toolName(), candidate.deepCopy());
        } catch (DateTimeException | IllegalArgumentException exception) {
            throw invalid();
        }
    }

    private boolean sourcePhrase(String source, String phrase) {
        // Accent-insensitive: a fast typist leaves the accents off a reason the model writes back with them.
        return Pattern.compile("(?iu)(?<![\\p{L}\\p{N}])" + Pattern.quote(fold(phrase))
                + "(?![\\p{L}\\p{N}])").matcher(fold(source)).find();
    }

    private ValidatedTypedDraft validateSalePlan(String userText, AgentActionDraftChoice.ProposeTyped choice, AgentDraftContext context) {
        if (!SALE_INTENT.matcher(userText).find()) throw unsupported();
        if (!context.owner()) throw new AppException(ErrorCode.FORBIDDEN, "Owner role required");
        JsonNode candidate = choice.candidate();
        candidate.fieldNames().forEachRemaining(field -> {
            if (!SALE_PLAN_FIELDS.contains(field)) throw invalid();
        });
        String name = typedText(candidate, "name", 150, true);
        String dateText = typedText(candidate, "expectedSaleDate", 10, true);
        String criteria = typedText(candidate, "selectionCriteria", 2000, false);
        String note = typedText(candidate, "note", 2000, false);
        JsonNode items = candidate.get("items");
        if (items == null || !items.isArray() || items.size() > 20
                || !sourcePhrase(userText, name)
                || criteria != null && !sourcePhrase(userText, criteria)
                || note != null && !sourcePhrase(userText, note)) throw invalid();
        try {
            LocalDate date = LocalDate.parse(dateText);
            ResolvedTimeline timeline = context.resolveTemporalTimeline();
            if (timeline.ambiguousOrContradictory()) throw invalid();
            Set<LocalDate> dates = timeline.distinctDates();
            if (dates.size() != 1 || !dates.contains(date)) throw invalid();
            if (items.isEmpty() && !NO_CATTLE_YET.matcher(userText).find()) throw invalid();
            Set<UUID> requested = new HashSet<>();
            List<JsonNode> itemList = new ArrayList<>();
            for (JsonNode item : items) {
                if (!item.isObject()) throw invalid();
                item.fieldNames().forEachRemaining(field -> {
                    if (!SALE_ITEM_FIELDS.contains(field)) throw invalid();
                });
                String idText = typedText(item, "cattleId", 36, true);
                String status = typedText(item, "preparationStatus", 16, true);
                String itemNote = typedText(item, "note", 2000, false);
                if (!context.supportsEntityUuid(idText) || !requested.add(UUID.fromString(idText))
                        || !("PLANNED".equals(status) || "READY".equals(status))
                        || "READY".equals(status) && !READY_INTENT.matcher(userText).find()
                        || itemNote != null && !sourcePhrase(userText, itemNote)) throw invalid();
                itemList.add(item);
            }
            verifyGroundedSalePlanNumbers(context, requested, itemList);
            verifyGroundedEntityIds(context, requested);
            return new ValidatedTypedDraft(choice.toolName(), candidate.deepCopy());
        } catch (DateTimeException | IllegalArgumentException exception) {
            throw invalid();
        }
    }

    private void verifyGroundedSalePlanNumbers(AgentDraftContext context, Set<UUID> requested, List<JsonNode> itemList) {
        boolean anyNumericField = itemList.stream().anyMatch(item ->
                hasNonNullNode(item, "expectedWeightKg") || hasNonNullNode(item, "expectedPricePerKg"));
        if (!anyNumericField) {
            return;
        }
        // Scope weight/price numbers per cattle segment and separate kg weights from per-kg prices (F2).
        java.util.Map<UUID, String> tagByCattle = new java.util.LinkedHashMap<>();
        java.util.Map<String, UUID> cattleByTag = new java.util.LinkedHashMap<>();
        int index = 0;
        for (UUID cattleId : requested) {
            String tag = encodeAlphaTag(index++);
            tagByCattle.put(cattleId, tag);
            cattleByTag.put(tag, cattleId);
        }
        List<com.smartcattle.core_service.domain.cattle.api.CattleCodeLookup.Candidate> matchedCodes = context.cattleCandidates().stream()
                .filter(c -> tagByCattle.containsKey(c.id()) && c.code() != null && !c.code().isBlank())
                .sorted((a, b) -> Integer.compare(b.code().length(), a.code().length()))
                .toList();

        StringBuilder markedEvidence = new StringBuilder();
        for (TurnEntry turn : context.timelineTurns()) {
            if (turn.text() == null || turn.text().isBlank()) continue;
            if (!markedEvidence.isEmpty()) markedEvidence.append('\n');
            String marked = turn.text();
            for (UUID cattleId : requested) {
                String marker = " @COW" + tagByCattle.get(cattleId) + "COW@ ";
                marked = marked.replaceAll("(?i)" + Pattern.quote(cattleId.toString()), marker);
            }
            for (com.smartcattle.core_service.domain.cattle.api.CattleCodeLookup.Candidate candidate : matchedCodes) {
                String marker = " @COW" + tagByCattle.get(candidate.id()) + "COW@ ";
                Pattern codePattern = Pattern.compile("(?<![\\p{L}0-9-])" + Pattern.quote(candidate.code()) + "(?![\\p{L}0-9-])",
                        Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
                marked = codePattern.matcher(marked).replaceAll(Matcher.quoteReplacement(marker));
            }
            markedEvidence.append(stripNumericNoise(marked, turn.anchorAt(), false, false));
        }

        Pattern markerPattern = Pattern.compile("@COW([A-Z]+)COW@");
        Matcher markerMatcher = markerPattern.matcher(markedEvidence.toString());
        StringBuilder sharedPrefix = new StringBuilder();
        java.util.Map<UUID, StringBuilder> segmentTextByCattle = new java.util.LinkedHashMap<>();
        UUID activeCattle = null;
        int cursor = 0;
        while (markerMatcher.find()) {
            String slice = markedEvidence.substring(cursor, markerMatcher.start());
            if (activeCattle == null) {
                sharedPrefix.append(slice);
            } else {
                segmentTextByCattle.computeIfAbsent(activeCattle, k -> new StringBuilder()).append(' ').append(slice);
            }
            activeCattle = cattleByTag.get(markerMatcher.group(1));
            cursor = markerMatcher.end();
        }
        String tail = markedEvidence.substring(cursor);
        if (activeCattle == null) {
            sharedPrefix.append(tail);
        } else {
            segmentTextByCattle.computeIfAbsent(activeCattle, k -> new StringBuilder()).append(' ').append(tail);
        }

        SaleNumbers sharedNumbers = extractSaleNumbers(sharedPrefix.toString());
        java.util.Map<UUID, SaleNumbers> segmentNumbers = new java.util.LinkedHashMap<>();
        for (UUID cattleId : requested) {
            StringBuilder seg = segmentTextByCattle.get(cattleId);
            segmentNumbers.put(cattleId, extractSaleNumbers(seg == null ? "" : seg.toString()));
        }

        for (JsonNode item : itemList) {
            UUID cattleId = UUID.fromString(typedText(item, "cattleId", 36, true));
            SaleNumbers seg = segmentNumbers.get(cattleId);
            validateSaleNumberField(item.get("expectedWeightKg"), seg.weights(), sharedNumbers.weights());
            validateSaleNumberField(item.get("expectedPricePerKg"), seg.prices(), sharedNumbers.prices());
        }
    }

    private void validateSaleNumberField(JsonNode node, List<BigDecimal> ownedPool, List<BigDecimal> sharedPool) {
        if (node == null || node.isNull()) return;
        if (!node.isNumber()) throw invalid();
        BigDecimal value = node.decimalValue();
        if (value.signum() <= 0 || value.precision() > 12) throw invalid();
        if (!ownedPool.isEmpty()) {
            if (!consumeNumber(ownedPool, value)) throw invalid();
            return;
        }
        if (!consumeNumber(sharedPool, value)) throw invalid();
    }

    private static boolean hasNonNullNode(JsonNode obj, String field) {
        JsonNode child = obj.get(field);
        return child != null && !child.isNull();
    }

    private static String encodeAlphaTag(int index) {
        StringBuilder sb = new StringBuilder();
        int n = index;
        do {
            sb.append((char) ('A' + (n % 26)));
            n = (n / 26) - 1;
        } while (n >= 0);
        return sb.reverse().toString();
    }

    private record SaleNumbers(List<BigDecimal> weights, List<BigDecimal> prices) { }

    private SaleNumbers extractSaleNumbers(String segment) {
        if (segment == null || segment.isBlank()) {
            return new SaleNumbers(new ArrayList<>(), new ArrayList<>());
        }
        StringBuilder masked = new StringBuilder(segment);
        List<BigDecimal> prices = new ArrayList<>();
        // Extract explicit per-kg rate expressions first so e.g. "90000 VND/kg" is never parsed as weight in kg.
        Pattern ratePattern = Pattern.compile(
                "(?<![\\p{L}0-9])(\\d+(?:[.,]\\d+)?)\\s*(?:(k|nghìn|nghin|ngàn|ngan|triệu|tr)\\b\\s*)?(?:đồng|dong|đ|vnd|vnđ|usd)?\\s*(?:/\\s*kg|trên\\s*kg|mỗi\\s*kg|per\\s*kg)(?![\\p{L}0-9])",
                Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
        Matcher rateMatcher = ratePattern.matcher(masked.toString());
        while (rateMatcher.find()) {
            prices.add(scaleSaleNumber(rateMatcher.group(1), rateMatcher.group(2)));
            maskSpan(masked, rateMatcher.start(), rateMatcher.end());
        }

        Pattern priceCuePattern = Pattern.compile(
                "(?:đơn\\s*giá|giá\\s*bán|giá\\s*dự\\s*kiến|mức\\s*giá|giá|unit\\s*price|expected\\s*price|price)\\s*(?:dự\\s*kiến|là|:|=)?\\s*(\\d+(?:[.,]\\d+)?)(?:\\s*(k|nghìn|nghin|ngàn|ngan|triệu|tr)\\b)?(?!\\s*(?:kg|ký|ki-lô-gam|kilogam|kilograms?|cân)\\b)",
                Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
        Matcher priceCueMatcher = priceCuePattern.matcher(masked.toString());
        while (priceCueMatcher.find()) {
            prices.add(scaleSaleNumber(priceCueMatcher.group(1), priceCueMatcher.group(2)));
            maskSpan(masked, priceCueMatcher.start(), priceCueMatcher.end());
        }

        List<BigDecimal> weights = new ArrayList<>();
        Pattern weightUnitPattern = Pattern.compile(
                "(?<![\\p{L}0-9])(\\d+(?:[.,]\\d+)?)\\s*(?:kg|ký|ki-lô-gam|kilogam|kilograms?|cân)\\b(?!\\s*/)",
                Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
        Matcher weightUnitMatcher = weightUnitPattern.matcher(masked.toString());
        while (weightUnitMatcher.find()) {
            weights.add(new BigDecimal(weightUnitMatcher.group(1).replace(',', '.')));
            maskSpan(masked, weightUnitMatcher.start(), weightUnitMatcher.end());
        }

        Pattern weightCuePattern = Pattern.compile(
                "(?:khối\\s*lượng|trọng\\s*lượng|cân\\s*nặng|nặng|expected\\s*weight|weight)\\s*(?:dự\\s*kiến|là|:|=)?\\s*(\\d+(?:[.,]\\d+)?)(?!\\s*(?:đồng|dong|đ|vnd|vnđ|usd|k\\b|nghìn|nghin|ngàn|triệu|/))",
                Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
        Matcher weightCueMatcher = weightCuePattern.matcher(masked.toString());
        while (weightCueMatcher.find()) {
            weights.add(new BigDecimal(weightCueMatcher.group(1).replace(',', '.')));
            maskSpan(masked, weightCueMatcher.start(), weightCueMatcher.end());
        }
        return new SaleNumbers(weights, prices);
    }

    private static BigDecimal scaleSaleNumber(String rawNumber, String multiplierToken) {
        BigDecimal base = new BigDecimal(rawNumber.replace(',', '.'));
        if (multiplierToken == null || multiplierToken.isBlank()) {
            return base;
        }
        String norm = multiplierToken.toLowerCase(Locale.ROOT);
        if (norm.equals("k") || norm.startsWith("ngh")) {
            return base.multiply(BigDecimal.valueOf(1_000));
        }
        if (norm.startsWith("tr")) {
            return base.multiply(BigDecimal.valueOf(1_000_000));
        }
        return base;
    }

    private static void maskSpan(StringBuilder sb, int start, int end) {
        for (int i = start; i < end; i++) {
            sb.setCharAt(i, ' ');
        }
    }

    private boolean consumeNumber(List<BigDecimal> numbers, BigDecimal value) {
        for (int index = 0; index < numbers.size(); index++) {
            if (numbers.get(index).compareTo(value) == 0) {
                numbers.remove(index);
                return true;
            }
        }
        return false;
    }

    private ValidatedTypedDraft validateCareRecord(String userText, AgentActionDraftChoice.ProposeTyped choice, AgentDraftContext context) {
        if (!CARE_RECORD_INTENT.matcher(userText).find()
                || CLINICAL.matcher(userText).find()) throw unsupported();
        JsonNode candidate = choice.candidate();
        candidate.fieldNames().forEachRemaining(field -> {
            if (!CARE_RECORD_FIELDS.contains(field)) throw invalid();
        });
        String barn = typedText(candidate, "barnId", 36, false);
        String cattle = typedText(candidate, "cattleId", 36, false);
        String schedule = typedText(candidate, "scheduleId", 36, false);
        String atText = typedText(candidate, "performedAt", 40, true);
        String content = typedText(candidate, "content", 2000, true);
        String result = typedText(candidate, "result", 2000, true);
        String note = typedText(candidate, "note", 2000, false);
        if ((barn == null) == (cattle == null) || !sourcePhrase(userText, content)
                || !sourcePhrase(userText, result) || note != null && !sourcePhrase(userText, note)) throw invalid();
        try {
            Set<UUID> requested = new HashSet<>();
            if (barn == null) {
                if (!context.supportsSingleCattleUuid(cattle)) throw invalid();
                requested.add(UUID.fromString(cattle));
            } else {
                if (!context.supportsEntityUuid(barn)) throw invalid();
                requested.add(UUID.fromString(barn));
            }
            if (schedule != null) {
                if (!context.supportsEntityUuid(schedule) || !requested.add(UUID.fromString(schedule))) throw invalid();
            }
            verifyGroundedEntityIds(context, requested);
            LocalDateTime at = LocalDateTime.parse(atText);
            ResolvedTimeline timeline = context.resolveTemporalTimeline();
            if (timeline.ambiguousOrContradictory()) throw invalid();
            List<LocalDateTime> dates = timeline.resolvedDateTimes();
            if (dates.size() != 1 || !dates.getFirst().equals(at) || at.isAfter(context.anchorNow())) throw invalid();
            return new ValidatedTypedDraft(choice.toolName(), candidate.deepCopy());
        } catch (DateTimeException | IllegalArgumentException exception) {
            throw invalid();
        }
    }

    private ValidatedTypedDraft validateFeedingLog(String userText, AgentActionDraftChoice.ProposeTyped choice, AgentDraftContext context) {
        if (!FEEDING_LOG_INTENT.matcher(userText).find()) throw unsupported();
        JsonNode candidate = choice.candidate();
        candidate.fieldNames().forEachRemaining(field -> {
            if (!FEEDING_LOG_FIELDS.contains(field)) throw invalid();
        });
        String barn = typedText(candidate, "barnId", 36, false);
        String batch = typedText(candidate, "productionBatchId", 36, false);
        String feed = typedText(candidate, "feedTypeId", 36, true);
        String schedule = typedText(candidate, "scheduleId", 36, false);
        String occurrenceText = typedText(candidate, "occurrenceAt", 40, false);
        String fedText = typedText(candidate, "fedAt", 40, true);
        String note = typedText(candidate, "note", 2000, false);
        JsonNode quantityNode = candidate.get("actualQuantity");
        if ((barn == null) == (batch == null) || (schedule == null) != (occurrenceText == null)
                || quantityNode == null || !quantityNode.isNumber()
                || note != null && !sourcePhrase(userText, note)) throw invalid();
        try {
            Set<UUID> requested = new HashSet<>();
            for (String id : List.of(barn == null ? batch : barn, feed)) {
                if (!context.supportsEntityUuid(id) || !requested.add(UUID.fromString(id))) throw invalid();
            }
            if (schedule != null && (!context.supportsEntityUuid(schedule)
                    || !requested.add(UUID.fromString(schedule)))) throw invalid();
            FeedingEvidence feeding = feedingEvidence(context, barn, batch, feed);
            verifyGroundedEntityIds(context, requested);
            LocalDateTime fedAt = LocalDateTime.parse(fedText);
            LocalDateTime occurrenceAt = occurrenceText == null ? null : LocalDateTime.parse(occurrenceText);
            ResolvedTimeline timeline = context.resolveTemporalTimeline();
            if (timeline.ambiguousOrContradictory()) throw invalid();
            List<LocalDateTime> dates = timeline.resolvedDateTimes();
            if (dates.size() != (occurrenceAt == null ? 1 : 2) || !dates.contains(fedAt)
                    || occurrenceAt != null && !dates.contains(occurrenceAt)
                    || fedAt.isAfter(context.anchorNow()) || occurrenceAt != null && occurrenceAt.isAfter(fedAt)) throw invalid();
            BigDecimal quantity = quantityNode.decimalValue();
            if (quantity.signum() <= 0 || quantity.precision() > 12) throw invalid();
            validateFeedingQuantity(context, feeding, quantity, false, false);
            return new ValidatedTypedDraft(choice.toolName(), candidate.deepCopy());
        } catch (DateTimeException | IllegalArgumentException exception) {
            throw invalid();
        }
    }

    private ValidatedTypedDraft validateVaccinationRecord(String userText,
            AgentActionDraftChoice.ProposeTyped choice, AgentDraftContext context) {
        if (!VACCINATION_RECORD_INTENT.matcher(userText).find()) throw unsupported();
        JsonNode candidate = choice.candidate();
        candidate.fieldNames().forEachRemaining(field -> {
            if (!VACCINATION_RECORD_FIELDS.contains(field)) throw invalid();
        });
        String cattle = typedText(candidate, "cattleId", 36, true);
        String schedule = typedText(candidate, "scheduleId", 36, false);
        String target = typedText(candidate, "targetId", 36, false);
        String vaccine = typedText(candidate, "vaccineName", 150, true);
        String dosage = typedText(candidate, "dosage", 500, true);
        String atText = typedText(candidate, "vaccinatedAt", 40, true);
        String lot = typedText(candidate, "vaccineLot", 200, false);
        String reaction = typedText(candidate, "reaction", 2000, false);
        String note = typedText(candidate, "note", 2000, false);
        if ((schedule == null) != (target == null) || !sourcePhrase(userText, vaccine)
                || !sourcePhrase(userText, dosage) || lot != null && !sourcePhrase(userText, lot)
                || reaction != null && !sourcePhrase(userText, reaction)
                || note != null && !sourcePhrase(userText, note)) throw invalid();
        try {
            Set<UUID> requested = new HashSet<>();
            if (!context.supportsSingleCattleUuid(cattle)) throw invalid();
            requested.add(UUID.fromString(cattle));
            if (schedule != null) {
                if (!context.supportsEntityUuid(schedule) || !context.supportsEntityUuid(target)
                        || !requested.add(UUID.fromString(schedule))
                        || !requested.add(UUID.fromString(target))) throw invalid();
            }
            verifyGroundedEntityIds(context, requested);
            LocalDateTime at = LocalDateTime.parse(atText);
            ResolvedTimeline timeline = context.resolveTemporalTimeline();
            if (timeline.ambiguousOrContradictory()) throw invalid();
            List<LocalDateTime> dates = timeline.resolvedDateTimes();
            if (dates.size() != 1 || !dates.getFirst().equals(at) || at.isAfter(context.anchorNow())) throw invalid();
            return new ValidatedTypedDraft(choice.toolName(), candidate.deepCopy());
        } catch (DateTimeException | IllegalArgumentException exception) {
            throw invalid();
        }
    }

    private Integer typedDuration(JsonNode body) {
        JsonNode value=body.get("durationMinutes");
        if(value==null || !value.isIntegralNumber() || !value.canConvertToInt()) throw invalid();
        return value.intValue();
    }

    private void verifyGroundedEntityIds(AgentDraftContext context, Collection<UUID> requested) {
        List<AgentDraftContext.TurnEntry> turns = context.timelineTurns();
        if (!turns.isEmpty()) {
            Set<UUID> latestIds = extractUuids(turns.getLast().text());
            // When a follow-up turn supplies explicit entity UUIDs (replacement/correction), require those rather than stale rejected turn UUIDs.
            if (!latestIds.isEmpty()) {
                if (!requested.containsAll(latestIds)) throw invalid();
                return;
            }
        }
        Set<UUID> sourceIds = extractUuids(context.combinedEvidenceText());
        if (!requested.containsAll(sourceIds)) throw invalid();
    }

    private Set<UUID> extractUuids(String text) {
        Set<UUID> ids = new HashSet<>();
        if (text == null || text.isBlank()) return ids;
        Matcher matcher = UUID_TEXT.matcher(text);
        while (matcher.find()) ids.add(UUID.fromString(matcher.group()));
        return ids;
    }

    private void verifyCattleCodeInEvidence(String evidence, String cattleCode) {
        String stripped = identityEvidenceText(evidence);
        Pattern exactCode = Pattern.compile("(?<![A-Za-z0-9_-])" + Pattern.quote(cattleCode)
                + "(?![A-Za-z0-9_-])");
        if (!exactCode.matcher(stripped).find()) throw invalid();
        Pattern negated = Pattern.compile(
                "(?iu)(?:không\\s+phải|không\\s+chọn|đừng\\s+(?:dùng|chọn)|bỏ\\s+qua|trừ|not|except|don't\\s+use)\\s+(?:con\\s+|bò\\s+)?"
                        + Pattern.quote(cattleCode) + "(?![A-Za-z0-9_-])");
        if (negated.matcher(stripped).find()) throw invalid();
    }

    private String resolveRoutineTask(AgentDraftContext context) {
        String resolved = null;
        for (TurnEntry turn : context.timelineTurns()) {
            String t = turn.text();
            if (t == null || t.isBlank()) continue;
            Matcher m = ROUTINE.matcher(t);
            if (!m.find()) continue;
            String found = m.group();
            if (m.find()) throw invalid();
            if (resolved == null || AgentDraftContext.hasCorrectionCue(t) || resolved.equalsIgnoreCase(found)) {
                resolved = found;
            } else {
                throw invalid();
            }
        }
        if (resolved == null) throw unsupported();
        return resolved;
    }

    private Priority resolveSourcePriority(AgentDraftContext context) {
        Priority current = null;
        for (TurnEntry turn : context.timelineTurns()) {
            String t = identityEvidenceText(turn.text() == null ? "" : turn.text());
            boolean urgent = URGENT_PRIORITY.matcher(t).find();
            boolean high = HIGH_PRIORITY.matcher(t).find();
            boolean low = LOW_PRIORITY.matcher(t).find();
            int count = (urgent ? 1 : 0) + (high ? 1 : 0) + (low ? 1 : 0);
            if (count > 1) throw invalid();
            if (count == 0) continue;
            Priority found = urgent ? Priority.URGENT : (high ? Priority.HIGH : Priority.LOW);
            if (current == null || AgentDraftContext.hasCorrectionCue(turn.text()) || current == found) {
                current = found;
            } else {
                throw invalid();
            }
        }
        return current == null ? Priority.NORMAL : current;
    }

    private void resolveGroundedDuration(AgentDraftContext context, Integer candidateMinutes) {
        if (candidateMinutes == null || candidateMinutes < 1 || candidateMinutes > 1440) throw invalid();
        Integer resolved = null;
        for (TurnEntry turn : context.timelineTurns()) {
            String t = turn.text();
            if (t == null || t.isBlank()) continue;
            Matcher m = DURATION_TEXT.matcher(t);
            if (!m.find()) continue;
            int found = Integer.parseInt(m.group(1));
            if (m.find()) throw invalid();
            if (resolved == null || AgentDraftContext.hasCorrectionCue(t) || resolved == found) {
                resolved = found;
            } else {
                throw invalid();
            }
        }
        if (resolved == null || resolved.intValue() != candidateMinutes.intValue()) throw invalid();
    }

    private BigDecimal resolveGroundedDecimal(
            AgentDraftContext context,
            Pattern tokenPattern,
            boolean stripNumericMetadata,
            boolean stripDuration,
            boolean stripOnce,
            boolean positive) {
        BigDecimal resolved = null;
        for (TurnEntry turn : context.timelineTurns()) {
            String raw = turn.text();
            if (raw == null || raw.isBlank()) continue;
            String haystack = stripNumericMetadata
                    ? stripNumericNoise(raw, turn.anchorAt(), stripDuration, stripOnce)
                    : raw;
            Matcher matcher = tokenPattern.matcher(haystack);
            if (!matcher.find()) continue;
            String captured = matcher.groupCount() >= 1 ? matcher.group(1) : matcher.group();
            BigDecimal found = new BigDecimal(captured.replace(',', '.'));
            if (matcher.find()) throw invalid();
            if (resolved == null || AgentDraftContext.hasCorrectionCue(raw) || resolved.compareTo(found) == 0) {
                resolved = found;
            } else {
                throw invalid();
            }
        }
        if (resolved == null || positive && resolved.signum() <= 0) throw invalid();
        return resolved;
    }

    private String stripForNumericEvidence(AgentDraftContext context) {
        StringBuilder sb = new StringBuilder();
        for (TurnEntry turn : context.timelineTurns()) {
            if (turn.text() == null || turn.text().isBlank()) continue;
            if (!sb.isEmpty()) sb.append('\n');
            sb.append(stripNumericNoise(turn.text(), turn.anchorAt(), false, false));
        }
        return sb.toString();
    }

    private String stripNumericNoise(String turnText, LocalDateTime anchorAt, boolean stripDuration, boolean stripOnce) {
        String evidence = AgentRelativeTimeParser.stripDateTimeMentions(turnText, anchorAt);
        evidence = UUID_TEXT.matcher(evidence).replaceAll(" ");
        evidence = ISO_DATE.matcher(VIETNAMESE_DATE.matcher(evidence).replaceAll(" ")).replaceAll(" ");
        evidence = TIME_TEXT.matcher(evidence).replaceAll(" ");
        if (stripDuration) {
            evidence = DURATION_TEXT.matcher(evidence).replaceAll(" ");
        }
        if (stripOnce) {
            evidence = ONCE_INTENT.matcher(evidence).replaceAll(" ");
        }
        return evidence;
    }

    private String typedText(JsonNode body, String field, int limit, boolean required) {
        JsonNode value = body.get(field);
        if (value == null || value.isNull()) {
            if (required) throw invalid();
            return null;
        }
        if (!value.isTextual() || value.textValue().isBlank() || value.textValue().length() > limit) throw invalid();
        return value.textValue().trim();
    }

    static String identityEvidenceText(String source) {
        String withoutSchedules = VIETNAMESE.matcher(ISO.matcher(source).replaceAll(" ")).replaceAll(" ");
        return VIETNAMESE_DATE.matcher(ISO_DATE.matcher(withoutSchedules).replaceAll(" ")).replaceAll(" ");
    }

    private static Rejected invalid() {
        return new Rejected(Kind.CLARIFICATION);
    }

    private static Rejected missing(MissingField field) {
        return new Rejected(Kind.CLARIFICATION, field);
    }

    private static Rejected unsupported() {
        return new Rejected(Kind.UNSUPPORTED);
    }

    public enum Kind { CLARIFICATION, UNSUPPORTED }

    public static final class Rejected extends AppException {
        private final Kind kind;
        private final MissingField missingField;

        Rejected(Kind kind) {
            this(kind, null);
        }

        private Rejected(Kind kind, MissingField missingField) {
            super(ErrorCode.INVALID_INPUT, "Cannot safely draft this action");
            this.kind = kind;
            this.missingField = missingField;
        }

        public Kind kind() { return kind; }
        MissingField missingField() { return missingField; }
    }

    public record ValidatedDraft(String cattleCode, String taskContent,
                                 LocalDateTime scheduledAt, Priority priority, Integer durationMinutes) { }

    public record ValidatedTypedDraft(String toolName, JsonNode candidate) { }
}
