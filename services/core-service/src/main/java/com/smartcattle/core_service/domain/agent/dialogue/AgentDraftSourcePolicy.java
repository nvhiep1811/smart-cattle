package com.smartcattle.core_service.domain.agent.dialogue;

import com.smartcattle.core_service.domain.agent.planning.AgentActionDraftChoice;

import com.smartcattle.core_service.domain.business_tool.api.CattleActionPayloads;

import com.fasterxml.jackson.databind.JsonNode;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.operations.care.CareDtos.Priority;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.DateTimeException;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.math.BigDecimal;
import java.util.ArrayList;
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
    private static final Pattern EXPLICIT_FINISH = Pattern.compile("(?<![\\p{L}\\p{N}_])(?:kết\\s+thúc|hoàn\\s+tất|xong|finish(?:es)?|end(?:s)?|busy\\s*until)\\s*(?:lúc|at)?\\s*[:=]?\\s*$",Pattern.CASE_INSENSITIVE|Pattern.UNICODE_CASE);
    private static final Pattern RANGE_FINISH = Pattern.compile("(?<![\\p{L}\\p{N}_])(?:đến|until|to)\\s*(?:lúc|at)?\\s*[:=]?\\s*$",Pattern.CASE_INSENSITIVE|Pattern.UNICODE_CASE);
    private static final Pattern DEADLINE_LABEL = Pattern.compile("hạn|deadline|due",Pattern.CASE_INSENSITIVE|Pattern.UNICODE_CASE);
    private static final DateTimeFormatter VIETNAMESE_FORMAT = DateTimeFormatter.ofPattern("dd/MM/uuuu HH:mm")
            .withResolverStyle(ResolverStyle.STRICT);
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
    private static final Pattern RELATIVE_DATE = Pattern.compile(
            "hôm nay|ngày mai|ngày mốt|hôm qua|tuần tới|tuần sau|tháng tới|tháng sau|"
                    + "\\b(?:today|tomorrow|yesterday|next\\s+(?:week|month))\\b",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern ROUTINE = Pattern.compile(
            "vệ sinh(?:\\s+chuồng)?|kiểm tra chuồng|chăm sóc|\\bclean(?:\\s+barn)?\\b|"
                    + "\\binspect(?:\\s+barn)?\\b|\\bcare\\b",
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
    private static final Pattern CARE_RECORD_INTENT = Pattern.compile("ghi nhận chăm sóc|care record",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern FEEDING_LOG_INTENT = Pattern.compile("ghi nhận cho ăn|feeding log",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern VACCINATION_RECORD_INTENT = Pattern.compile("ghi nhận tiêm phòng|vaccination record",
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
    private static final Pattern DURATION_TEXT = Pattern.compile("(?iu)(?<![\\p{L}\\p{N}.,])([0-9]{1,4})\\s*(?:phút|minutes?|mins?)(?![\\p{L}\\p{N}])");
    private static final Pattern FEEDING_INTENT = Pattern.compile("cho ăn|\\bfeed(?:ing)?\\b",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern ONCE_INTENT = Pattern.compile("một lần|1 lần|\\bonce\\b",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern DAILY_INTENT = Pattern.compile("hằng ngày|hàng ngày|mỗi ngày|\\bdaily\\b",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern VACCINATION_INTENT = Pattern.compile("tiêm phòng|vắc[ -]?xin|\\bvaccin(?:e|ation)\\b",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern URGENT_PRIORITY = Pattern.compile("khẩn cấp|\\burgent\\b", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern HIGH_PRIORITY = Pattern.compile("ưu tiên cao|\\bhigh priority\\b", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern LOW_PRIORITY = Pattern.compile("ưu tiên thấp|\\blow priority\\b", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private final OperationsClock clock;

    // Actual observations may include seconds; never accept a truncated prefix of their timestamp.
    private static final Pattern ACTUAL_ISO = Pattern.compile("(?<![0-9])([0-9]{4}-[0-9]{2}-[0-9]{2})[ T]([0-9]{2}:[0-9]{2}(?::[0-9]{2})?)(?![0-9:.+Z-])");
    private static final Pattern ACTUAL_ISO_DATE = Pattern.compile("(?<![A-Za-z0-9])[0-9]{4}-[0-9]{2}-[0-9]{2}(?=T|[^A-Za-z0-9]|$)");
    private static final Pattern ACTUAL_VIETNAMESE = Pattern.compile("(?iu)(?<![0-9])([0-9]{2}/[0-9]{2}/[0-9]{4})\\s+(?:lúc\\s+)?([0-9]{2}:[0-9]{2}(?::[0-9]{2})?)(?![0-9:.+Z-])");
    private static final DateTimeFormatter ACTUAL_VIETNAMESE_FORMAT = DateTimeFormatter.ofPattern("dd/MM/uuuu HH:mm[:ss]")
            .withResolverStyle(ResolverStyle.STRICT);

    public ValidatedDraft validate(String userText, AgentActionDraftChoice.Propose choice) {
        if (userText == null || userText.isBlank() || userText.length() > 2000 || choice == null
                || choice.cattleCode() == null || choice.cattleCode().isBlank()
                || choice.cattleCode().length() > 80 || choice.taskContent() == null
                || choice.taskContent().isBlank() || choice.taskContent().strip().length() > 2000
                || choice.taskContent().indexOf('\0') >= 0 || choice.scheduledAt() == null) throw invalid();
        if (CLINICAL.matcher(userText).find() || CLINICAL.matcher(choice.taskContent()).find()
                || BARN_WIDE.matcher(userText).find()
                || OTHER_MUTATION.matcher(userText).find() || OTHER_MUTATION.matcher(choice.taskContent()).find()
                || !ROUTINE.matcher(choice.taskContent()).find()) throw unsupported();
        Matcher routine = ROUTINE.matcher(userText);
        if (!routine.find()) throw unsupported();
        String taskContent = routine.group();
        if (routine.find()) throw invalid();
        if (RELATIVE_DATE.matcher(userText).find()) throw invalid();
        Pattern exactCode = Pattern.compile("(?<![A-Za-z0-9_-])" + Pattern.quote(choice.cattleCode())
                + "(?![A-Za-z0-9_-])");
        if (!exactCode.matcher(identityEvidenceText(userText)).find()) throw invalid();

        List<LocalDateTime> dates = new ArrayList<>();
        try {
            if (ISO_DATE.matcher(userText).results().count()
                    + VIETNAMESE_DATE.matcher(userText).results().count() != 1) throw invalid();
            collect(ISO.matcher(userText), dates, false);
            collect(VIETNAMESE.matcher(userText), dates, true);
            if (dates.size() != 1) throw invalid();
            LocalDateTime fromModel = LocalDateTime.parse(choice.scheduledAt(), DateTimeFormatter.ISO_LOCAL_DATE_TIME);
            if (!dates.getFirst().equals(fromModel) || !fromModel.isAfter(clock.now())) throw invalid();
            if (choice.priority() != null) Priority.valueOf(choice.priority().toUpperCase(Locale.ROOT));
            Priority priority = sourcePriority(userText);
            String safeTask = taskContent.substring(0, 1).toUpperCase(Locale.ROOT) + taskContent.substring(1);
            groundedDuration(userText, choice.durationMinutes());
            return new ValidatedDraft(choice.cattleCode(), safeTask, fromModel, priority, choice.durationMinutes());
        } catch (DateTimeException | IllegalArgumentException exception) {
            throw invalid();
        }
    }

    public ValidatedTypedDraft validateTyped(String userText, AgentActionDraftChoice.ProposeTyped choice) {
        if (choice == null) throw unsupported();
        if (userText == null || userText.isBlank() || userText.length() > 2000
                || userText.indexOf('\0') >= 0 || choice.candidate() == null
                || !choice.candidate().isObject()) throw invalid();
        if ("feeding_schedule.create".equals(choice.toolName())) return validateFeeding(userText, choice);
        if ("vaccination_schedule.create".equals(choice.toolName())) return validateVaccination(userText, choice);
        if ("sale_plan.create".equals(choice.toolName())) return validateSalePlan(userText, choice);
        if ("care_record.create".equals(choice.toolName())) return validateCareRecord(userText, choice);
        if ("feeding_log.create".equals(choice.toolName())) return validateFeedingLog(userText, choice);
        if ("vaccination_record.create".equals(choice.toolName())) return validateVaccinationRecord(userText, choice);
        if (CattleActionPayloads.supports(choice.toolName())) return validateCattleActual(userText, choice);
        if (!"work_task.create".equals(choice.toolName())) throw unsupported();
        if (UNSAFE_WORK_ACTION.matcher(userText).find()) throw unsupported();
        JsonNode candidate = choice.candidate();
        candidate.fieldNames().forEachRemaining(field -> {
            if (!WORK_TASK_FIELDS.contains(field)) throw invalid();
        });
        String title = typedText(candidate, "title", 150, true);
        String description = typedText(candidate, "description", 2000, false);
        String assigned = typedText(candidate, "assignedMembershipId", 36, true);
        String startText = typedText(candidate, "scheduledAt", 40, true);
        String dueText = typedText(candidate, "dueAt", 40, true);
        String busyText = typedText(candidate, "busyUntil", 40, true);
        String priorityText = typedText(candidate, "priority", 16, true);
        if (RELATIVE_DATE.matcher(userText).find()
                || !userText.toLowerCase(Locale.ROOT).contains(title.toLowerCase(Locale.ROOT))
                || description != null && !userText.toLowerCase(Locale.ROOT)
                        .contains(description.toLowerCase(Locale.ROOT))) throw invalid();
        try {
            UUID membership = UUID.fromString(assigned);
            if (!membership.toString().equalsIgnoreCase(assigned)
                    || !userText.toLowerCase(Locale.ROOT).contains(assigned.toLowerCase(Locale.ROOT))) throw invalid();
            LocalDateTime start = LocalDateTime.parse(startText);
            LocalDateTime due = LocalDateTime.parse(dueText);
            LocalDateTime busy = LocalDateTime.parse(busyText);
            if (!busy.isAfter(start) || Duration.between(start,busy).compareTo(Duration.ofDays(1))>0) throw invalid();
            if (!start.isAfter(clock.now()) || due.isBefore(start)
                    || Priority.valueOf(priorityText) != sourcePriority(userText)) throw invalid();
            List<LocalDateTime> dates = new ArrayList<>();
            long dateCount=ISO_DATE.matcher(userText).results().count()+VIETNAMESE_DATE.matcher(userText).results().count();
            if(dateCount!=3 && !(busy.equals(due) && dateCount==2))throw invalid();
            collect(ISO.matcher(userText), dates, false);
            collect(VIETNAMESE.matcher(userText), dates, true);
            if (dates.size()!=dateCount || !dates.contains(start) || !dates.contains(due) || !dates.contains(busy)
                    || !groundedFinish(userText,busy,ISO.matcher(userText),false)
                    && !groundedFinish(userText,busy,VIETNAMESE.matcher(userText),true)) throw invalid();
            return new ValidatedTypedDraft(choice.toolName(), candidate.deepCopy());
        } catch (DateTimeException | IllegalArgumentException exception) {
            throw invalid();
        }
    }

    private ValidatedTypedDraft validateCattleActual(String text, AgentActionDraftChoice.ProposeTyped choice) {
        boolean movement = "cattle_movement.create".equals(choice.toolName());
        Pattern intent = Pattern.compile(movement ? "chuyển (?:chuồng|bò)|điều chuyển|\\b(?:move|transfer)\\b"
                : "ghi (?:nhận )?cân|cân nặng|\\b(?:record weight|weigh(?:ed|ing)?)\\b", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
        if (!intent.matcher(text).find() || RELATIVE_DATE.matcher(text).find() || CLINICAL.matcher(text).find()
                || UNSAFE_WORK_ACTION.matcher(text).find()
                || Pattern.compile("bán|xuất bán|\\b(?:sell|sale|feeding|vaccination)\\b", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE).matcher(text).find()) throw unsupported();
        JsonNode candidate = choice.candidate();
        Set<String> fields = movement ? Set.of("cattleId", "toBarnId", "movedAt", "reason")
                : Set.of("cattleId", "measuredAt", "weightKg", "note");
        candidate.fieldNames().forEachRemaining(field -> { if (!fields.contains(field)) throw invalid(); });
        try {
            Set<UUID> requested = new HashSet<>();
            String cattle = typedText(candidate, "cattleId", 36, true);
            if (!sourceUuid(text, cattle)) throw invalid();
            requested.add(UUID.fromString(cattle));
            if (movement) {
                String barn = typedText(candidate, "toBarnId", 36, true);
                String reason = typedText(candidate, "reason", 1000, true);
                if (!sourceUuid(text, barn) || !requested.add(UUID.fromString(barn)) || !sourcePhrase(text, reason)) throw invalid();
            } else {
                if (!candidate.path("weightKg").isNumber()) throw invalid();
                BigDecimal weight = candidate.path("weightKg").decimalValue();
                Matcher kilograms = Pattern.compile("(?iu)(?<![\\p{L}\\p{N}.,+\\-−])([+-]?[0-9]+(?:[.,][0-9]+)?)\\s*kg(?![\\p{L}\\p{N}])").matcher(text);
                if (!kilograms.find() || new BigDecimal(kilograms.group(1).replace(',', '.')).compareTo(weight) != 0 || kilograms.find()) throw invalid();
                String note = typedText(candidate, "note", 1000, false);
                if (note != null && !sourcePhrase(text, note)) throw invalid();
            }
            Set<UUID> supplied = new HashSet<>();
            Matcher ids = UUID_TEXT.matcher(text);
            while (ids.find()) supplied.add(UUID.fromString(ids.group()));
            if (!supplied.equals(requested)) throw invalid();
            LocalDateTime at = LocalDateTime.parse(typedText(candidate, movement ? "movedAt" : "measuredAt", 40, true));
            List<LocalDateTime> dates = new ArrayList<>();
            if (ACTUAL_ISO_DATE.matcher(text).results().count() + VIETNAMESE_DATE.matcher(text).results().count() != 1) throw invalid();
            Matcher iso = ACTUAL_ISO.matcher(text);
            while (iso.find()) dates.add(LocalDateTime.parse(iso.group(1) + "T" + iso.group(2)));
            Matcher vietnamese = ACTUAL_VIETNAMESE.matcher(text);
            while (vietnamese.find()) dates.add(LocalDateTime.parse(vietnamese.group(1) + " " + vietnamese.group(2), ACTUAL_VIETNAMESE_FORMAT));
            if (dates.size() != 1 || !dates.getFirst().equals(at) || at.isAfter(clock.now())) throw invalid();
            return new ValidatedTypedDraft(choice.toolName(), candidate.deepCopy());
        } catch (DateTimeException | IllegalArgumentException invalidValue) { throw invalid(); }
    }

    private ValidatedTypedDraft validateFeeding(String userText, AgentActionDraftChoice.ProposeTyped choice) {
        if (UNSAFE_WORK_ACTION.matcher(userText).find() || !FEEDING_INTENT.matcher(userText).find()) throw unsupported();
        JsonNode candidate = choice.candidate();
        groundedDuration(userText, typedDuration(candidate));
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
        if ((barn == null) == (batch == null) || quantityNode == null || !quantityNode.isNumber()
                || RELATIVE_DATE.matcher(userText).find()) throw invalid();
        try {
            String scope = barn == null ? batch : barn;
            if (!sourceUuid(userText, scope) || !sourceUuid(userText, feed)
                    || assignee != null && !sourceUuid(userText, assignee)) throw invalid();
            LocalDate start = LocalDate.parse(startText);
            LocalDate end = LocalDate.parse(endText);
            LocalTime time = LocalTime.parse(timeText);
            if (!start.atTime(time).isAfter(clock.now()) || end.isBefore(start)) throw invalid();
            boolean once = "ONCE".equals(frequency);
            boolean daily = "DAILY".equals(frequency);
            if (!once && !daily || once && !start.equals(end)
                    || once && !ONCE_INTENT.matcher(userText).find()
                    || daily && !DAILY_INTENT.matcher(userText).find()) throw invalid();
            List<LocalDateTime> timestampEvidence = new ArrayList<>();
            collect(ISO.matcher(userText), timestampEvidence, false);
            collect(VIETNAMESE.matcher(userText), timestampEvidence, true);
            if (timestampEvidence.size() != 1 || !timestampEvidence.getFirst().equals(start.atTime(time))) throw invalid();
            List<LocalDate> dateEvidence = new ArrayList<>();
            ISO_DATE.matcher(userText).results().forEach(match -> dateEvidence.add(LocalDate.parse(match.group())));
            VIETNAMESE_DATE.matcher(userText).results().forEach(match -> dateEvidence.add(
                    LocalDate.parse(match.group(), DateTimeFormatter.ofPattern("dd/MM/uuuu")
                            .withResolverStyle(ResolverStyle.STRICT))));
            if (dateEvidence.size() != (once ? 1 : 2) || !dateEvidence.contains(start)
                    || !dateEvidence.contains(end)) throw invalid();
            BigDecimal quantity = quantityNode.decimalValue();
            if (quantity.signum() <= 0 || quantity.precision() > 12) throw invalid();
            String evidence = UUID_TEXT.matcher(userText).replaceAll(" ");
            evidence = ISO_DATE.matcher(VIETNAMESE_DATE.matcher(evidence).replaceAll(" ")).replaceAll(" ");
            evidence = TIME_TEXT.matcher(evidence).replaceAll(" ");
            evidence = DURATION_TEXT.matcher(evidence).replaceAll(" ");
            if (once) evidence = ONCE_INTENT.matcher(evidence).replaceAll(" ");
            List<BigDecimal> numbers = new ArrayList<>();
            Matcher numeric = NUMBER_TEXT.matcher(evidence);
            while (numeric.find()) numbers.add(new BigDecimal(numeric.group().replace(',', '.')));
            if (numbers.size() != 1 || numbers.getFirst().compareTo(quantity) != 0) throw invalid();
            return new ValidatedTypedDraft(choice.toolName(), candidate.deepCopy());
        } catch (DateTimeException | IllegalArgumentException exception) {
            throw invalid();
        }
    }

    private boolean sourceUuid(String source, String value) {
        UUID id = UUID.fromString(value);
        return id.toString().equalsIgnoreCase(value)
                && Pattern.compile("(?i)(?<![A-Za-z0-9_-])" + Pattern.quote(value) + "(?![A-Za-z0-9_-])")
                .matcher(source).find();
    }

    private ValidatedTypedDraft validateVaccination(String userText, AgentActionDraftChoice.ProposeTyped choice) {
        if (UNSAFE_WORK_ACTION.matcher(userText).find() || !VACCINATION_INTENT.matcher(userText).find()
                || RELATIVE_DATE.matcher(userText).find()) throw unsupported();
        JsonNode candidate = choice.candidate();
        groundedDuration(userText, typedDuration(candidate));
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
            LocalDateTime scheduled=date.atTime(LocalTime.parse(timeText));
            List<LocalDateTime> timestamps=new ArrayList<>();
            collect(ISO.matcher(userText),timestamps,false);
            collect(VIETNAMESE.matcher(userText),timestamps,true);
            if(timestamps.size()!=1 || !timestamps.getFirst().equals(scheduled) || !scheduled.isAfter(clock.now())) throw invalid();
            List<LocalDate> dates = new ArrayList<>();
            ISO_DATE.matcher(userText).results().forEach(match -> dates.add(LocalDate.parse(match.group())));
            VIETNAMESE_DATE.matcher(userText).results().forEach(match -> dates.add(LocalDate.parse(
                    match.group(), DateTimeFormatter.ofPattern("dd/MM/uuuu")
                            .withResolverStyle(ResolverStyle.STRICT))));
            if (!date.isAfter(clock.now().toLocalDate()) || dates.size() != 1 || !dates.getFirst().equals(date)
                    || !sourcePhrase(userText, vaccine) || !sourcePhrase(userText, disease)
                    || !sourcePhrase(userText, dose)) throw invalid();
            Set<UUID> requested = new HashSet<>();
            for (JsonNode id : cattle) {
                if (!id.isTextual() || !sourceUuid(userText, id.textValue())
                        || !requested.add(UUID.fromString(id.textValue()))) throw invalid();
            }
            if (assignee != null && (!sourceUuid(userText, assignee)
                    || !requested.add(UUID.fromString(assignee)))) throw invalid();
            Set<UUID> sourceIds = new HashSet<>();
            Matcher ids = UUID_TEXT.matcher(userText);
            while (ids.find()) sourceIds.add(UUID.fromString(ids.group()));
            if (!sourceIds.equals(requested)) throw invalid();
            return new ValidatedTypedDraft(choice.toolName(), candidate.deepCopy());
        } catch (DateTimeException | IllegalArgumentException exception) {
            throw invalid();
        }
    }

    private boolean sourcePhrase(String source, String phrase) {
        return Pattern.compile("(?iu)(?<![\\p{L}\\p{N}])" + Pattern.quote(phrase)
                + "(?![\\p{L}\\p{N}])").matcher(source).find();
    }

    private ValidatedTypedDraft validateSalePlan(String userText, AgentActionDraftChoice.ProposeTyped choice) {
        if (!SALE_INTENT.matcher(userText).find() || RELATIVE_DATE.matcher(userText).find()) throw unsupported();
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
            List<LocalDate> dates = new ArrayList<>();
            ISO_DATE.matcher(userText).results().forEach(match -> dates.add(LocalDate.parse(match.group())));
            VIETNAMESE_DATE.matcher(userText).results().forEach(match -> dates.add(LocalDate.parse(
                    match.group(), DateTimeFormatter.ofPattern("dd/MM/uuuu")
                            .withResolverStyle(ResolverStyle.STRICT))));
            if (dates.size() != 1 || !dates.getFirst().equals(date)) throw invalid();
            if (items.isEmpty() && !NO_CATTLE_YET.matcher(userText).find()) throw invalid();
            Set<UUID> requested = new HashSet<>();
            String numericEvidence = UUID_TEXT.matcher(userText).replaceAll(" ");
            numericEvidence = ISO_DATE.matcher(VIETNAMESE_DATE.matcher(numericEvidence).replaceAll(" "))
                    .replaceAll(" ");
            List<BigDecimal> numbers = new ArrayList<>();
            Matcher numeric = NUMBER_TEXT.matcher(numericEvidence);
            while (numeric.find()) numbers.add(new BigDecimal(numeric.group().replace(',', '.')));
            for (JsonNode item : items) {
                if (!item.isObject()) throw invalid();
                item.fieldNames().forEachRemaining(field -> {
                    if (!SALE_ITEM_FIELDS.contains(field)) throw invalid();
                });
                String idText = typedText(item, "cattleId", 36, true);
                String status = typedText(item, "preparationStatus", 16, true);
                String itemNote = typedText(item, "note", 2000, false);
                if (!sourceUuid(userText, idText) || !requested.add(UUID.fromString(idText))
                        || !("PLANNED".equals(status) || "READY".equals(status))
                        || "READY".equals(status) && !READY_INTENT.matcher(userText).find()
                        || itemNote != null && !sourcePhrase(userText, itemNote)) throw invalid();
                for (String field : List.of("expectedWeightKg", "expectedPricePerKg")) {
                    JsonNode value = item.get(field);
                    if (value != null && !value.isNull()) {
                        if (!value.isNumber() || !consumeNumber(numbers, value.decimalValue())) throw invalid();
                    }
                }
            }
            Set<UUID> sourceIds = new HashSet<>();
            Matcher ids = UUID_TEXT.matcher(userText);
            while (ids.find()) sourceIds.add(UUID.fromString(ids.group()));
            if (!requested.equals(sourceIds)) throw invalid();
            return new ValidatedTypedDraft(choice.toolName(), candidate.deepCopy());
        } catch (DateTimeException | IllegalArgumentException exception) {
            throw invalid();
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

    private ValidatedTypedDraft validateCareRecord(String userText, AgentActionDraftChoice.ProposeTyped choice) {
        if (!CARE_RECORD_INTENT.matcher(userText).find() || RELATIVE_DATE.matcher(userText).find()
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
            for (String id : List.of(barn == null ? cattle : barn)) {
                if (!sourceUuid(userText, id)) throw invalid();
                requested.add(UUID.fromString(id));
            }
            if (schedule != null) {
                if (!sourceUuid(userText, schedule) || !requested.add(UUID.fromString(schedule))) throw invalid();
            }
            Set<UUID> sourceIds = new HashSet<>();
            Matcher ids = UUID_TEXT.matcher(userText);
            while (ids.find()) sourceIds.add(UUID.fromString(ids.group()));
            if (!sourceIds.equals(requested)) throw invalid();
            LocalDateTime at = LocalDateTime.parse(atText);
            List<LocalDateTime> dates = new ArrayList<>();
            collect(ISO.matcher(userText), dates, false);
            collect(VIETNAMESE.matcher(userText), dates, true);
            if (dates.size() != 1 || !dates.getFirst().equals(at) || at.isAfter(clock.now())) throw invalid();
            return new ValidatedTypedDraft(choice.toolName(), candidate.deepCopy());
        } catch (DateTimeException | IllegalArgumentException exception) {
            throw invalid();
        }
    }

    private ValidatedTypedDraft validateFeedingLog(String userText, AgentActionDraftChoice.ProposeTyped choice) {
        if (!FEEDING_LOG_INTENT.matcher(userText).find() || RELATIVE_DATE.matcher(userText).find()) throw unsupported();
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
                if (!sourceUuid(userText, id) || !requested.add(UUID.fromString(id))) throw invalid();
            }
            if (schedule != null && (!sourceUuid(userText, schedule)
                    || !requested.add(UUID.fromString(schedule)))) throw invalid();
            Set<UUID> sourceIds = new HashSet<>();
            Matcher ids = UUID_TEXT.matcher(userText);
            while (ids.find()) sourceIds.add(UUID.fromString(ids.group()));
            if (!sourceIds.equals(requested)) throw invalid();
            LocalDateTime fedAt = LocalDateTime.parse(fedText);
            LocalDateTime occurrenceAt = occurrenceText == null ? null : LocalDateTime.parse(occurrenceText);
            List<LocalDateTime> dates = new ArrayList<>();
            collect(ISO.matcher(userText), dates, false);
            collect(VIETNAMESE.matcher(userText), dates, true);
            if (dates.size() != (occurrenceAt == null ? 1 : 2) || !dates.contains(fedAt)
                    || occurrenceAt != null && !dates.contains(occurrenceAt)
                    || fedAt.isAfter(clock.now()) || occurrenceAt != null && occurrenceAt.isAfter(fedAt)) throw invalid();
            BigDecimal quantity = quantityNode.decimalValue();
            if (quantity.signum() <= 0 || quantity.precision() > 12) throw invalid();
            String evidence = UUID_TEXT.matcher(userText).replaceAll(" ");
            evidence = ISO_DATE.matcher(VIETNAMESE_DATE.matcher(evidence).replaceAll(" ")).replaceAll(" ");
            evidence = TIME_TEXT.matcher(evidence).replaceAll(" ");
            List<BigDecimal> numbers = new ArrayList<>();
            Matcher numeric = NUMBER_TEXT.matcher(evidence);
            while (numeric.find()) numbers.add(new BigDecimal(numeric.group().replace(',', '.')));
            if (numbers.size() != 1 || numbers.getFirst().compareTo(quantity) != 0) throw invalid();
            return new ValidatedTypedDraft(choice.toolName(), candidate.deepCopy());
        } catch (DateTimeException | IllegalArgumentException exception) {
            throw invalid();
        }
    }

    private ValidatedTypedDraft validateVaccinationRecord(String userText,
            AgentActionDraftChoice.ProposeTyped choice) {
        if (!VACCINATION_RECORD_INTENT.matcher(userText).find()
                || RELATIVE_DATE.matcher(userText).find()) throw unsupported();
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
            for (String id : List.of(cattle)) {
                if (!sourceUuid(userText, id)) throw invalid();
                requested.add(UUID.fromString(id));
            }
            if (schedule != null) {
                if (!sourceUuid(userText, schedule) || !sourceUuid(userText, target)
                        || !requested.add(UUID.fromString(schedule))
                        || !requested.add(UUID.fromString(target))) throw invalid();
            }
            Set<UUID> sourceIds = new HashSet<>();
            Matcher ids = UUID_TEXT.matcher(userText);
            while (ids.find()) sourceIds.add(UUID.fromString(ids.group()));
            if (!sourceIds.equals(requested)) throw invalid();
            LocalDateTime at = LocalDateTime.parse(atText);
            List<LocalDateTime> dates = new ArrayList<>();
            collect(ISO.matcher(userText), dates, false);
            collect(VIETNAMESE.matcher(userText), dates, true);
            if (dates.size() != 1 || !dates.getFirst().equals(at) || at.isAfter(clock.now())) throw invalid();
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

    private boolean groundedFinish(String text,LocalDateTime finish,Matcher matcher,boolean vietnamese) {
        int previousEnd=0;
        while(matcher.find()) {
            LocalDateTime at=vietnamese?LocalDateTime.parse(matcher.group(1)+" "+matcher.group(2),VIETNAMESE_FORMAT)
                    :LocalDateTime.parse(matcher.group(1)+"T"+matcher.group(2));
            String prefix=text.substring(Math.max(previousEnd,matcher.start()-64),matcher.start());
            if(at.equals(finish) && (EXPLICIT_FINISH.matcher(prefix).find()
                    || RANGE_FINISH.matcher(prefix).find() && !DEADLINE_LABEL.matcher(prefix).find()))return true;
            previousEnd=matcher.end();
        }
        return false;
    }

    private void groundedDuration(String text,Integer minutes) {
        if(minutes==null || minutes<1 || minutes>1440) throw invalid();
        Matcher evidence=DURATION_TEXT.matcher(text);
        if(!evidence.find() || Integer.parseInt(evidence.group(1))!=minutes || evidence.find()) throw invalid();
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

    private Priority sourcePriority(String userText) {
        String text = identityEvidenceText(userText);
        boolean urgent = URGENT_PRIORITY.matcher(text).find();
        boolean high = HIGH_PRIORITY.matcher(text).find();
        boolean low = LOW_PRIORITY.matcher(text).find();
        if ((urgent ? 1 : 0) + (high ? 1 : 0) + (low ? 1 : 0) > 1) throw invalid();
        if (urgent) return Priority.URGENT;
        if (high) return Priority.HIGH;
        if (low) return Priority.LOW;
        return Priority.NORMAL;
    }

    private void collect(Matcher matcher, List<LocalDateTime> dates, boolean vietnamese) {
        while (matcher.find()) {
            dates.add(vietnamese
                    ? LocalDateTime.parse(matcher.group(1) + " " + matcher.group(2), VIETNAMESE_FORMAT)
                    : LocalDateTime.parse(matcher.group(1) + "T" + matcher.group(2), DateTimeFormatter.ISO_LOCAL_DATE_TIME));
        }
    }

    private static Rejected invalid() {
        return new Rejected(Kind.CLARIFICATION);
    }

    private static Rejected unsupported() {
        return new Rejected(Kind.UNSUPPORTED);
    }

    public enum Kind { CLARIFICATION, UNSUPPORTED }

    public static final class Rejected extends AppException {
        private final Kind kind;

        Rejected(Kind kind) {
            super(ErrorCode.INVALID_INPUT, "Cannot safely draft this action");
            this.kind = kind;
        }

        public Kind kind() { return kind; }
    }

    public record ValidatedDraft(String cattleCode, String taskContent,
                                 LocalDateTime scheduledAt, Priority priority, Integer durationMinutes) { }

    public record ValidatedTypedDraft(String toolName, JsonNode candidate) { }
}
