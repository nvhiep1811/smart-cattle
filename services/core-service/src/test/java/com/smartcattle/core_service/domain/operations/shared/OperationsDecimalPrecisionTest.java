package com.smartcattle.core_service.domain.operations.shared;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.config.JacksonConfig;
import java.sql.ResultSet;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Real row decoding, with only the database transport replaced. */
class OperationsDecimalPrecisionTest {
    private final UUID farm = UUID.randomUUID(), id = UUID.randomUUID();
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final ObjectMapper json = new JacksonConfig().objectMapper();
    private final OperationsRepository repository = new OperationsRepository(jdbc, json);

    @Test void getPreservesFeedPriceAndConversionBeyondDoublePrecision() throws Exception {
        row("{\"reference_price\":10000000000000000.01,\"kg_per_unit\":0.10000000000000001}");
        var actual = repository.getFeedType(farm, id);
        assertThat(actual.referencePrice()).isEqualByComparingTo("10000000000000000.01");
        assertThat(actual.kgPerUnit()).isEqualByComparingTo("0.10000000000000001");
    }

    @Test void listUsesTheSameExactDecimalBoundary() throws Exception {
        row("{\"reference_price\":0.10000000000000001,\"kg_per_unit\":1.00000000000000001}");
        when(jdbc.queryForObject(anyString(), eq(Long.class), any(Object[].class))).thenReturn(1L);
        var actual = repository.listFeedTypes(farm, 0, 20).items().getFirst();
        assertThat(actual.referencePrice()).isEqualByComparingTo("0.10000000000000001");
        assertThat(actual.kgPerUnit()).isEqualByComparingTo("1.00000000000000001");
    }

    @Test void medicationPriceWithinExistingDigitsConstraintIsNotRounded() throws Exception {
        row("{\"reference_price\":10000000000000000.01,\"withdrawal_period_days\":7}");
        var actual = repository.getMedication(farm, id);
        assertThat(actual.referencePrice()).isEqualByComparingTo("10000000000000000.01");
        assertThat(actual.withdrawalPeriodDays()).isEqualTo(7);
    }

    @Test void feedActualPreservesFrozenQuantityMassAndCost() throws Exception {
        row("""
                {"quantity":0.10000000000000001,"unit_price":10000000000000000.01,
                 "quantity_kg":0.0100000000000000020000000000000001,
                 "cost_amount":1000000000000000.1010000000000000001}
                """);
        var actual = repository.getFeedLog(farm, id);
        assertThat(actual.quantity()).isEqualByComparingTo("0.10000000000000001");
        assertThat(actual.unitPrice()).isEqualByComparingTo("10000000000000000.01");
        assertThat(actual.quantityKg()).isEqualByComparingTo("0.0100000000000000020000000000000001");
        assertThat(actual.costAmount()).isEqualByComparingTo("1000000000000000.1010000000000000001");
    }

    @Test void persistenceReadDoesNotEnableDecimalTreesOnSharedMapper() throws Exception {
        row("{\"reference_price\":0.25}");
        repository.getFeedType(farm, id);
        assertThat(json.isEnabled(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)).isFalse();
        assertThat(json.readTree("{\"value\":0.25}").path("value").isDouble()).isTrue();
    }

    @SuppressWarnings("unchecked")
    private void row(String raw) throws Exception {
        ResultSet result = mock(ResultSet.class);
        when(result.getString(1)).thenReturn(raw);
        doAnswer(invocation -> {
            RowMapper<Object> mapper = invocation.getArgument(1);
            return List.of(mapper.mapRow(result, 0));
        }).when(jdbc).query(anyString(), any(RowMapper.class), any(Object[].class));
    }
}
