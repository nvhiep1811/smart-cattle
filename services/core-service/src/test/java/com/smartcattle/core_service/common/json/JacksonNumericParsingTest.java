package com.smartcattle.core_service.common.json;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import java.math.BigDecimal;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeout;

/** Covers default/private mappers too, not just MVC's bounded decimal customizer. */
class JacksonNumericParsingTest {
    @Test void bothParserGenerationsRejectLongNumericStringsWithoutQuadraticBacktracking() throws Exception {
        ObjectMapper jackson2 = new ObjectMapper();
        JsonMapper jackson3 = JsonMapper.builder().build();
        for (String suffix : new String[]{"x", ".", "e+"}) {
            String input = "\"" + "1".repeat(20_000) + suffix + "\"";
            assertTimeout(Duration.ofSeconds(3), () -> {
                assertThatThrownBy(() -> jackson2.readValue(input, BigDecimal.class))
                        .isInstanceOf(JsonProcessingException.class);
                assertThatThrownBy(() -> jackson3.readValue(input, BigDecimal.class))
                        .isInstanceOf(JacksonException.class);
            });
        }
        // Internal/provider compatibility and legitimate short numeric strings remain unchanged.
        assertThat(jackson2.readValue("\"123.50\"", BigDecimal.class)).isEqualByComparingTo("123.50");
        assertThat(jackson3.readValue("\"123.50\"", BigDecimal.class)).isEqualByComparingTo("123.50");
    }
}
