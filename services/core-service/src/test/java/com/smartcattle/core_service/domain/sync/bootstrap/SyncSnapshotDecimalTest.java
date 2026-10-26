package com.smartcattle.core_service.domain.sync.bootstrap;

import com.smartcattle.core_service.domain.sync.bootstrap.SyncBootstrapDtos.Item;
import com.smartcattle.core_service.domain.sync.cursor.SyncCursorAccess.Binding;
import com.smartcattle.core_service.domain.sync.bootstrap.SyncSnapshotProjectionReader.Projection;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SyncSnapshotDecimalTest {
    private static final BigDecimal EXACT = new BigDecimal("0.1234567890123456789");
    private static final String PAYLOAD = "{\"kgPerUnit\":" + EXACT.toPlainString() + "}";
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final JsonMapper json = JsonMapper.builder().build();

    @Test void sourceProjectionKeepsAllDecimalDigits() throws Exception {
        ResultSet row = mock(ResultSet.class);
        when(row.getString("payload")).thenReturn(PAYLOAD);
        when(row.getObject("id", UUID.class)).thenReturn(UUID.randomUUID());
        answerWith(row);
        Binding binding = new Binding(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), "FARM_OWNER", 0);
        Item result = new SyncSnapshotProjectionReader(jdbc, json).read(Projection.FEED_TYPE, binding, 0, 100).getFirst();
        assertThat(result.data().get("kgPerUnit").decimalValue()).isEqualByComparingTo(EXACT);
    }

    @Test void storedPageKeepsAllDecimalDigits() throws Exception {
        ResultSet row = mock(ResultSet.class);
        when(row.getString(1)).thenReturn("FEED_TYPE");
        when(row.getObject(2, UUID.class)).thenReturn(UUID.randomUUID());
        when(row.getString(3)).thenReturn(PAYLOAD);
        answerWith(row);
        Item result = new SyncBootstrapRepository(jdbc, json).items(UUID.randomUUID(), 0, 100).getFirst();
        assertThat(result.data().get("kgPerUnit").decimalValue()).isEqualByComparingTo(EXACT);
        // The snapshot-specific reader must not change application-wide parsing behavior.
        assertThat(json.readTree(PAYLOAD).get("kgPerUnit").isDouble()).isTrue();
    }

    private void answerWith(ResultSet row) {
        // Only the JDBC boundary is stubbed; run the real production row mapper and Jackson conversion.
        doAnswer(invocation -> {
            RowMapper<Item> mapper = invocation.getArgument(1);
            return List.of(mapper.mapRow(row, 0));
        }).when(jdbc).query(anyString(), ArgumentMatchers.<RowMapper<Item>>any(), any(Object[].class));
    }
}
