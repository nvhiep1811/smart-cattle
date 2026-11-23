package com.smartcattle.core_service.domain.business_tool;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.common.tenant.TenantContext;
import com.smartcattle.core_service.domain.business_tool.api.ReadArguments;
import com.smartcattle.core_service.domain.business_tool.api.SourceRef;
import com.smartcattle.core_service.domain.business_tool.read.OperationsReadTools;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import com.smartcattle.core_service.domain.fieldrequest.dto.FieldRequestDtos.CattleRef;
import com.smartcattle.core_service.domain.fieldrequest.dto.FieldRequestDtos.FieldRequestView;
import com.smartcattle.core_service.domain.fieldrequest.dto.FieldRequestDtos.Filter;
import com.smartcattle.core_service.domain.fieldrequest.dto.FieldRequestDtos.Status;
import com.smartcattle.core_service.domain.fieldrequest.dto.FieldRequestDtos.Type;
import com.smartcattle.core_service.domain.fieldrequest.dto.FieldRequestDtos.Urgency;
import com.smartcattle.core_service.domain.fieldrequest.service.FieldRequestService;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.Review;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.ReviewItem;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.Spec;
import com.smartcattle.core_service.domain.operations.acceptance.TaskReviewService;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDayService;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.Day;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.DayItem;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.TaskKind;
import com.smartcattle.core_service.domain.operations.feed.FeedService;
import com.smartcattle.core_service.domain.operations.healthcase.HealthCaseDtos.CaseSummary;
import com.smartcattle.core_service.domain.operations.healthcase.HealthCaseService;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The farm's own work the agent can now read: Sổ bệnh, the review queue, field requests, a day of the lot plans. */
class FarmWorkReadToolsTest {
    private final UUID farm = UUID.randomUUID(), cow = UUID.randomUUID(), task = UUID.randomUUID(), me = UUID.randomUUID();
    private final TenantContext tenant = mock(TenantContext.class);
    private final HealthCaseService cases = mock(HealthCaseService.class);
    private final TaskReviewService reviews = mock(TaskReviewService.class);
    private final FieldRequestService requests = mock(FieldRequestService.class);
    private final CarePlanDayService days = mock(CarePlanDayService.class);
    private final FeedService feed = mock(FeedService.class);
    private final OperationsClock clock = mock(OperationsClock.class);
    private final OperationsReadTools tools = new OperationsReadTools(feed, null, null, null, null, null, null, null);

    FarmWorkReadToolsTest() {
        tools.usePlanDays(days, tenant, clock);
        tools.useFarmWork(cases, reviews, requests);
        when(clock.now()).thenReturn(LocalDateTime.of(2026, 11, 15, 9, 0));
    }

    @Test
    void anOwnerReadsTheOpenCasesOfSoBenh() {
        owner();
        when(cases.list(farm, "OPEN")).thenReturn(List.of(new CaseSummary(UUID.randomUUID(), cow, "SC-27003", "Cách ly", true,
                "Brahman lai", "TREATING", null, "MODERATE", null, "Nghi LSD", LocalDateTime.of(2026, 11, 14, 8, 0), null, null,
                new BigDecimal("39.8"), null, 2, 1, null, 0, null, null, 3L, true, false, "Phác đồ LSD", null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, false, false, null, false)));
        var items = items(tools.execute(farm, list("health.case.list")).data());
        assertThat(items.getFirst()).containsEntry("cattleCode", "SC-27003").containsEntry("status", "TREATING")
                .containsEntry("severity", "MODERATE").containsEntry("barnName", "Cách ly").containsEntry("contagious", true)
                .containsEntry("openedAt", "2026-11-14T08:00");
    }

    @Test
    void theReviewQueueIsTheOwnersAndNamesWhoHandedIn() {
        owner();
        Review review = mock(Review.class);
        when(review.handedInAt()).thenReturn(LocalDateTime.of(2026, 11, 15, 8, 30));
        Spec spec = mock(Spec.class);
        when(spec.review()).thenReturn(review);
        when(spec.taskType()).thenReturn("feed");
        when(reviews.queue(farm, List.of("SUBMITTED"))).thenReturn(List.of(new ReviewItem(task, "Cho ăn sáng", me, "Lê Thị Mai",
                null, null, null, "IN_PROGRESS", spec, List.of(), List.of(), true)));
        var result = tools.execute(farm, list("review.queue"));
        assertThat(items(result.data()).getFirst()).containsEntry("title", "Cho ăn sáng").containsEntry("assigneeName", "Lê Thị Mai")
                .containsEntry("handedInAt", "2026-11-15T08:30").containsEntry("suspect", true);
        assertThat(result.sources()).containsExactly(new SourceRef("WORK_TASK", task));
        when(tenant.getRole()).thenReturn(FarmRole.FIELD_WORKER);
        assertThatThrownBy(() -> tools.execute(farm, list("review.queue"))).isInstanceOf(AppException.class);
    }

    @Test
    void aWorkerReadsOnlyTheirOwnRequests() {
        when(tenant.getRole()).thenReturn(FarmRole.FIELD_WORKER);
        when(tenant.getMembershipId()).thenReturn(me);
        UUID id = UUID.randomUUID();
        when(requests.list(farm, new Filter(Status.PENDING, null, true), 0, 10)).thenReturn(PageResponse.of(List.of(
                new FieldRequestView(id, farm, Type.ISOLATION, Status.PENDING, Urgency.URGENT, "Sốt cao", null, me, "Lê Thị Mai",
                        List.of(new CattleRef(cow, "SC-27003", null, "Chuồng A")), null, "Cách ly", null, null, null, null, null,
                        null, null, null, null, null, Instant.parse("2026-11-15T01:00:00Z"), null, 0L)), 0, 10, 1));
        var result = tools.execute(farm, list("field.request.list"));
        assertThat(items(result.data()).getFirst()).containsEntry("type", "ISOLATION").containsEntry("urgency", "URGENT")
                .containsEntry("cattleCodes", "SC-27003").containsEntry("toBarnName", "Cách ly").containsEntry("requesterName", "Lê Thị Mai");
        assertThat(result.sources()).containsExactly(new SourceRef("FIELD_REQUEST", id));
    }

    @Test
    void aDayOfTheLotPlansIsReadByItsDate() {
        owner();
        LocalDate tomorrow = LocalDate.of(2026, 11, 16);
        when(days.day(farm, tomorrow)).thenReturn(new Day(tomorrow, List.of(new DayItem(UUID.randomUUID(), "Brahman lai", 3, 40, null,
                "06:00|Cho ăn sáng", TaskKind.FEED, "Cho ăn sáng", LocalTime.of(6, 0), 30, BigDecimal.ONE, "bao/con", "Cám", 3,
                List.of(), "feed", "auto", List.of(), null, task, me, "PLANNED", List.of(), List.of()))));
        var items = items(tools.execute(farm, new ReadArguments("feeding.schedule.list", null, null, "2026-11-16", "2026-11-17",
                null, null, null)).data());
        assertThat(items).extracting(i -> i.get("scheduledAt")).containsExactly("2026-11-16T06:00");
        verify(feed, never()).schedules(any(), any(Integer.class), any(Integer.class));
    }

    @Test
    void theIntentPolicyTakesADayWindowForTheLotPlansOnly() {
        com.smartcattle.core_service.domain.business_tool.read.ToolQueryPolicy.validateRead(
                new ReadArguments("feeding.schedule.list", null, null, "2026-11-16", "2026-11-17", null, null, null));
        for (var bad : List.of(new ReadArguments("feeding.schedule.list", null, null, "2026-11-16", null, null, null, null),
                new ReadArguments("care.schedule.list", null, null, "2026-11-16", "2026-12-16", null, null, null),
                new ReadArguments("work.list", null, null, "2026-11-16", "2026-11-17", null, null, null)))
            assertThatThrownBy(() -> com.smartcattle.core_service.domain.business_tool.read.ToolQueryPolicy.validateRead(bad))
                    .isInstanceOf(AppException.class);
    }

    private void owner() { when(tenant.getRole()).thenReturn(FarmRole.FARM_OWNER); }

    private static ReadArguments list(String tool) { return new ReadArguments(tool, null, null, null, null, null, null, null); }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> items(Object data) { return ((PageResponse<Map<String, Object>>) data).items(); }
}
