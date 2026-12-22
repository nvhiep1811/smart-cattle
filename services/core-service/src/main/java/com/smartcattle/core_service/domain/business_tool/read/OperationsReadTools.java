package com.smartcattle.core_service.domain.business_tool.read;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.business_tool.api.SourceRef;
import com.smartcattle.core_service.domain.business_tool.api.ReadArguments;
import com.smartcattle.core_service.domain.business_tool.api.BusinessReadOperations.Result;
import com.smartcattle.core_service.common.tenant.TenantContext;
import com.smartcattle.core_service.domain.cattle.api.CattleCodeLookup;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import com.smartcattle.core_service.domain.fieldrequest.dto.FieldRequestDtos;
import com.smartcattle.core_service.domain.fieldrequest.service.FieldRequestService;
import com.smartcattle.core_service.domain.operations.acceptance.TaskReviewService;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDayService;
import com.smartcattle.core_service.domain.operations.healthcase.HealthCaseService;
import com.smartcattle.core_service.domain.operations.inventory.InventoryDtos;
import com.smartcattle.core_service.domain.operations.inventory.InventoryService;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.DayItem;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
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
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationsGivenRepository;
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
import java.util.ArrayList;
import java.util.Comparator;
import java.util.UUID;
import java.time.LocalDate;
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
            "stock.list", "stock.get", "stock.ledger",
            "feed.type.list", "work.assignee.list",
            // The farm's own work: Sổ bệnh's open cases, the review queue, requests from the field.
            "health.case.list", "review.queue", "field.request.list");

    private final FeedService feed;
    private final CareService care;
    private final VaccinationService vaccination;
    private final WorkService work;
    private final NotificationInboxService inbox;
    private final WorkTimeAvailabilityService availability;
    private final CattleCodeLookup cattleCodes;
    private final StockService stock;
    // Lots planned with a care calendar (Lịch lô) keep their feeding and daily care in the day plan, not in the old
    // schedule tables. Optional so the narrower constructors used by tests keep working.
    private CarePlanDayService planDays;
    private TenantContext tenant;
    private OperationsClock clock;
    // A farm keeping its stock in Kho (inventory movements) rather than the tracked ledger.
    private InventoryService inventory;
    private HealthCaseService cases;
    private TaskReviewService reviews;
    private FieldRequestService requests;
    // Shots given by accepted Tiêm phòng work, beside the records written directly.
    private VaccinationsGivenRepository taskShots;
    private static final int PLAN_DAYS = 3, PLAN_ITEMS = 10;
    private static final Set<String> PLAN_CARE = Set.of("water", "bath", "hoof", "herdcheck", "clean", "sanit");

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
            case "feed.type.list" -> {
                ToolQueryPolicy.validateRead(intent);
                yield new Result(intent.toolName(), "Active feed types retrieved.", feed.activeTypes(farmId, intent.search()));
            }
            case "work.assignee.list" -> {
                ToolQueryPolicy.validateRead(intent);
                yield new Result(intent.toolName(), "Assignable farm members retrieved.", work.assignees(farmId, intent.search()));
            }
            case "health.case.list" -> listCases(farmId, intent);
            case "review.queue" -> reviewQueue(farmId, intent);
            case "field.request.list" -> listRequests(farmId, intent);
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

    @Autowired(required = false)
    public void usePlanDays(CarePlanDayService planDays, TenantContext tenant, OperationsClock clock) {
        this.planDays = planDays; this.tenant = tenant; this.clock = clock;
    }

    @Autowired(required = false)
    public void useInventory(InventoryService inventory) { this.inventory = inventory; }

    @Autowired(required = false)
    public void useTaskShots(VaccinationsGivenRepository taskShots) { this.taskShots = taskShots; }

    @Autowired(required = false)
    public void useFarmWork(HealthCaseService cases, TaskReviewService reviews, FieldRequestService requests) {
        this.cases = cases; this.reviews = reviews; this.requests = requests;
    }

    private Result listFeeding(UUID farmId, ReadArguments intent) {
        // A day or days asked for ("lịch cho ăn ngày mai") are the lots' plans of those days.
        if (planDays != null && intent.from() != null)
            return planItems(farmId, intent, "feed"::equals, "title", "Feeding plan retrieved.");
        requireList(intent, false);
        PageResponse<FeedSchedule> page = feed.schedules(farmId, 0, 10);
        if (page.items().isEmpty() && planDays != null)
            return planItems(farmId, intent, "feed"::equals, "title", "Feeding plan retrieved.");
        List<Map<String, Object>> items = page.items().stream().map(this::feedSchedule).toList();
        List<SourceRef> sources = page.items().stream()
                .map(item -> new SourceRef("FEEDING_SCHEDULE", item.id())).toList();
        return new Result(intent.toolName(), "Feeding schedules retrieved.",
                PageResponse.of(items, 0, 10, page.page().totalElements()), sources);
    }

    /**
     * The lots' day plan from today, the next few days, in time order (at most ten): its work of these types, with the
     * lot, the amount and whether it is handed out or done. A worker sees only the work given to them; each handed-out
     * item's work task is its source.
     */
    private Result planItems(UUID farmId, ReadArguments intent, java.util.function.Predicate<String> types, String nameKey,
                             String message) {
        if (intent.resourceId() != null || intent.cattleCode() != null || intent.search() != null || intent.unreadOnly() != null
                || intent.missingField() != null || (intent.from() == null) != (intent.to() == null)) throw invalid();
        LocalDate first = intent.from() == null ? clock.now().toLocalDate() : LocalDate.parse(intent.from());
        // [from, to): at most a week of the plan; no dates is today and the next two days.
        int length = intent.from() == null ? PLAN_DAYS
                : (int) Math.min(7, java.time.temporal.ChronoUnit.DAYS.between(first, LocalDate.parse(intent.to())));
        if (length < 1) throw invalid();
        boolean owner = tenant.getRole() == FarmRole.FARM_OWNER;
        UUID me = tenant.getMembershipId();
        List<Map<String, Object>> items = new java.util.ArrayList<>();
        List<SourceRef> sources = new java.util.ArrayList<>();
        for (int d = 0; d < length && items.size() < PLAN_ITEMS; d++) {
            LocalDate date = first.plusDays(d);
            var rows = planDays.day(farmId, date).items().stream()
                    .filter(i -> types.test(i.taskType()))
                    .filter(i -> owner || (me != null && me.equals(i.assignedMembershipId())))
                    .sorted(java.util.Comparator.comparing(DayItem::time)).toList();
            for (DayItem i : rows) {
                if (items.size() == PLAN_ITEMS) break;
                Map<String, Object> value = new LinkedHashMap<>();
                value.put("id", i.workTaskId());
                value.put("sourceKind", i.workTaskId() == null ? "LOT_CALENDAR_ITEM" : "WORK_TASK");
                value.put(nameKey, i.title());
                value.put("scheduledAt", date.atTime(i.time()).toString());
                value.put("productionBatchId", i.productionBatchId());
                if (i.quantity() != null)
                    value.put("plannedQuantity", (i.quantity().stripTrailingZeros().toPlainString() + " " + (i.unit() == null ? "" : i.unit())
                            + (i.itemName() == null ? "" : " " + i.itemName())).trim());
                value.put("status", i.status());
                items.add(value);
                if (i.workTaskId() != null) sources.add(new SourceRef("WORK_TASK", i.workTaskId()));
            }
        }
        return new Result(intent.toolName(), message, PageResponse.of(items, 0, PLAN_ITEMS, items.size()), sources);
    }

    /** Owner: Sổ bệnh's open cases (at most ten): the cow, how it is, where it is kept and its protocol. */
    private Result listCases(UUID farmId, ReadArguments intent) {
        requireList(intent, false);
        requireOwner();
        var open = cases.list(farmId, "OPEN").stream().limit(10).toList();
        List<Map<String, Object>> items = open.stream().map(c -> {
            Map<String, Object> value = new LinkedHashMap<>();
            value.put("id", c.id());
            value.put("cattleCode", c.cattleCode());
            value.put("status", c.status());
            value.put("severity", c.severity());
            value.put("diagnosis", c.diagnosis());
            value.put("barnName", c.barnName());
            value.put("isolated", c.isolated());
            value.put("contagious", c.contagious());
            value.put("planName", c.planName());
            value.put("lastTemperature", c.lastTemperature());
            value.put("openedAt", c.openedAt() == null ? null : c.openedAt().toString());
            return value;
        }).toList();
        return new Result(intent.toolName(), "Open health cases retrieved.", PageResponse.of(items, 0, 10, items.size()),
                open.stream().map(c -> new SourceRef("HEALTH_CASE", c.id())).toList());
    }

    /** Owner: work handed in and waiting for review (at most ten), longest waiting first; a suspect one says so. */
    private Result reviewQueue(UUID farmId, ReadArguments intent) {
        requireList(intent, false);
        requireOwner();
        var waiting = reviews.queue(farmId, List.of("SUBMITTED")).stream().limit(10).toList();
        List<Map<String, Object>> items = waiting.stream().map(i -> {
            Map<String, Object> value = new LinkedHashMap<>();
            value.put("id", i.workTaskId());
            value.put("title", i.title());
            value.put("assigneeName", i.assigneeName());
            value.put("taskType", i.spec() == null ? null : i.spec().taskType());
            LocalDateTime handedIn = i.spec() == null || i.spec().review() == null ? null : i.spec().review().handedInAt();
            value.put("handedInAt", handedIn == null ? null : handedIn.toString());
            value.put("suspect", i.suspect());
            return value;
        }).toList();
        return new Result(intent.toolName(), "Review queue retrieved.", PageResponse.of(items, 0, 10, items.size()),
                waiting.stream().map(i -> new SourceRef("WORK_TASK", i.workTaskId())).toList());
    }

    /** Requests from the field still waiting for the owner: all of them for the owner, a worker's own for a worker. */
    private Result listRequests(UUID farmId, ReadArguments intent) {
        requireList(intent, false);
        boolean owner = tenant.getRole() == FarmRole.FARM_OWNER;
        var page = requests.list(farmId, new FieldRequestDtos.Filter(FieldRequestDtos.Status.PENDING, null, !owner), 0, 10);
        List<Map<String, Object>> items = page.items().stream().map(r -> {
            Map<String, Object> value = new LinkedHashMap<>();
            value.put("id", r.id());
            value.put("type", r.type().name());
            value.put("urgency", r.urgency() == null ? null : r.urgency().name());
            value.put("status", r.status().name());
            value.put("reason", r.reason());
            value.put("requesterName", r.requesterName());
            value.put("cattleCodes", r.cattle() == null ? null
                    : String.join(", ", r.cattle().stream().map(FieldRequestDtos.CattleRef::code).toList()));
            value.put("toBarnName", r.toBarnName());
            value.put("supplyName", r.supplyName());
            return value;
        }).toList();
        return new Result(intent.toolName(), "Field requests retrieved.", PageResponse.of(items, 0, 10, page.page().totalElements()),
                page.items().stream().map(r -> new SourceRef("FIELD_REQUEST", r.id())).toList());
    }

    private void requireOwner() {
        if (tenant == null || tenant.getRole() != FarmRole.FARM_OWNER) throw new AppException(ErrorCode.FORBIDDEN);
    }

    private Result getFeeding(UUID farmId, ReadArguments intent) {
        UUID id = requireGetId(intent);
        FeedSchedule schedule = feed.getSchedule(farmId, id);
        return new Result(intent.toolName(), "Feeding schedule retrieved.",
                feedSchedule(schedule), List.of(new SourceRef("FEEDING_SCHEDULE", schedule.id())));
    }

    private Result listCare(UUID farmId, ReadArguments intent) {
        if (planDays != null && intent.from() != null)
            return planItems(farmId, intent, PLAN_CARE::contains, "taskContent", "Care plan retrieved.");
        requireList(intent, false);
        PageResponse<CareSchedule> page = care.schedules(farmId, 0, 10);
        if (page.items().isEmpty() && planDays != null)
            return planItems(farmId, intent, PLAN_CARE::contains, "taskContent", "Care plan retrieved.");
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
        return workPage(work.list(farmId, 0, 10), 10);
    }

    public record AgendaPage(LocalDate date, Result result) {}

    public AgendaPage openAgenda(UUID farmId, boolean today, boolean overdue, boolean priority, int limit) {
        var agenda = new WorkService.Agenda(clock.now(), today, overdue, priority, limit);
        return new AgendaPage(agenda.now().toLocalDate(), workPage(work.openAgenda(farmId, agenda), limit));
    }

    private Result workPage(PageResponse<WorkTask> page, int limit) {
        return new Result("work.list", "Work tasks retrieved.",
                PageResponse.of(page.items().stream().map(this::workTask).toList(), 0, limit,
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
        if (taskShots == null) {
            return new Result(intent.toolName(), summary,
                    PageResponse.of(page.items().stream().map(this::vaccinationRecord).toList(), 0, 10,
                            page.page().totalElements()),
                    page.items().stream().map(item -> new SourceRef("VACCINATION_RECORD", item.id())).toList());
        }
        // A Tiêm phòng task the owner accepted is a shot given too: its vaccine is the drug on the task.
        record Shot(LocalDateTime at, Map<String, Object> value, SourceRef source) { }
        List<Shot> shots = new ArrayList<>();
        page.items().forEach(item -> shots.add(new Shot(item.vaccinatedAt(), vaccinationRecord(item),
                new SourceRef("VACCINATION_RECORD", item.id()))));
        taskShots.taskShots(farmId, cattleId, 10).forEach(shot -> {
            Map<String, Object> value = new LinkedHashMap<>();
            value.put("id", shot.doseId());
            value.put("recordStatus", "ACCEPTED_TASK");
            value.put("cattleId", shot.cattleId());
            value.put("vaccineName", shot.vaccineName());
            value.put("vaccinatedAt", shot.givenAt());
            shots.add(new Shot(shot.givenAt(), value, new SourceRef("MEDICATION_DOSE", shot.doseId())));
        });
        shots.sort(Comparator.comparing(Shot::at, Comparator.nullsLast(Comparator.<LocalDateTime>reverseOrder())));
        List<Shot> top = shots.subList(0, Math.min(10, shots.size()));
        long total = page.page().totalElements() + taskShots.countTaskShots(farmId, cattleId);
        return new Result(intent.toolName(), summary,
                PageResponse.of(top.stream().map(Shot::value).toList(), 0, 10, total),
                top.stream().map(Shot::source).toList());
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
        value.put("sourceKind", "FEEDING_SCHEDULE");
        value.put("barnId", schedule.barnId());
        value.put("productionBatchId", schedule.productionBatchId());
        value.put("feedTypeId", schedule.feedTypeId());
        value.put("plannedQuantity", schedule.plannedQuantity());
        value.put("scheduledTime", schedule.scheduledTime());
        value.put("startDate", schedule.startDate());
        value.put("endDate", schedule.endDate());
        value.put("frequency", schedule.frequency());
        if (schedule.durationMinutes() != null) value.put("durationMinutes", schedule.durationMinutes());
        value.put("assignedMembershipId", schedule.assignedMembershipId());
        value.put("status", schedule.status());
        return value;
    }

    private Map<String, Object> careSchedule(CareSchedule schedule) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("id", schedule.id());
        value.put("sourceKind", "CARE_SCHEDULE");
        value.put("barnId", schedule.barnId());
        value.put("cattleId", schedule.cattleId());
        value.put("taskContent", schedule.taskContent());
        value.put("scheduledAt", schedule.scheduledAt());
        value.put("priority", schedule.priority());
        if (schedule.durationMinutes() != null) value.put("durationMinutes", schedule.durationMinutes());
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
        if (schedule.scheduledTime() != null) value.put("scheduledTime", schedule.scheduledTime());
        if (schedule.durationMinutes() != null) value.put("durationMinutes", schedule.durationMinutes());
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
        // Kho is the owner's: a worker keeps the tracked ledger's answer.
        if (page.items().isEmpty() && inventory != null && tenant != null && tenant.getRole() == FarmRole.FARM_OWNER)
            return khoStock(farmId, intent, search);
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

    /** Kho's balances (at most ten), matched by name; low when the lots' plans need more than is on hand. */
    private Result khoStock(UUID farmId, ReadArguments intent, String search) {
        String wanted = search == null ? null : fold(search);
        var rows = inventory.stock(farmId).stream()
                .filter(item -> wanted == null || fold(item.name()).contains(wanted)).limit(10).toList();
        List<Map<String, Object>> items = rows.stream().map(item -> {
            Map<String, Object> value = new LinkedHashMap<>();
            value.put("sourceKind", "INVENTORY_BALANCE");
            value.put("itemKind", item.kind().name());
            value.put("itemId", item.itemId());
            value.put("itemName", item.name());
            value.put("unit", item.unit());
            value.put("onHandQuantity", item.onHand());
            value.put("lowStock", item.toBuy() != null && item.toBuy().signum() > 0);
            // Owner-only Kho: the price one unit is costed at, and how much the lots' plans still lack.
            value.put("unitPrice", item.referencePrice());
            value.put("toBuy", item.toBuy());
            return value;
        }).toList();
        List<SourceRef> sources = rows.stream().map(item -> new SourceRef(
                item.kind() == InventoryDtos.ItemKind.FEED ? "FEED_TYPE" : "MEDICATION", item.itemId())).toList();
        return new Result(intent.toolName(), "Farm stock balances retrieved.", PageResponse.of(items, 0, 10, items.size()), sources);
    }

    private static String fold(String text) {
        return java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFD).replaceAll("\\p{M}", "")
                .toLowerCase(java.util.Locale.ROOT).replace('đ', 'd').trim();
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
        value.put("sourceKind", "TRACKED_STOCK");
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
