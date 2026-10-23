package com.smartcattle.core_service.domain.operations.work;

import java.lang.reflect.ParameterizedType;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Keep database column maps out of the scheduling application contract. */
class WorkPersistenceBoundaryTest {
    @Test void sharedFeedingSlotsReturnTypedBusinessTimeProjection() throws Exception {
        var method = WorkTimeRepository.class.getDeclaredMethod("sharedFeedingSlots", UUID.class, UUID.class);
        var element = ((ParameterizedType) method.getGenericReturnType()).getActualTypeArguments()[0];
        assertThat(element).as("A repository row projection, not a raw database column map").isInstanceOf(Class.class);
        var row = (Class<?>) element;
        assertThat(row.isRecord()).isTrue();
        Class<?>[] components = Arrays.stream(row.getRecordComponents()).map(component -> component.getType())
                .toArray(Class<?>[]::new);
        assertThat(components)
                .containsExactly(UUID.class, UUID.class, LocalDateTime.class);
    }

    @Test void optimisticWorkTaskWriterAcceptsTypedChangesNotColumnNames() {
        var updates = Arrays.stream(WorkTaskRepository.class.getDeclaredMethods())
                .filter(method -> method.getName().equals("update")).toList();
        assertThat(updates).hasSize(1);
        assertThat(updates.getFirst().getParameterTypes()).doesNotContain(Map.class);
    }
}
