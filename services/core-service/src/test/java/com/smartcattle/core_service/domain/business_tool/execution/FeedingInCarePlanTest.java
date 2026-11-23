package com.smartcattle.core_service.domain.business_tool.execution;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.smartcattle.core_service.domain.business_tool.api.FeedingInCarePlan;
import com.smartcattle.core_service.domain.catalog.api.CatalogLookup;
import com.smartcattle.core_service.domain.catalog.dto.CatalogDtos.BatchResponse;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.Plan;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanService;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.Frequency;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.ScheduleRequest;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import com.smartcattle.core_service.domain.operations.shared.OperationsPolicy;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** A lot fed by its care calendar (Lịch lô) is not given a second, old-style feeding schedule by the agent. */
class FeedingInCarePlanTest {
    private final UUID farm = UUID.randomUUID(), barn = UUID.randomUUID(), lot = UUID.randomUUID();
    private final OperationsClock clock = mock(OperationsClock.class);
    private final CarePlanService plans = mock(CarePlanService.class);
    private final CatalogLookup catalog = mock(CatalogLookup.class);
    private final ScheduleActionTools tools = new ScheduleActionTools(null, null, null, null, null, mock(OperationsPolicy.class),
            clock, null, null, plans, catalog);

    @Test
    void aBarnWhoseLotRunsACareCalendarIsSentToIt() {
        when(clock.now()).thenReturn(LocalDateTime.of(2026, 11, 15, 9, 0));
        when(catalog.runningLot(farm, barn)).thenReturn(Optional.of(new BatchResponse(lot, farm, "Brahman lai", null, null, null, null,
                null, null, barn)));
        when(plans.plans(farm)).thenReturn(List.of(new Plan(lot, null, "Vỗ béo", 40, LocalDate.of(2026, 11, 14), List.of(), List.of(),
                null, null, false, null)));
        var request = new ScheduleRequest(barn, null, UUID.randomUUID(), new BigDecimal("50"), LocalTime.of(6, 0),
                LocalDate.of(2026, 11, 16), LocalDate.of(2026, 11, 20), Frequency.DAILY, null, 30);
        assertThatThrownBy(() -> tools.validateFeeding(farm, request)).isInstanceOf(FeedingInCarePlan.class);
    }
}
