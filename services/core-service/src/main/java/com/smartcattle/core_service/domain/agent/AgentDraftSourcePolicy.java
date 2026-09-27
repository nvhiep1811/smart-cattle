package com.smartcattle.core_service.domain.agent;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.operations.care.CareDtos.Priority;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.DateTimeException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
@RequiredArgsConstructor
public class AgentDraftSourcePolicy {
    private static final Pattern ISO = Pattern.compile("(?<![0-9])([0-9]{4}-[0-9]{2}-[0-9]{2})[ T]([0-9]{2}:[0-9]{2})(?![0-9])");
    private static final Pattern VIETNAMESE = Pattern.compile("(?<![0-9])([0-9]{2}/[0-9]{2}/[0-9]{4})\\s+(?:lúc\\s+)?([0-9]{2}:[0-9]{2})(?![0-9])", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern ISO_DATE = Pattern.compile("(?<![A-Za-z0-9])[0-9]{4}-[0-9]{2}-[0-9]{2}(?![A-Za-z0-9])");
    private static final Pattern VIETNAMESE_DATE = Pattern.compile("(?<![0-9])[0-9]{2}/[0-9]{2}/[0-9]{4}(?![0-9])");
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
    private static final Pattern URGENT_PRIORITY = Pattern.compile("khẩn cấp|\\burgent\\b", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern HIGH_PRIORITY = Pattern.compile("ưu tiên cao|\\bhigh priority\\b", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern LOW_PRIORITY = Pattern.compile("ưu tiên thấp|\\blow priority\\b", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private final OperationsClock clock;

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
            return new ValidatedDraft(choice.cattleCode(), safeTask, fromModel, priority);
        } catch (DateTimeException | IllegalArgumentException exception) {
            throw invalid();
        }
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
            super(ErrorCode.INVALID_INPUT, "Cannot safely draft this care schedule");
            this.kind = kind;
        }

        public Kind kind() { return kind; }
    }

    public record ValidatedDraft(String cattleCode, String taskContent,
                                 LocalDateTime scheduledAt, Priority priority) { }
}
