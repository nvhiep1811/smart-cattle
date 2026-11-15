package com.smartcattle.core_service.domain.business_tool.read;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.business_tool.api.SourceRef;
import com.smartcattle.core_service.domain.business_tool.api.ReadArguments;
import com.smartcattle.core_service.domain.business_tool.api.BusinessReadOperations.Result;
import com.smartcattle.core_service.domain.cattle.api.CattleCodeLookup;
import com.smartcattle.core_service.domain.notifications.service.NotificationInboxService;
import com.smartcattle.core_service.domain.notifications.dto.NotificationView;
import com.smartcattle.core_service.domain.operations.care.CareDtos.CareSchedule;
import com.smartcattle.core_service.domain.operations.care.CareDtos.CareRecord;
import com.smartcattle.core_service.domain.operations.care.CareService;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.FeedSchedule;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.FeedLog;
import com.smartcattle.core_service.domain.operations.feed.FeedService;
import com.smartcattle.core_service.domain.operations.stock.StockDtos.StockItem;
import com.smartcattle.core_service.domain.operations.stock.StockDtos.StockLedgerEntry;
import com.smartcattle.core_service.domain.operations.stock.StockService;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationDtos.VaccinationSchedule;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationDtos.VaccinationRecord;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationService;
import com.smartcattle.core_service.domain.operations.work.WorkService;
import com.smartcattle.core_service.domain.operations.work.WorkTask;
import com.smartcattle.core_service.domain.operations.work.WorkTimeAvailabilityService;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.AvailabilityQuery;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.MemberAvailability;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.time.LocalDateTime;

@Component("agentOperationsReadTools")
public class OperationsReadTools {
    private static final Set<String> TOOLS = Set.of(
            "feeding.schedule.list", "feeding.schedule.get",
            "care.schedule.list", "care.schedule.get",
            "vaccination.schedule.list", "vaccination.schedule.get",
            "feeding.log.list", "feeding.log.get",
            "care.record.list", "care.record.get",
            "vaccination.record.list", "vaccination.record.get",
            "work.list", "work.get", "work.availability", "notifications.list",
            "stock.list", "stock.get", "stock.ledger");

    private final FeedService feed;
    private final CareService care;
    private final VaccinationService vaccination;
    private final WorkService work;
    private final NotificationInboxService inbox;
    private final WorkTimeAvailabilityService availability;
    private final CattleCodeLookup cattleCodes;
    private final StockService stock;

    public OperationsReadTools(FeedService feed, CareService care, VaccinationService vaccination,
                               WorkService work, NotificationInboxService inbox, WorkTimeAvailabilityService availability) {
        this(feed, care, vaccination, work, inbox, availability, null, null);
    }

    public OperationsReadTools(FeedService feed, CareService care, VaccinationService vaccination,
                               WorkService work, NotificationInboxService inbox,
                               WorkTimeAvailabilityService availability, CattleCodeLookup cattleCodes) {
        this(feed, care, vaccination, work, inbox, availability, cattleCodes, null);
    }

    @Autowired
    public OperationsReadTools(FeedService feed, CareService care, VaccinationService vaccination,
                               WorkService work, NotificationInboxService inbox,
                               WorkTimeAvailabilityService availability, CattleCodeLookup cattleCodes,
                               StockService stock) {
        this.feed = feed;
        this.care = care;
        this.vaccination = vaccination;
        this.work = work;
        this.inbox = inbox;
        this.availability = availability;
        this.cattleCodes = cattleCodes;
        this.stock = stock;
    }

    public static boolean supports(String name) {
        return TOOLS.contains(name);
    }

    public Result execute(UUID farmId, ReadArguments intent) {
        if (farmId == null || intent == null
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
            case "stock.list" -> listStock(farmId, intent);
            case "stock.get" -> getStock(farmId, intent);
            case "stock.ledger" -> listStockLedger(farmId, intent);
            default -> throw invalid();
        };
    }

    private Result workAvailability(UUID farmId, ReadArguments intent) {
        ToolQueryPolicy.validateRead(intent);
        LocalDateTime from = LocalDateTime.parse(intent.from()), to = LocalDateTime.parse(intent.to());
        var page = availability.availability(farmId, new AvailabilityQuery(from, to, to, null, 0, 10, null, null));
        return new Result(intent.toolName(), "Advisory exact-window snapshot only; not a reservation.",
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

    private Result listFeeding(UUID farmId, ReadArguments intent) {
        requireList(intent, false);
        PageResponse<FeedSchedule> page = feed.schedules(farmId, 0, 10);
        List<Map<String, Object>> items = page.items().stream().map(this::feedSchedule).toList();
        List<SourceRef> sources = page.items().stream()
                .map(item -> new SourceRef("FEEDING_SCHEDULE", item.id())).toList();
        return new Result(intent.toolName(), "Feeding schedules retrieved.",
                PageResponse.of(items, 0, 10, page.page().totalElements()), sources);
    }

    private Result getFeeding(UUID farmId, ReadArguments intent) {
        UUID id = requireGetId(intent);
        FeedSchedule schedule = feed.getSchedule(farmId, id);
        return new Result(intent.toolName(), "Feeding schedule retrieved.",
                feedSchedule(schedule), List.of(new SourceRef("FEEDING_SCHEDULE", schedule.id())));
    }

    private Result listCare(UUID farmId, ReadArguments intent) {
        requireList(intent, false);
        PageResponse<CareSchedule> page = care.schedules(farmId, 0, 10);
        return new Result(intent.toolName(), "Care schedules retrieved.",
                PageResponse.of(page.items().stream().map(this::careSchedule).toList(), 0, 10,
                        page.page().totalElements()),
                page.items().stream().map(item -> new SourceRef("CARE_SCHEDULE", item.id())).toList());
    }

    private Result getCare(UUID farmId, ReadArguments intent) {
        CareSchedule schedule = care.getSchedule(farmId, requireGetId(intent));
        return new Result(intent.toolName(), "Care schedule retrieved.",
                careSchedule(schedule), List.of(new SourceRef("CARE_SCHEDULE", schedule.id())));
    }

    private Result listVaccination(UUID farmId, ReadArguments intent) {
        requireList(intent, false);
        PageResponse<VaccinationSchedule> page = vaccination.schedules(farmId, 0, 10);
        return new Result(intent.toolName(), "Vaccination schedules retrieved.",
                PageResponse.of(page.items().stream().map(this::vaccinationSchedule).toList(), 0, 10,
                        page.page().totalElements()),
                page.items().stream().map(item -> new SourceRef("VACCINATION_SCHEDULE", item.id())).toList());
    }

    private Result getVaccination(UUID farmId, ReadArguments intent) {
        VaccinationSchedule schedule = vaccination.getSchedule(farmId, requireGetId(intent));
        return new Result(intent.toolName(), "Vaccination schedule retrieved.",
                vaccinationSchedule(schedule), List.of(new SourceRef("VACCINATION_SCHEDULE", schedule.id())));
    }

    private Result listWork(UUID farmId, ReadArguments intent) {
        requireList(intent, false);
        PageResponse<WorkTask> page = work.list(farmId, 0, 10);
        return new Result(intent.toolName(), "Work tasks retrieved.",
                PageResponse.of(page.items().stream().map(this::workTask).toList(), 0, 10,
                        page.page().totalElements()),
                page.items().stream().map(item -> new SourceRef("WORK_TASK", item.id())).toList());
    }

    private Result getWork(UUID farmId, ReadArguments intent) {
        WorkTask task = work.get(farmId, requireGetId(intent));
        return new Result(intent.toolName(), "Work task retrieved.",
                workTask(task), List.of(new SourceRef("WORK_TASK", task.id())));
    }

    private Result listFeedLogs(UUID farmId, ReadArguments intent) {
        requireList(intent, false);
        PageResponse<FeedLog> page = feed.logs(farmId, 0, 10);
        return new Result(intent.toolName(), "Feeding records retrieved.",
                PageResponse.of(page.items().stream().map(this::feedLog).toList(), 0, 10,
                        page.page().totalElements()),
                page.items().stream().map(item -> new SourceRef("FEEDING_LOG", item.id())).toList());
    }

    private Result getFeedLog(UUID farmId, ReadArguments intent) {
        FeedLog item = feed.getLog(farmId, requireGetId(intent));
        return new Result(intent.toolName(), "Feeding record retrieved.",
                feedLog(item), List.of(new SourceRef("FEEDING_LOG", item.id())));
    }

    private Result listCareRecords(UUID farmId, ReadArguments intent) {
        requireList(intent, false);
        PageResponse<CareRecord> page = care.records(farmId, 0, 10);
        return new Result(intent.toolName(), "Care records retrieved.",
                PageResponse.of(page.items().stream().map(this::careRecord).toList(), 0, 10,
                        page.page().totalElements()),
                page.items().stream().map(item -> new SourceRef("CARE_RECORD", item.id())).toList());
    }

    private Result getCareRecord(UUID farmId, ReadArguments intent) {
        CareRecord item = care.getRecord(farmId, requireGetId(intent));
        return new Result(intent.toolName(), "Care record retrieved.",
                careRecord(item), List.of(new SourceRef("CARE_RECORD", item.id())));
    }

    private Result listVaccinationRecords(UUID farmId, ReadArguments intent) {
        if (intent.search() != null || intent.from() != null || intent.to() != null
                || intent.unreadOnly() != null || intent.missingField() != null) {
            throw invalid();
        }
        UUID cattleId = CattleReadIdentifiers.optional(cattleCodes, farmId, intent, true);
        PageResponse<VaccinationRecord> page = vaccination.activeRecords(farmId, cattleId, 0, 10);
        String summary = cattleId == null
                ? "Farm-wide active vaccination records retrieved."
                : "Active vaccination records for the selected animal retrieved.";
        return new Result(intent.toolName(), summary,
                PageResponse.of(page.items().stream().map(this::vaccinationRecord).toList(), 0, 10,
                        page.page().totalElements()),
                page.items().stream().map(item -> new SourceRef("VACCINATION_RECORD", item.id())).toList());
    }

    private Result getVaccinationRecord(UUID farmId, ReadArguments intent) {
        VaccinationRecord item = vaccination.getRecord(farmId, requireGetId(intent));
        return new Result(intent.toolName(), "Vaccination record retrieved.",
                vaccinationRecord(item), List.of(new SourceRef("VACCINATION_RECORD", item.id())));
    }

    private Result listNotifications(UUID farmId, ReadArguments intent) {
        requireList(intent, true);
        PageResponse<NotificationView> page = inbox.list(farmId, Boolean.TRUE.equals(intent.unreadOnly()), 0, 10);
        List<Map<String, Object>> items = page.items().stream().map(this::notification).toList();
        List<SourceRef> sources = page.items().stream()
                .map(item -> new SourceRef("NOTIFICATION", item.id())).toList();
        return new Result(intent.toolName(), "Your notifications retrieved.",
                PageResponse.of(items, 0, 10, page.page().totalElements()), sources);
    }

    private static void requireList(ReadArguments intent, boolean allowUnread) {
        if (intent.resourceId() != null || intent.cattleCode() != null || intent.search() != null || intent.from() != null
                || intent.to() != null || intent.missingField() != null
                || (!allowUnread && intent.unreadOnly() != null)) throw invalid();
    }

    private static UUID requireGetId(ReadArguments intent) {
        if (intent.resourceId() == null || intent.cattleCode() != null || intent.search() != null || intent.from() != null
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
        value.put("recordStatus", item.recordStatus());
        value.put("recordVersion", item.recordVersion());
        value.put("updatedAt", item.updatedAt());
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
        value.put("recordStatus", item.recordStatus());
        value.put("recordVersion", item.recordVersion());
        value.put("updatedAt", item.updatedAt());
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

    private Result listStock(UUID farmId, ReadArguments intent) {
        if (stock == null || intent.resourceId() != null || intent.cattleCode() != null
                || intent.from() != null || intent.to() != null || intent.unreadOnly() != null) {
            throw invalid();
        }
        String search = intent.search();
        if (search != null && (search.isBlank() || search.length() > 80)) {
            throw invalid();
        }
        PageResponse<StockItem> page = stock.list(farmId, null, null, search, 0, 10);
        List<Map<String, Object>> items = page.items().stream().map(this::stockItem).toList();
        List<SourceRef> sources = page.items().stream()
                .map(item -> new SourceRef("STOCK_ITEM", item.id())).toList();
        return new Result(intent.toolName(), "Tracked stock balances retrieved.",
                PageResponse.of(items, 0, 10, page.page().totalElements()), sources);
    }

    private Result getStock(UUID farmId, ReadArguments intent) {
        if (stock == null) {
            throw invalid();
        }
        StockItem item = stock.getByAnyId(farmId, requireGetId(intent));
        return new Result(intent.toolName(), "Tracked stock item retrieved.",
                stockItem(item), List.of(new SourceRef("STOCK_ITEM", item.id())));
    }

    private Result listStockLedger(UUID farmId, ReadArguments intent) {
        if (stock == null) {
            throw invalid();
        }
        UUID id = requireGetId(intent);
        PageResponse<StockLedgerEntry> page = stock.ledgerByAnyId(farmId, id, 0, 10);
        List<Map<String, Object>> items = page.items().stream().map(this::stockLedgerEntry).toList();
        UUID stockItemId = page.items().isEmpty()
                ? stock.getByAnyId(farmId, id).id()
                : page.items().getFirst().stockItemId();
        List<SourceRef> sources = List.of(new SourceRef("STOCK_ITEM", stockItemId));
        return new Result(intent.toolName(), "Stock movement ledger entries retrieved.",
                PageResponse.of(items, 0, 10, page.page().totalElements()), sources);
    }

    private Map<String, Object> stockItem(StockItem item) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("id", item.id());
        value.put("itemKind", item.itemKind().name());
        value.put("itemId", item.itemId());
        value.put("itemName", clipped(item.itemName()));
        value.put("catalogStatus", item.catalogStatus());
        value.put("unit", item.unit());
        value.put("onHandQuantity", item.onHandQuantity());
        value.put("lowStockThreshold", item.lowStockThreshold());
        value.put("lowStock", item.lowStock());
        value.put("version", item.version());
        value.put("updatedAt", item.updatedAt());
        return value;
    }

    private Map<String, Object> stockLedgerEntry(StockLedgerEntry item) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("id", item.id());
        value.put("stockItemId", item.stockItemId());
        value.put("itemKind", item.itemKind().name());
        value.put("itemId", item.itemId());
        value.put("movementType", item.movementType().name());
        value.put("quantityDelta", item.quantityDelta());
        value.put("balanceAfter", item.balanceAfter());
        value.put("unit", item.unit());
        value.put("reason", clipped(item.reason()));
        value.put("sourceType", item.sourceType());
        value.put("sourceId", item.sourceId());
        value.put("createdAt", item.createdAt());
        return value;
    }

    private static AppException invalid() {
        return new AppException(ErrorCode.INVALID_INPUT, "Invalid agent read tool arguments");
    }
}
