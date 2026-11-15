package com.smartcattle.core_service.contract;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.common.tenant.TenantContext;
import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import com.smartcattle.core_service.domain.operations.care.CareDtos.CareSchedule;
import com.smartcattle.core_service.domain.operations.care.CareDtos.Priority;
import com.smartcattle.core_service.domain.operations.care.CareService;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.FeedSchedule;
import com.smartcattle.core_service.domain.operations.feed.FeedService;
import com.smartcattle.core_service.domain.operations.health.HealthService;
import com.smartcattle.core_service.domain.operations.shared.OperationsNotFoundException;
import com.smartcattle.core_service.domain.operations.shared.OperationsRepository;
import com.smartcattle.core_service.domain.operations.shared.OperationsRepository.Table;
import java.lang.reflect.InvocationTargetException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Transactional;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OperationsTypedReadContractTest {
    private final UUID farm = UUID.randomUUID(), member = UUID.randomUUID(), id = UUID.randomUUID();
    private final OperationsRepository repo = mock(OperationsRepository.class);
    private final FarmCommandGuard guard = mock(FarmCommandGuard.class);
    private final TenantContext tenant = mock(TenantContext.class);
    private final FeedService feed = new FeedService(guard, repo, null, null, null, null, tenant, null, null, null, null, null, null);
    private final CareService care = new CareService(guard, repo, null, null, null, tenant, null, null, null);
    private final HealthService health = new HealthService(repo, null, guard, null, null, null, null);

    @Test void typedListsPreserveWorkerAssignmentOnlyForSchedulesAndPagination() throws Exception {
        when(tenant.getRole()).thenReturn(FarmRole.FIELD_WORKER);
        when(tenant.getMembershipId()).thenReturn(member);
        when(repo.listFeedTypes(farm, 2, 20)).thenReturn(PageResponse.of(List.of(), 2, 20, 63));
        when(repo.listFeedSchedules(farm, 2, 20, member)).thenReturn(PageResponse.of(List.of(), 2, 20, 63));
        when(repo.listFeedLogs(farm, 2, 20)).thenReturn(PageResponse.of(List.of(), 2, 20, 63));
        when(repo.listCareSchedules(farm, 2, 20, member)).thenReturn(PageResponse.of(List.of(), 2, 20, 63));
        when(repo.listCareRecords(farm, 2, 20)).thenReturn(PageResponse.of(List.of(), 2, 20, 63));
        when(repo.listMedications(farm, 2, 20)).thenReturn(PageResponse.of(List.of(), 2, 20, 63));
        when(repo.listHealthRecords(farm, 2, 20)).thenReturn(PageResponse.of(List.of(), 2, 20, 63));
        when(repo.listTreatmentRecords(farm, 2, 20)).thenReturn(PageResponse.of(List.of(), 2, 20, 63));
        lists(feed, new String[]{"types", "schedules", "logs"}, new Table[]{Table.FEED_TYPE, Table.FEED_SCHEDULE, Table.FEED_LOG});
        lists(care, new String[]{"schedules", "records"}, new Table[]{Table.CARE_SCHEDULE, Table.CARE_RECORD});
        lists(health, new String[]{"medications", "healthRecords", "treatments"}, new Table[]{Table.MEDICATION, Table.HEALTH_RECORD, Table.TREATMENT_RECORD});
    }

    @Test void typedGetsRetainWorkerScheduleHiding() throws Exception {
        when(tenant.getRole()).thenReturn(FarmRole.FIELD_WORKER);
        when(tenant.getMembershipId()).thenReturn(member);
        var other = UUID.randomUUID();
        when(repo.getFeedSchedule(farm, id)).thenReturn(new FeedSchedule(id, farm, null, null, null, null, null, null, null, null, other, null, null, null, null));
        when(repo.getCareSchedule(farm, id)).thenReturn(new CareSchedule(id, farm, null, null, "Inspect", null, Priority.NORMAL, other, null, null, null, null));
        assertThatThrownBy(() -> get(feed, "getSchedule")).isInstanceOf(OperationsNotFoundException.class);
        assertThatThrownBy(() -> get(care, "getSchedule")).isInstanceOf(OperationsNotFoundException.class);
        when(tenant.getRole()).thenReturn(FarmRole.FARM_OWNER);
        assertThat(get(feed, "getSchedule")).isInstanceOf(FeedSchedule.class);
        assertThat(get(care, "getSchedule")).isInstanceOf(CareSchedule.class);
    }

    @Test void everyTypedReadRetainsFarmAuthorizationAndReadOnlyTransaction() throws Exception {
        doThrow(new AppException(ErrorCode.FORBIDDEN)).when(guard).authorize(farm, false);
        for (var service : List.of(feed, care, health)) {
            String[] lists = service == feed ? new String[]{"types", "schedules", "logs"}
                    : service == care ? new String[]{"schedules", "records"} : new String[]{"medications", "healthRecords", "treatments"};
            String[] gets = service == feed ? new String[]{"getType", "getSchedule", "getLog"}
                    : service == care ? new String[]{"getSchedule", "getRecord"} : new String[]{"getMedication", "getHealthRecord", "getTreatment"};
            for (String name : lists) {
                var method = service.getClass().getMethod(name, UUID.class, int.class, int.class);
                assertThat(method.getAnnotation(Transactional.class).readOnly()).isTrue();
                assertThatThrownBy(() -> invoke(service, name, new Class<?>[]{UUID.class, int.class, int.class}, farm, 2, 20)).isInstanceOf(AppException.class);
            }
            for (String name : gets) {
                assertThat(service.getClass().getMethod(name, UUID.class, UUID.class).getAnnotation(Transactional.class).readOnly()).isTrue();
                assertThatThrownBy(() -> get(service, name)).isInstanceOf(AppException.class);
            }
        }
    }

    private void lists(Object service, String[] names, Table[] tables) throws Exception {
        for (int i = 0; i < names.length; i++) {
            var result = (PageResponse<?>) invoke(service, names[i], new Class<?>[]{UUID.class, int.class, int.class}, farm, 2, 20);
            assertThat(result.page().totalElements()).isEqualTo(63);
            switch (tables[i]) {
                case FEED_TYPE -> verify(repo).listFeedTypes(farm, 2, 20);
                case FEED_SCHEDULE -> verify(repo).listFeedSchedules(farm, 2, 20, member);
                case FEED_LOG -> verify(repo).listFeedLogs(farm, 2, 20);
                case CARE_SCHEDULE -> verify(repo).listCareSchedules(farm, 2, 20, member);
                case CARE_RECORD -> verify(repo).listCareRecords(farm, 2, 20);
                case MEDICATION -> verify(repo).listMedications(farm, 2, 20);
                case HEALTH_RECORD -> verify(repo).listHealthRecords(farm, 2, 20);
                case TREATMENT_RECORD -> verify(repo).listTreatmentRecords(farm, 2, 20);
                default -> throw new AssertionError("Unexpected read type");
            }
        }
    }

    private Object get(Object service, String name) throws Exception {
        return invoke(service, name, new Class<?>[]{UUID.class, UUID.class}, farm, id);
    }

    private Object invoke(Object service, String name, Class<?>[] types, Object... args) throws Exception {
        try { return service.getClass().getMethod(name, types).invoke(service, args); }
        catch (InvocationTargetException error) {
            if (error.getCause() instanceof RuntimeException cause) throw cause;
            throw error;
        }
    }
}
