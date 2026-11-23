package com.smartcattle.core_service.domain.fieldrequest.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.tenant.TenantAccessPolicy;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.MovementRequest;
import com.smartcattle.core_service.domain.cattle.service.CattleService;
import com.smartcattle.core_service.domain.fieldrequest.dto.FieldRequestDtos.CattleRef;
import com.smartcattle.core_service.domain.fieldrequest.dto.FieldRequestDtos.Decision;
import com.smartcattle.core_service.domain.fieldrequest.dto.FieldRequestDtos.FieldRequestView;
import com.smartcattle.core_service.domain.fieldrequest.dto.FieldRequestDtos.RecordRequest;
import com.smartcattle.core_service.domain.fieldrequest.dto.FieldRequestDtos.Status;
import com.smartcattle.core_service.domain.fieldrequest.dto.FieldRequestDtos.Type;
import com.smartcattle.core_service.domain.fieldrequest.dto.FieldRequestDtos.Urgency;
import com.smartcattle.core_service.domain.fieldrequest.repository.FieldRequestRepository;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceService;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import com.smartcattle.core_service.domain.operations.work.WorkTaskLifecycleService;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

class FieldRequestServiceTest {
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 9, 30, 12, 0);
    private final UUID farm = UUID.randomUUID(), id = UUID.randomUUID(), actor = UUID.randomUUID();
    private final UUID cow = UUID.randomUUID(), barn = UUID.randomUUID(), task = UUID.randomUUID();
    private final FarmCommandGuard guard = mock(FarmCommandGuard.class);
    private final FieldRequestRepository requests = mock(FieldRequestRepository.class);
    private final FieldRequestNotificationPublisher notifications = mock(FieldRequestNotificationPublisher.class);
    private final CattleService cattle = mock(CattleService.class);
    private final FieldRequestService service = new FieldRequestService(guard, mock(TenantAccessPolicy.class), requests,
            notifications, mock(WorkTaskLifecycleService.class), cattle,
            new OperationsClock(Clock.fixed(Instant.parse("2026-09-30T05:00:00Z"), ZoneId.of("Asia/Ho_Chi_Minh"))),
            mock(AcceptanceService.class));

    @BeforeEach
    void executeTheRealCommandBodyWithoutDatabaseGuardInfrastructure() {
        when(guard.execute(eq(farm), eq(true), eq("POST"), eq("/field-requests/" + id + "/record"),
                eq("record-key"), any(RecordRequest.class), eq(FieldRequestView.class), any()))
                .thenAnswer(call -> call.<Supplier<FieldRequestView>>getArgument(7).get());
        when(guard.authorize(farm, true)).thenReturn(actor);
    }

    @ParameterizedTest
    @CsvSource({"NONE", "EXPLICIT", "ALREADY_MOVED"})
    void assignedRequestRequiresTaskCompletionRegardlessOfTimestampSource(String source) {
        when(requests.lock(farm, id)).thenReturn(view(Status.ASSIGNED,
                source.equals("ALREADY_MOVED") ? NOW.minusHours(3) : null));
        // Repository returns null for planned, in-progress, cancelled, missing or untimestamped tasks.
        when(requests.taskCompletedAt(farm, task)).thenReturn(null);

        assertConflict(new RecordRequest(1L, source.equals("EXPLICIT") ? NOW.minusHours(2) : null));
    }

    @ParameterizedTest
    @CsvSource({"NONE,2026-09-30T11:00:00", "EXPLICIT,2026-09-30T10:00:00", "ALREADY_MOVED,2026-09-30T09:00:00"})
    void completedAssignmentPreservesTimestampPrecedenceAndMovementCommand(String source, String expected) {
        when(requests.lock(farm, id)).thenReturn(view(Status.ASSIGNED,
                source.equals("ALREADY_MOVED") ? NOW.minusHours(3) : null));
        when(requests.taskCompletedAt(farm, task)).thenReturn(NOW.minusHours(1));
        FieldRequestView completed = view(Status.COMPLETED, null);
        when(requests.get(farm, id)).thenReturn(completed);

        assertThat(service.record(farm, id, "record-key",
                new RecordRequest(1L, source.equals("EXPLICIT") ? NOW.minusHours(2) : null))).isEqualTo(completed);

        verify(cattle).move(farm, cow, "field-request:" + id + ":" + cow,
                new MovementRequest(barn, LocalDateTime.parse(expected), "Yêu cầu hiện trường: Move safely"));
        verify(requests).decide(farm, id, 1L, Status.COMPLETED, Decision.RECORD, null, actor, null,
                LocalDateTime.parse(expected));
        verify(notifications).decided(farm, id);
    }

    @ParameterizedTest
    @CsvSource({"NONE,2026-09-30T12:00:00", "EXPLICIT,2026-09-30T10:00:00", "ALREADY_MOVED,2026-09-30T09:00:00"})
    void pendingRequestDoesNotRequireATaskAndKeepsTimestampDefaults(String source, String expected) {
        when(requests.lock(farm, id)).thenReturn(view(Status.PENDING,
                source.equals("ALREADY_MOVED") ? NOW.minusHours(3) : null));

        service.record(farm, id, "record-key", new RecordRequest(1L,
                source.equals("EXPLICIT") ? NOW.minusHours(2) : null));

        verify(cattle).move(farm, cow, "field-request:" + id + ":" + cow,
                new MovementRequest(barn, LocalDateTime.parse(expected), "Yêu cầu hiện trường: Move safely"));
        verify(requests, never()).taskCompletedAt(any(), any());
    }

    @ParameterizedTest
    @EnumSource(value = Status.class, names = {"COMPLETED", "REJECTED", "CANCELLED"})
    void closedRequestsCannotBeRecordedEvenWithExplicitTimestamp(Status status) {
        when(requests.lock(farm, id)).thenReturn(view(status, null));

        assertConflict(new RecordRequest(1L, NOW.minusHours(2)));
    }

    @Test
    void completedTaskDoesNotPermitAFutureMovementTime() {
        when(requests.lock(farm, id)).thenReturn(view(Status.ASSIGNED, null));
        when(requests.taskCompletedAt(farm, task)).thenReturn(NOW.minusHours(1));

        assertThatThrownBy(() -> service.record(farm, id, "record-key", new RecordRequest(1L, NOW.plusMinutes(1))))
                .isInstanceOfSatisfying(AppException.class, error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT));
        verifyNoInteractions(cattle, notifications);
    }

    private void assertConflict(RecordRequest request) {
        assertThatThrownBy(() -> service.record(farm, id, "record-key", request))
                .isInstanceOfSatisfying(AppException.class, error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.CONFLICT));
        verifyNoInteractions(cattle, notifications);
        verify(requests, never()).decide(any(), any(), eq(1L), any(), any(), any(), any(), any(), any());
    }

    private FieldRequestView view(Status status, LocalDateTime alreadyMovedAt) {
        return new FieldRequestView(id, farm, Type.CATTLE_MOVE, status, Urgency.NORMAL, "Move safely",
                actor, UUID.randomUUID(), "Worker", List.of(new CattleRef(cow, "A-01", UUID.randomUUID(), "A")),
                barn, "B", alreadyMovedAt, null, null, null, null, null, null, null,
                status == Status.PENDING ? null : task, null, Instant.EPOCH, Instant.EPOCH, 1L);
    }
}
