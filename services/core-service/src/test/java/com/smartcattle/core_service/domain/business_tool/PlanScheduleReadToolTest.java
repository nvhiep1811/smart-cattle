package com.smartcattle.core_service.domain.business_tool;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.common.tenant.TenantContext;
import com.smartcattle.core_service.domain.business_tool.api.ReadArguments;
import com.smartcattle.core_service.domain.business_tool.read.OperationsReadTools;
import com.smartcattle.core_service.domain.business_tool.service.BusinessToolOutputPolicy;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import com.smartcattle.core_service.domain.operations.care.CareDtos.CareSchedule;
import com.smartcattle.core_service.domain.operations.care.CareService;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDayService;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.Day;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.DayItem;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.TaskKind;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.FeedSchedule;
import com.smartcattle.core_service.domain.operations.feed.FeedService;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** Farms planned with a lot's care calendar (Lịch lô) answer "lịch cho ăn / lịch chăm sóc" from the day plan. */
class PlanScheduleReadToolTest {
    private final UUID farm = UUID.randomUUID(), lot = UUID.randomUUID(), mai = UUID.randomUUID(), lan = UUID.randomUUID();
    private final LocalDate today = LocalDate.of(2026, 11, 15);
    private final FeedService feed = mock(FeedService.class);
    private final CareService care = mock(CareService.class);
    private final CarePlanDayService days = mock(CarePlanDayService.class);
    private final TenantContext tenant = mock(TenantContext.class);
    private final OperationsClock clock = mock(OperationsClock.class);
    private final OperationsReadTools tools = new OperationsReadTools(feed, care, null, null, null, null, null, null);

    PlanScheduleReadToolTest() {
        tools.usePlanDays(days, tenant, clock);
        when(clock.now()).thenReturn(LocalDateTime.of(today, LocalTime.of(5, 0)));
        when(feed.schedules(farm, 0, 10)).thenReturn(PageResponse.of(List.of(), 0, 10, 0));
        when(care.schedules(farm, 0, 10)).thenReturn(PageResponse.of(List.of(), 0, 10, 0));
        when(days.day(farm, today)).thenReturn(new Day(today, List.of(
                item("Cho ăn chiều", "feed", "16:00", lan), item("Tắm bò", "bath", "08:00", mai), item("Cho ăn sáng", "feed", "06:00", mai))));
        when(days.day(farm, today.plusDays(1))).thenReturn(new Day(today.plusDays(1), List.of(item("Cho ăn sáng", "feed", "06:00", mai))));
        when(days.day(farm, today.plusDays(2))).thenReturn(new Day(today.plusDays(2), List.of()));
    }

    @Test
    void anOwnerSeesTheLotsFeedingFromTodayInTimeOrder() {
        when(tenant.getRole()).thenReturn(FarmRole.FARM_OWNER);
        var result = tools.execute(farm, list("feeding.schedule.list"));
        @SuppressWarnings("unchecked")
        var items = ((PageResponse<Map<String, Object>>) result.data()).items();
        assertThat(items).extracting(i -> i.get("scheduledAt"))
                .containsExactly("2026-11-15T06:00", "2026-11-15T16:00", "2026-11-16T06:00");
        assertThat(items.get(0)).containsEntry("title", "Cho ăn sáng").containsEntry("productionBatchId", lot)
                .containsEntry("plannedQuantity", "2 bao Cám hỗn hợp").containsEntry("status", "PLANNED");
        assertThat(result.sources()).hasSize(3).allMatch(source -> source.resourceType().equals("WORK_TASK"));
    }

    @Test
    void aWorkerSeesOnlyTheirOwnWorkAndCareIsTheOtherDailyWork() {
        when(tenant.getRole()).thenReturn(FarmRole.FIELD_WORKER);
        when(tenant.getMembershipId()).thenReturn(mai);
        @SuppressWarnings("unchecked")
        var fed = ((PageResponse<Map<String, Object>>) tools.execute(farm, list("feeding.schedule.list")).data()).items();
        assertThat(fed).extracting(i -> i.get("scheduledAt")).containsExactly("2026-11-15T06:00", "2026-11-16T06:00");
        @SuppressWarnings("unchecked")
        var cared = ((PageResponse<Map<String, Object>>) tools.execute(farm, list("care.schedule.list")).data()).items();
        assertThat(cared).extracting(i -> i.get("taskContent")).containsExactly("Tắm bò");
    }

    private static ReadArguments list(String tool) {
        return new ReadArguments(tool, null, null, null, null, null, null, null);
    }

    @Test
    void calendarRowsRetainADistinctSourceAfterProjection() {
        when(tenant.getRole()).thenReturn(FarmRole.FARM_OWNER);
        when(days.day(farm, today)).thenReturn(new Day(today, List.of(
                item("Cho ăn sáng", "feed", "06:00", mai),
                item("Cho ăn chiều", "feed", "16:00", lan, null),
                item("Tắm bò", "bath", "08:00", mai),
                item("Vệ sinh chuồng", "bath", "15:00", lan, null))));
        var json = JsonMapper.builder().build();
        var policy = new BusinessToolOutputPolicy(json);
        for (String tool : List.of("feeding.schedule.list", "care.schedule.list")) {
            var view = json.valueToTree(policy.project(tools.execute(farm, list(tool))).data());
            assertThat(view.at("/items/0/sourceKind").asString()).isEqualTo("WORK_TASK");
            assertThat(view.at("/items/0/id").asString()).isNotBlank();
            assertThat(view.at("/items/1/sourceKind").asString()).isEqualTo("LOT_CALENDAR_ITEM");
            assertThat(view.at("/items/1/id").isNull() || view.at("/items/1/id").isMissingNode()).isTrue();
        }
    }

    @Test
    void nativeScheduleDetailsKeepTheirOwnIdsAfterProjection() {
        UUID feedId = UUID.randomUUID();
        UUID careId = UUID.randomUUID();
        var feedSchedule = mock(FeedSchedule.class);
        var careSchedule = mock(CareSchedule.class);
        when(feedSchedule.id()).thenReturn(feedId);
        when(careSchedule.id()).thenReturn(careId);
        when(feed.getSchedule(farm, feedId)).thenReturn(feedSchedule);
        when(care.getSchedule(farm, careId)).thenReturn(careSchedule);
        var json = JsonMapper.builder().build();
        var policy = new BusinessToolOutputPolicy(json);
        for (var entry : Map.of("feeding", feedId, "care", careId).entrySet()) {
            String tool = entry.getKey() + ".schedule.get";
            UUID id = entry.getValue();
            var detail = tools.execute(farm, new ReadArguments(tool, id.toString(), null, null, null, null, null, null));
            var view = json.valueToTree(policy.project(detail).data());
            assertThat(view.path("sourceKind").asString()).isEqualTo(
                    "feeding".equals(entry.getKey()) ? "FEEDING_SCHEDULE" : "CARE_SCHEDULE");
            assertThat(view.path("id").asString()).isEqualTo(id.toString());
        }
    }

    private DayItem item(String title, String type, String time, UUID who) {
        return item(title, type, time, who, UUID.randomUUID());
    }

    private DayItem item(String title, String type, String time, UUID who, UUID taskId) {
        return new DayItem(lot, "Brahman lai · 14/11", 2, 40, null, time + "|" + title, TaskKind.FEED, title, LocalTime.parse(time),
                30, new BigDecimal("2"), "bao", "Cám hỗn hợp", 3, List.of(), type, "auto", List.of(), null, taskId,
                who, "PLANNED", List.of(), List.of());
    }
}
