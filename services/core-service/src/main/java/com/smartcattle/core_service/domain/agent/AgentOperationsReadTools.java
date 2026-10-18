package com.smartcattle.core_service.domain.agent;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.agent.AgentDtos.ReplyKind;
import com.smartcattle.core_service.domain.agent.AgentDtos.SourceRef;
import com.smartcattle.core_service.domain.notifications.service.NotificationInboxService;
import com.smartcattle.core_service.domain.notifications.dto.NotificationView;
import com.smartcattle.core_service.domain.operations.care.CareDtos.CareSchedule;
import com.smartcattle.core_service.domain.operations.care.CareDtos.CareRecord;
import com.smartcattle.core_service.domain.operations.care.CareService;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.FeedSchedule;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.FeedLog;
import com.smartcattle.core_service.domain.operations.feed.FeedService;
import com.smartcattle.core_service.domain.operations.shared.OperationsRepository.Table;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationDtos.VaccinationSchedule;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationDtos.VaccinationRecord;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationService;
import com.smartcattle.core_service.domain.operations.work.WorkService;
import com.smartcattle.core_service.domain.operations.work.WorkTask;
import com.smartcattle.core_service.domain.operations.work.WorkTimeAvailabilityService;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.AvailabilityQuery;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.MemberAvailability;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.time.LocalDateTime;

@Component
@RequiredArgsConstructor
public class AgentOperationsReadTools {
    private static final Set<String> TOOLS = Set.of(
            "feeding.schedule.list", "feeding.schedule.get",
            "care.schedule.list", "care.schedule.get",
            "vaccination.schedule.list", "vaccination.schedule.get",
            "feeding.log.list", "feeding.log.get",
            "care.record.list", "care.record.get",
            "vaccination.record.list", "vaccination.record.get",
            "work.list", "work.get", "work.availability", "notifications.list");

    private final FeedService feed;
    private final CareService care;
    private final VaccinationService vaccination;
    private final WorkService work;
    private final NotificationInboxService inbox;
    private final WorkTimeAvailabilityService availability;

    public static boolean supports(String name) {
        return TOOLS.contains(name);
    }

    public AgentReadTools.Result execute(UUID farmId, AgentIntent intent) {
        if (farmId == null || intent == null || intent.kind() != ReplyKind.READ
                || !supports(intent.toolName())) throw invalid();
        return switch (intent.toolName()) {
            case "feeding.schedule.list" -> listFeeding(farmId, intent);
            case "feeding.schedule.get" -> getFeeding(farmId, intent);
            case "care.schedule.list" -> listCare(farmId, intent);
            case "care.schedule.get" -> getCare(farmId, intent);
            case "vaccination.schedule.list" -> listVaccination(farmId, intent);
            case "vaccination.schedule.get" -> getVaccination(farmId, intent);
            case "feeding.log.list" -> listFeedLogs(farmId, intent);
            case "feeding.log.get" -> getFeedLog(farmId, intent);
            case "care.record.list" -> listCareRecords(farmId, intent);
            case "care.record.get" -> getCareRecord(farmId, intent);
            case "vaccination.record.list" -> listVaccinationRecords(farmId, intent);
            case "vaccination.record.get" -> getVaccinationRecord(farmId, intent);
            case "work.list" -> listWork(farmId, intent);
            case "work.get" -> getWork(farmId, intent);
            case "work.availability" -> workAvailability(farmId, intent);
            case "notifications.list" -> listNotifications(farmId, intent);
            default -> throw invalid();
        };
    }

    private AgentReadTools.Result workAvailability(UUID farmId, AgentIntent intent) {
        GeminiIntentDecoder.validateRead(intent);
        LocalDateTime from = LocalDateTime.parse(intent.from()), to = LocalDateTime.parse(intent.to());
        var page = availability.availability(farmId, new AvailabilityQuery(from, to, to, null, 0, 10, null, null));
        return new AgentReadTools.Result(intent.toolName(), "Advisory exact-window snapshot only; not a reservation.",
                new PageResponse<>(page.items().stream().map(this::availabilityMember).toList(), page.page()),
                List.of(new SourceRef("FARM", farmId)));
    }

    private Map<String, Object> availabilityMember(MemberAvailability member) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("membershipId", member.membershipId());
        row.put("state", member.state());
        row.put("availabilityVerified", member.availabilityVerified());
        row.put("busyTotal", member.busyTotal());
        row.put("busyTruncated", member.busyTruncated());
        row.put("unknownTotal", member.unknownTotal());
        row.put("unknownTruncated", member.unknownTruncated());
        row.put("nextFreeStart", member.nextFreeStart());
        return row;
    }

    private AgentReadTools.Result listFeeding(UUID farmId, AgentIntent intent) {
        requireList(intent, false);
        PageResponse<FeedSchedule> page = feed.list(farmId, 0, 10, Table.FEED_SCHEDULE, FeedSchedule.class);
        List<Map<String, Object>> items = page.items().stream().map(this::feedSchedule).toList();
        List<SourceRef> sources = page.items().stream()
                .map(item -> new SourceRef("FEEDING_SCHEDULE", item.id())).toList();
        return new AgentReadTools.Result(intent.toolName(), "Feeding schedules retrieved.",
                PageResponse.of(items, 0, 10, page.page().totalElements()), sources);
    }

    private AgentReadTools.Result getFeeding(UUID farmId, AgentIntent intent) {
        UUID id = requireGetId(intent);
        FeedSchedule schedule = feed.get(farmId, id, Table.FEED_SCHEDULE, FeedSchedule.class);
        return new AgentReadTools.Result(intent.toolName(), "Feeding schedule retrieved.",
                feedSchedule(schedule), List.of(new SourceRef("FEEDING_SCHEDULE", schedule.id())));
    }

    private AgentReadTools.Result listCare(UUID farmId, AgentIntent intent) {
        requireList(intent, false);
        PageResponse<CareSchedule> page = care.list(farmId, 0, 10, Table.CARE_SCHEDULE, CareSchedule.class);
        return new AgentReadTools.Result(intent.toolName(), "Care schedules retrieved.",
                PageResponse.of(page.items().stream().map(this::careSchedule).toList(), 0, 10,
                        page.page().totalElements()),
                page.items().stream().map(item -> new SourceRef("CARE_SCHEDULE", item.id())).toList());
    }

    private AgentReadTools.Result getCare(UUID farmId, AgentIntent intent) {
        CareSchedule schedule = care.get(farmId, requireGetId(intent), Table.CARE_SCHEDULE, CareSchedule.class);
        return new AgentReadTools.Result(intent.toolName(), "Care schedule retrieved.",
                careSchedule(schedule), List.of(new SourceRef("CARE_SCHEDULE", schedule.id())));
    }

    private AgentReadTools.Result listVaccination(UUID farmId, AgentIntent intent) {
        requireList(intent, false);
        PageResponse<VaccinationSchedule> page = vaccination.schedules(farmId, 0, 10);
        return new AgentReadTools.Result(intent.toolName(), "Vaccination schedules retrieved.",
                PageResponse.of(page.items().stream().map(this::vaccinationSchedule).toList(), 0, 10,
                        page.page().totalElements()),
                page.items().stream().map(item -> new SourceRef("VACCINATION_SCHEDULE", item.id())).toList());
    }

    private AgentReadTools.Result getVaccination(UUID farmId, AgentIntent intent) {
        VaccinationSchedule schedule = vaccination.getSchedule(farmId, requireGetId(intent));
        return new AgentReadTools.Result(intent.toolName(), "Vaccination schedule retrieved.",
                vaccinationSchedule(schedule), List.of(new SourceRef("VACCINATION_SCHEDULE", schedule.id())));
    }

    private AgentReadTools.Result listWork(UUID farmId, AgentIntent intent) {
        requireList(intent, false);
        PageResponse<WorkTask> page = work.list(farmId, 0, 10);
        return new AgentReadTools.Result(intent.toolName(), "Work tasks retrieved.",
                PageResponse.of(page.items().stream().map(this::workTask).toList(), 0, 10,
                        page.page().totalElements()),
                page.items().stream().map(item -> new SourceRef("WORK_TASK", item.id())).toList());
    }

    private AgentReadTools.Result getWork(UUID farmId, AgentIntent intent) {
        WorkTask task = work.get(farmId, requireGetId(intent));
        return new AgentReadTools.Result(intent.toolName(), "Work task retrieved.",
                workTask(task), List.of(new SourceRef("WORK_TASK", task.id())));
    }

    private AgentReadTools.Result listFeedLogs(UUID farmId, AgentIntent intent) {
        requireList(intent, false);
        PageResponse<FeedLog> page = feed.list(farmId, 0, 10, Table.FEED_LOG, FeedLog.class);
        return new AgentReadTools.Result(intent.toolName(), "Feeding records retrieved.",
                PageResponse.of(page.items().stream().map(this::feedLog).toList(), 0, 10,
                        page.page().totalElements()),
                page.items().stream().map(item -> new SourceRef("FEEDING_LOG", item.id())).toList());
    }

    private AgentReadTools.Result getFeedLog(UUID farmId, AgentIntent intent) {
        FeedLog item = feed.get(farmId, requireGetId(intent), Table.FEED_LOG, FeedLog.class);
        return new AgentReadTools.Result(intent.toolName(), "Feeding record retrieved.",
                feedLog(item), List.of(new SourceRef("FEEDING_LOG", item.id())));
    }

    private AgentReadTools.Result listCareRecords(UUID farmId, AgentIntent intent) {
        requireList(intent, false);
        PageResponse<CareRecord> page = care.list(farmId, 0, 10, Table.CARE_RECORD, CareRecord.class);
        return new AgentReadTools.Result(intent.toolName(), "Care records retrieved.",
                PageResponse.of(page.items().stream().map(this::careRecord).toList(), 0, 10,
                        page.page().totalElements()),
                page.items().stream().map(item -> new SourceRef("CARE_RECORD", item.id())).toList());
    }

    private AgentReadTools.Result getCareRecord(UUID farmId, AgentIntent intent) {
        CareRecord item = care.get(farmId, requireGetId(intent), Table.CARE_RECORD, CareRecord.class);
        return new AgentReadTools.Result(intent.toolName(), "Care record retrieved.",
                careRecord(item), List.of(new SourceRef("CARE_RECORD", item.id())));
    }

    private AgentReadTools.Result listVaccinationRecords(UUID farmId, AgentIntent intent) {
        requireList(intent, false);
        PageResponse<VaccinationRecord> page = vaccination.records(farmId, 0, 10);
        return new AgentReadTools.Result(intent.toolName(), "Vaccination records retrieved.",
                PageResponse.of(page.items().stream().map(this::vaccinationRecord).toList(), 0, 10,
                        page.page().totalElements()),
                page.items().stream().map(item -> new SourceRef("VACCINATION_RECORD", item.id())).toList());
    }

    private AgentReadTools.Result getVaccinationRecord(UUID farmId, AgentIntent intent) {
        VaccinationRecord item = vaccination.getRecord(farmId, requireGetId(intent));
        return new AgentReadTools.Result(intent.toolName(), "Vaccination record retrieved.",
                vaccinationRecord(item), List.of(new SourceRef("VACCINATION_RECORD", item.id())));
    }

    private AgentReadTools.Result listNotifications(UUID farmId, AgentIntent intent) {
        requireList(intent, true);
        PageResponse<NotificationView> page = inbox.list(farmId, Boolean.TRUE.equals(intent.unreadOnly()), 0, 10);
        List<Map<String, Object>> items = page.items().stream().map(this::notification).toList();
        List<SourceRef> sources = page.items().stream()
                .map(item -> new SourceRef("NOTIFICATION", item.id())).toList();
        return new AgentReadTools.Result(intent.toolName(), "Your notifications retrieved.",
                PageResponse.of(items, 0, 10, page.page().totalElements()), sources);
    }

    private static void requireList(AgentIntent intent, boolean allowUnread) {
        if (intent.resourceId() != null || intent.search() != null || intent.from() != null
                || intent.to() != null || intent.missingField() != null
                || (!allowUnread && intent.unreadOnly() != null)) throw invalid();
    }

    private static UUID requireGetId(AgentIntent intent) {
        if (intent.resourceId() == null || intent.search() != null || intent.from() != null
                || intent.to() != null || intent.unreadOnly() != null || intent.missingField() != null) throw invalid();
        try {
            UUID id = UUID.fromString(intent.resourceId());
            if (!id.toString().equalsIgnoreCase(intent.resourceId())) throw invalid();
            return id;
        } catch (IllegalArgumentException exception) {
            throw invalid();
        }
    }

    private Map<String, Object> feedSchedule(FeedSchedule schedule) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("id", schedule.id());
        value.put("barnId", schedule.barnId());
        value.put("productionBatchId", schedule.productionBatchId());
        value.put("feedTypeId", schedule.feedTypeId());
        value.put("plannedQuantity", schedule.plannedQuantity());
        value.put("scheduledTime", schedule.scheduledTime());
        value.put("startDate", schedule.startDate());
        value.put("endDate", schedule.endDate());
        value.put("frequency", schedule.frequency());
        value.put("assignedMembershipId", schedule.assignedMembershipId());
        value.put("status", schedule.status());
        return value;
    }

    private Map<String, Object> careSchedule(CareSchedule schedule) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("id", schedule.id());
        value.put("barnId", schedule.barnId());
        value.put("cattleId", schedule.cattleId());
        value.put("taskContent", schedule.taskContent());
        value.put("scheduledAt", schedule.scheduledAt());
        value.put("priority", schedule.priority());
        value.put("assignedMembershipId", schedule.assignedMembershipId());
        value.put("status", schedule.status());
        return value;
    }

    private Map<String, Object> vaccinationSchedule(VaccinationSchedule schedule) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("id", schedule.id());
        value.put("targetScope", schedule.targetScope());
        value.put("barnId", schedule.barnId());
        value.put("vaccineName", schedule.vaccineName());
        value.put("preventedDisease", schedule.preventedDisease());
        value.put("plannedDosage", schedule.plannedDosage());
        value.put("scheduledDate", schedule.scheduledDate());
        value.put("assignedMembershipId", schedule.assignedMembershipId());
        value.put("status", schedule.status());
        return value;
    }

    private Map<String, Object> workTask(WorkTask task) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("id", task.id());
        value.put("title", task.title());
        value.put("description", task.description() == null ? null :
                task.description().substring(0, Math.min(500, task.description().length())));
        value.put("scheduledAt", task.scheduledAt());
        value.put("dueAt", task.dueAt());
        value.put("assignedMembershipId", task.assignedMembershipId());
        value.put("sourceType", task.sourceType());
        value.put("status", task.status());
        value.put("progressPercent", task.progressPercent());
        return value;
    }

    private Map<String, Object> feedLog(FeedLog item) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("id", item.id());
        value.put("barnId", item.barnId());
        value.put("productionBatchId", item.productionBatchId());
        value.put("feedTypeId", item.feedTypeId());
        value.put("scheduleId", item.scheduleId());
        value.put("fedAt", item.fedAt());
        value.put("quantity", item.quantity());
        value.put("unit", item.unit());
        value.put("note", clipped(item.note()));
        value.put("status", item.status());
        return value;
    }

    private Map<String, Object> careRecord(CareRecord item) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("id", item.id());
        value.put("barnId", item.barnId());
        value.put("cattleId", item.cattleId());
        value.put("scheduleId", item.scheduleId());
        value.put("performedAt", item.performedAt());
        value.put("content", clipped(item.content()));
        value.put("result", clipped(item.result()));
        value.put("note", clipped(item.note()));
        return value;
    }

    private Map<String, Object> vaccinationRecord(VaccinationRecord item) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("id", item.id());
        value.put("cattleId", item.cattleId());
        value.put("scheduleId", item.scheduleId());
        value.put("vaccineName", item.vaccineName());
        value.put("dosage", clipped(item.dosage()));
        value.put("vaccinatedAt", item.vaccinatedAt());
        value.put("reaction", clipped(item.reaction()));
        value.put("note", clipped(item.note()));
        return value;
    }

    private static String clipped(String text) {
        return text == null ? null : text.substring(0, Math.min(300, text.length()));
    }

    private Map<String, Object> notification(NotificationView item) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("id", item.id());
        value.put("type", item.type());
        value.put("title", item.title());
        value.put("content", item.content().length() <= 500 ? item.content()
                : item.content().substring(0, 500) + "…");
        value.put("priority", item.priority());
        value.put("sentAt", item.sentAt());
        value.put("readAt", item.readAt());
        value.put("relatedResourceType", item.relatedResourceType());
        value.put("relatedResourceId", item.relatedResourceId());
        return value;
    }

    private static AppException invalid() {
        return new AppException(ErrorCode.INVALID_INPUT, "Invalid agent read tool arguments");
    }
}
