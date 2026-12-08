package com.smartcattle.core_service.domain.notifications;

import com.smartcattle.core_service.domain.notifications.repository.NotificationInboxRepository;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class NotificationEventMappingTest {
    @Test void inboxCarriesMachineReadableEventWithoutInferringItFromLegacyText() throws Exception {
        var jdbc = mock(JdbcTemplate.class);
        var row = mock(ResultSet.class);
        UUID user = UUID.randomUUID(), farm = UUID.randomUUID(), id = UUID.randomUUID();
        when(row.getObject("id", UUID.class)).thenReturn(id);
        when(row.getObject("farm_id", UUID.class)).thenReturn(farm);
        when(row.getString("type")).thenReturn("WORK");
        when(row.getString("title")).thenReturn("Original title");
        when(row.getString("content")).thenReturn("Original content");
        when(row.getTimestamp("sent_at")).thenReturn(Timestamp.from(Instant.parse("2026-10-27T00:00:00Z")));
        when(row.getString("event_code")).thenReturn("WORK_ASSIGNED");
        when(row.getString("event_params")).thenReturn("{}");
        when(jdbc.queryForObject(anyString(), eq(Long.class), eq(user), eq(farm), eq(farm))).thenReturn(1L);
        when(jdbc.query(anyString(), ArgumentMatchers.<RowMapper<?>>any(), eq(user), eq(farm), eq(farm), eq(20), eq(0L)))
                .thenAnswer(call -> List.of(((RowMapper<?>) call.getArgument(1)).mapRow(row, 0)));
        var page = new NotificationInboxRepository(jdbc, JsonMapper.builder().build()).list(user, farm, false, 0, 20);
        var value = JsonMapper.builder().build().valueToTree(page.items().getFirst());
        assertThat(value.path("eventCode").asString()).isEqualTo("WORK_ASSIGNED");
        assertThat(value.path("eventParams").isObject()).isTrue();
        assertThat(value.path("title").asString()).isEqualTo("Original title");
    }
}
